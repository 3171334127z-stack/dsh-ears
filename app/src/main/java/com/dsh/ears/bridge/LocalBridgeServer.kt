package com.dsh.ears.bridge

import com.dsh.ears.context.BridgeEvent
import com.dsh.ears.context.ContextStore
import com.dsh.ears.context.ControlResponse
import com.dsh.ears.context.HealthResponse
import com.dsh.ears.state.ListeningStateMachine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Base64
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class BridgeStatus(
    val isRunning: Boolean = false,
    val host: String = "127.0.0.1",
    val port: Int = 18765,
    val connectedClients: Int = 0,
    val lastError: String? = null,
)

/**
 * Lightweight zero-dependency HTTP/1.1 + RFC 6455 WebSocket server strictly bound to 127.0.0.1.
 * Avoids JVM-heavy server frameworks (Ktor/HOCON/kotlin-reflect/SLF4J) for rock-solid Android 10-16 startup.
 */
class LocalBridgeServer(
    private val contextStore: ContextStore,
    private val stateMachine: ListeningStateMachine,
    private val onControlAction: (action: String) -> ControlResponse,
) {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private val running = AtomicBoolean(false)
    private val clientCount = AtomicInteger(0)
    private val activeSockets: MutableSet<Socket> = Collections.synchronizedSet(mutableSetOf())

    @Volatile
    private var serverSocket: ServerSocket? = null
    @Volatile
    private var acceptThread: Thread? = null
    @Volatile
    private var bridgeScope: CoroutineScope? = null
    @Volatile
    private var activeToken: String = ""

    private val _status = MutableStateFlow(BridgeStatus())
    val status: StateFlow<BridgeStatus> = _status.asStateFlow()

    val boundPort: Int
        get() = serverSocket?.localPort ?: _status.value.port

    @Synchronized
    fun start(port: Int, token: String) {
        stop()
        activeToken = token
        try {
            val loopback = InetAddress.getByName(LOOPBACK_HOST)
            val ss = ServerSocket(port, 50, loopback).apply {
                reuseAddress = true
            }
            val actualPort = ss.localPort
            serverSocket = ss
            bridgeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            running.set(true)
            clientCount.set(0)
            _status.value = BridgeStatus(
                isRunning = true,
                host = LOOPBACK_HOST,
                port = actualPort,
                connectedClients = 0,
                lastError = null,
            )
            acceptThread = Thread({ acceptLoop(ss) }, "dsh-ears-bridge-accept").apply {
                isDaemon = true
                start()
            }
        } catch (t: Throwable) {
            running.set(false)
            closeQuietly(serverSocket)
            serverSocket = null
            _status.value = BridgeStatus(
                isRunning = false,
                host = LOOPBACK_HOST,
                port = port,
                connectedClients = 0,
                lastError = t.message ?: t.javaClass.simpleName,
            )
        }
    }

    fun updateToken(token: String) {
        activeToken = token
    }

    @Synchronized
    fun stop() {
        running.set(false)
        closeQuietly(serverSocket)
        serverSocket = null
        synchronized(activeSockets) {
            activeSockets.forEach { closeQuietly(it) }
            activeSockets.clear()
        }
        bridgeScope?.cancel()
        bridgeScope = null
        acceptThread?.interrupt()
        acceptThread = null
        clientCount.set(0)
        _status.value = _status.value.copy(isRunning = false, connectedClients = 0)
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (running.get() && !ss.isClosed) {
            val socket = try {
                ss.accept()
            } catch (_: SocketException) {
                break
            } catch (t: Throwable) {
                if (running.get()) {
                    _status.value = _status.value.copy(lastError = t.message ?: t.javaClass.simpleName)
                }
                break
            }
            activeSockets.add(socket)
            val t = Thread({ handleClient(socket) }, "dsh-ears-bridge-client").apply {
                isDaemon = true
            }
            t.start()
        }
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = 15_000
            val input = BufferedInputStream(socket.getInputStream(), 8192)
            val output = BufferedOutputStream(socket.getOutputStream(), 8192)

            val request = readHttpRequest(input) ?: return
            val upgrade = request.headers["upgrade"]
            if (request.path == "/ws" && upgrade.equals("websocket", ignoreCase = true)) {
                handleWebSocket(socket, input, output, request)
                return
            }

            routeHttpRequest(output, request)
        } catch (_: Throwable) {
            // Never propagate client socket errors out of worker thread
        } finally {
            activeSockets.remove(socket)
            closeQuietly(socket)
        }
    }

    private fun routeHttpRequest(output: OutputStream, request: HttpRequest) {
        when {
            request.method == "GET" && request.path == "/health" -> {
                val body = json.encodeToString(HealthResponse(status = stateMachine.current.toContextStatus()))
                writeHttpResponse(output, 200, "OK", body)
            }

            request.method == "GET" && request.path == "/context" -> {
                if (!isAuthorized(request)) {
                    writeHttpResponse(output, 401, "Unauthorized", """{"error":"unauthorized"}""")
                    return
                }
                val body = json.encodeToString(contextStore.snapshot.value)
                writeHttpResponse(output, 200, "OK", body)
            }

            request.method == "GET" && request.path == "/transcripts" -> {
                if (!isAuthorized(request)) {
                    writeHttpResponse(output, 401, "Unauthorized", """{"error":"unauthorized"}""")
                    return
                }
                val limit = request.queryParams["limit"]?.toIntOrNull() ?: 50
                val body = json.encodeToString(contextStore.recentFinalEntries(limit))
                writeHttpResponse(output, 200, "OK", body)
            }

            request.method == "POST" && request.path == "/control/pause" -> {
                handleControl(output, request, "pause")
            }

            request.method == "POST" && request.path == "/control/resume" -> {
                handleControl(output, request, "resume")
            }

            request.method == "POST" && request.path == "/control/stop" -> {
                handleControl(output, request, "stop")
            }

            else -> {
                writeHttpResponse(output, 404, "Not Found", """{"error":"not_found"}""")
            }
        }
    }

    private fun handleControl(output: OutputStream, request: HttpRequest, action: String) {
        if (!isAuthorized(request)) {
            writeHttpResponse(output, 401, "Unauthorized", """{"error":"unauthorized"}""")
            return
        }
        val result = onControlAction(action)
        val body = json.encodeToString(result)
        if (result.ok) {
            writeHttpResponse(output, 200, "OK", body)
        } else {
            writeHttpResponse(output, 409, "Conflict", body)
        }
    }

    private fun handleWebSocket(
        socket: Socket,
        input: InputStream,
        output: OutputStream,
        request: HttpRequest,
    ) {
        if (!isAuthorized(request)) {
            writeHttpResponse(output, 401, "Unauthorized", """{"error":"unauthorized"}""")
            return
        }
        val wsKey = request.headers["sec-websocket-key"]?.trim()
        if (wsKey.isNullOrEmpty()) {
            writeHttpResponse(output, 400, "Bad Request", """{"error":"missing_websocket_key"}""")
            return
        }

        // RFC 6455 opening handshake
        val acceptBytes = MessageDigest.getInstance("SHA-1")
            .digest((wsKey + WS_MAGIC_GUID).toByteArray(Charsets.UTF_8))
        val acceptKey = Base64.getEncoder().encodeToString(acceptBytes)
        val handshake = buildString {
            append("HTTP/1.1 101 Switching Protocols\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Accept: ").append(acceptKey).append("\r\n")
            append("\r\n")
        }
        output.write(handshake.toByteArray(Charsets.ISO_8859_1))
        output.flush()

        socket.soTimeout = 0 // long-lived subscription
        val writeLock = Any()
        var emitterJob: Job? = null

        val count = clientCount.incrementAndGet()
        _status.value = _status.value.copy(connectedClients = count)
        try {
            // Subscribe synchronously BEFORE pushing the initial snapshot to prevent missing events
            emitterJob = bridgeScope?.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                contextStore.events.collect { evt ->
                    try {
                        sendWsText(output, writeLock, json.encodeToString(evt))
                    } catch (_: Throwable) {
                        closeQuietly(socket)
                    }
                }
            }

            // Immediately push current snapshot upon connect
            val initEvent = BridgeEvent(
                type = "snapshot",
                timestamp = System.currentTimeMillis(),
                snapshot = contextStore.snapshot.value,
                status = stateMachine.current.toContextStatus(),
            )
            sendWsText(output, writeLock, json.encodeToString(initEvent))

            // Read incoming client control frames (ping / pong / close)
            while (running.get() && !socket.isClosed) {
                val frame = readWsFrame(input) ?: break
                when (frame.opcode) {
                    0x8 -> { // Close
                        try {
                            sendWsFrame(output, writeLock, 0x8, ByteArray(0))
                        } catch (_: Throwable) {
                        }
                        break
                    }
                    0x9 -> { // Ping -> Pong
                        sendWsFrame(output, writeLock, 0xA, frame.payload)
                    }
                    else -> Unit // Passive subscribe socket; ignore text/binary/pong
                }
            }
        } finally {
            emitterJob?.cancel()
            val remaining = clientCount.decrementAndGet().coerceAtLeast(0)
            _status.value = _status.value.copy(connectedClients = remaining)
        }
    }

    private fun readHttpRequest(input: InputStream): HttpRequest? {
        val requestLine = readLineAscii(input, MAX_LINE_BYTES) ?: return null
        if (requestLine.isBlank()) return null
        val parts = requestLine.split(' ')
        if (parts.size < 2) return null
        val method = parts[0].uppercase()
        val rawTarget = parts[1]
        val qIdx = rawTarget.indexOf('?')
        val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
        val queryParams = if (qIdx >= 0) parseQuery(rawTarget.substring(qIdx + 1)) else emptyMap()

        val headers = LinkedHashMap<String, String>()
        var headerCount = 0
        while (true) {
            val line = readLineAscii(input, MAX_LINE_BYTES) ?: break
            if (line.isEmpty()) break
            headerCount++
            if (headerCount > MAX_HEADERS) return null
            val colon = line.indexOf(':')
            if (colon > 0) {
                val name = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                headers[name] = value
            }
        }

        // Drain small request body if Content-Length is specified (e.g., POST /control/*)
        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
        if (contentLength in 1..MAX_BODY_BYTES) {
            val sink = ByteArray(contentLength)
            readFully(input, sink)
        }

        return HttpRequest(method = method, path = path, queryParams = queryParams, headers = headers)
    }

    private fun writeHttpResponse(
        output: OutputStream,
        code: Int,
        reason: String,
        jsonBody: String,
    ) {
        val bodyBytes = jsonBody.toByteArray(Charsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ").append(bodyBytes.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }
        output.write(header.toByteArray(Charsets.ISO_8859_1))
        output.write(bodyBytes)
        output.flush()
    }

    private fun sendWsText(output: OutputStream, lock: Any, text: String) {
        sendWsFrame(output, lock, 0x1, text.toByteArray(Charsets.UTF_8))
    }

    private fun sendWsFrame(output: OutputStream, lock: Any, opcode: Int, payload: ByteArray) {
        synchronized(lock) {
            output.write(0x80 or (opcode and 0x0F)) // FIN = 1
            val len = payload.size
            when {
                len < 126 -> output.write(len)
                len <= 65535 -> {
                    output.write(126)
                    output.write((len ushr 8) and 0xFF)
                    output.write(len and 0xFF)
                }
                else -> {
                    output.write(127)
                    val lenLong = len.toLong()
                    for (shift in 56 downTo 0 step 8) {
                        output.write(((lenLong ushr shift) and 0xFFL).toInt())
                    }
                }
            }
            if (len > 0) output.write(payload)
            output.flush()
        }
    }

    private fun readWsFrame(input: InputStream): WsFrame? {
        val b0 = input.read()
        if (b0 < 0) return null
        val b1 = input.read()
        if (b1 < 0) return null
        val opcode = b0 and 0x0F
        val masked = (b1 and 0x80) != 0
        var length = (b1 and 0x7F).toLong()
        if (length == 126L) {
            val hi = input.read()
            val lo = input.read()
            if (hi < 0 || lo < 0) return null
            length = ((hi shl 8) or lo).toLong()
        } else if (length == 127L) {
            var acc = 0L
            repeat(8) {
                val b = input.read()
                if (b < 0) return null
                acc = (acc shl 8) or b.toLong()
            }
            length = acc
        }
        if (length < 0 || length > MAX_WS_PAYLOAD_BYTES) return null

        val maskKey = if (masked) {
            ByteArray(4).also { readFully(input, it) }
        } else {
            null
        }
        val payload = ByteArray(length.toInt())
        if (payload.isNotEmpty()) readFully(input, payload)
        if (maskKey != null) {
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor maskKey[i and 3].toInt()).toByte()
            }
        }
        return WsFrame(opcode = opcode, payload = payload)
    }

    private fun readLineAscii(input: InputStream, maxBytes: Int): String? {
        val baos = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b < 0) {
                return if (baos.size() == 0) null else baos.toString("ISO-8859-1")
            }
            if (b == '\n'.code) {
                val arr = baos.toByteArray()
                val end = if (arr.isNotEmpty() && prev == '\r'.code) arr.size - 1 else arr.size
                return String(arr, 0, end, Charsets.ISO_8859_1)
            }
            if (baos.size() >= maxBytes) return null
            baos.write(b)
            prev = b
        }
    }

    private fun readFully(input: InputStream, dest: ByteArray) {
        var offset = 0
        while (offset < dest.size) {
            val r = input.read(dest, offset, dest.size - offset)
            if (r < 0) throw EOFException("Unexpected end of stream")
            offset += r
        }
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in query.split('&')) {
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val k = URLDecoder.decode(pair.substring(0, eq), "UTF-8")
                val v = URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
                out[k] = v
            }
        }
        return out
    }

    private fun isAuthorized(request: HttpRequest): Boolean {
        val expected = activeToken
        if (expected.isBlank()) return false
        val header = request.headers["authorization"]
        val bearerToken = if (header != null && header.startsWith("Bearer ", ignoreCase = true)) {
            header.substring(7).trim()
        } else {
            null
        }
        val queryToken = request.queryParams["token"]?.trim()
        val provided = bearerToken ?: queryToken ?: return false
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            provided.toByteArray(Charsets.UTF_8),
        )
    }

    private fun closeQuietly(closeable: AutoCloseable?) {
        try {
            closeable?.close()
        } catch (_: Throwable) {
        }
    }

    private data class HttpRequest(
        val method: String,
        val path: String,
        val queryParams: Map<String, String>,
        val headers: Map<String, String>,
    )

    private class WsFrame(val opcode: Int, val payload: ByteArray)

    companion object {
        const val LOOPBACK_HOST = "127.0.0.1"
        private const val WS_MAGIC_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private const val MAX_LINE_BYTES = 4096
        private const val MAX_HEADERS = 64
        private const val MAX_BODY_BYTES = 64 * 1024
        private const val MAX_WS_PAYLOAD_BYTES = 64 * 1024
    }
}
