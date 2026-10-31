package com.listo.pos.relay

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Minimal RFC 6455 client (text frames, ping/pong, close). Enough for the relay; avoids adding OkHttp.
 * wss:// uses the platform TLS with hostname verification (HTTPS endpoint identification).
 */
class MiniWebSocket private constructor(private val socket: Socket) : AutoCloseable {
    private val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
    private val out: OutputStream = socket.getOutputStream()
    private val rnd = SecureRandom()

    @Synchronized fun sendText(s: String) = writeFrame(0x1, s.toByteArray(Charsets.UTF_8))
    @Synchronized private fun writeFrame(op: Int, payload: ByteArray) {
        val h = java.io.ByteArrayOutputStream()
        h.write(0x80 or op)
        val n = payload.size
        when { n < 126 -> h.write(0x80 or n); n < 65536 -> { h.write(0x80 or 126); h.write(n ushr 8); h.write(n and 0xff) }
            else -> { h.write(0x80 or 127); for (i in 7 downTo 0) h.write(((n.toLong() ushr (8 * i)) and 0xff).toInt()) } }
        val mask = ByteArray(4).also(rnd::nextBytes); h.write(mask)
        val masked = ByteArray(n) { (payload[it].toInt() xor mask[it % 4].toInt()).toByte() }
        out.write(h.toByteArray()); out.write(masked); out.flush()
    }

    /** Next text message, or null when the server closed. Answers pings; reassembles fragments. */
    fun receive(maxBytes: Int = 4 * 1024 * 1024): String? {
        val buf = java.io.ByteArrayOutputStream()
        while (true) {
            val b0 = input.readUnsignedByte(); val b1 = input.readUnsignedByte()
            val fin = b0 and 0x80 != 0; val op = b0 and 0x0f
            var len = (b1 and 0x7f).toLong()
            if (len == 126L) len = input.readUnsignedShort().toLong() else if (len == 127L) len = input.readLong()
            if (len < 0 || len > maxBytes) throw IOException("frame too large")
            val mask = if (b1 and 0x80 != 0) ByteArray(4).also { input.readFully(it) } else null
            val p = ByteArray(len.toInt()).also { input.readFully(it) }
            if (mask != null) for (i in p.indices) p[i] = (p[i].toInt() xor mask[i % 4].toInt()).toByte()
            when (op) {
                0x8 -> { runCatching { writeFrame(0x8, ByteArray(0)) }; return null }
                0x9 -> writeFrame(0xA, p)
                0xA -> {}
                0x0, 0x1, 0x2 -> { buf.write(p); if (buf.size() > maxBytes) throw IOException("message too large"); if (fin) return buf.toString("UTF-8") }
                else -> throw IOException("bad opcode $op")
            }
        }
    }

    override fun close() { runCatching { writeFrame(0x8, byteArrayOf(0x03, 0xE8.toByte())) }; runCatching { socket.close() } }

    class HandshakeError(val status: Int) : IOException("WebSocket handshake HTTP $status")

    companion object {
        fun connect(url: String, headers: Map<String, String>, timeoutMs: Int = 10_000): MiniWebSocket {
            val u = URI(url); val secure = u.scheme == "wss"
            require(secure || u.scheme == "ws") { "ws/wss only" }
            val port = if (u.port > 0) u.port else if (secure) 443 else 80
            val raw = Socket().apply { connect(InetSocketAddress(u.host, port), timeoutMs); soTimeout = 0; tcpNoDelay = true }
            val s: Socket = if (secure) (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(raw, u.host, port, true).let { it as SSLSocket }.apply {
                sslParameters = sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS"; serverNames = listOf(SNIHostName(u.host)) }
                startHandshake() } else raw
            try {
                val key = Base64.getEncoder().encodeToString(ByteArray(16).also(SecureRandom()::nextBytes))
                val path = (u.rawPath.ifEmpty { "/" }) + (u.rawQuery?.let { "?$it" } ?: "")
                val hostHdr = if (u.port > 0) "${u.host}:${u.port}" else u.host
                val req = buildString {
                    append("GET $path HTTP/1.1\r\nHost: $hostHdr\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n")
                    append("Sec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n")
                    headers.forEach { (k, v) -> append("$k: $v\r\n") }; append("\r\n") }
                s.soTimeout = timeoutMs
                s.getOutputStream().apply { write(req.toByteArray(Charsets.ISO_8859_1)); flush() }
                val ins = s.getInputStream()
                fun line(): String { val sb = StringBuilder(); while (true) { val c = ins.read(); if (c < 0) throw IOException("eof"); if (c == '\n'.code) return sb.toString().trimEnd('\r'); sb.append(c.toChar()); if (sb.length > 8192) throw IOException("header") } }
                val status = line().split(" ").getOrNull(1)?.toIntOrNull() ?: 0
                val hdrs = HashMap<String, String>(); while (true) { val l = line(); if (l.isEmpty()) break; val i = l.indexOf(':'); if (i > 0) hdrs[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim() }
                if (status != 101) throw HandshakeError(status)
                val expect = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()))
                if (hdrs["sec-websocket-accept"] != expect) throw IOException("bad Sec-WebSocket-Accept")
                s.soTimeout = 0
                return MiniWebSocket(s)
            } catch (e: Throwable) { runCatching { s.close() }; throw e }
        }
    }
}
