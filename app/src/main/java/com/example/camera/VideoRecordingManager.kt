package com.example.camera

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import com.example.model.AspectRatioPreset
import com.example.model.ManualCameraSettings
import com.example.model.RecordingStatus
import com.example.model.VideoCodecOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware-accelerated MP4 video recorder supporting up to 4K UHD (and 9:16 vertical 4K)
 * using zero-copy MediaCodec Surface input from EglCameraRenderer + AAC AudioRecord.
 * Writes directly into MediaStore Movies/OBSCamUSB so clips are immediately ready for TikTok/Reels/OBS.
 */
class VideoRecordingManager(
    private val context: Context,
    private val renderer: EglCameraRenderer,
    private val scope: CoroutineScope
) {
    private val _status = MutableStateFlow(RecordingStatus())
    val status: StateFlow<RecordingStatus> = _status.asStateFlow()

    private val recordingActive = AtomicBoolean(false)
    private var videoEncoder: MediaCodec? = null
    private var audioEncoder: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var inputSurface: Surface? = null
    private var muxer: MediaMuxer? = null
    private var pendingUri: Uri? = null
    private var pendingPfd: ParcelFileDescriptor? = null
    private var fallbackFile: File? = null

    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var hasAudioTrack = false
    private var muxerStarted = false
    private val muxerLock = Any()

    private var videoDrainThread: Thread? = null
    private var audioThread: Thread? = null
    private var timerJob: Job? = null
    private var startTimeMs = 0L

    @Volatile private var bytesWritten = 0L

    fun startRecording(settings: ManualCameraSettings, hasAudioPermission: Boolean) {
        if (recordingActive.get()) return

        val mime = settings.codec.mimeType
        val (maxLong, maxShort) = queryMaxCodecDimensions(mime)
        val (targetW, targetH) = settings.recordResolution.computeDimensions(
            aspect = settings.aspectRatio,
            maxSupportedLongEdge = maxLong,
            maxSupportedShortEdge = maxShort
        )

        try {
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val ratioTag = settings.aspectRatio.label.replace(":", "x")
            val resTag = settings.recordResolution.shortLabel
            val fileName = "OBS_${resTag}_${ratioTag}_$timestamp.mp4"

            val (createdMuxer, uri, pfd) = createOutputMuxer(fileName)
            muxer = createdMuxer
            pendingUri = uri
            pendingPfd = pfd
            videoTrackIndex = -1
            audioTrackIndex = -1
            muxerStarted = false
            bytesWritten = 0L

            // Configure Video MediaCodec
            val videoFormat = MediaFormat.createVideoFormat(mime, targetW, targetH).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, settings.recordBitrateMbps * 1_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, settings.targetFps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                if (mime == MediaFormat.MIMETYPE_VIDEO_AVC) {
                    setInteger(
                        MediaFormat.KEY_PROFILE,
                        MediaCodecInfo.CodecProfileLevel.AVCProfileHigh
                    )
                }
            }

            val vEncoder = MediaCodec.createEncoderByType(mime)
            vEncoder.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = vEncoder.createInputSurface()
            vEncoder.start()
            videoEncoder = vEncoder
            inputSurface = surface

            // Configure AAC Audio if permitted & enabled
            hasAudioTrack = settings.recordAudio && hasAudioPermission
            if (hasAudioTrack) {
                setupAudioPipeline()
            }

            recordingActive.set(true)
            startTimeMs = System.currentTimeMillis()
            _status.value = _status.value.copy(
                isRecording = true,
                durationMs = 0L,
                fileSizeBytes = 0L,
                resolutionLabel = "${targetW}×${targetH}",
                errorMessage = null
            )

            // Attach surface to EGL renderer
            renderer.setRecordEncoderSurface(surface, targetW, targetH)

            videoDrainThread = Thread({ drainVideoEncoder(vEncoder) }, "RecordVideoDrain").apply { start() }
            if (hasAudioTrack) {
                audioThread = Thread({ runAudioCaptureAndEncode() }, "RecordAudioThread").apply { start() }
            }

            timerJob = scope.launch(Dispatchers.Main) {
                while (isActive && recordingActive.get()) {
                    _status.value = _status.value.copy(
                        durationMs = System.currentTimeMillis() - startTimeMs,
                        fileSizeBytes = bytesWritten
                    )
                    delay(250)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start recording", e)
            cleanupOnFailure()
            _status.value = _status.value.copy(
                isRecording = false,
                errorMessage = "Erro ao gravar (${settings.recordResolution.shortLabel}): ${e.localizedMessage}"
            )
        }
    }

    fun stopRecording() {
        if (!recordingActive.compareAndSet(true, false)) return
        timerJob?.cancel()
        timerJob = null

        scope.launch(Dispatchers.IO) {
            try {
                renderer.setRecordEncoderSurface(null, 0, 0)
                videoEncoder?.signalEndOfInputStream()
                videoDrainThread?.join(2500)
                audioThread?.join(1500)
            } catch (e: Exception) {
                Log.w(TAG, "Error stopping encoders", e)
            } finally {
                releaseMediaResources(finalizeSuccess = true)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun setupAudioPipeline() {
        val sampleRate = 48_000
        val channelConfig = AudioFormat.CHANNEL_IN_STEREO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelConfig, encoding)
        val record = AudioRecord(
            MediaRecorder.AudioSource.CAMCORDER,
            sampleRate,
            channelConfig,
            encoding,
            maxOf(minBuf * 2, 16384)
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            hasAudioTrack = false
            return
        }

        val audioFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }
        val aEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        aEncoder.configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        aEncoder.start()
        record.startRecording()

        audioRecord = record
        audioEncoder = aEncoder
    }

    private fun drainVideoEncoder(encoder: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (true) {
            val outIndex = try {
                encoder.dequeueOutputBuffer(info, 10_000)
            } catch (_: Exception) {
                break
            }

            when {
                outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!recordingActive.get()) break
                }
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    synchronized(muxerLock) {
                        val m = muxer ?: break
                        if (videoTrackIndex == -1) {
                            videoTrackIndex = m.addTrack(encoder.outputFormat)
                            tryStartMuxerLocked(m)
                        }
                    }
                }
                outIndex >= 0 -> {
                    val buf = encoder.getOutputBuffer(outIndex)
                    if (buf != null && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) {
                        synchronized(muxerLock) {
                            if (muxerStarted && videoTrackIndex >= 0) {
                                buf.position(info.offset)
                                buf.limit(info.offset + info.size)
                                muxer?.writeSampleData(videoTrackIndex, buf, info)
                                bytesWritten += info.size
                            }
                        }
                    }
                    encoder.releaseOutputBuffer(outIndex, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }
        }
    }

    private fun runAudioCaptureAndEncode() {
        val record = audioRecord ?: return
        val encoder = audioEncoder ?: return
        val pcmBuffer = ByteArray(4096)
        val info = MediaCodec.BufferInfo()
        val startNs = System.nanoTime()

        while (recordingActive.get()) {
            val read = record.read(pcmBuffer, 0, pcmBuffer.size)
            if (read > 0) {
                val inIdx = try {
                    encoder.dequeueInputBuffer(10_000)
                } catch (_: Exception) {
                    -1
                }
                if (inIdx >= 0) {
                    val inBuf = encoder.getInputBuffer(inIdx)
                    inBuf?.clear()
                    inBuf?.put(pcmBuffer, 0, read)
                    val ptsUs = (System.nanoTime() - startNs) / 1000L
                    encoder.queueInputBuffer(inIdx, 0, read, ptsUs, 0)
                }
            }
            drainAudioOutput(encoder, info)
        }

        // Send EOS
        val eosIdx = runCatching { encoder.dequeueInputBuffer(10_000) }.getOrDefault(-1)
        if (eosIdx >= 0) {
            val ptsUs = (System.nanoTime() - startNs) / 1000L
            encoder.queueInputBuffer(eosIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        }
        drainAudioOutput(encoder, info, waitForEos = true)
    }

    private fun drainAudioOutput(encoder: MediaCodec, info: MediaCodec.BufferInfo, waitForEos: Boolean = false) {
        while (true) {
            val outIdx = try {
                encoder.dequeueOutputBuffer(info, if (waitForEos) 10_000 else 0)
            } catch (_: Exception) {
                break
            }
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> break
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    synchronized(muxerLock) {
                        val m = muxer ?: break
                        if (audioTrackIndex == -1) {
                            audioTrackIndex = m.addTrack(encoder.outputFormat)
                            tryStartMuxerLocked(m)
                        }
                    }
                }
                outIdx >= 0 -> {
                    val buf = encoder.getOutputBuffer(outIdx)
                    if (buf != null && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) {
                        synchronized(muxerLock) {
                            if (muxerStarted && audioTrackIndex >= 0) {
                                buf.position(info.offset)
                                buf.limit(info.offset + info.size)
                                muxer?.writeSampleData(audioTrackIndex, buf, info)
                                bytesWritten += info.size
                            }
                        }
                    }
                    encoder.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }
        }
    }

    private fun tryStartMuxerLocked(m: MediaMuxer) {
        if (muxerStarted) return
        val videoReady = videoTrackIndex >= 0
        val audioReady = !hasAudioTrack || audioTrackIndex >= 0
        if (videoReady && audioReady) {
            m.start()
            muxerStarted = true
        }
    }

    private fun createOutputMuxer(fileName: String): Triple<MediaMuxer, Uri?, ParcelFileDescriptor?> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/OBSCamUSB")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Falha ao criar arquivo no MediaStore")
            val pfd = resolver.openFileDescriptor(uri, "rw")
                ?: throw IllegalStateException("Falha ao abrir descritor MP4")
            Triple(MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4), uri, pfd)
        } else {
            val dir = File(
                context.getExternalFilesDir(Environment.DIRECTORY_MOVIES),
                "OBSCamUSB"
            ).apply { mkdirs() }
            val file = File(dir, fileName)
            fallbackFile = file
            Triple(MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4), Uri.fromFile(file), null)
        }
    }

    private fun releaseMediaResources(finalizeSuccess: Boolean) {
        try {
            audioRecord?.stop()
        } catch (_: Exception) {}
        try {
            audioRecord?.release()
        } catch (_: Exception) {}
        audioRecord = null

        try {
            audioEncoder?.stop()
            audioEncoder?.release()
        } catch (_: Exception) {}
        audioEncoder = null

        try {
            videoEncoder?.stop()
            videoEncoder?.release()
        } catch (_: Exception) {}
        videoEncoder = null

        try {
            inputSurface?.release()
        } catch (_: Exception) {}
        inputSurface = null

        synchronized(muxerLock) {
            try {
                if (muxerStarted) {
                    muxer?.stop()
                }
                muxer?.release()
            } catch (e: Exception) {
                Log.w(TAG, "Muxer stop error", e)
            }
            muxer = null
            muxerStarted = false
        }

        try {
            pendingPfd?.close()
        } catch (_: Exception) {}
        pendingPfd = null

        val savedUri = pendingUri
        if (finalizeSuccess && savedUri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val update = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                context.contentResolver.update(savedUri, update, null, null)
            } catch (e: Exception) {
                Log.w(TAG, "Failed clearing IS_PENDING", e)
            }
        }

        _status.value = _status.value.copy(
            isRecording = false,
            lastSavedUri = if (finalizeSuccess) savedUri else _status.value.lastSavedUri,
            lastSavedName = if (finalizeSuccess) {
                savedUri?.lastPathSegment ?: fallbackFile?.name
            } else _status.value.lastSavedName
        )
        pendingUri = null
    }

    private fun cleanupOnFailure() {
        recordingActive.set(false)
        renderer.setRecordEncoderSurface(null, 0, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            pendingUri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
        }
        releaseMediaResources(finalizeSuccess = false)
    }

    private fun queryMaxCodecDimensions(mime: String): Pair<Int, Int> {
        return try {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            for (info in list.codecInfos) {
                if (!info.isEncoder) continue
                if (!info.supportedTypes.any { it.equals(mime, ignoreCase = true) }) continue
                val caps = info.getCapabilitiesForType(mime).videoCapabilities ?: continue
                val wRange = caps.supportedWidths
                val hRange = caps.supportedHeights
                return maxOf(wRange.upper, hRange.upper) to minOf(wRange.upper, hRange.upper).coerceAtLeast(2160)
            }
            3840 to 2160
        } catch (_: Exception) {
            3840 to 2160
        }
    }

    companion object {
        private const val TAG = "VideoRecordingManager"
    }
}
