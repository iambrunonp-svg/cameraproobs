package com.example.streaming

import android.media.MediaFormat
import android.util.Base64
import android.util.Log
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Multi-transport low-latency video streaming server for OBS Studio over USB:
 * 1. RTSP 1.0 over TCP Interleaved (RFC 2326 + RFC 6184 H.264 / RFC 7798 HEVC RTP) -> rtsp://127.0.0.1:8554/live
 * 2. Raw Annex-B TCP stream -> tcp://127.0.0.1:8555 (zero protocol overhead)
 * 3. USB AOA 2.0 direct OutputStream pipe
 */
class RtspUsbServer(
    private val encoder: LowLatencyVideoEncoder,
    private val onClientCountChanged: (Int) -> Unit
) : LowLatencyVideoEncoder.Listener {

    private val running = AtomicBoolean(false)
    private var rtspServerSocket: ServerSocket? = null
    private var rawTcpServerSocket: ServerSocket? = null
    private var rtspAcceptThread: Thread? = null
    private var rawAcceptThread: Thread? = null

    private val rtspClients = CopyOnWriteArrayList<RtspClientSession>()
    private val rawClients = CopyOnWriteArrayList<RawTcpClient>()

    @Volatile private var aoaOutputStream: OutputStream? = null
    @Volatile private var aoaSentConfig = false
    @Volatile private var codecConfig: CodecConfigData? = null
    private val seqCounter = AtomicInteger(1)
    private val ssrc = 0x4F425331 // "OBS1"

    fun start(rtspPort: Int = 8554, rawTcpPort: Int = 8555) {
        if (!running.compareAndSet(false, true)) return
        encoder.addListener(this)

        rtspAcceptThread = Thread({
            try {
                val server = ServerSocket(rtspPort, 8, InetAddress.getByName("0.0.0.0"))
                server.reuseAddress = true
                rtspServerSocket = server
                while (running.get()) {
                    val socket = server.accept()
                    socket.tcpNoDelay = true
                    socket.sendBufferSize = 512 * 1024
                    val session = RtspClientSession(socket)
                    rtspClients.add(session)
                    session.start()
                }
            } catch (e: Exception) {
                if (running.get()) Log.e(TAG, "RTSP accept loop error", e)
            }
        }, "RtspAcceptThread").apply { start() }

        rawAcceptThread = Thread({
            try {
                val server = ServerSocket(rawTcpPort, 8, InetAddress.getByName("0.0.0.0"))
                server.reuseAddress = true
                rawTcpServerSocket = server
                while (running.get()) {
                    val socket = server.accept()
                    socket.tcpNoDelay = true
                    val client = RawTcpClient(socket)
                    rawClients.add(client)
                    notifyClientsChanged()
                    codecConfig?.rawConfig?.let { client.send(it) }
                    encoder.requestKeyFrame()
                }
            } catch (e: Exception) {
                if (running.get()) Log.e(TAG, "Raw TCP accept loop error", e)
            }
        }, "RawTcpAcceptThread").apply { start() }
    }

    fun setAoaOutputStream(outputStream: OutputStream?) {
        aoaOutputStream = outputStream
        aoaSentConfig = false
        if (outputStream != null) {
            codecConfig?.rawConfig?.let { cfg ->
                runCatching {
                    outputStream.write(cfg)
                    outputStream.flush()
                    aoaSentConfig = true
                }
            }
            encoder.requestKeyFrame()
        }
        notifyClientsChanged()
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        encoder.removeListener(this)

        runCatching { rtspServerSocket?.close() }
        runCatching { rawTcpServerSocket?.close() }
        rtspServerSocket = null
        rawTcpServerSocket = null

        rtspClients.forEach { it.close() }
        rtspClients.clear()
        rawClients.forEach { it.close() }
        rawClients.clear()
        notifyClientsChanged()
    }

    override fun onCodecConfig(config: CodecConfigData) {
        codecConfig = config
        aoaSentConfig = false
    }

    override fun onEncodedFrame(packet: EncodedNalPacket) {
        val cfg = codecConfig
        val rtpTimestamp = ((packet.ptsUs * 90L) / 1000L) and 0xFFFFFFFFL

        // 1. Dispatch to RTSP-over-TCP clients (RFC 6184 / 7798 RTP)
        if (rtspClients.isNotEmpty()) {
            val isHevc = cfg?.mimeType == MediaFormat.MIMETYPE_VIDEO_HEVC
            for (client in rtspClients) {
                if (!client.isPlaying) continue
                if (!client.sentKeyframe && !packet.isKeyFrame) continue
                if (!client.sentKeyframe && packet.isKeyFrame) {
                    // Prepend SPS/PPS before first keyframe for instant decoder init
                    cfg?.vps?.let { client.sendNalAsRtp(it, rtpTimestamp, false, isHevc) }
                    cfg?.sps?.let { client.sendNalAsRtp(it, rtpTimestamp, false, isHevc) }
                    cfg?.pps?.let { client.sendNalAsRtp(it, rtpTimestamp, false, isHevc) }
                    client.sentKeyframe = true
                }
                val nals = packet.nalUnits
                for (i in nals.indices) {
                    val isLastNal = i == nals.lastIndex
                    client.sendNalAsRtp(nals[i], rtpTimestamp, isLastNal, isHevc)
                }
            }
        }

        // 2. Dispatch to Raw Annex-B TCP clients
        if (rawClients.isNotEmpty()) {
            val cfgBytes = cfg?.rawConfig
            for (client in rawClients) {
                if (!client.sentHeader && cfgBytes != null) {
                    if (!client.send(cfgBytes)) {
                        rawClients.remove(client)
                        notifyClientsChanged()
                        continue
                    }
                    client.sentHeader = true
                }
                if (!client.send(packet.annexBData)) {
                    rawClients.remove(client)
                    notifyClientsChanged()
                }
            }
        }

        // 3. Dispatch to USB AOA 2.0 stream if attached
        val aoa = aoaOutputStream
        if (aoa != null) {
            try {
                if (!aoaSentConfig && cfg != null) {
                    aoa.write(cfg.rawConfig)
                    aoaSentConfig = true
                }
                aoa.write(packet.annexBData)
                aoa.flush()
            } catch (e: Exception) {
                Log.w(TAG, "USB AOA write error", e)
                aoaOutputStream = null
                notifyClientsChanged()
            }
        }
    }

    override fun onStatsUpdated(stats: EncoderStats) {}
    override fun onEncoderError(message: String) {}

    private fun notifyClientsChanged() {
        val activeRtsp = rtspClients.count { it.isPlaying }
        val activeRaw = rawClients.size
        val aoaCount = if (aoaOutputStream != null) 1 else 0
        onClientCountChanged(activeRtsp + activeRaw + aoaCount)
    }

    private inner class RawTcpClient(private val socket: Socket) {
        private val out = BufferedOutputStream(socket.getOutputStream(), 65536)
        @Volatile var sentHeader = false

        @Synchronized
        fun send(bytes: ByteArray): Boolean {
            return try {
                out.write(bytes)
                out.flush()
                true
            } catch (_: Exception) {
                close()
                false
            }
        }

        fun close() {
            runCatching { socket.close() }
        }
    }

    private inner class RtspClientSession(private val socket: Socket) {
        private val out = BufferedOutputStream(socket.getOutputStream(), 131072)
        private val closed = AtomicBoolean(false)
        @Volatile var isPlaying = false
        @Volatile var sentKeyframe = false
        private val sessionId = "OBSCAM${socket.port}"

        fun start() {
            Thread({
                try {
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                    while (running.get() && !closed.get()) {
                        val requestLine = reader.readLine() ?: break
                        if (requestLine.isBlank()) continue

                        val headers = mutableMapOf<String, String>()
                        var line = reader.readLine()
                        while (!line.isNullOrEmpty()) {
                            val colon = line.indexOf(':')
                            if (colon > 0) {
                                headers[line.substring(0, colon).trim().lowercase()] =
                                    line.substring(colon + 1).trim()
                            }
                            line = reader.readLine()
                        }

                        val contentLen = headers["content-length"]?.toIntOrNull() ?: 0
                        if (contentLen > 0) {
                            val skip = CharArray(contentLen)
                            reader.read(skip, 0, contentLen)
                        }

                        val parts = requestLine.split(" ")
                        val method = parts.getOrNull(0)?.uppercase() ?: continue
                        val url = parts.getOrNull(1) ?: "rtsp://127.0.0.1/live"
                        val cseq = headers["cseq"] ?: "1"

                        handleRtspRequest(method, url, cseq, headers)
                        if (method == "TEARDOWN") break
                    }
                } catch (_: Exception) {
                } finally {
                    close()
                }
            }, "RtspClient-${socket.port}").start()
        }

        private fun handleRtspRequest(
            method: String,
            url: String,
            cseq: String,
            headers: Map<String, String>
        ) {
            when (method) {
                "OPTIONS" -> sendResponse(
                    "RTSP/1.0 200 OK\r\n" +
                        "CSeq: $cseq\r\n" +
                        "Public: OPTIONS, DESCRIBE, SETUP, PLAY, TEARDOWN, GET_PARAMETER\r\n\r\n"
                )
                "DESCRIBE" -> {
                    val sdp = buildSdp(url)
                    sendResponse(
                        "RTSP/1.0 200 OK\r\n" +
                            "CSeq: $cseq\r\n" +
                            "Content-Base: $url\r\n" +
                            "Content-Type: application/sdp\r\n" +
                            "Content-Length: ${sdp.toByteArray().size}\r\n\r\n" +
                            sdp
                    )
                }
                "SETUP" -> {
                    val transport = headers["transport"] ?: "RTP/AVP/TCP;unicast;interleaved=0-1"
                    val replyTransport = if (transport.contains("TCP", ignoreCase = true)) {
                        "RTP/AVP/TCP;unicast;interleaved=0-1"
                    } else {
                        "RTP/AVP/TCP;unicast;interleaved=0-1"
                    }
                    sendResponse(
                        "RTSP/1.0 200 OK\r\n" +
                            "CSeq: $cseq\r\n" +
                            "Transport: $replyTransport\r\n" +
                            "Session: $sessionId;timeout=60\r\n\r\n"
                    )
                }
                "PLAY" -> {
                    sendResponse(
                        "RTSP/1.0 200 OK\r\n" +
                            "CSeq: $cseq\r\n" +
                            "Session: $sessionId\r\n" +
                            "Range: npt=0.000-\r\n\r\n"
                    )
                    sentKeyframe = false
                    isPlaying = true
                    encoder.requestKeyFrame()
                    notifyClientsChanged()
                }
                "GET_PARAMETER" -> sendResponse(
                    "RTSP/1.0 200 OK\r\nCSeq: $cseq\r\nSession: $sessionId\r\n\r\n"
                )
                "TEARDOWN" -> {
                    isPlaying = false
                    sendResponse("RTSP/1.0 200 OK\r\nCSeq: $cseq\r\nSession: $sessionId\r\n\r\n")
                    close()
                }
                else -> sendResponse("RTSP/1.0 501 Not Implemented\r\nCSeq: $cseq\r\n\r\n")
            }
        }

        private fun buildSdp(url: String): String {
            val cfg = codecConfig
            val isHevc = cfg?.mimeType == MediaFormat.MIMETYPE_VIDEO_HEVC
            val codecName = if (isHevc) "H265" else "H264"

            val fmtpLine = if (isHevc) {
                val vpsB64 = cfg?.vps?.let { Base64.encodeToString(it, Base64.NO_WRAP) }
                val spsB64 = cfg?.sps?.let { Base64.encodeToString(it, Base64.NO_WRAP) }
                val ppsB64 = cfg?.pps?.let { Base64.encodeToString(it, Base64.NO_WRAP) }
                if (vpsB64 != null && spsB64 != null && ppsB64 != null) {
                    "a=fmtp:96 sprop-vps=$vpsB64; sprop-sps=$spsB64; sprop-pps=$ppsB64\r\n"
                } else ""
            } else {
                val sps = cfg?.sps
                val pps = cfg?.pps
                if (sps != null && pps != null && sps.size >= 4) {
                    val profileId = String.format("%02x%02x%02x", sps[1], sps[2], sps[3])
                    val spsB64 = Base64.encodeToString(sps, Base64.NO_WRAP)
                    val ppsB64 = Base64.encodeToString(pps, Base64.NO_WRAP)
                    "a=fmtp:96 packetization-mode=1; profile-level-id=$profileId; sprop-parameter-sets=$spsB64,$ppsB64\r\n"
                } else {
                    "a=fmtp:96 packetization-mode=1\r\n"
                }
            }

            return "v=0\r\n" +
                "o=- 0 0 IN IP4 127.0.0.1\r\n" +
                "s=OBS Cam USB Live\r\n" +
                "c=IN IP4 0.0.0.0\r\n" +
                "t=0 0\r\n" +
                "a=control:*\r\n" +
                "m=video 0 RTP/AVP 96\r\n" +
                "a=rtpmap:96 $codecName/90000\r\n" +
                fmtpLine +
                "a=control:trackID=0\r\n"
        }

        @Synchronized
        private fun sendResponse(text: String) {
            if (closed.get()) return
            try {
                out.write(text.toByteArray(Charsets.US_ASCII))
                out.flush()
            } catch (_: Exception) {
                close()
            }
        }

        fun sendNalAsRtp(nal: ByteArray, rtpTimestamp: Long, marker: Boolean, isHevc: Boolean) {
            if (closed.get() || nal.isEmpty()) return
            if (nal.size <= MAX_RTP_PAYLOAD) {
                writeRtpInterleavedPacket(nal, 0, nal.size, rtpTimestamp, marker)
            } else {
                // RFC 6184 FU-A (H.264) or RFC 7798 FU (H.265)
                if (isHevc && nal.size > 2) {
                    val nalType = (nal[0].toInt() ushr 1) and 0x3F
                    val fuHeader0 = (nal[0].toInt() and 0x81) or (49 shl 1)
                    val fuHeader1 = nal[1].toInt()
                    var offset = 2
                    while (offset < nal.size) {
                        val chunkLen = minOf(MAX_RTP_PAYLOAD - 3, nal.size - offset)
                        val isStart = offset == 2
                        val isEnd = offset + chunkLen >= nal.size
                        var fuTypeByte = nalType
                        if (isStart) fuTypeByte = fuTypeByte or 0x80
                        if (isEnd) fuTypeByte = fuTypeByte or 0x40
                        val payload = ByteArray(3 + chunkLen)
                        payload[0] = fuHeader0.toByte()
                        payload[1] = fuHeader1.toByte()
                        payload[2] = fuTypeByte.toByte()
                        System.arraycopy(nal, offset, payload, 3, chunkLen)
                        writeRtpInterleavedPacket(payload, 0, payload.size, rtpTimestamp, marker && isEnd)
                        offset += chunkLen
                    }
                } else {
                    val nalHeader = nal[0].toInt()
                    val fuIndicator = (nalHeader and 0xE0) or 28 // FU-A type 28
                    val nalType = nalHeader and 0x1F
                    var offset = 1
                    while (offset < nal.size) {
                        val chunkLen = minOf(MAX_RTP_PAYLOAD - 2, nal.size - offset)
                        val isStart = offset == 1
                        val isEnd = offset + chunkLen >= nal.size
                        var fuHeader = nalType
                        if (isStart) fuHeader = fuHeader or 0x80
                        if (isEnd) fuHeader = fuHeader or 0x40
                        val payload = ByteArray(2 + chunkLen)
                        payload[0] = fuIndicator.toByte()
                        payload[1] = fuHeader.toByte()
                        System.arraycopy(nal, offset, payload, 2, chunkLen)
                        writeRtpInterleavedPacket(payload, 0, payload.size, rtpTimestamp, marker && isEnd)
                        offset += chunkLen
                    }
                }
            }
        }

        @Synchronized
        private fun writeRtpInterleavedPacket(
            payload: ByteArray,
            offset: Int,
            length: Int,
            rtpTimestamp: Long,
            marker: Boolean
        ) {
            if (closed.get()) return
            try {
                val rtpLen = 12 + length
                val seq = seqCounter.getAndIncrement() and 0xFFFF
                val frame = ByteArray(4 + rtpLen)
                // RTSP Interleaved Header ($ channel 0 + length)
                frame[0] = 0x24
                frame[1] = 0x00
                frame[2] = ((rtpLen shr 8) and 0xFF).toByte()
                frame[3] = (rtpLen and 0xFF).toByte()

                // RTP Header (12 bytes)
                frame[4] = 0x80.toByte() // V=2
                frame[5] = ((if (marker) 0x80 else 0x00) or 96).toByte()
                frame[6] = ((seq shr 8) and 0xFF).toByte()
                frame[7] = (seq and 0xFF).toByte()
                frame[8] = ((rtpTimestamp shr 24) and 0xFF).toByte()
                frame[9] = ((rtpTimestamp shr 16) and 0xFF).toByte()
                frame[10] = ((rtpTimestamp shr 8) and 0xFF).toByte()
                frame[11] = (rtpTimestamp and 0xFF).toByte()
                frame[12] = ((ssrc shr 24) and 0xFF).toByte()
                frame[13] = ((ssrc shr 16) and 0xFF).toByte()
                frame[14] = ((ssrc shr 8) and 0xFF).toByte()
                frame[15] = (ssrc and 0xFF).toByte()

                System.arraycopy(payload, offset, frame, 16, length)
                out.write(frame)
                if (marker) out.flush()
            } catch (_: Exception) {
                close()
            }
        }

        fun close() {
            if (!closed.compareAndSet(false, true)) return
            isPlaying = false
            rtspClients.remove(this)
            runCatching { socket.close() }
            notifyClientsChanged()
        }
    }

    companion object {
        private const val TAG = "RtspUsbServer"
        private const val MAX_RTP_PAYLOAD = 1380
    }
}
