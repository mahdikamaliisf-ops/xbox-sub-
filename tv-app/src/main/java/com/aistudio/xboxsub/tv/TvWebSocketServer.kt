package com.aistudio.xboxsub.tv

import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * RFC 6455 compliant lightweight WebSocket Server for Android TV.
 * Accepts persistent WebSocket connections from the mobile app on port 8088,
 * responds to Ping/Pong heartbeats, and falls back gracefully if raw TCP lines are sent.
 */
class TvWebSocketServer(
    private val port: Int = 8088,
    private val scope: CoroutineScope,
    private val onPacketReceived: (String, String) -> Unit,
    private val onConnectionStateChanged: (TvConnectionState) -> Unit
) {
    companion object {
        private const val TAG = "TvWebSocketServer"
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
    }

    private data class ClientSession(
        val id: String,
        val ip: String,
        val socket: Socket,
        val output: OutputStream,
        val isWebSocket: Boolean
    )

    private var acceptJob: Job? = null
    private var heartbeatJob: Job? = null
    private var serverSocket: ServerSocket? = null
    private val activeClients = ConcurrentHashMap<String, ClientSession>()

    private val _connectedClientsCount = MutableStateFlow(0)
    val connectedClientsCount: StateFlow<Int> = _connectedClientsCount.asStateFlow()

    private val _lastConnectedIp = MutableStateFlow<String?>(null)
    val lastConnectedIp: StateFlow<String?> = _lastConnectedIp.asStateFlow()

    fun start() {
        if (acceptJob?.isActive == true) return
        onConnectionStateChanged(TvConnectionState.LISTENING)

        acceptJob = scope.launch(Dispatchers.IO) {
            try {
                serverSocket = ServerSocket(port).apply {
                    reuseAddress = true
                }
                Log.i(TAG, "WebSocket Server listening on ws://0.0.0.0:$port")

                while (isActive) {
                    try {
                        val clientSocket = serverSocket?.accept() ?: break
                        clientSocket.keepAlive = true
                        clientSocket.tcpNoDelay = true
                        launch { handleClient(clientSocket) }
                    } catch (e: Exception) {
                        if (!isActive) break
                        Log.e(TAG, "Accept error: ${e.message}")
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to bind WebSocket server port $port: ${e.message}")
                onConnectionStateChanged(TvConnectionState.ERROR)
            } finally {
                stop()
            }
        }

        // Keep-alive Ping loop for persistent WebSocket clients
        heartbeatJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                delay(10_000)
                val deadIds = mutableListOf<String>()
                activeClients.values.forEach { session ->
                    if (session.isWebSocket) {
                        try {
                            sendWebSocketFrame(session.output, opcode = 0x9, payload = "ping".toByteArray())
                        } catch (e: Exception) {
                            deadIds.add(session.id)
                        }
                    }
                }
                deadIds.forEach { removeClient(it) }
            }
        }
    }

    private suspend fun handleClient(socket: Socket) {
        val remoteIp = socket.inetAddress?.hostAddress ?: "unknown"
        val sessionId = "$remoteIp:${socket.port}"
        try {
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()

            // Peek initial line to determine HTTP WebSocket Upgrade vs raw TCP JSON
            val firstLine = readLineCrLf(input) ?: run {
                socket.close()
                return
            }

            if (firstLine.startsWith("GET ") || firstLine.startsWith("POST ")) {
                val headers = mutableMapOf<String, String>()
                while (true) {
                    val headerLine = readLineCrLf(input) ?: break
                    if (headerLine.isEmpty()) break
                    val colonIdx = headerLine.indexOf(':')
                    if (colonIdx > 0) {
                        val key = headerLine.substring(0, colonIdx).trim().lowercase()
                        val value = headerLine.substring(colonIdx + 1).trim()
                        headers[key] = value
                    }
                }

                val wsKey = headers["sec-websocket-key"]
                if (!wsKey.isNullOrBlank()) {
                    performWebSocketHandshake(output, wsKey)
                    val session = ClientSession(sessionId, remoteIp, socket, output, isWebSocket = true)
                    registerClient(session)
                    readWebSocketFrames(session, input)
                } else {
                    // Plain HTTP request health check
                    val body = "{\"status\":\"ok\",\"service\":\"XboxSub TV WebSocket Server\",\"port\":$port}"
                    val response = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
                    output.write(response.toByteArray(Charsets.UTF_8))
                    output.flush()
                    socket.close()
                }
            } else {
                // Backward compatibility: raw TCP JSON line(s)
                val session = ClientSession(sessionId, remoteIp, socket, output, isWebSocket = false)
                registerClient(session)
                if (firstLine.isNotBlank()) {
                    onPacketReceived(firstLine, remoteIp)
                    output.write("{\"status\":\"ok\",\"ack\":true}\n".toByteArray(Charsets.UTF_8))
                    output.flush()
                }
                while (scope.isActive && !socket.isClosed) {
                    val nextLine = readLineCrLf(input) ?: break
                    if (nextLine.isNotBlank()) {
                        onPacketReceived(nextLine, remoteIp)
                        output.write("{\"status\":\"ok\",\"ack\":true}\n".toByteArray(Charsets.UTF_8))
                        output.flush()
                    }
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Client disconnected ($remoteIp): ${e.message}")
        } finally {
            removeClient(sessionId)
            try {
                socket.close()
            } catch (_: Exception) {}
        }
    }

    private fun performWebSocketHandshake(output: OutputStream, clientKey: String) {
        val acceptSeed = clientKey.trim() + WS_GUID
        val sha1 = MessageDigest.getInstance("SHA-1").digest(acceptSeed.toByteArray(Charsets.UTF_8))
        val acceptKey = Base64.encodeToString(sha1, Base64.NO_WRAP)

        val response = buildString {
            append("HTTP/1.1 101 Switching Protocols\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Accept: $acceptKey\r\n")
            append("\r\n")
        }
        output.write(response.toByteArray(Charsets.UTF_8))
        output.flush()
        Log.i(TAG, "WebSocket handshake completed successfully")
    }

    private fun readWebSocketFrames(session: ClientSession, input: InputStream) {
        val fragmentedBuffer = ByteArrayOutputStream()
        while (scope.isActive && !session.socket.isClosed) {
            val b1 = input.read()
            if (b1 == -1) break
            val b2 = input.read()
            if (b2 == -1) break

            val fin = (b1 and 0x80) != 0
            val opcode = b1 and 0x0F
            val masked = (b2 and 0x80) != 0
            var payloadLen = (b2 and 0x7F).toLong()

            if (payloadLen == 126L) {
                val lenBytes = readExact(input, 2)
                payloadLen = (((lenBytes[0].toInt() and 0xFF) shl 8) or (lenBytes[1].toInt() and 0xFF)).toLong()
            } else if (payloadLen == 127L) {
                val lenBytes = readExact(input, 8)
                payloadLen = 0L
                for (i in 0 until 8) {
                    payloadLen = (payloadLen shl 8) or (lenBytes[i].toLong() and 0xFFL)
                }
            }

            if (payloadLen > 2_000_000L) {
                Log.w(TAG, "Oversized WebSocket frame ($payloadLen bytes); closing")
                break
            }

            val maskKey = if (masked) readExact(input, 4) else null
            val payload = readExact(input, payloadLen.toInt())
            if (maskKey != null) {
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
                }
            }

            when (opcode) {
                0x8 -> { // Close
                    try {
                        sendWebSocketFrame(session.output, opcode = 0x8, payload = ByteArray(0))
                    } catch (_: Exception) {}
                    break
                }
                0x9 -> { // Ping -> respond with Pong
                    sendWebSocketFrame(session.output, opcode = 0xA, payload = payload)
                }
                0xA -> { // Pong
                    // Connection alive
                }
                0x1, 0x0 -> { // Text or Continuation
                    fragmentedBuffer.write(payload)
                    if (fin) {
                        val message = fragmentedBuffer.toString("UTF-8")
                        fragmentedBuffer.reset()
                        if (message.isNotBlank()) {
                            onPacketReceived(message, session.ip)
                            try {
                                val ack = "{\"type\":\"ack\",\"status\":\"ok\"}"
                                sendWebSocketFrame(session.output, opcode = 0x1, payload = ack.toByteArray(Charsets.UTF_8))
                            } catch (_: Exception) {}
                        }
                    }
                }
            }
        }
    }

    @Synchronized
    private fun sendWebSocketFrame(output: OutputStream, opcode: Int, payload: ByteArray) {
        val header = ByteArrayOutputStream()
        header.write(0x80 or (opcode and 0x0F))
        val len = payload.size
        when {
            len <= 125 -> header.write(len)
            len <= 65535 -> {
                header.write(126)
                header.write((len shr 8) and 0xFF)
                header.write(len and 0xFF)
            }
            else -> {
                header.write(127)
                for (shift in 56 downTo 0 step 8) {
                    header.write((len.toLong() shr shift).toInt() and 0xFF)
                }
            }
        }
        output.write(header.toByteArray())
        if (payload.isNotEmpty()) {
            output.write(payload)
        }
        output.flush()
    }

    fun broadcastMessage(jsonText: String) {
        val bytes = jsonText.toByteArray(Charsets.UTF_8)
        activeClients.values.forEach { session ->
            if (session.isWebSocket) {
                try {
                    sendWebSocketFrame(session.output, opcode = 0x1, payload = bytes)
                } catch (_: Exception) {}
            }
        }
    }

    private fun registerClient(session: ClientSession) {
        activeClients[session.id] = session
        _connectedClientsCount.value = activeClients.size
        _lastConnectedIp.value = session.ip
        onConnectionStateChanged(TvConnectionState.CONNECTED)
    }

    private fun removeClient(sessionId: String) {
        activeClients.remove(sessionId)
        _connectedClientsCount.value = activeClients.size
        if (activeClients.isEmpty()) {
            onConnectionStateChanged(
                if (acceptJob?.isActive == true) TvConnectionState.LISTENING else TvConnectionState.STANDBY
            )
        }
    }

    private fun readLineCrLf(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val ch = input.read()
            if (ch == -1) {
                return if (sb.isEmpty()) null else sb.toString()
            }
            if (ch == '\n'.code) {
                if (sb.isNotEmpty() && sb[sb.length - 1] == '\r') {
                    sb.deleteCharAt(sb.length - 1)
                }
                return sb.toString()
            }
            sb.append(ch.toChar())
        }
    }

    private fun readExact(input: InputStream, count: Int): ByteArray {
        val buffer = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(buffer, offset, count - offset)
            if (read == -1) throw EOFException("Unexpected end of WebSocket stream")
            offset += read
        }
        return buffer
    }

    fun stop() {
        heartbeatJob?.cancel()
        acceptJob?.cancel()
        activeClients.values.forEach {
            try {
                it.socket.close()
            } catch (_: Exception) {}
        }
        activeClients.clear()
        _connectedClientsCount.value = 0
        try {
            serverSocket?.close()
        } catch (_: Exception) {}
        serverSocket = null
        onConnectionStateChanged(TvConnectionState.STANDBY)
    }
}
