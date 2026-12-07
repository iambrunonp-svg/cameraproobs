package com.example.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.hardware.camera2.params.TonemapCurve
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import com.example.model.CameraCapabilities
import com.example.model.CameraLensInfo
import com.example.model.IspProcessingMode
import com.example.model.LiveSensorReadout
import com.example.model.ManualCameraSettings
import com.example.model.WhiteBalancePreset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
import kotlin.math.abs

class Camera2Controller(
    private val context: Context,
    private val renderer: EglCameraRenderer
) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val cameraThread = HandlerThread("Camera2Thread").apply { start() }
    private val cameraHandler = Handler(cameraThread.looper)
    private val sessionExecutor = Executors.newSingleThreadExecutor()

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var targetSurface: Surface? = null
    private var activeCharacteristics: CameraCharacteristics? = null
    private var currentSettings: ManualCameraSettings = ManualCameraSettings()

    private val _capabilities = MutableStateFlow(CameraCapabilities())
    val capabilities: StateFlow<CameraCapabilities> = _capabilities.asStateFlow()

    private val _liveReadout = MutableStateFlow(LiveSensorReadout())
    val liveReadout: StateFlow<LiveSensorReadout> = _liveReadout.asStateFlow()

    private val _cameraError = MutableStateFlow<String?>(null)
    val cameraError: StateFlow<String?> = _cameraError.asStateFlow()

    private var lastReadoutUpdateMs = 0L

    fun discoverLenses(): List<CameraLensInfo> {
        val list = mutableListOf<CameraLensInfo>()
        try {
            val ids = cameraManager.cameraIdList
            var backMainFocal: Float? = null
            for (id in ids) {
                val chars = cameraManager.getCameraCharacteristics(id)
                val facing = chars.get(CameraCharacteristics.LENS_FACING) ?: continue
                val focals = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                val focal = focals?.firstOrNull() ?: 4.0f
                val isFront = facing == CameraCharacteristics.LENS_FACING_FRONT

                if (!isFront && backMainFocal == null) {
                    backMainFocal = focal
                }

                val label = when {
                    isFront -> "Frontal"
                    backMainFocal != null && focal < backMainFocal * 0.78f -> "0.6x"
                    backMainFocal != null && focal > backMainFocal * 1.45f -> "${String.format("%.1f", focal / backMainFocal)}x"
                    else -> "1x"
                }
                list.add(CameraLensInfo(id, label, isFront, focal))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error discovering camera lenses", e)
        }
        return list
    }

    @SuppressLint("MissingPermission")
    fun openCamera(surface: Surface, settings: ManualCameraSettings) {
        targetSurface = surface
        currentSettings = settings
        cameraHandler.post {
            closeCameraInternal()
            val lenses = discoverLenses()
            val chosenId = lenses.firstOrNull { it.cameraId == settings.cameraId }?.cameraId
                ?: lenses.firstOrNull { !it.isFront }?.cameraId
                ?: lenses.firstOrNull()?.cameraId
                ?: return@post

            try {
                val chars = cameraManager.getCameraCharacteristics(chosenId)
                activeCharacteristics = chars
                val caps = extractCapabilities(chosenId, chars, lenses)
                _capabilities.value = caps

                val captureSize = chooseOptimalCaptureSize(chars, settings)
                renderer.updateCameraBufferSize(
                    width = captureSize.width,
                    height = captureSize.height,
                    sensorOrient = caps.sensorOrientation,
                    isFront = caps.isFrontFacing
                )

                cameraManager.openCamera(chosenId, object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        cameraDevice = camera
                        _cameraError.value = null
                        createCaptureSession(camera, surface)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        cameraDevice = null
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        cameraDevice = null
                        _cameraError.value = "Erro na câmera ($error)"
                    }
                }, cameraHandler)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to open camera $chosenId", e)
                _cameraError.value = e.localizedMessage ?: "Falha ao abrir câmera"
            }
        }
    }

    fun updateSettings(settings: ManualCameraSettings) {
        val cameraChanged = settings.cameraId != currentSettings.cameraId
        val resolutionChanged = settings.recordResolution != currentSettings.recordResolution ||
            settings.streamResolution != currentSettings.streamResolution
        currentSettings = settings
        val surf = targetSurface ?: return

        if (cameraChanged || resolutionChanged) {
            openCamera(surf, settings)
            return
        }

        cameraHandler.post {
            val cam = cameraDevice ?: return@post
            val session = captureSession ?: return@post
            try {
                val builder = buildCaptureRequest(cam, surf, settings)
                session.setRepeatingRequest(builder.build(), captureCallback, cameraHandler)
            } catch (e: Exception) {
                Log.w(TAG, "Failed updating capture request", e)
            }
        }
    }

    fun triggerTapToFocus(normX: Float, normY: Float) {
        val cam = cameraDevice ?: return
        val session = captureSession ?: return
        val surf = targetSurface ?: return
        val chars = activeCharacteristics ?: return
        if (currentSettings.manualFocusEnabled) return

        cameraHandler.post {
            try {
                val activeArray = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
                    ?: return@post
                val cx = (normX.coerceIn(0f, 1f) * activeArray.width()).toInt()
                val cy = (normY.coerceIn(0f, 1f) * activeArray.height()).toInt()
                val halfBox = (minOf(activeArray.width(), activeArray.height()) * 0.08f).toInt()
                val rect = Rect(
                    (cx - halfBox).coerceAtLeast(0),
                    (cy - halfBox).coerceAtLeast(0),
                    (cx + halfBox).coerceAtMost(activeArray.width()),
                    (cy + halfBox).coerceAtMost(activeArray.height())
                )
                val metering = arrayOf(MeteringRectangle(rect, MeteringRectangle.METERING_WEIGHT_MAX - 1))

                val triggerBuilder = buildCaptureRequest(cam, surf, currentSettings)
                triggerBuilder.set(CaptureRequest.CONTROL_AF_REGIONS, metering)
                triggerBuilder.set(CaptureRequest.CONTROL_AE_REGIONS, metering)
                triggerBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
                session.capture(triggerBuilder.build(), captureCallback, cameraHandler)

                val repeatingBuilder = buildCaptureRequest(cam, surf, currentSettings)
                repeatingBuilder.set(CaptureRequest.CONTROL_AF_REGIONS, metering)
                repeatingBuilder.set(CaptureRequest.CONTROL_AE_REGIONS, metering)
                repeatingBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
                session.setRepeatingRequest(repeatingBuilder.build(), captureCallback, cameraHandler)
            } catch (e: Exception) {
                Log.w(TAG, "Tap to focus failed", e)
            }
        }
    }

    fun close() {
        cameraHandler.post { closeCameraInternal() }
    }

    fun release() {
        close()
        cameraThread.quitSafely()
        sessionExecutor.shutdown()
    }

    private fun closeCameraInternal() {
        try {
            captureSession?.close()
        } catch (_: Exception) {}
        captureSession = null
        try {
            cameraDevice?.close()
        } catch (_: Exception) {}
        cameraDevice = null
    }

    private fun createCaptureSession(camera: CameraDevice, surface: Surface) {
        try {
            val callback = object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (cameraDevice == null) return
                    captureSession = session
                    try {
                        val req = buildCaptureRequest(camera, surface, currentSettings).build()
                        session.setRepeatingRequest(req, captureCallback, cameraHandler)
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed starting repeating request", e)
                    }
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    _cameraError.value = "Falha ao configurar sessão de vídeo da câmera"
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val config = SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR,
                    listOf(OutputConfiguration(surface)),
                    sessionExecutor,
                    callback
                )
                camera.createCaptureSession(config)
            } else {
                @Suppress("DEPRECATION")
                camera.createCaptureSession(listOf(surface), callback, cameraHandler)
            }
        } catch (e: Exception) {
            Log.e(TAG, "createCaptureSession failed", e)
            _cameraError.value = "Erro ao iniciar sessão: ${e.localizedMessage}"
        }
    }

    private fun buildCaptureRequest(
        camera: CameraDevice,
        surface: Surface,
        settings: ManualCameraSettings
    ): CaptureRequest.Builder {
        val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
        builder.addTarget(surface)

        val chars = activeCharacteristics
        val caps = _capabilities.value

        // 1. ISP Ultra-Processing Reduction
        val edgeModes = chars?.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES) ?: intArrayOf()
        val nrModes = chars?.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES) ?: intArrayOf()
        val tonemapModes = chars?.get(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES) ?: intArrayOf()
        val aberrationModes = chars?.get(CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES) ?: intArrayOf()

        when (settings.ispMode) {
            IspProcessingMode.RAW_CLEAN, IspProcessingMode.CINEMA_FLAT -> {
                if (edgeModes.contains(CaptureRequest.EDGE_MODE_OFF)) {
                    builder.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_OFF)
                } else if (edgeModes.contains(CaptureRequest.EDGE_MODE_FAST)) {
                    builder.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_FAST)
                }

                if (nrModes.contains(CaptureRequest.NOISE_REDUCTION_MODE_OFF)) {
                    builder.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_OFF)
                } else if (nrModes.contains(CaptureRequest.NOISE_REDUCTION_MODE_MINIMAL)) {
                    builder.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_MINIMAL)
                }

                if (aberrationModes.contains(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_OFF)) {
                    builder.set(
                        CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE,
                        CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_OFF
                    )
                }

                if (settings.ispMode == IspProcessingMode.CINEMA_FLAT &&
                    tonemapModes.contains(CaptureRequest.TONEMAP_MODE_CONTRAST_CURVE)
                ) {
                    builder.set(CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_CONTRAST_CURVE)
                    builder.set(CaptureRequest.TONEMAP_CURVE, FLAT_CINEMA_TONEMAP)
                } else if (tonemapModes.contains(CaptureRequest.TONEMAP_MODE_FAST)) {
                    builder.set(CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_FAST)
                }
            }
            IspProcessingMode.STANDARD -> {
                if (edgeModes.contains(CaptureRequest.EDGE_MODE_FAST)) {
                    builder.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_FAST)
                }
                if (nrModes.contains(CaptureRequest.NOISE_REDUCTION_MODE_FAST)) {
                    builder.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_FAST)
                }
                if (tonemapModes.contains(CaptureRequest.TONEMAP_MODE_FAST)) {
                    builder.set(CaptureRequest.TONEMAP_MODE, CaptureRequest.TONEMAP_MODE_FAST)
                }
            }
        }

        builder.set(CaptureRequest.CONTROL_EFFECT_MODE, CaptureRequest.CONTROL_EFFECT_MODE_OFF)
        builder.set(CaptureRequest.CONTROL_SCENE_MODE, CaptureRequest.CONTROL_SCENE_MODE_DISABLED)

        val stabModes = chars?.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES) ?: intArrayOf()
        if (settings.videoStabilization && stabModes.contains(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON)) {
            builder.set(
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
            )
        } else if (stabModes.contains(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)) {
            builder.set(
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF
            )
        }

        // 2. Manual vs Auto Focus
        if (settings.manualFocusEnabled && caps.supportsManualFocus) {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            val diopters = (settings.focusPosition.coerceIn(0f, 1f) * caps.minFocusDistanceDiopters)
            builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, diopters)
        } else {
            val afModes = chars?.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
            if (afModes.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)) {
                builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            } else if (afModes.contains(CaptureRequest.CONTROL_AF_MODE_AUTO)) {
                builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
            }
        }

        // 3. Manual vs Auto Exposure
        if (settings.manualExposureEnabled && caps.supportsManualExposure) {
            builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            val clampedIso = settings.iso.coerceIn(caps.isoRange.lower, caps.isoRange.upper)
            val clampedShutter = settings.shutterSpeedNs.coerceIn(
                caps.exposureTimeRangeNs.lower,
                caps.exposureTimeRangeNs.upper
            )
            builder.set(CaptureRequest.SENSOR_SENSITIVITY, clampedIso)
            builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, clampedShutter)
            builder.set(CaptureRequest.SENSOR_FRAME_DURATION, 1_000_000_000L / settings.targetFps.coerceAtLeast(24))
        } else {
            builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            val clampedEv = settings.evCompensation.coerceIn(caps.evRange.lower, caps.evRange.upper)
            builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, clampedEv)
            builder.set(CaptureRequest.CONTROL_AE_LOCK, settings.aeLocked)

            val fpsRanges = chars?.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            val desiredFps = chooseFpsRange(fpsRanges, settings.targetFps)
            if (desiredFps != null) {
                builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, desiredFps)
            }
        }

        // 4. White Balance
        val awbModes = chars?.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES) ?: intArrayOf()
        val awbMode = when (settings.whiteBalance) {
            WhiteBalancePreset.AUTO -> CaptureRequest.CONTROL_AWB_MODE_AUTO
            WhiteBalancePreset.DAYLIGHT -> CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT
            WhiteBalancePreset.CLOUDY -> CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
            WhiteBalancePreset.TUNGSTEN -> CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT
            WhiteBalancePreset.FLUORESCENT -> CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT
        }
        if (awbModes.contains(awbMode)) {
            builder.set(CaptureRequest.CONTROL_AWB_MODE, awbMode)
        } else {
            builder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
        }

        return builder
    }

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult
        ) {
            val now = System.currentTimeMillis()
            if (now - lastReadoutUpdateMs < 150) return
            lastReadoutUpdateMs = now

            val iso = result.get(CaptureResult.SENSOR_SENSITIVITY) ?: 0
            val shutter = result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 0L
            val focus = result.get(CaptureResult.LENS_FOCUS_DISTANCE) ?: 0f
            val afState = when (result.get(CaptureResult.CONTROL_AF_STATE)) {
                CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED,
                CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED -> "FOCO OK"
                CaptureResult.CONTROL_AF_STATE_ACTIVE_SCAN,
                CaptureResult.CONTROL_AF_STATE_PASSIVE_SCAN -> "BUSCANDO"
                else -> if (currentSettings.manualFocusEnabled) "MF" else "AF"
            }
            val aeState = if (currentSettings.manualExposureEnabled) {
                "MAN"
            } else if (currentSettings.aeLocked) {
                "LOCK"
            } else {
                "AE"
            }

            _liveReadout.value = LiveSensorReadout(
                currentIso = iso,
                currentShutterNs = shutter,
                currentFocusDiopters = focus,
                afStateLabel = afState,
                aeStateLabel = aeState
            )
        }
    }

    private fun extractCapabilities(
        cameraId: String,
        chars: CameraCharacteristics,
        lenses: List<CameraLensInfo>
    ): CameraCapabilities {
        val minFocus = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        val hwLevel = chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
            ?: CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY
        val capsArr = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()
        val hasManualSensor = capsArr.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) ||
            hwLevel == CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL ||
            hwLevel == CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3

        val isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) ?: Range(100, 3200)
        val expRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            ?: Range(125_000L, 100_000_000L)
        val evRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE) ?: Range(-12, 12)
        val evStep = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0.33f

        val fpsRanges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: emptyArray()
        val supports60 = fpsRanges.any { it.upper >= 60 }

        val edgeModes = chars.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES) ?: intArrayOf()
        val nrModes = chars.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES) ?: intArrayOf()
        val tmModes = chars.get(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES) ?: intArrayOf()

        val orientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val facing = chars.get(CameraCharacteristics.LENS_FACING) ?: CameraCharacteristics.LENS_FACING_BACK

        return CameraCapabilities(
            lenses = lenses,
            activeCameraId = cameraId,
            supportsManualFocus = minFocus > 0f,
            minFocusDistanceDiopters = minFocus,
            supportsManualExposure = hasManualSensor,
            isoRange = isoRange,
            exposureTimeRangeNs = expRange,
            evRange = evRange,
            evStep = evStep,
            supports60Fps = supports60,
            supportsEdgeOff = edgeModes.contains(CaptureRequest.EDGE_MODE_OFF),
            supportsNoiseReductionOff = nrModes.contains(CaptureRequest.NOISE_REDUCTION_MODE_OFF),
            supportsContrastCurve = tmModes.contains(CaptureRequest.TONEMAP_MODE_CONTRAST_CURVE),
            sensorOrientation = orientation,
            isFrontFacing = facing == CameraCharacteristics.LENS_FACING_FRONT
        )
    }

    private fun chooseOptimalCaptureSize(chars: CameraCharacteristics, settings: ManualCameraSettings): Size {
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?: return Size(1920, 1080)
        val sizes = map.getOutputSizes(SurfaceTexture::class.java) ?: return Size(1920, 1080)
        val want4k = settings.recordResolution.longEdge >= 2560 || settings.streamResolution.longEdge >= 2560
        val maxW = if (want4k) 3840 else 1920
        val maxH = if (want4k) 2160 else 1080

        val candidates = sizes.filter { it.width <= maxW && it.height <= maxH }
        val sixteenNine = candidates.filter { abs((it.width.toFloat() / it.height) - (16f / 9f)) < 0.08f }
        return sixteenNine.maxByOrNull { it.width * it.height }
            ?: candidates.maxByOrNull { it.width * it.height }
            ?: Size(1920, 1080)
    }

    private fun chooseFpsRange(ranges: Array<Range<Int>>?, targetFps: Int): Range<Int>? {
        if (ranges == null || ranges.isEmpty()) return null
        val exact = ranges.firstOrNull { it.lower == targetFps && it.upper == targetFps }
        if (exact != null) return exact
        val matchingUpper = ranges.filter { it.upper == targetFps }.maxByOrNull { it.lower }
        if (matchingUpper != null) return matchingUpper
        return ranges.filter { it.upper >= 30 }.minByOrNull { abs(it.upper - targetFps) } ?: ranges.first()
    }

    companion object {
        private const val TAG = "Camera2Controller"

        // Gentle flat cinema curve: lifts shadows slightly and preserves highlight rolloff
        private val FLAT_CINEMA_TONEMAP = run {
            val curve = floatArrayOf(
                0.00f, 0.02f,
                0.15f, 0.22f,
                0.50f, 0.54f,
                0.85f, 0.86f,
                1.00f, 0.98f
            )
            TonemapCurve(curve, curve, curve)
        }
    }
}
