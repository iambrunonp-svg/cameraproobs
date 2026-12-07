package com.example.ui

import android.app.Application
import android.content.Context
import android.view.Surface
import android.view.WindowManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.camera.Camera2Controller
import com.example.camera.EglCameraRenderer
import com.example.camera.VideoRecordingManager
import com.example.data.SettingsRepository
import com.example.model.AspectRatioPreset
import com.example.model.CameraCapabilities
import com.example.model.GridOverlayMode
import com.example.model.IspProcessingMode
import com.example.model.LiveSensorReadout
import com.example.model.ManualCameraSettings
import com.example.model.RecordingStatus
import com.example.model.StreamTelemetry
import com.example.model.UsbConnectionInfo
import com.example.model.UsbProtocolMode
import com.example.model.VideoCodecOption
import com.example.model.VideoResolution
import com.example.model.WhiteBalancePreset
import com.example.streaming.CodecConfigData
import com.example.streaming.EncodedNalPacket
import com.example.streaming.EncoderStats
import com.example.streaming.LowLatencyVideoEncoder
import com.example.streaming.RtspUsbServer
import com.example.streaming.StreamingForegroundService
import com.example.streaming.UsbTransportMonitor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

enum class ControlDrawerTab {
    NONE, FOCUS, EXPOSURE, COLOR_ISP, LENS
}

class CameraStudioViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepository = SettingsRepository(application)
    val renderer = EglCameraRenderer()
    private val cameraController = Camera2Controller(application, renderer)
    private val recorder = VideoRecordingManager(application, renderer, viewModelScope)
    private val streamEncoder = LowLatencyVideoEncoder(renderer)

    private val _settings = MutableStateFlow(ManualCameraSettings())
    val settings: StateFlow<ManualCameraSettings> = _settings.asStateFlow()

    val capabilities: StateFlow<CameraCapabilities> = cameraController.capabilities
    val liveReadout: StateFlow<LiveSensorReadout> = cameraController.liveReadout
    val cameraError: StateFlow<String?> = cameraController.cameraError
    val recordingStatus: StateFlow<RecordingStatus> = recorder.status

    private val _streamTelemetry = MutableStateFlow(StreamTelemetry())
    val streamTelemetry: StateFlow<StreamTelemetry> = _streamTelemetry.asStateFlow()

    private val _activeDrawer = MutableStateFlow(ControlDrawerTab.NONE)
    val activeDrawer: StateFlow<ControlDrawerTab> = _activeDrawer.asStateFlow()

    private var cameraInputSurface: Surface? = null
    private var hasCameraPermission = false
    private var hasAudioPermission = false

    private val rtspServer = RtspUsbServer(streamEncoder) { clientCount ->
        _streamTelemetry.value = _streamTelemetry.value.copy(activeClients = clientCount)
    }

    private val usbMonitor = UsbTransportMonitor(application, viewModelScope) { aoaOut ->
        rtspServer.setAoaOutputStream(aoaOut)
    }
    val usbInfo: StateFlow<UsbConnectionInfo> = usbMonitor.usbInfo

    private val encoderListener = object : LowLatencyVideoEncoder.Listener {
        override fun onCodecConfig(config: CodecConfigData) {}
        override fun onEncodedFrame(packet: EncodedNalPacket) {}
        override fun onStatsUpdated(stats: EncoderStats) {
            _streamTelemetry.value = _streamTelemetry.value.copy(
                actualFps = stats.fps,
                currentBitrateMbps = stats.bitrateMbps,
                encoderLatencyMs = stats.latencyMs,
                totalFramesSent = stats.framesSent,
                droppedFrames = stats.droppedFrames
            )
        }

        override fun onEncoderError(message: String) {
            _streamTelemetry.value = _streamTelemetry.value.copy(
                isStreaming = false,
                errorMessage = message
            )
        }
    }

    init {
        streamEncoder.addListener(encoderListener)
        usbMonitor.start()

        renderer.setOnCameraInputSurfaceReady { surface ->
            cameraInputSurface = surface
            if (hasCameraPermission) {
                cameraController.openCamera(surface, _settings.value)
            }
        }

        viewModelScope.launch {
            val saved = settingsRepository.settingsFlow.first()
            _settings.value = saved
            renderer.focusPeakingEnabled = saved.focusPeakingEnabled
            renderer.mirrorPreview = saved.mirrorFrontPreview
            if (hasCameraPermission) {
                cameraInputSurface?.let { cameraController.openCamera(it, saved) }
            }
        }
    }

    fun onPermissionsUpdated(cameraGranted: Boolean, audioGranted: Boolean) {
        val newlyGranted = cameraGranted && !hasCameraPermission
        hasCameraPermission = cameraGranted
        hasAudioPermission = audioGranted
        if (newlyGranted) {
            cameraInputSurface?.let { cameraController.openCamera(it, _settings.value) }
        }
    }

    fun updateDisplayRotation(rotationEnum: Int) {
        val degrees = when (rotationEnum) {
            android.view.Surface.ROTATION_90 -> 90
            android.view.Surface.ROTATION_180 -> 180
            android.view.Surface.ROTATION_270 -> 270
            else -> 0
        }
        renderer.displayRotationDegrees = degrees
    }

    @Suppress("DEPRECATION")
    fun syncDisplayRotationFromContext(context: Context) {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val rot = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            context.display?.rotation ?: Surface.ROTATION_0
        } else {
            wm.defaultDisplay.rotation
        }
        updateDisplayRotation(rot)
    }

    fun setPreviewSurface(surface: Surface?, width: Int, height: Int) {
        renderer.setPreviewSurface(surface, width, height)
    }

    fun toggleDrawer(tab: ControlDrawerTab) {
        _activeDrawer.value = if (_activeDrawer.value == tab) ControlDrawerTab.NONE else tab
    }

    fun triggerTapToFocus(normX: Float, normY: Float) {
        cameraController.triggerTapToFocus(normX, normY)
    }

    fun setAspectRatio(preset: AspectRatioPreset) {
        updateSettings { it.copy(aspectRatio = preset) }
        restartStreamIfActive()
    }

    fun setStreamResolution(res: VideoResolution) {
        updateSettings { it.copy(streamResolution = res) }
        restartStreamIfActive()
    }

    fun setRecordResolution(res: VideoResolution) {
        updateSettings { it.copy(recordResolution = res) }
    }

    fun setTargetFps(fps: Int) {
        updateSettings { it.copy(targetFps = fps) }
        restartStreamIfActive()
    }

    fun setStreamBitrate(mbps: Int) {
        updateSettings { it.copy(streamBitrateMbps = mbps) }
        restartStreamIfActive()
    }

    fun setRecordBitrate(mbps: Int) {
        updateSettings { it.copy(recordBitrateMbps = mbps) }
    }

    fun setCodec(codec: VideoCodecOption) {
        updateSettings { it.copy(codec = codec) }
        restartStreamIfActive()
    }

    fun setIspMode(mode: IspProcessingMode) {
        updateSettings { it.copy(ispMode = mode) }
    }

    fun setVideoStabilization(enabled: Boolean) {
        updateSettings { it.copy(videoStabilization = enabled) }
    }

    fun setManualFocus(enabled: Boolean) {
        updateSettings { it.copy(manualFocusEnabled = enabled) }
    }

    fun setFocusPosition(pos: Float) {
        updateSettings { it.copy(manualFocusEnabled = true, focusPosition = pos.coerceIn(0f, 1f)) }
    }

    fun setFocusPeaking(enabled: Boolean) {
        renderer.focusPeakingEnabled = enabled
        updateSettings { it.copy(focusPeakingEnabled = enabled) }
    }

    fun setManualExposure(enabled: Boolean) {
        updateSettings { it.copy(manualExposureEnabled = enabled) }
    }

    fun setIso(iso: Int) {
        updateSettings { it.copy(manualExposureEnabled = true, iso = iso) }
    }

    fun setShutterSpeedNs(shutterNs: Long) {
        updateSettings { it.copy(manualExposureEnabled = true, shutterSpeedNs = shutterNs) }
    }

    fun setEvCompensation(ev: Int) {
        updateSettings { it.copy(manualExposureEnabled = false, evCompensation = ev) }
    }

    fun toggleAeLock() {
        updateSettings { it.copy(aeLocked = !it.aeLocked) }
    }

    fun setWhiteBalance(preset: WhiteBalancePreset) {
        updateSettings { it.copy(whiteBalance = preset) }
    }

    fun cycleGridOverlay() {
        val values = GridOverlayMode.entries
        val next = values[(values.indexOf(_settings.value.gridOverlay) + 1) % values.size]
        updateSettings { it.copy(gridOverlay = next) }
    }

    fun setGridOverlay(mode: GridOverlayMode) {
        updateSettings { it.copy(gridOverlay = mode) }
    }

    fun setUsbProtocol(mode: UsbProtocolMode) {
        updateSettings { it.copy(usbProtocol = mode) }
    }

    fun setRecordAudio(enabled: Boolean) {
        updateSettings { it.copy(recordAudio = enabled) }
    }

    fun selectLens(cameraId: String) {
        updateSettings { it.copy(cameraId = cameraId) }
    }

    fun toggleStreaming() {
        if (_streamTelemetry.value.isStreaming) {
            stopStreaming()
        } else {
            startStreaming()
        }
    }

    fun startStreaming() {
        if (!hasCameraPermission) return
        val s = _settings.value
        val dims = streamEncoder.start(s) ?: return
        rtspServer.start(s.rtspPort, s.rawTcpPort)
        _streamTelemetry.value = StreamTelemetry(
            isStreaming = true,
            streamDimensions = dims,
            errorMessage = null
        )
        StreamingForegroundService.start(
            getApplication(),
            "USB OBS ${dims.first}x${dims.second} @ ${s.targetFps}fps"
        )
    }

    fun stopStreaming() {
        rtspServer.stop()
        streamEncoder.stop()
        _streamTelemetry.value = _streamTelemetry.value.copy(
            isStreaming = false,
            activeClients = 0,
            actualFps = 0f,
            currentBitrateMbps = 0f,
            encoderLatencyMs = 0f
        )
        StreamingForegroundService.stop(getApplication())
    }

    fun toggleRecording() {
        if (!hasCameraPermission) return
        if (recorder.status.value.isRecording) {
            recorder.stopRecording()
        } else {
            recorder.startRecording(_settings.value, hasAudioPermission)
        }
    }

    private fun restartStreamIfActive() {
        if (_streamTelemetry.value.isStreaming) {
            stopStreaming()
            startStreaming()
        }
    }

    private fun updateSettings(transform: (ManualCameraSettings) -> ManualCameraSettings) {
        val updated = transform(_settings.value)
        _settings.value = updated
        renderer.focusPeakingEnabled = updated.focusPeakingEnabled
        renderer.mirrorPreview = updated.mirrorFrontPreview
        cameraController.updateSettings(updated)
        viewModelScope.launch {
            settingsRepository.saveSettings(updated)
        }
    }

    override fun onCleared() {
        super.onCleared()
        stopStreaming()
        if (recorder.status.value.isRecording) {
            recorder.stopRecording()
        }
        usbMonitor.stop()
        streamEncoder.removeListener(encoderListener)
        cameraController.release()
        renderer.release()
    }
}
