package com.example.streaming

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import com.example.model.UsbConnectionInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Monitors real Android USB cable connection, ADB/RNDIS/NCM tether interfaces,
 * and Android Open Accessory (AOA) host links.
 */
class UsbTransportMonitor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onAoaStreamReady: (FileOutputStream?) -> Unit
) {
    private val usbManager = context.getSystemService(Context.USB_SERVICE) as UsbManager

    private val _usbInfo = MutableStateFlow(UsbConnectionInfo())
    val usbInfo: StateFlow<UsbConnectionInfo> = _usbInfo.asStateFlow()

    private var registered = false
    private var pollJob: Job? = null
    private var aoaPfd: ParcelFileDescriptor? = null

    private var lastConnected = false
    private var lastConfigured = false
    private var lastAdb = false
    private var lastRndis = false

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_USB_STATE -> {
                    lastConnected = intent.getBooleanExtra("connected", false)
                    lastConfigured = intent.getBooleanExtra("configured", false)
                    lastAdb = intent.getBooleanExtra("adb", false)
                    lastRndis = intent.getBooleanExtra("rndis", false) ||
                        intent.getBooleanExtra("ncm", false)
                    refreshState()
                }
                UsbManager.ACTION_USB_ACCESSORY_ATTACHED -> {
                    tryOpenAccessory()
                    refreshState()
                }
                UsbManager.ACTION_USB_ACCESSORY_DETACHED -> {
                    closeAccessory()
                    refreshState()
                }
            }
        }
    }

    fun start() {
        if (registered) return
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_STATE)
            addAction(UsbManager.ACTION_USB_ACCESSORY_ATTACHED)
            addAction(UsbManager.ACTION_USB_ACCESSORY_DETACHED)
        }
        val sticky = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(usbReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(usbReceiver, filter)
        }
        sticky?.let { intent ->
            lastConnected = intent.getBooleanExtra("connected", false)
            lastConfigured = intent.getBooleanExtra("configured", false)
            lastAdb = intent.getBooleanExtra("adb", false)
            lastRndis = intent.getBooleanExtra("rndis", false) ||
                intent.getBooleanExtra("ncm", false)
        }
        registered = true
        tryOpenAccessory()
        refreshState()

        pollJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(2000)
                refreshState()
            }
        }
    }

    fun stop() {
        pollJob?.cancel()
        pollJob = null
        if (registered) {
            runCatching { context.unregisterReceiver(usbReceiver) }
            registered = false
        }
        closeAccessory()
    }

    private fun tryOpenAccessory() {
        val list: Array<UsbAccessory>? = runCatching { usbManager.accessoryList }.getOrNull()
        val acc = list?.firstOrNull() ?: return
        if (usbManager.hasPermission(acc)) {
            try {
                aoaPfd?.close()
                val pfd = usbManager.openAccessory(acc)
                aoaPfd = pfd
                if (pfd != null) {
                    onAoaStreamReady(FileOutputStream(pfd.fileDescriptor))
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed opening USB accessory", e)
            }
        }
    }

    private fun closeAccessory() {
        onAoaStreamReady(null)
        runCatching { aoaPfd?.close() }
        aoaPfd = null
    }

    private fun refreshState() {
        val (ifaceName, ipAddr) = findUsbNetworkInterface()
        val rndisReady = lastRndis || ifaceName != null
        val aoaReady = aoaPfd != null
        val connected = lastConnected || rndisReady || aoaReady

        val label = when {
            aoaReady -> "USB AOA 2.0 Ativo"
            rndisReady && ipAddr != null -> "USB Rede ($ifaceName: $ipAddr)"
            connected && lastAdb -> "USB Conectado (ADB Pronto)"
            connected -> "Cabo USB Conectado"
            else -> "Aguardando cabo USB"
        }

        _usbInfo.value = UsbConnectionInfo(
            isUsbConnected = connected,
            isUsbConfigured = lastConfigured,
            isAdbEnabled = lastAdb,
            isRndisActive = rndisReady,
            isAoaAccessoryAttached = aoaReady,
            rndisIpAddress = ipAddr,
            interfaceName = ifaceName,
            usbLinkLabel = label
        )
    }

    private fun findUsbNetworkInterface(): Pair<String?, String?> {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null to null
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.lowercase()
                if (name.contains("rndis") || name.contains("usb") || name.contains("ncm")) {
                    val addrs = iface.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            return iface.name to addr.hostAddress
                        }
                    }
                }
            }
            null to null
        } catch (_: Exception) {
            null to null
        }
    }

    companion object {
        private const val TAG = "UsbTransportMonitor"
        private const val ACTION_USB_STATE = "android.hardware.usb.action.USB_STATE"
    }
}
