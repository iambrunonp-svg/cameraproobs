package com.example.model

import android.net.Uri
import android.util.Range

enum class AspectRatioPreset(
    val label: String,
    val platformHint: String,
    val ratio: Float,
    val widthRatio: Int,
    val heightRatio: Int
) {
    RATIO_16_9("16:9", "OBS / YouTube", 16f / 9f, 16, 9),
    RATIO_9_16("9:16", "TikTok / Reels", 9f / 16f, 9, 16),
    RATIO_4_5("4:5", "Instagram Feed", 4f / 5f, 4, 5),
    RATIO_1_1("1:1", "Quadrado", 1f, 1, 1)
}

enum class VideoResolution(
    val label: String,
    val shortLabel: String,
    val longEdge: Int
) {
    UHD_4K("4K UHD (2160p)", "4K", 3840),
    QHD_1440("2.5K QHD (1440p)", "1440p", 2560),
    FHD_1080("Full HD (1080p)", "1080p", 1920),
    HD_720("HD (720p)", "720p", 1280);

    /**
     * Computes hardware-encoder-friendly (16px aligned) dimensions for the selected aspect ratio.
     * Supports vertical 4K (e.g. 2160x3840) for 9:16 TikTok/Reels and clamps cleanly to codec limits.
     */
    fun computeDimensions(
        aspect: AspectRatioPreset,
        maxSupportedLongEdge: Int = 3840,
        maxSupportedShortEdge: Int = 2160
    ): Pair<Int, Int> {
        val targetLong = longEdge.coerceAtMost(maxSupportedLongEdge)
        val rawW: Int
        val rawH: Int
        when {
            aspect.ratio > 1f -> {
                rawW = targetLong
                rawH = (targetLong / aspect.ratio).toInt().coerceAtMost(maxSupportedShortEdge)
            }
            aspect.ratio < 1f -> {
                rawH = targetLong
                rawW = (targetLong * aspect.ratio).toInt().coerceAtMost(maxSupportedShortEdge)
            }
            else -> {
                val squareEdge = targetLong.coerceAtMost(maxSupportedShortEdge)
                rawW = squareEdge
                rawH = squareEdge
            }
        }
        val alignedW = (rawW / 16).coerceAtLeast(16) * 16
        val alignedH = (rawH / 16).coerceAtLeast(16) * 16
        return alignedW to alignedH
    }
}

enum class VideoCodecOption(val label: String, val mimeType: String) {
    H264("H.264 (AVC)", "video/avc"),
    HEVC("H.265 (HEVC 4K)", "video/hevc")
}

enum class IspProcessingMode(
    val label: String,
    val subtitle: String
) {
    RAW_CLEAN(
        "ISP Limpo",
        "Desativa nitidez artificial, redução de ruído plástica e realce agressivo"
    ),
    CINEMA_FLAT(
        "Cinema Flat",
        "Curva de contraste suave estilo LOG com processamento mínimo"
    ),
    STANDARD(
        "Padrão",
        "Processamento padrão equilibrado do sensor"
    )
}

enum class WhiteBalancePreset(val label: String, val kelvinLabel: String) {
    AUTO("Auto", "AWB"),
    DAYLIGHT("Luz do Dia", "5500K"),
    CLOUDY("Nublado", "6500K"),
    TUNGSTEN("Tungstênio", "3200K"),
    FLUORESCENT("Fluorescente", "4200K")
}

enum class GridOverlayMode(val label: String) {
    NONE("Sem Grade"),
    THIRDS("Regra dos Terços"),
    SOCIAL_SAFE_ZONE("Zona Segura Social"),
    CROSSHAIR("Mira Central")
}

enum class UsbProtocolMode(val label: String, val shortLabel: String, val description: String) {
    ADB_TCP_TUNNEL(
        "Túnel USB ADB (RTSP)",
        "ADB USB",
        "Latência ultrabaixa (<35ms) via cabo USB com encaminhamento de porta ADB para o OBS"
    ),
    USB_RNDIS_TETHER(
        "Rede USB RNDIS/NCM",
        "USB Ethernet",
        "Transmissão direta via interface de rede USB (Tethering USB) sem precisar de ADB"
    ),
    USB_AOA_ACCESSORY(
        "USB AOA 2.0 Bruto",
        "USB AOA",
        "Canal Android Open Accessory com fluxo H.264 Annex-B direto no barramento USB"
    )
}

