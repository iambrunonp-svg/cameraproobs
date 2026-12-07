package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AspectRatioPreset
import com.example.model.CameraCapabilities
import com.example.model.IspProcessingMode
import com.example.model.ManualCameraSettings
import com.example.model.StreamTelemetry
import com.example.model.UsbConnectionInfo
import com.example.model.UsbProtocolMode
import com.example.model.VideoCodecOption
import com.example.model.VideoResolution
import com.example.ui.theme.AmberGold
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ElectricCyanContainer
import com.example.ui.theme.EmeraldLive
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioSurfaceHighlight
import com.example.ui.theme.StudioVoid
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UsbObsConnectionSheet(
    settings: ManualCameraSettings,
    usbInfo: UsbConnectionInfo,
    telemetry: StreamTelemetry,
    onSelectProtocol: (UsbProtocolMode) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboard = LocalClipboardManager.current
    var copiedMessage by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = StudioSurface,
        contentColor = TextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(ElectricCyanContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.Usb, contentDescription = null, tint = ElectricCyan)
                }
                Column {
                    Text("Conexão USB Avançada (OBS Studio)", style = MaterialTheme.typography.titleMedium)
                    Text(usbInfo.usbLinkLabel, style = MaterialTheme.typography.labelMedium, color = if (usbInfo.isUsbConnected) EmeraldLive else AmberGold)
                }
            }

            // Live Stream Telemetry Cards
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TelemetryMetricCard(
                    title = "FPS REAL",
                    value = if (telemetry.isStreaming) "${telemetry.actualFps.roundToInt()}" else "--",
                    modifier = Modifier.weight(1f)
                )
                TelemetryMetricCard(
                    title = "LATÊNCIA",
                    value = if (telemetry.isStreaming) "${String.format("%.1f", telemetry.encoderLatencyMs)}ms" else "--",
                    modifier = Modifier.weight(1f)
                )
                TelemetryMetricCard(
                    title = "BITRATE",
                    value = if (telemetry.isStreaming) "${String.format("%.1f", telemetry.currentBitrateMbps)}M" else "--",
                    modifier = Modifier.weight(1f)
                )
                TelemetryMetricCard(
                    title = "OBS",
                    value = "${telemetry.activeClients}",
                    modifier = Modifier.weight(0.75f)
                )
            }

            HorizontalDivider(color = StudioOutline)

            Text("Protocolo de Transporte USB", style = MaterialTheme.typography.titleSmall)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                UsbProtocolMode.entries.forEach { mode ->
                    val selected = settings.usbProtocol == mode
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) ElectricCyanContainer else StudioSurfaceElevated)
                            .border(
                                1.dp,
                                if (selected) ElectricCyan else StudioOutline,
                                RoundedCornerShape(12.dp)
                            )
                            .clickable { onSelectProtocol(mode) }
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (selected) ElectricCyan else TextPrimary
                        )
                        Text(
                            text = mode.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
            }

            HorizontalDivider(color = StudioOutline)

            Text("Como Conectar no OBS Studio", style = MaterialTheme.typography.titleSmall)

            when (settings.usbProtocol) {
                UsbProtocolMode.ADB_TCP_TUNNEL -> {
                    val adbCmd = "adb forward tcp:${settings.rtspPort} tcp:${settings.rtspPort}"
                    val rtspUrl = "rtsp://127.0.0.1:${settings.rtspPort}/live"
                    val rawUrl = "tcp://127.0.0.1:${settings.rawTcpPort}"

                    CopyableCommandBox(
                        stepTitle = "1. No PC (Terminal / Prompt com cabo USB):",
                        command = adbCmd,
                        onCopy = {
                            clipboard.setText(AnnotatedString(adbCmd))
                            copiedMessage = "Comando ADB copiado"
                        }
                    )
                    CopyableCommandBox(
                        stepTitle = "2. No OBS -> Fonte de Mídia (Desmarcar Arquivo Local):",
                        command = rtspUrl,
                        onCopy = {
                            clipboard.setText(AnnotatedString(rtspUrl))
                            copiedMessage = "URL RTSP copiada"
                        }
                    )
                    CopyableCommandBox(
                        stepTitle = "Alternativa Fluxo H.264 Bruto (FFmpeg / Zero Overhead):",
                        command = rawUrl,
                        onCopy = {
                            clipboard.setText(AnnotatedString(rawUrl))
                            copiedMessage = "URL TCP Bruta copiada"
                        }
                    )
                }
                UsbProtocolMode.USB_RNDIS_TETHER -> {
                    val ip = usbInfo.rndisIpAddress ?: "192.168.42.129"
                    val rtspUrl = "rtsp://$ip:${settings.rtspPort}/live"
                    Text(
                        text = "Ative 'Vínculo USB / Tethering USB' nas configurações do Android após conectar o cabo USB-C.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    CopyableCommandBox(
                        stepTitle = "URL RTSP via Rede USB RNDIS/NCM para o OBS:",
                        command = rtspUrl,
                        onCopy = {
                            clipboard.setText(AnnotatedString(rtspUrl))
                            copiedMessage = "URL USB RNDIS copiada"
                        }
                    )
                }
                UsbProtocolMode.USB_AOA_ACCESSORY -> {
                    Text(
                        text = "Canal USB AOA 2.0 ativo quando conectado a um receptor host AOA no PC. O fluxo H.264 Annex-B também fica disponível via tcp://127.0.0.1:${settings.rawTcpPort}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }

            if (copiedMessage != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = EmeraldLive, modifier = Modifier.size(16.dp))
                    Text(copiedMessage!!, style = MaterialTheme.typography.labelMedium, color = EmeraldLive)
                }
            }

            Text(
                text = "Dica OBS para Latência Mínima: na Fonte de Mídia, ative 'Decodificação por Hardware' e defina Buffer de Rede em 0 MB.",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoIspSettingsSheet(
    settings: ManualCameraSettings,
    capabilities: CameraCapabilities,
    onSelectAspect: (AspectRatioPreset) -> Unit,
    onSelectStreamRes: (VideoResolution) -> Unit,
    onSelectRecordRes: (VideoResolution) -> Unit,
    onSelectFps: (Int) -> Unit,
    onSelectCodec: (VideoCodecOption) -> Unit,
    onSetStreamBitrate: (Int) -> Unit,
    onSetRecordBitrate: (Int) -> Unit,
    onSelectIspMode: (IspProcessingMode) -> Unit,
    onToggleRecordAudio: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = StudioSurface,
        contentColor = TextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("Qualidade 4K, Proporção Social & ISP", style = MaterialTheme.typography.titleMedium)

            // Aspect Ratio Presets
            Text("Proporção de Tela (Redes Sociais e OBS)", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AspectRatioPreset.entries.forEach { preset ->
                    ModeChip(
                        label = "${preset.label}\n${preset.platformHint.substringBefore(" ")}",
                        selected = settings.aspectRatio == preset,
                        onClick = { onSelectAspect(preset) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Record Resolution up to 4K
            Text("Resolução de Gravação Local (MP4)", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                VideoResolution.entries.forEach { res ->
                    ModeChip(
                        label = res.shortLabel,
                        selected = settings.recordResolution == res,
                        onClick = { onSelectRecordRes(res) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Stream Resolution
            Text("Resolução da Transmissão USB (OBS)", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                VideoResolution.entries.forEach { res ->
                    ModeChip(
                        label = res.shortLabel,
                        selected = settings.streamResolution == res,
                        onClick = { onSelectStreamRes(res) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // FPS & Codec
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("FPS", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ModeChip(
                            label = "30 FPS",
                            selected = settings.targetFps == 30,
                            onClick = { onSelectFps(30) },
                            modifier = Modifier.weight(1f)
                        )
                        ModeChip(
                            label = "60 FPS",
                            selected = settings.targetFps == 60,
                            enabled = capabilities.supports60Fps,
                            onClick = { onSelectFps(60) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Codec", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        VideoCodecOption.entries.forEach { codec ->
                            ModeChip(
                                label = if (codec == VideoCodecOption.H264) "H.264" else "H.265",
                                selected = settings.codec == codec,
                                onClick = { onSelectCodec(codec) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Bitrate sliders
            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Bitrate Transmissão USB", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                    Text("${settings.streamBitrateMbps} Mbps", style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
                }
                Slider(
                    value = settings.streamBitrateMbps.toFloat(),
                    onValueChange = { onSetStreamBitrate(it.roundToInt()) },
                    valueRange = 6f..50f,
                    colors = SliderDefaults.colors(thumbColor = ElectricCyan, activeTrackColor = ElectricCyan, inactiveTrackColor = StudioOutline)
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Bitrate Gravação Local (4K)", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
                    Text("${settings.recordBitrateMbps} Mbps", style = MaterialTheme.typography.labelMedium, color = AmberGold)
                }
                Slider(
                    value = settings.recordBitrateMbps.toFloat(),
                    onValueChange = { onSetRecordBitrate(it.roundToInt()) },
                    valueRange = 20f..120f,
                    colors = SliderDefaults.colors(thumbColor = AmberGold, activeTrackColor = AmberGold, inactiveTrackColor = StudioOutline)
                )
            }

            HorizontalDivider(color = StudioOutline)

            // ISP Clean Mode
            Text("Controle de Ultra-Processamento (ISP)", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IspProcessingMode.entries.forEach { mode ->
                    ModeChip(
                        label = mode.label,
                        selected = settings.ispMode == mode,
                        onClick = { onSelectIspMode(mode) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Text(settings.ispMode.subtitle, style = MaterialTheme.typography.bodySmall, color = TextMuted)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Gravar Áudio AAC (48kHz Estéreo)", style = MaterialTheme.typography.bodyMedium)
                    Text("Inclui som ambiente/microfone no MP4 salvo", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                }
                Switch(
                    checked = settings.recordAudio,
                    onCheckedChange = onToggleRecordAudio,
                    colors = SwitchDefaults.colors(checkedThumbColor = StudioVoid, checkedTrackColor = ElectricCyan)
                )
            }
        }
    }
}

@Composable
private fun TelemetryMetricCard(
    title: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(StudioSurfaceElevated)
            .border(1.dp, StudioOutline, RoundedCornerShape(10.dp))
            .padding(vertical = 8.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(title, style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Spacer(Modifier.height(2.dp))
        Text(value, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = ElectricCyan)
    }
}

@Composable
private fun CopyableCommandBox(
    stepTitle: String,
    command: String,
    onCopy: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stepTitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(StudioSurfaceHighlight)
                .border(1.dp, StudioOutline, RoundedCornerShape(10.dp))
                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = command,
                style = MaterialTheme.typography.labelMedium,
                color = ElectricCyan,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onCopy) {
                Icon(
                    imageVector = Icons.Filled.ContentCopy,
                    contentDescription = stringResource(R.string.cd_copy_command),
                    tint = TextPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
