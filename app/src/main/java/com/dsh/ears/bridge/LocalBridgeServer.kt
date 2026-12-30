package com.dsh.ears.bridge

import com.dsh.ears.context.BridgeEvent
import com.dsh.ears.context.ContextStore
import com.dsh.ears.context.ControlResponse
import com.dsh.ears.context.HealthResponse
import com.dsh.ears.state.ListeningState
import com.dsh.ears.state.ListeningStateMachine
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest

data class BridgeStatus(
    val isRunning: Boolean = false,
    val host: String = "127.0.0.1",
    val port: Int = 18765,
    val connectedClients: Int = 0,
    val lastError: String? = null,
)

/**
 * Lightweight embedded Ktor CIO HTTP + WebSocket bridge strictly bound to 127.0.0.1.
 * Allows local DSH clients on the same device to pull/subscribe to auditory context
 * without exposing transcripts to the LAN or internet.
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

    private var server: EmbeddedServer<*, *>? = null
    @Volatile
    private var activeToken: String = ""

    private val _status = MutableStateFlow(BridgeStatus())
    val status: StateFlow<BridgeStatus> = _status.asStateFlow()

    @Synchronized
    fun start(port: Int, token: String) {
        stop()
        activeToken = token
        try {
            val engine = embeddedServer(CIO, host = LOOPBACK_HOST, port = port) {
                install(ContentNegotiation) {
                    json(json)
                }
                install(WebSockets)

                routing {
                    // Minimal unauthenticated liveness probe (exposes zero transcript data)
                    get("/health") {
                        call.respond(
                            HealthResponse(
                                status = stateMachine.current.toContextStatus()
                            )
                        )
                    }

                    get("/context") {
                        if (!isAuthorized(call)) {
                            call.respond(
                                HttpStatusCode.Unauthorized,
                                mapOf("error" to "unauthorized")
                            )
                            return@get
                        }
                        call.respond(contextStore.snapshot.value)
                    }

                    get("/transcripts") {
                        if (!isAuthorized(call)) {
                            call.respond(
                                HttpStatusCode.Unauthorized,
                                mapOf("error" to "unauthorized")
                            )
                            return@get
                        }
                        val limit = call.request.queryParameters["limit"]?.toIntOrNull() ?: 50
                        call.respond(contextStore.recentFinalEntries(limit))
                    }

                    post("/control/pause") {
                        if (!isAuthorized(call)) {
                            call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "unauthorized"))
                            return@post
                        }
                        val result = onControlAction("pause")
                        call.respond(
                            if (result.ok) HttpStatusCode.OK else HttpStatusCode.Conflict,
                            result,
                        )
                    }

                    post("/control/resume") {
                        if (!isAuthorized(call)) {
                            call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "unauthorized"))
                            return@post
                        }
                        val result = onControlAction("resume")
                        call.respond(
                            if (result.ok) HttpStatusCode.OK else HttpStatusCode.Conflict,
                            result,
                        )
                    }

                    post("/control/stop") {
                        if (!isAuthorized(call)) {
                            call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "unauthorized"))
                            return@post
                        }
                        val result = onControlAction("stop")
                        call.respond(
                            if (result.ok) HttpStatusCode.OK else HttpStatusCode.Conflict,
                            result,
                        )
                    }

                    webSocket("/ws") {
                        if (!isAuthorized(call)) {
                            close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "unauthorized"))
                            return@webSocket
                        }
                        updateClientCount(+1)
                        try {
                            // Push initial snapshot immediately upon connect
                            val initEvent = BridgeEvent(
                                type = "snapshot",
                                timestamp = System.currentTimeMillis(),
                                snapshot = contextStore.snapshot.value,
                                status = stateMachine.current.toContextStatus(),
                            )
                            send(Frame.Text(json.encodeToString(initEvent)))

                            val emitterJob = launch {
                                contextStore.events.collect { evt ->
                                    send(Frame.Text(json.encodeToString(evt)))
                                }
                            }
                            try {
                                for (frame in incoming) {
                                    // Passive subscribe socket; ignore client text except ping/close
                                }
                            } finally {
                                emitterJob.cancel()
                            }
                        } finally {
                            updateClientCount(-1)
                        }
                    }
                }
            }
            engine.start(wait = false)
            server = engine
            _status.value = BridgeStatus(
                isRunning = true,
                host = LOOPBACK_HOST,
                port = port,
                connectedClients = 0,
                lastError = null,
            )
        } catch (e: Exception) {
            server = null
            _status.value = BridgeStatus(
                isRunning = false,
                host = LOOPBACK_HOST,
                port = port,
                connectedClients = 0,
                lastError = e.message ?: "Local Bridge 启动失败",
            )
        }
    }

    fun updateToken(token: String) {
        activeToken = token
    }

    @Synchronized
    fun stop() {
        try {
            server?.stop(gracePeriodMillis = 200, timeoutMillis = 500)
        } catch (_: Exception) {
        }
        server = null
        _status.value = _status.value.copy(isRunning = false, connectedClients = 0)
    }

    private fun updateClientCount(delta: Int) {
        val current = _status.value
        _status.value = current.copy(connectedClients = (current.connectedClients + delta).coerceAtLeast(0))
    }

    private fun isAuthorized(call: ApplicationCall): Boolean {
        val expected = activeToken
        if (expected.isBlank()) return false
        val header = call.request.headers[HttpHeaders.Authorization]
        val bearerToken = if (header != null && header.startsWith("Bearer ", ignoreCase = true)) {
            header.substring(7).trim()
        } else {
            null
        }
        val queryToken = call.request.queryParameters["token"]?.trim()
        val provided = bearerToken ?: queryToken ?: return false
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            provided.toByteArray(Charsets.UTF_8),
        )
    }

    companion object {
        const val LOOPBACK_HOST = "127.0.0.1"
    }
}
