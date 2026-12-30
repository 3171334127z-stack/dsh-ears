package com.dsh.ears.bridge

import com.dsh.ears.context.ContextStore
import com.dsh.ears.context.ControlResponse
import com.dsh.ears.state.ListeningState
import com.dsh.ears.state.ListeningStateMachine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.security.MessageDigest
import java.util.Base64

class LocalBridgeServerTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun httpEndpointsEnforceAuthAndReturnExactModuleCContract() {
        val store = ContextStore(clock = { 1735536000000L })
        val sm = ListeningStateMachine(clock = { 1735536000000L })
        sm.transitionTo(ListeningState.REQUESTING_CONSENT)
        sm.transitionTo(ListeningState.LISTENING)
        store.updateState(ListeningState.LISTENING)
        store.appendFinal(id = "t1", text = "测试第一句", detectedLanguage = "zh", timestampMs = 1735536000100L)
        store.appendFinal(id = "t2", text = "Hello DSH", detectedLanguage = "en", timestampMs = 1735536000200L)

        var lastControl = ""
        val server = LocalBridgeServer(
            contextStore = store,
            stateMachine = sm,
            onControlAction = { action ->
                lastControl = action
                ControlResponse(ok = action == "pause", status = "PAUSED", message = "ok:$action")
            },
        )
        server.start(port = 0, token = "secret-token-123")
        try {
            val port = server.boundPort
            assertTrue(server.status.value.isRunning)

            // /health is unauthenticated
            val health = httpRequest("GET", "http://127.0.0.1:$port/health", null)
            assertEquals(200, health.first)
            val healthObj = json.parseToJsonElement(health.second).jsonObject
            assertEquals("true", healthObj["ok"]!!.jsonPrimitive.content)
            assertEquals("LISTENING", healthObj["status"]!!.jsonPrimitive.content)

            // /context rejects missing or bad token
            assertEquals(401, httpRequest("GET", "http://127.0.0.1:$port/context", null).first)
            assertEquals(401, httpRequest("GET", "http://127.0.0.1:$port/context", "wrong").first)

            // /context returns exact Module C JSON with valid Bearer token
            val ctxResp = httpRequest("GET", "http://127.0.0.1:$port/context", "secret-token-123")
            assertEquals(200, ctxResp.first)
            val ctxObj = json.parseToJsonElement(ctxResp.second).jsonObject
            assertEquals("LISTENING", ctxObj["listening_status"]!!.jsonPrimitive.content)
            assertEquals("SILENT_PASSIVE", ctxObj["notification_policy"]!!.jsonPrimitive.content)
            assertEquals(2, ctxObj["conversation_context"]!!.jsonArray.size)

            // /transcripts respects limit query param
            val trResp = httpRequest("GET", "http://127.0.0.1:$port/transcripts?limit=1", "secret-token-123")
            assertEquals(200, trResp.first)
            val trArr = json.parseToJsonElement(trResp.second).jsonArray
            assertEquals(1, trArr.size)
            assertEquals("t2", trArr[0].jsonObject["id"]!!.jsonPrimitive.content)

            // POST /control/pause returns 200; /control/resume returns 409 per mock handler
            val pauseResp = httpRequest("POST", "http://127.0.0.1:$port/control/pause", "secret-token-123")
            assertEquals(200, pauseResp.first)
            assertEquals("pause", lastControl)
            val resumeResp = httpRequest("POST", "http://127.0.0.1:$port/control/resume", "secret-token-123")
            assertEquals(409, resumeResp.first)
        } finally {
            server.stop()
        }
    }

    @Test
    fun webSocketHandshakeStreamsInitialSnapshotAndLiveEvents() {
        val store = ContextStore(clock = { 1735536000000L })
        val sm = ListeningStateMachine(clock = { 1735536000000L })
        val server = LocalBridgeServer(
            contextStore = store,
            stateMachine = sm,
            onControlAction = { ControlResponse(false, "IDLE", "noop") },
        )
        server.start(port = 0, token = "ws-token")
        try {
            val port = server.boundPort
            Socket("127.0.0.1", port).use { socket ->
                socket.soTimeout = 5_000
                val clientKey = "dGhlIHNhbXBsZSBub25jZQ=="
                val expectedAccept = Base64.getEncoder().encodeToString(
                    MessageDigest.getInstance("SHA-1")
                        .digest((clientKey + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray())
                )
                val out: OutputStream = socket.getOutputStream()
                val req = "GET /ws?token=ws-token HTTP/1.1\r\n" +
                    "Host: 127.0.0.1:$port\r\n" +
                    "Upgrade: websocket\r\n" +
                    "Connection: Upgrade\r\n" +
                    "Sec-WebSocket-Key: $clientKey\r\n" +
                    "Sec-WebSocket-Version: 13\r\n\r\n"
                out.write(req.toByteArray(Charsets.ISO_8859_1))
                out.flush()

                val input = BufferedInputStream(socket.getInputStream())
                val headerBuf = ByteArrayOutputStream()
                while (true) {
                    val b = input.read()
                    assertTrue("Unexpected EOF reading WS handshake", b >= 0)
                    headerBuf.write(b)
                    val s = headerBuf.toString("ISO-8859-1")
                    if (s.endsWith("\r\n\r\n")) {
                        assertTrue(s.startsWith("HTTP/1.1 101"))
                        assertTrue(s.contains("Sec-WebSocket-Accept: $expectedAccept"))
                        break
                    }
                }

                // Read initial snapshot frame
                val snapshotJson = readWsTextFrame(input)
                val snapEvt = json.parseToJsonElement(snapshotJson).jsonObject
                assertEquals("snapshot", snapEvt["type"]!!.jsonPrimitive.content)

                // Emit live final event and verify client receives it
                store.appendFinal(id = "ws-1", text = "实时推送测试", detectedLanguage = "zh", timestampMs = 1735536000500L)
                val liveJson = readWsTextFrame(input)
                val liveEvt = json.parseToJsonElement(liveJson).jsonObject
                assertEquals("final", liveEvt["type"]!!.jsonPrimitive.content)
                assertEquals("实时推送测试", liveEvt["entry"]!!.jsonObject["text"]!!.jsonPrimitive.content)

                // Send masked close frame cleanly
                out.write(byteArrayOf(0x88.toByte(), 0x80.toByte(), 0, 0, 0, 0))
                out.flush()
            }
        } finally {
            server.stop()
        }
    }

    private fun httpRequest(method: String, url: String, token: String?): Pair<Int, String> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 3_000
            readTimeout = 3_000
            if (token != null) {
                setRequestProperty("Authorization", "Bearer $token")
            }
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            code to body
        } finally {
            conn.disconnect()
        }
    }

    private fun readWsTextFrame(input: BufferedInputStream): String {
        val b0 = input.read()
        val b1 = input.read()
        assertEquals(0x81, b0) // FIN + text frame
        var len = b1 and 0x7F
        if (len == 126) {
            len = (input.read() shl 8) or input.read()
        }
        val data = ByteArray(len)
        var off = 0
        while (off < len) {
            val r = input.read(data, off, len - off)
            assertTrue("Unexpected EOF reading WS frame", r > 0)
            off += r
        }
        return String(data, Charsets.UTF_8)
    }
}
