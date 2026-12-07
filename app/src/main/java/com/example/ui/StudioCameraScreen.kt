package com.example.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ui.components.CinemaViewfinder
import com.example.ui.components.StudioBottomDock
import com.example.ui.components.UsbObsConnectionSheet
import com.example.ui.components.VideoIspSettingsSheet
import com.example.ui.components.formatShutterNs
import com.example.ui.theme.AmberGold
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ElectricCyanContainer
import com.example.ui.theme.EmeraldLive
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioVoid
import com.example.ui.theme.TallyRed
import com.example.ui.theme.TallyRedContainer
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun StudioCameraScreen(
    viewModel: CameraStudioViewModel
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val capabilities by viewModel.capabilities.collectAsStateWithLifecycle()
    val readout by viewModel.liveReadout.collectAsStateWithLifecycle()
    val streamTelemetry by viewModel.streamTelemetry.collectAsStateWithLifecycle()
    val recordingStatus by viewModel.recordingStatus.collectAsStateWithLifecycle()
    val usbInfo by viewModel.usbInfo.collectAsStateWithLifecycle()
    val activeDrawer by viewModel.activeDrawer.collectAsStateWithLifecycle()
    val cameraError by viewModel.cameraError.collectAsStateWithLifecycle()

    var showUsbSheet by remember { mutableStateOf(false) }
    var showVideoSheet by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }

    var cameraGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var audioGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        cameraGranted = result[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        audioGranted = result[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        viewModel.onPermissionsUpdated(cameraGranted, audioGranted)
    }

    LaunchedEffect(Unit) {
        viewModel.onPermissionsUpdated(cameraGranted, audioGranted)
        if (!cameraGranted) {
            val perms = buildList {
                add(Manifest.permission.CAMERA)
                add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }.toTypedArray()
            permissionsLauncher.launch(perms)
        }
    }

    LaunchedEffect(configuration.orientation) {
        viewModel.syncDisplayRotationFromContext(context)
    }

    LaunchedEffect(recordingStatus.lastSavedName) {
        val name = recordingStatus.lastSavedName
        if (name != null && !recordingStatus.isRecording) {
            snackbarHostState.showSnackbar("Vídeo salvo em Movies/OBSCamUSB: $name")
        }
    }

    LaunchedEffect(streamTelemetry.errorMessage, recordingStatus.errorMessage, cameraError) {
        val err = streamTelemetry.errorMessage ?: recordingStatus.errorMessage ?: cameraError
        if (err != null) {
            snackbarHostState.showSnackbar(err)
        }
    }

    Scaffold(
        containerColor = StudioVoid,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        if (!cameraGranted) {
            PermissionGateView(
                onRequestPermissions = {
                    val perms = buildList {
                        add(Manifest.permission.CAMERA)
                        add(Manifest.permission.RECORD_AUDIO)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }.toTypedArray()
                    permissionsLauncher.launch(perms)
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            )
            return@Scaffold
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(StudioVoid)
        ) {
            // Top Broadcast Telemetry Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(StudioSurface.copy(alpha = 0.94f))
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // USB Status Pill
                val usbColor = when {
                    streamTelemetry.isStreaming && streamTelemetry.activeClients > 0 -> EmeraldLive
                    usbInfo.isUsbConnected -> ElectricCyan
                    else -> AmberGold
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(StudioSurfaceElevated)
                        .border(1.dp, usbColor.copy(alpha = 0.7f), RoundedCornerShape(20.dp))
                        .clickable { showUsbSheet = true }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("usb_status_pill"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(usbColor)
                    )
                    Icon(
                        imageVector = Icons.Filled.Usb,
                        contentDescription = null,
                        tint = usbColor,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = when {
                            streamTelemetry.activeClients > 0 -> "OBS (${streamTelemetry.activeClients})"
                            usbInfo.isRndisActive -> "USB REDE"
                            usbInfo.isUsbConnected -> "USB OK"
                            else -> "USB"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = TextPrimary
                    )
                }

                // Center Telemetry / REC Timer
                if (recordingStatus.isRecording) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(TallyRedContainer)
                            .border(1.dp, TallyRed, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(TallyRed)
                        )
                        Text(
                            text = "REC ${formatDuration(recordingStatus.durationMs)} • ${recordingStatus.resolutionLabel}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                    }
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "${settings.recordResolution.shortLabel} REC • ${settings.streamResolution.shortLabel} ${settings.targetFps}p USB",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextPrimary
                        )
                        Text(
                            text = "ISO ${readout.currentIso} • ${formatShutterNs(readout.currentShutterNs)} • ${readout.aeStateLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan
                        )
                    }
                }

                // Grid + Quality/ISP Settings Icons
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(
                        onClick = { viewModel.cycleGridOverlay() },
                        modifier = Modifier
                            .size(44.dp)
                            .testTag("grid_cycle_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.GridOn,
                            contentDescription = stringResource(R.string.cd_grid_overlay),
                            tint = if (settings.gridOverlay.name != "NONE") ElectricCyan else TextSecondary
                        )
                    }
                    IconButton(
                        onClick = { showVideoSheet = true },
                        modifier = Modifier
                            .size(44.dp)
                            .testTag("video_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = stringResource(R.string.cd_isp_settings),
                            tint = TextPrimary
                        )
                    }
                }
            }

            // Center Cinema Viewfinder
            CinemaViewfinder(
                aspectRatio = settings.aspectRatio,
                gridOverlay = settings.gridOverlay,
                ispMode = settings.ispMode,
                isRecording = recordingStatus.isRecording,
                isStreaming = streamTelemetry.isStreaming,
                focusPeaking = settings.focusPeakingEnabled,
                onSurfaceChanged = { surf, w, h -> viewModel.setPreviewSurface(surf, w, h) },
                onTapToFocus = { nx, ny -> viewModel.triggerTapToFocus(nx, ny) },
                modifier = Modifier.weight(1f)
            )

            // Bottom Studio Controls & Broadcast/Record Dock
            StudioBottomDock(
                settings = settings,
                capabilities = capabilities,
                readout = readout,
                streamTelemetry = streamTelemetry,
                recordingStatus = recordingStatus,
                activeDrawer = activeDrawer,
                onSelectAspectRatio = viewModel::setAspectRatio,
                onToggleDrawer = viewModel::toggleDrawer,
                onSetManualFocus = viewModel::setManualFocus,
                onSetFocusPosition = viewModel::setFocusPosition,
                onSetFocusPeaking = viewModel::setFocusPeaking,
                onSetManualExposure = viewModel::setManualExposure,
                onSetIso = viewModel::setIso,
                onSetShutterNs = viewModel::setShutterSpeedNs,
                onSetEv = viewModel::setEvCompensation,
                onToggleAeLock = viewModel::toggleAeLock,
                onSetWhiteBalance = viewModel::setWhiteBalance,
                onSetIspMode = viewModel::setIspMode,
                onSetStabilization = viewModel::setVideoStabilization,
                onSelectLens = viewModel::selectLens,
                onToggleStreaming = viewModel::toggleStreaming,
                onToggleRecording = viewModel::toggleRecording,
                onOpenUsbSheet = { showUsbSheet = true },
                onOpenLastVideo = {
                    val uri = recordingStatus.lastSavedUri ?: return@StudioBottomDock
                    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "video/mp4")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching { context.startActivity(viewIntent) }
                }
            )
        }
    }

    if (showUsbSheet) {
        UsbObsConnectionSheet(
            settings = settings,
            usbInfo = usbInfo,
            telemetry = streamTelemetry,
            onSelectProtocol = viewModel::setUsbProtocol,
            onDismiss = { showUsbSheet = false }
        )
    }

    if (showVideoSheet) {
        VideoIspSettingsSheet(
            settings = settings,
            capabilities = capabilities,
            onSelectAspect = viewModel::setAspectRatio,
            onSelectStreamRes = viewModel::setStreamResolution,
            onSelectRecordRes = viewModel::setRecordResolution,
            onSelectFps = viewModel::setTargetFps,
            onSelectCodec = viewModel::setCodec,
            onSetStreamBitrate = viewModel::setStreamBitrate,
            onSetRecordBitrate = viewModel::setRecordBitrate,
            onSelectIspMode = viewModel::setIspMode,
            onToggleRecordAudio = viewModel::setRecordAudio,
            onDismiss = { showVideoSheet = false }
        )
    }
}

@Composable
private fun PermissionGateView(
    onRequestPermissions: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(StudioSurfaceElevated)
                .border(1.dp, StudioOutline, RoundedCornerShape(24.dp))
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(ElectricCyanContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.Videocam,
                    contentDescription = null,
                    tint = ElectricCyan,
                    modifier = Modifier.size(32.dp)
                )
            }
            Text(
                text = stringResource(R.string.permission_title),
                style = MaterialTheme.typography.headlineMedium,
                color = TextPrimary,
                textAlign = TextAlign.Center
            )
            Text(
                text = stringResource(R.string.permission_rationale),
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onRequestPermissions,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ElectricCyan,
                    contentColor = StudioVoid
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("grant_permissions_button")
            ) {
                Text(
                    text = stringResource(R.string.permission_grant_button),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

private fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format("%02d:%02d", mins, secs)
}
