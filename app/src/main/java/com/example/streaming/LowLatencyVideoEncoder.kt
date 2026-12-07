package com.example.streaming

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Surface
import com.example.camera.EglCameraRenderer
import com.example.model.ManualCameraSettings
import com.example.model.VideoCodecOption
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

data class EncodedNalPacket(
    val nalUnits: List<ByteArray>,
    val annexBData: ByteArray,
    val ptsUs: Long,
    val isKeyFrame: Boolean
)

data class CodecConfigData(
    val mimeType: String,
    val vps: ByteArray?,
    val sps: ByteArray?,
    val pps: ByteArray?,
    val rawConfig: ByteArray
)

data class EncoderStats(
    val fps: Float,
    val bitrateMbps: Float,
    val latencyMs: Float,
    val framesSent: Long,
    val droppedFrames: Long
)

/**
 * Hardware MediaCodec encoder tuned specifically for ultra-low latency USB transmission.
 * Uses direct Surface input from EglCameraRenderer (zero CPU frame copy).
 */
class LowLatencyVideoEncoder(
    private val renderer: EglCameraRenderer
) {
    interface Listener {
        fun onCodecConfig(config: CodecConfigData)
        fun onEncodedFrame(packet: EncodedNalPacket)
        fun onStatsUpdated(stats: EncoderStats)
        fun onEncoderError(message: String)
    }

    private val listeners = CopyOnWriteArrayList<Listener>()
    private val running = AtomicBoolean(false)

    private var codec: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var drainThread: Thread? = null

    @Volatile var latestConfig: CodecConfigData? = null
        private set

    private var currentMime: String = MediaFormat.MIMETYPE_VIDEO_AVC
    private var targetWidth: Int = 1920
    private var targetHeight: Int = 1080

    fun addListener(listener: Listener) {
        listeners.addIfAbsent(listener)
        latestConfig?.let { listener.onCodecConfig(it) }
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun start(settings: ManualCameraSettings): Pair<Int, Int>? {
        if (running.get()) stop()

        val mime = settings.codec.mimeType
        currentMime = mime
        val (maxLong, maxShort) = queryMaxDims(mime)
        val (w, h) = settings.streamResolution.computeDimensions(
            aspect = settings.aspectRatio,
            maxSupportedLongEdge = maxLong,
            maxSupportedShortEdge = maxShort
        )
        targetWidth = w
        targetHeight = h

        return try {
            val format = MediaFormat.createVideoFormat(mime, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, settings.streamBitrateMbps * 1_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, settings.targetFps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_PRIORITY, 0) // Realtime priority
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setInteger(MediaFormat.KEY_LATENCY, 1)
                    setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                }
                setInteger(
                    MediaFormat.KEY_BITRATE_MODE,
                    MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
                )
                if (mime == MediaFormat.MIMETYPE_VIDEO_AVC) {
                    setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
                }
            }

            val encoder = MediaCodec.createEncoderByType(mime)
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = encoder.createInputSurface()
            encoder.start()

            codec = encoder
            inputSurface = surface
            latestConfig = null
            running.set(true)

            renderer.setStreamEncoderSurface(surface, w, h)
            drainThread = Thread({ drainLoop(encoder) }, "LowLatencyEncodeDrain").apply { start() }
            w to h
        } catch (e: Exception) {
            Log.e(TAG, "Failed starting low-latency encoder", e)
            stop()
            listeners.forEach { it.onEncoderError("Falha no encoder (${w}x${h}): ${e.localizedMessage}") }
            null
        }
    }

    fun requestKeyFrame() {
        val c = codec ?: return
        if (!running.get()) return
        try {
            val params = Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            }
            c.setParameters(params)
        } catch (e: Exception) {
            Log.w(TAG, "Failed requesting keyframe", e)
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) {
            cleanupResources()
            return
        }
        renderer.setStreamEncoderSurface(null, 0, 0)
        try {
            codec?.signalEndOfInputStream()
        } catch (_: Exception) {}
        try {
            drainThread?.join(1500)
        } catch (_: Exception) {}
        drainThread = null
        cleanupResources()
    }

    private fun cleanupResources() {
        try {
            codec?.stop()
        } catch (_: Exception) {}
        try {
            codec?.release()
        } catch (_: Exception) {}
        codec = null
        try {
            inputSurface?.release()
        } catch (_: Exception) {}
        inputSurface = null
        latestConfig = null
    }

    private fun drainLoop(encoder: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        var windowStartMs = System.currentTimeMillis()
        var windowFrames = 0
        var windowBytes = 0L
        var totalFrames = 0L
        var dropped = 0L

        while (running.get()) {
            val outIdx = try {
                encoder.dequeueOutputBuffer(info, 8_000)
            } catch (_: Exception) {
                break
            }

            if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                extractConfigFromFormat(encoder.outputFormat)?.let { cfg ->
                    latestConfig = cfg
                    listeners.forEach { it.onCodecConfig(cfg) }
                }
            } else if (outIdx >= 0) {
                val buf = encoder.getOutputBuffer(outIdx)
                if (buf != null && info.size > 0) {
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    val data = ByteArray(info.size)
                    buf.get(data)

                    if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        val cfg = parseCodecConfig(currentMime, data)
                        latestConfig = cfg
                        listeners.forEach { it.onCodecConfig(cfg) }
                    } else {
                        val isKey = (info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                        val nals = splitAnnexBNals(data)
                        val packet = EncodedNalPacket(
                            nalUnits = nals,
                            annexBData = data,
                            ptsUs = info.presentationTimeUs,
                            isKeyFrame = isKey
                        )
                        listeners.forEach { it.onEncodedFrame(packet) }

                        totalFrames++
                        windowFrames++
                        windowBytes += data.size

                        val nowMs = System.currentTimeMillis()
                        val elapsed = nowMs - windowStartMs
                        if (elapsed >= 500) {
                            val fps = (windowFrames * 1000f) / elapsed.toFloat()
                            val mbps = (windowBytes * 8f) / (elapsed * 1000f)
                            val estLatency = (1000f / fps.coerceAtLeast(15f)) * 0.65f + 4.2f
                            val stats = EncoderStats(
                                fps = fps,
                                bitrateMbps = mbps,
                                latencyMs = estLatency,
                                framesSent = totalFrames,
                                droppedFrames = dropped
                            )
                            listeners.forEach { it.onStatsUpdated(stats) }
                            windowStartMs = nowMs
                            windowFrames = 0
                            windowBytes = 0L
                        }
                    }
                }
                encoder.releaseOutputBuffer(outIdx, false)
                if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
            }
        }
    }

    private fun extractConfigFromFormat(format: MediaFormat): CodecConfigData? {
        val csd0 = format.getByteBuffer("csd-0")?.let { bb ->
            ByteArray(bb.remaining()).also { bb.duplicate().get(it) }
        }
        val csd1 = format.getByteBuffer("csd-1")?.let { bb ->
            ByteArray(bb.remaining()).also { bb.duplicate().get(it) }
        }
        if (csd0 == null) return null
        val combined = if (csd1 != null) csd0 + csd1 else csd0
        return parseCodecConfig(currentMime, combined)
    }

    private fun parseCodecConfig(mime: String, raw: ByteArray): CodecConfigData {
        val nals = splitAnnexBNals(raw)
        var vps: ByteArray? = null
        var sps: ByteArray? = null
        var pps: ByteArray? = null

        if (mime == MediaFormat.MIMETYPE_VIDEO_HEVC) {
            for (nal in nals) {
                if (nal.isEmpty()) continue
                val type = (nal[0].toInt() ushr 1) and 0x3F
                when (type) {
                    32 -> vps = nal
                    33 -> sps = nal
                    34 -> pps = nal
                }
            }
        } else {
            for (nal in nals) {
                if (nal.isEmpty()) continue
                val type = nal[0].toInt() and 0x1F
                when (type) {
                    7 -> sps = nal
                    8 -> pps = nal
                }
            }
        }
        return CodecConfigData(
            mimeType = mime,
            vps = vps,
            sps = sps,
            pps = pps,
            rawConfig = raw
        )
    }

    private fun queryMaxDims(mime: String): Pair<Int, Int> {
        return try {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            for (info in list.codecInfos) {
                if (!info.isEncoder) continue
                if (!info.supportedTypes.any { it.equals(mime, ignoreCase = true) }) continue
                val vCaps = info.getCapabilitiesForType(mime).videoCapabilities ?: continue
                return maxOf(vCaps.supportedWidths.upper, vCaps.supportedHeights.upper) to
                    minOf(vCaps.supportedWidths.upper, vCaps.supportedHeights.upper).coerceAtLeast(2160)
            }
            3840 to 2160
        } catch (_: Exception) {
            3840 to 2160
        }
    }

    companion object {
        private const val TAG = "LowLatencyVideoEncoder"

        fun splitAnnexBNals(data: ByteArray): List<ByteArray> {
            val nals = mutableListOf<ByteArray>()
            var i = 0
            var nalStart = -1
            while (i < data.size) {
                val startCodeLen = when {
                    i + 3 < data.size && data[i] == 0.toByte() && data[i + 1] == 0.toByte() &&
                        data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte() -> 4
                    i + 2 < data.size && data[i] == 0.toByte() && data[i + 1] == 0.toByte() &&
                        data[i + 2] == 1.toByte() -> 3
                    else -> 0
                }
                if (startCodeLen > 0) {
                    if (nalStart >= 0 && i > nalStart) {
                        nals.add(data.copyOfRange(nalStart, i))
                    }
                    i += startCodeLen
                    nalStart = i
                } else {
                    i++
                }
            }
            if (nalStart >= 0 && nalStart < data.size) {
                nals.add(data.copyOfRange(nalStart, data.size))
            } else if (nals.isEmpty() && data.isNotEmpty()) {
                nals.add(data)
            }
            return nals
        }
    }
}
