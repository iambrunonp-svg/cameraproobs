package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AspectRatioPreset
import com.example.model.GridOverlayMode
import com.example.model.IspProcessingMode
import com.example.model.ManualCameraSettings
import com.example.model.UsbProtocolMode
import com.example.model.VideoCodecOption
import com.example.model.VideoResolution
import com.example.model.WhiteBalancePreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "obs_cam_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val ASPECT_RATIO = stringPreferencesKey("aspect_ratio")
        val STREAM_RES = stringPreferencesKey("stream_res")
        val RECORD_RES = stringPreferencesKey("record_res")
        val TARGET_FPS = intPreferencesKey("target_fps")
        val STREAM_BITRATE = intPreferencesKey("stream_bitrate")
        val RECORD_BITRATE = intPreferencesKey("record_bitrate")
        val CODEC = stringPreferencesKey("codec")
        val ISP_MODE = stringPreferencesKey("isp_mode")
        val STABILIZATION = booleanPreferencesKey("stabilization")
        val FOCUS_PEAKING = booleanPreferencesKey("focus_peaking")
        val GRID_OVERLAY = stringPreferencesKey("grid_overlay")
        val USB_PROTOCOL = stringPreferencesKey("usb_protocol")
        val RTSP_PORT = intPreferencesKey("rtsp_port")
        val RECORD_AUDIO = booleanPreferencesKey("record_audio")
        val WHITE_BALANCE = stringPreferencesKey("white_balance")
    }

    val settingsFlow: Flow<ManualCameraSettings> = context.dataStore.data.map { prefs ->
        ManualCameraSettings(
            aspectRatio = prefs[Keys.ASPECT_RATIO]?.let {
                runCatching { AspectRatioPreset.valueOf(it) }.getOrNull()
            } ?: AspectRatioPreset.RATIO_16_9,
            streamResolution = prefs[Keys.STREAM_RES]?.let {
                runCatching { VideoResolution.valueOf(it) }.getOrNull()
            } ?: VideoResolution.FHD_1080,
            recordResolution = prefs[Keys.RECORD_RES]?.let {
                runCatching { VideoResolution.valueOf(it) }.getOrNull()
            } ?: VideoResolution.UHD_4K,
            targetFps = prefs[Keys.TARGET_FPS] ?: 60,
            streamBitrateMbps = prefs[Keys.STREAM_BITRATE] ?: 20,
            recordBitrateMbps = prefs[Keys.RECORD_BITRATE] ?: 60,
            codec = prefs[Keys.CODEC]?.let {
                runCatching { VideoCodecOption.valueOf(it) }.getOrNull()
            } ?: VideoCodecOption.H264,
            ispMode = prefs[Keys.ISP_MODE]?.let {
                runCatching { IspProcessingMode.valueOf(it) }.getOrNull()
            } ?: IspProcessingMode.RAW_CLEAN,
            videoStabilization = prefs[Keys.STABILIZATION] ?: false,
            focusPeakingEnabled = prefs[Keys.FOCUS_PEAKING] ?: false,
            gridOverlay = prefs[Keys.GRID_OVERLAY]?.let {
                runCatching { GridOverlayMode.valueOf(it) }.getOrNull()
            } ?: GridOverlayMode.THIRDS,
            usbProtocol = prefs[Keys.USB_PROTOCOL]?.let {
                runCatching { UsbProtocolMode.valueOf(it) }.getOrNull()
            } ?: UsbProtocolMode.ADB_TCP_TUNNEL,
            rtspPort = prefs[Keys.RTSP_PORT] ?: 8554,
            recordAudio = prefs[Keys.RECORD_AUDIO] ?: true,
            whiteBalance = prefs[Keys.WHITE_BALANCE]?.let {
                runCatching { WhiteBalancePreset.valueOf(it) }.getOrNull()
            } ?: WhiteBalancePreset.AUTO
        )
    }

    suspend fun saveSettings(settings: ManualCameraSettings) {
        context.dataStore.edit { prefs ->
            prefs[Keys.ASPECT_RATIO] = settings.aspectRatio.name
            prefs[Keys.STREAM_RES] = settings.streamResolution.name
            prefs[Keys.RECORD_RES] = settings.recordResolution.name
            prefs[Keys.TARGET_FPS] = settings.targetFps
            prefs[Keys.STREAM_BITRATE] = settings.streamBitrateMbps
            prefs[Keys.RECORD_BITRATE] = settings.recordBitrateMbps
            prefs[Keys.CODEC] = settings.codec.name
            prefs[Keys.ISP_MODE] = settings.ispMode.name
            prefs[Keys.STABILIZATION] = settings.videoStabilization
            prefs[Keys.FOCUS_PEAKING] = settings.focusPeakingEnabled
            prefs[Keys.GRID_OVERLAY] = settings.gridOverlay.name
            prefs[Keys.USB_PROTOCOL] = settings.usbProtocol.name
            prefs[Keys.RTSP_PORT] = settings.rtspPort
            prefs[Keys.RECORD_AUDIO] = settings.recordAudio
            prefs[Keys.WHITE_BALANCE] = settings.whiteBalance.name
        }
    }
}
