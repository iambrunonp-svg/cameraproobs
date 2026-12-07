package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Camera
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Exposure
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AspectRatioPreset
import com.example.model.CameraCapabilities
import com.example.model.IspProcessingMode
import com.example.model.LiveSensorReadout
import com.example.model.ManualCameraSettings
import com.example.model.RecordingStatus
import com.example.model.StreamTelemetry
import com.example.model.WhiteBalancePreset
import com.example.ui.ControlDrawerTab
import com.example.ui.theme.AmberGold
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ElectricCyanContainer
import com.example.ui.theme.EmeraldLive
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioSurfaceHighlight
import com.example.ui.theme.StudioVoid
import com.example.ui.theme.TallyRed
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlin.math.roundToInt

private val SHUTTER_STOPS_NS = listOf(
    33_333_333L to "1/30",
    20_000_000L to "1/50",
    16_666_667L to "1/60",
    10_000_000L to "1/100",
    8_333_333L to "1/120",
    4_000_000L to "1/250",
    2_000_000L to "1/500",
    1_000_000L to "1/1000",
    500_000L to "1/2000",
    250_000L to "1/4000"
)

fun formatShutterNs(ns: Long): String {
    if (ns <= 0L) return "AUTO"
    val denom = (1_000_000_000.0 / ns).roundToInt().coerceAtLeast(1)
    return "1/${denom}s"
}

