package com.dsh.ears

import android.app.Application
import com.dsh.ears.asr.ModelManager
import com.dsh.ears.bridge.LocalBridgeServer
import com.dsh.ears.context.ContextStore
import com.dsh.ears.context.ControlResponse
import com.dsh.ears.data.db.DshEarsDatabase
import com.dsh.ears.data.prefs.AppPreferences
import com.dsh.ears.service.AudioCaptureService
import com.dsh.ears.state.ListeningState
import com.dsh.ears.state.ListeningStateMachine
import com.dsh.ears.util.CrashReporter
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class DshEarsApp : Application() {
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        CrashReporter.record(throwable, contextTag = "appScope coroutine")
    }

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)

    lateinit var stateMachine: ListeningStateMachine
        private set
    lateinit var contextStore: ContextStore
        private set
    lateinit var database: DshEarsDatabase
        private set
    lateinit var preferences: AppPreferences
        private set
    lateinit var modelManager: ModelManager
        private set
    lateinit var bridgeServer: LocalBridgeServer
        private set

    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)

        stateMachine = ListeningStateMachine()
        contextStore = ContextStore()
        database = DshEarsDatabase.getInstance(this)
        preferences = AppPreferences(this)
        modelManager = ModelManager(this)
        bridgeServer = LocalBridgeServer(
            contextStore = contextStore,
            stateMachine = stateMachine,
            onControlAction = ::handleBridgeControl,
        )

        // Move Silero VAD digest check & local model directory scanning completely off main thread
        appScope.launch {
            try {
                modelManager.refreshAllStates()
            } catch (t: Throwable) {
                CrashReporter.record(t, contextTag = "ModelManager.refreshAllStates")
            }
        }

        // Start zero-dependency 127.0.0.1 loopback bridge safely on IO dispatcher
        appScope.launch {
            try {
                val initialToken = preferences.ensureBridgeToken()
                bridgeServer.updateToken(initialToken)
                var lastEnabled = false
                var lastPort = -1
                preferences.settings
                    .map { Triple(it.bridgeEnabled, it.bridgePort, it.bridgeToken) }
                    .distinctUntilChanged()
                    .collect { (enabled, port, storedToken) ->
                        val effectiveToken = storedToken.ifBlank { preferences.ensureBridgeToken() }
                        bridgeServer.updateToken(effectiveToken)
                        if (enabled != lastEnabled || (enabled && port != lastPort)) {
                            lastEnabled = enabled
                            lastPort = port
                            if (enabled) {
                                bridgeServer.start(port, effectiveToken)
                            } else {
                                bridgeServer.stop()
                            }
                        }
                    }
            } catch (t: Throwable) {
                CrashReporter.record(t, contextTag = "LocalBridgeServer startup")
            }
        }
    }

    private fun handleBridgeControl(action: String): ControlResponse {
        val current = stateMachine.current
        return when (action) {
            "pause" -> {
                if (current == ListeningState.LISTENING) {
                    startService(AudioCaptureService.controlIntent(this, AudioCaptureService.ACTION_PAUSE))
                    ControlResponse(true, "PAUSED", "已请求暂停监听")
                } else {
                    ControlResponse(false, current.toContextStatus(), "当前状态不支持暂停")
                }
            }
            "resume" -> {
                if (current == ListeningState.PAUSED) {
                    startService(AudioCaptureService.controlIntent(this, AudioCaptureService.ACTION_RESUME))
                    ControlResponse(true, "LISTENING", "已请求恢复监听")
                } else {
                    ControlResponse(false, current.toContextStatus(), "无法在未授权状态下静默启动，请先在应用内完成系统授权")
                }
            }
            "stop" -> {
                if (current == ListeningState.LISTENING || current == ListeningState.PAUSED) {
                    startService(AudioCaptureService.controlIntent(this, AudioCaptureService.ACTION_STOP))
                    ControlResponse(true, "IDLE", "已请求停止监听")
                } else {
                    ControlResponse(false, current.toContextStatus(), "当前未在监听中")
                }
            }
            else -> ControlResponse(false, current.toContextStatus(), "未知指令：$action")
        }
    }

    override fun onTerminate() {
        bridgeServer.stop()
        super.onTerminate()
    }
}