data class CameraLensInfo(
    val cameraId: String,
    val label: String,
    val isFront: Boolean,
    val focalLengthMm: Float
)

data class CameraCapabilities(
    val lenses: List<CameraLensInfo> = emptyList(),
    val activeCameraId: String = "0",
    val supportsManualFocus: Boolean = false,
    val minFocusDistanceDiopters: Float = 0f,
    val supportsManualExposure: Boolean = false,
    val isoRange: Range<Int> = Range(100, 3200),
    val exposureTimeRangeNs: Range<Long> = Range(125_000L, 33_333_333L),
    val evRange: Range<Int> = Range(-12, 12),
    val evStep: Float = 0.33f,
    val supports60Fps: Boolean = false,
    val supportsEdgeOff: Boolean = false,
    val supportsNoiseReductionOff: Boolean = false,
    val supportsContrastCurve: Boolean = false,
    val sensorOrientation: Int = 90,
    val isFrontFacing: Boolean = false
)

data class ManualCameraSettings(
    val cameraId: String = "0",
    val aspectRatio: AspectRatioPreset = AspectRatioPreset.RATIO_16_9,
    val streamResolution: VideoResolution = VideoResolution.FHD_1080,
    val recordResolution: VideoResolution = VideoResolution.UHD_4K,
    val targetFps: Int = 60,
    val streamBitrateMbps: Int = 20,
    val recordBitrateMbps: Int = 60,
    val codec: VideoCodecOption = VideoCodecOption.H264,
    val ispMode: IspProcessingMode = IspProcessingMode.RAW_CLEAN,
    val videoStabilization: Boolean = false,
    val manualFocusEnabled: Boolean = false,
    val focusPosition: Float = 0.25f, // 0f = infinity, 1f = closest macro
    val focusPeakingEnabled: Boolean = false,
    val manualExposureEnabled: Boolean = false,
    val iso: Int = 400,
    val shutterSpeedNs: Long = 8_333_333L, // 1/120s
    val evCompensation: Int = 0,
    val aeLocked: Boolean = false,
    val whiteBalance: WhiteBalancePreset = WhiteBalancePreset.AUTO,
    val gridOverlay: GridOverlayMode = GridOverlayMode.THIRDS,
    val usbProtocol: UsbProtocolMode = UsbProtocolMode.ADB_TCP_TUNNEL,
    val rtspPort: Int = 8554,
    val rawTcpPort: Int = 8555,
    val recordAudio: Boolean = true,
    val mirrorFrontPreview: Boolean = true
)

data class LiveSensorReadout(
    val currentIso: Int = 0,
    val currentShutterNs: Long = 0L,
    val currentFocusDiopters: Float = 0f,
    val afStateLabel: String = "AF",
    val aeStateLabel: String = "AE"
)

data class StreamTelemetry(
    val isStreaming: Boolean = false,
    val activeClients: Int = 0,
    val actualFps: Float = 0f,
    val currentBitrateMbps: Float = 0f,
    val encoderLatencyMs: Float = 0f,
    val droppedFrames: Long = 0L,
    val totalFramesSent: Long = 0L,
    val streamDimensions: Pair<Int, Int> = 1920 to 1080,
    val errorMessage: String? = null
)

data class RecordingStatus(
    val isRecording: Boolean = false,
    val durationMs: Long = 0L,
    val fileSizeBytes: Long = 0L,
    val resolutionLabel: String = "4K",
    val lastSavedUri: Uri? = null,
    val lastSavedName: String? = null,
    val errorMessage: String? = null
)

data class UsbConnectionInfo(
    val isUsbConnected: Boolean = false,
    val isUsbConfigured: Boolean = false,
    val isAdbEnabled: Boolean = false,
    val isRndisActive: Boolean = false,
    val isAoaAccessoryAttached: Boolean = false,
    val rndisIpAddress: String? = null,
    val interfaceName: String? = null,
    val usbLinkLabel: String = "Cabo USB desconectado"
)