@Composable
fun StudioBottomDock(
    settings: ManualCameraSettings,
    capabilities: CameraCapabilities,
    readout: LiveSensorReadout,
    streamTelemetry: StreamTelemetry,
    recordingStatus: RecordingStatus,
    activeDrawer: ControlDrawerTab,
    onSelectAspectRatio: (AspectRatioPreset) -> Unit,
    onToggleDrawer: (ControlDrawerTab) -> Unit,
    onSetManualFocus: (Boolean) -> Unit,
    onSetFocusPosition: (Float) -> Unit,
    onSetFocusPeaking: (Boolean) -> Unit,
    onSetManualExposure: (Boolean) -> Unit,
    onSetIso: (Int) -> Unit,
    onSetShutterNs: (Long) -> Unit,
    onSetEv: (Int) -> Unit,
    onToggleAeLock: () -> Unit,
    onSetWhiteBalance: (WhiteBalancePreset) -> Unit,
    onSetIspMode: (IspProcessingMode) -> Unit,
    onSetStabilization: (Boolean) -> Unit,
    onSelectLens: (String) -> Unit,
    onToggleStreaming: () -> Unit,
    onToggleRecording: () -> Unit,
    onOpenUsbSheet: () -> Unit,
    onOpenLastVideo: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(StudioSurface.copy(alpha = 0.94f))
            .navigationBarsPadding()
            .padding(top = 6.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Expandable Manual Control Panel
        AnimatedVisibility(
            visible = activeDrawer != ControlDrawerTab.NONE,
            enter = expandVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
            exit = shrinkVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(StudioSurfaceElevated)
                    .border(1.dp, StudioOutline, RoundedCornerShape(16.dp))
                    .padding(12.dp)
            ) {
                when (activeDrawer) {
                    ControlDrawerTab.FOCUS -> FocusControlDrawer(
                        settings = settings,
                        capabilities = capabilities,
                        readout = readout,
                        onSetManualFocus = onSetManualFocus,
                        onSetFocusPosition = onSetFocusPosition,
                        onSetFocusPeaking = onSetFocusPeaking
                    )
                    ControlDrawerTab.EXPOSURE -> ExposureControlDrawer(
                        settings = settings,
                        capabilities = capabilities,
                        readout = readout,
                        onSetManualExposure = onSetManualExposure,
                        onSetIso = onSetIso,
                        onSetShutterNs = onSetShutterNs,
                        onSetEv = onSetEv,
                        onToggleAeLock = onToggleAeLock
                    )
                    ControlDrawerTab.COLOR_ISP -> ColorIspDrawer(
                        settings = settings,
                        capabilities = capabilities,
                        onSetWhiteBalance = onSetWhiteBalance,
                        onSetIspMode = onSetIspMode,
                        onSetStabilization = onSetStabilization
                    )
                    ControlDrawerTab.LENS -> LensSelectorDrawer(
                        settings = settings,
                        capabilities = capabilities,
                        onSelectLens = onSelectLens
                    )
                    ControlDrawerTab.NONE -> Unit
                }
            }
        }

        // Social Aspect Ratio Quick Selector Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AspectRatioPreset.entries.forEach { preset ->
                val selected = settings.aspectRatio == preset
                Box(
                    modifier = Modifier
                        .testTag("aspect_${preset.widthRatio}_${preset.heightRatio}")
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) ElectricCyanContainer else StudioSurfaceElevated)
                        .border(
                            width = 1.dp,
                            color = if (selected) ElectricCyan else StudioOutline,
                            shape = RoundedCornerShape(10.dp)
                        )
                        .clickable { onSelectAspectRatio(preset) }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "${preset.label} ${preset.platformHint.substringBefore(" ")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) ElectricCyan else TextSecondary
                    )
                }
            }
        }

        // Pro Control Tabs (Focus / Exposure / Color-ISP / Lens)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            ControlTabButton(
                label = if (settings.manualFocusEnabled) "MF" else "AF",
                subLabel = "Foco",
                icon = Icons.Filled.CenterFocusStrong,
                active = activeDrawer == ControlDrawerTab.FOCUS,
                highlighted = settings.manualFocusEnabled,
                onClick = { onToggleDrawer(ControlDrawerTab.FOCUS) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("tab_focus")
            )
            ControlTabButton(
                label = if (settings.manualExposureEnabled) {
                    "ISO ${settings.iso}"
                } else {
                    "EV ${if (settings.evCompensation >= 0) "+${settings.evCompensation}" else settings.evCompensation}"
                },
                subLabel = "Exposição",
                icon = Icons.Filled.Exposure,
                active = activeDrawer == ControlDrawerTab.EXPOSURE,
                highlighted = settings.manualExposureEnabled,
                onClick = { onToggleDrawer(ControlDrawerTab.EXPOSURE) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("tab_exposure")
            )
            ControlTabButton(
                label = settings.ispMode.label.substringBefore(" "),
                subLabel = "Cor / ISP",
                icon = Icons.Filled.Tune,
                active = activeDrawer == ControlDrawerTab.COLOR_ISP,
                highlighted = settings.ispMode != IspProcessingMode.STANDARD,
                onClick = { onToggleDrawer(ControlDrawerTab.COLOR_ISP) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("tab_isp")
            )
            val activeLensLabel = capabilities.lenses
                .firstOrNull { it.cameraId == capabilities.activeCameraId }?.label ?: "1x"
            ControlTabButton(
                label = activeLensLabel,
                subLabel = "Lente",
                icon = Icons.Filled.Camera,
                active = activeDrawer == ControlDrawerTab.LENS,
                highlighted = false,
                onClick = { onToggleDrawer(ControlDrawerTab.LENS) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("tab_lens")
            )
        }

        // Main Action Dock: Last Clip | OBS USB Stream | 4K Record | USB Setup
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Open last recorded 4K/Social clip
            IconButton(
                onClick = onOpenLastVideo,
                enabled = recordingStatus.lastSavedUri != null,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(StudioSurfaceElevated)
                    .border(
                        1.dp,
                        if (recordingStatus.lastSavedUri != null) ElectricCyan.copy(alpha = 0.5f) else StudioOutline,
                        RoundedCornerShape(14.dp)
                    )
                    .testTag("open_last_video_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.VideoLibrary,
                    contentDescription = stringResource(R.string.cd_open_gallery),
                    tint = if (recordingStatus.lastSavedUri != null) ElectricCyan else TextMuted
                )
            }

            // Stream USB OBS Button
            val streamBg by animateColorAsState(
                targetValue = if (streamTelemetry.isStreaming) EmeraldLive.copy(alpha = 0.22f) else ElectricCyanContainer,
                label = "streamBg"
            )
            val streamBorder = if (streamTelemetry.isStreaming) EmeraldLive else ElectricCyan
            Row(
                modifier = Modifier
                    .height(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(streamBg)
                    .border(1.5.dp, streamBorder, RoundedCornerShape(24.dp))
                    .clickable(onClick = onToggleStreaming)
                    .padding(horizontal = 16.dp)
                    .testTag("stream_usb_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (streamTelemetry.isStreaming) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                    contentDescription = stringResource(
                        if (streamTelemetry.isStreaming) R.string.cd_stop_stream else R.string.cd_start_stream
                    ),
                    tint = streamBorder,
                    modifier = Modifier.size(20.dp)
                )
                Column {
                    Text(
                        text = if (streamTelemetry.isStreaming) "OBS AO VIVO" else "CÂMERA OBS",
                        style = MaterialTheme.typography.titleSmall,
                        color = TextPrimary
                    )
                    Text(
                        text = if (streamTelemetry.isStreaming) {
                            "${streamTelemetry.actualFps.roundToInt()}fps • ${String.format("%.1f", streamTelemetry.encoderLatencyMs)}ms"
                        } else {
                            "${settings.streamResolution.shortLabel} ${settings.targetFps}p USB"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = streamBorder
                    )
                }
            }

            // 4K Record Button
            val innerSize by animateDpAsState(
                targetValue = if (recordingStatus.isRecording) 24.dp else 44.dp,
                label = "recInnerSize"
            )
            val innerRadius by animateDpAsState(
                targetValue = if (recordingStatus.isRecording) 6.dp else 22.dp,
                label = "recInnerRadius"
            )
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(CircleShape)
                    .border(2.5.dp, Color.White.copy(alpha = 0.9f), CircleShape)
                    .clickable(onClick = onToggleRecording)
                    .testTag("record_button"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(innerSize)
                        .clip(RoundedCornerShape(innerRadius))
                        .background(TallyRed)
                )
            }

            // USB Protocol & OBS Guide Button
            IconButton(
                onClick = onOpenUsbSheet,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(StudioSurfaceElevated)
                    .border(1.dp, StudioOutline, RoundedCornerShape(14.dp))
                    .testTag("usb_setup_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Usb,
                    contentDescription = stringResource(R.string.cd_usb_settings),
                    tint = ElectricCyan
                )
            }
        }
    }
}

@Composable
private fun ControlTabButton(
    label: String,
    subLabel: String,
    icon: ImageVector,
    active: Boolean,
    highlighted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = when {
        active -> ElectricCyanContainer
        highlighted -> StudioSurfaceHighlight
        else -> StudioSurfaceElevated
    }
    val border = when {
        active -> ElectricCyan
        highlighted -> AmberGold.copy(alpha = 0.65f)
        else -> StudioOutline
    }
    Row(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = subLabel,
            tint = if (active) ElectricCyan else if (highlighted) AmberGold else TextSecondary,
            modifier = Modifier.size(16.dp)
        )
        Column {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = TextPrimary,
                maxLines = 1
            )
            Text(
                text = subLabel,
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun FocusControlDrawer(
    settings: ManualCameraSettings,
    capabilities: CameraCapabilities,
    readout: LiveSensorReadout,
    onSetManualFocus: (Boolean) -> Unit,
    onSetFocusPosition: (Float) -> Unit,
    onSetFocusPeaking: (Boolean) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (settings.manualFocusEnabled) "FOCO MANUAL (MF)" else "FOCO CONTÍNUO (${readout.afStateLabel})",
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ModeChip(
                    label = "AF",
                    selected = !settings.manualFocusEnabled,
                    onClick = { onSetManualFocus(false) }
                )
                ModeChip(
                    label = "MF",
                    selected = settings.manualFocusEnabled,
                    enabled = capabilities.supportsManualFocus,
                    onClick = { onSetManualFocus(true) }
                )
                ModeChip(
                    label = "Peaking",
                    selected = settings.focusPeakingEnabled,
                    onClick = { onSetFocusPeaking(!settings.focusPeakingEnabled) }
                )
            }
        }

        if (capabilities.supportsManualFocus) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("∞", style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
                Slider(
                    value = settings.focusPosition,
                    onValueChange = onSetFocusPosition,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 8.dp)
                        .testTag("focus_slider"),
                    colors = SliderDefaults.colors(
                        thumbColor = ElectricCyan,
                        activeTrackColor = ElectricCyan,
                        inactiveTrackColor = StudioOutline
                    )
                )
                Text("Macro", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            }
        } else {
            Text(
                text = "Lente fixa selecionada — foco manual indisponível neste sensor.",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted
            )
        }
    }
}

@Composable
private fun ExposureControlDrawer(
    settings: ManualCameraSettings,
    capabilities: CameraCapabilities,
    readout: LiveSensorReadout,
    onSetManualExposure: (Boolean) -> Unit,
    onSetIso: (Int) -> Unit,
    onSetShutterNs: (Long) -> Unit,
    onSetEv: (Int) -> Unit,
    onToggleAeLock: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "ISO ${readout.currentIso} • ${formatShutterNs(readout.currentShutterNs)}",
                style = MaterialTheme.typography.labelMedium,
                color = ElectricCyan
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ModeChip(
                    label = "AE Auto",
                    selected = !settings.manualExposureEnabled,
                    onClick = { onSetManualExposure(false) }
                )
                ModeChip(
                    label = "Manual",
                    selected = settings.manualExposureEnabled,
                    enabled = capabilities.supportsManualExposure,
                    onClick = { onSetManualExposure(true) }
                )
                if (!settings.manualExposureEnabled) {
                    IconButton(
                        onClick = onToggleAeLock,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = if (settings.aeLocked) Icons.Filled.Lock else Icons.Filled.LockOpen,
                            contentDescription = "Travar Exposição",
                            tint = if (settings.aeLocked) AmberGold else TextSecondary
                        )
                    }
                }
            }
        }

        if (settings.manualExposureEnabled && capabilities.supportsManualExposure) {
            val minIso = capabilities.isoRange.lower.toFloat()
            val maxIso = capabilities.isoRange.upper.coerceAtMost(6400).toFloat()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("ISO", style = MaterialTheme.typography.labelSmall, color = TextSecondary, modifier = Modifier.width(50.dp))
                Slider(
                    value = settings.iso.toFloat().coerceIn(minIso, maxIso),
                    onValueChange = { onSetIso((it / 25f).roundToInt() * 25) },
                    valueRange = minIso..maxIso,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("iso_slider"),
                    colors = SliderDefaults.colors(
                        thumbColor = AmberGold,
                        activeTrackColor = AmberGold,
                        inactiveTrackColor = StudioOutline
                    )
                )
                Text("${settings.iso}", style = MaterialTheme.typography.labelMedium, color = TextPrimary, modifier = Modifier.width(46.dp))
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SHUTTER_STOPS_NS.forEach { (ns, label) ->
                    val selected = kotlin.math.abs(settings.shutterSpeedNs - ns) < 400_000L
                    ModeChip(
                        label = label,
                        selected = selected,
                        onClick = { onSetShutterNs(ns) }
                    )
                }
            }
        } else {
            val evMin = capabilities.evRange.lower.toFloat()
            val evMax = capabilities.evRange.upper.toFloat()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("EV", style = MaterialTheme.typography.labelSmall, color = TextSecondary, modifier = Modifier.width(34.dp))
                Slider(
                    value = settings.evCompensation.toFloat().coerceIn(evMin, evMax),
                    onValueChange = { onSetEv(it.roundToInt()) },
                    valueRange = evMin..evMax,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("ev_slider"),
                    colors = SliderDefaults.colors(
                        thumbColor = ElectricCyan,
                        activeTrackColor = ElectricCyan,
                        inactiveTrackColor = StudioOutline
                    )
                )
                val evVal = settings.evCompensation * capabilities.evStep
                Text(
                    text = String.format("%+.1f", evVal),
                    style = MaterialTheme.typography.labelMedium,
                    color = TextPrimary,
                    modifier = Modifier.width(44.dp)
                )
            }
        }
    }
}

@Composable
private fun ColorIspDrawer(
    settings: ManualCameraSettings,
    capabilities: CameraCapabilities,
    onSetWhiteBalance: (WhiteBalancePreset) -> Unit,
    onSetIspMode: (IspProcessingMode) -> Unit,
    onSetStabilization: (Boolean) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Processamento de Imagem (Reduzir Ultra-Processamento)", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            IspProcessingMode.entries.forEach { mode ->
                ModeChip(
                    label = mode.label,
                    selected = settings.ispMode == mode,
                    onClick = { onSetIspMode(mode) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Text(
            text = settings.ispMode.subtitle +
                if (capabilities.supportsEdgeOff || capabilities.supportsNoiseReductionOff) {
                    " • Hardware: Edge/NR OFF ativo"
                } else "",
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("WB:", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            WhiteBalancePreset.entries.forEach { wb ->
                ModeChip(
                    label = "${wb.label} (${wb.kelvinLabel})",
                    selected = settings.whiteBalance == wb,
                    onClick = { onSetWhiteBalance(wb) }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Estabilização Eletrônica", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                Text("Desligue para latência mínima e zero corte", style = MaterialTheme.typography.bodySmall, color = TextMuted)
            }
            Switch(
                checked = settings.videoStabilization,
                onCheckedChange = onSetStabilization,
                colors = SwitchDefaults.colors(checkedThumbColor = StudioVoid, checkedTrackColor = ElectricCyan)
            )
        }
    }
}

@Composable
private fun LensSelectorDrawer(
    settings: ManualCameraSettings,
    capabilities: CameraCapabilities,
    onSelectLens: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Selecionar Lente / Sensor", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            capabilities.lenses.forEach { lens ->
                val selected = lens.cameraId == capabilities.activeCameraId
                ModeChip(
                    label = "${lens.label} (${String.format("%.1f", lens.focalLengthMm)}mm)",
                    selected = selected,
                    onClick = { onSelectLens(lens.cameraId) }
                )
            }
        }
    }
}

@Composable
fun ModeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    !enabled -> StudioSurface
                    selected -> ElectricCyanContainer
                    else -> StudioSurfaceHighlight
                }
            )
            .border(
                1.dp,
                when {
                    !enabled -> StudioOutline.copy(alpha = 0.4f)
                    selected -> ElectricCyan
                    else -> StudioOutline
                },
                RoundedCornerShape(8.dp)
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = when {
                !enabled -> TextMuted
                selected -> ElectricCyan
                else -> TextPrimary
            },
            maxLines = 1
        )
    }
}
