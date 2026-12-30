package com.dsh.ears.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.dsh.ears.DshEarsApp
import com.dsh.ears.MainActivity
import com.dsh.ears.R
import com.dsh.ears.asr.AsrEngine
import com.dsh.ears.asr.AsrEngineFactory
import com.dsh.ears.asr.AsrEvent
import com.dsh.ears.asr.ModelCatalog
import com.dsh.ears.audio.AudioCapturePipeline
import com.dsh.ears.audio.AudioLevelSnapshot
import com.dsh.ears.data.db.TranscriptEntity
import com.dsh.ears.state.ListeningState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID

data class LiveTelemetry(
    val audioLevel: AudioLevelSnapshot = AudioLevelSnapshot(),
    val isSpeechDetected: Boolean = false,
    val vadProbability: Float = 0f,
    val activeModelId: String = "",
    val activeEngineName: String = "",
    val droppedSamples: Long = 0L,
)

/**
 * Android 14-16 compliant MediaProjection Foreground Service.
 *
 * Critical startup invariant:
 * 1. Service.onStartCommand() SYNCHRONOUSLY calls ServiceCompat.startForeground(...)
 *    with FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION BEFORE calling getMediaProjection().
 * 2. Registers MediaProjection.Callback and tears down immediately inside onStop().
 * 3. PAUSE keeps MediaProjection alive (never calls stop()); only STOP releases it.
 */
class AudioCaptureService : LifecycleService() {

    private var mediaProjection: MediaProjection? = null
    private var capturePipeline: AudioCapturePipeline? = null
    private var asrEngine: AsrEngine? = null
    private var lastFinalTranscriptId: String? = null
    private var currentSaveHistory: Boolean = true
    private var currentEngineId: String = ""
    private var lastTelemetryUpdateMs: Long = 0L

    private val app: DshEarsApp
        get() = application as DshEarsApp

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            // Invoked immediately when user taps status-bar stop pill or system revokes consent
            teardownAndStop(reason = "系统已终止音频捕获授权")
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val action = intent?.action ?: return START_NOT_STICKY

        when (action) {
            ACTION_START -> {
                // MUST call startForeground synchronously BEFORE calling getMediaProjection() on Android 14-16!
                promoteToForeground(buildNotification(paused = false))

                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Int.MIN_VALUE)
                val dataIntent = getResultDataIntent(intent)
                if (resultCode == Int.MIN_VALUE || dataIntent == null) {
                    failAndStop("未收到有效的系统捕获授权凭据")
                    return START_NOT_STICKY
                }
                startCaptureSession(resultCode, dataIntent)
            }

            ACTION_PAUSE -> {
                if (app.stateMachine.tryTransitionTo(ListeningState.PAUSED)) {
                    capturePipeline?.pause()
                    lifecycleScope.launch(Dispatchers.Default) {
                        val flushed = asrEngine?.flush() ?: emptyList()
                        handleAsrEvents(flushed)
                    }
                    app.contextStore.updateState(ListeningState.PAUSED, "已暂停消费音频帧")
                    updateNotification(paused = true)
                }
            }

            ACTION_RESUME -> {
                if (app.stateMachine.tryTransitionTo(ListeningState.LISTENING)) {
                    capturePipeline?.resume()
                    app.contextStore.updateState(ListeningState.LISTENING, "已恢复监听")
                    updateNotification(paused = false)
                }
            }

            ACTION_STOP -> {
                teardownAndStop(reason = null)
            }
        }
        return START_NOT_STICKY
    }

    private fun startCaptureSession(resultCode: Int, dataIntent: Intent) {
        if (mediaProjection != null) {
            // Already running; avoid leaking duplicate projections
            return
        }
        val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = try {
            projectionManager.getMediaProjection(resultCode, dataIntent)
        } catch (e: Exception) {
            failAndStop("无法创建 MediaProjection 会话：${e.message}")
            return
        }
        if (projection == null) {
            failAndStop("MediaProjection 返回空，请重新授权")
            return
        }

        mediaProjection = projection
        projection.registerCallback(projectionCallback, Handler(Looper.getMainLooper()))

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val settings = app.preferences.settings.first()
                currentSaveHistory = settings.saveHistory

                val spec = ModelCatalog.findById(settings.selectedModelId)
                    ?: throw IllegalStateException("未找到所选模型配置：${settings.selectedModelId}")
                val resolvedFiles = app.modelManager.getResolvedFiles(spec.id)
                    ?: throw IllegalStateException("模型「${spec.displayName}」尚未安装，请先在「模型」页下载或导入")

                currentEngineId = spec.id
                val engine = AsrEngineFactory.create(applicationContext, spec, resolvedFiles, settings)
                engine.initialize()
                asrEngine = engine

                app.contextStore.setMaxEntries(settings.maxContextEntries)
                app.contextStore.startNewSession(settings.language)
                lastFinalTranscriptId = null

                val pipeline = AudioCapturePipeline(
                    sampleRate = AudioCapturePipeline.SAMPLE_RATE,
                    onAudioChunk = { samples, ts ->
                        val events = asrEngine?.processChunk(
                            samples,
                            AudioCapturePipeline.SAMPLE_RATE,
                            ts,
                        ) ?: emptyList()
                        handleAsrEvents(events)
                        publishAudioTelemetry(ts)
                    },
                    onError = { err ->
                        failAndStop("音频捕获异常：${err.message ?: err.javaClass.simpleName}")
                    },
                )
                capturePipeline = pipeline
                pipeline.start(projection)

                _telemetry.value = _telemetry.value.copy(
                    activeModelId = spec.id,
                    activeEngineName = spec.engineType.displayName,
                )

                app.stateMachine.tryTransitionTo(ListeningState.LISTENING)
                app.contextStore.updateState(ListeningState.LISTENING, "系统音频监听已启动")
            } catch (e: Exception) {
                failAndStop(e.message ?: "启动识别引擎失败")
            }
        }
    }

    private fun handleAsrEvents(events: List<AsrEvent>) {
        if (events.isEmpty()) return
        for (evt in events) {
            when (evt) {
                is AsrEvent.VadState -> {
                    _telemetry.value = _telemetry.value.copy(
                        isSpeechDetected = evt.isSpeech,
                        vadProbability = evt.probability,
                    )
                }

                is AsrEvent.Partial -> {
                    app.contextStore.updatePartial(
                        text = evt.text,
                        detectedLanguage = evt.language,
                        timestampMs = evt.timestampMs,
                    )
                }

                is AsrEvent.Final -> {
                    val savedEntry = if (evt.mergedWithPrevious && lastFinalTranscriptId != null) {
                        app.contextStore.replaceLastFinal(
                            updatedText = evt.text,
                            detectedLanguage = evt.language,
                            timestampMs = evt.timestampMs,
                        )
                    } else {
                        val newId = UUID.randomUUID().toString()
                        lastFinalTranscriptId = newId
                        app.contextStore.appendFinal(
                            id = newId,
                            text = evt.text,
                            detectedLanguage = evt.language,
                            timestampMs = evt.timestampMs,
                        )
                    }
                    if (currentSaveHistory && savedEntry != null) {
                        val entity = TranscriptEntity(
                            id = savedEntry.id,
                            sessionId = app.contextStore.currentSessionId(),
                            speaker = savedEntry.speaker,
                            text = savedEntry.text,
                            language = evt.language,
                            timestamp = savedEntry.timestamp,
                            startMs = evt.startMs,
                            endMs = evt.endMs,
                            engineId = currentEngineId,
                            speechProb = evt.speechProb,
                        )
                        lifecycleScope.launch(Dispatchers.IO) {
                            app.database.transcriptDao().upsert(entity)
                        }
                    }
                }
            }
        }
    }

    private fun publishAudioTelemetry(timestampMs: Long) {
        if (timestampMs - lastTelemetryUpdateMs < 90L) return
        lastTelemetryUpdateMs = timestampMs
        val pipe = capturePipeline ?: return
        _telemetry.value = _telemetry.value.copy(
            audioLevel = pipe.audioLevel.value,
            droppedSamples = pipe.droppedSamples,
        )
    }

    private fun failAndStop(reason: String) {
        releaseResources()
        app.stateMachine.fail(reason)
        app.contextStore.updateState(ListeningState.ERROR, reason)
        _telemetry.value = LiveTelemetry()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun teardownAndStop(reason: String?) {
        app.stateMachine.tryTransitionTo(ListeningState.STOPPING)
        releaseResources()
        if (app.stateMachine.current != ListeningState.IDLE) {
            app.stateMachine.tryTransitionTo(ListeningState.IDLE)
        }
        app.contextStore.updateState(ListeningState.IDLE, reason ?: "已停止监听")
        _telemetry.value = LiveTelemetry()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun releaseResources() {
        val pipe = capturePipeline
        capturePipeline = null
        pipe?.stop()

        val engine = asrEngine
        asrEngine = null
        try {
            engine?.release()
        } catch (_: Exception) {
        }

        val projection = mediaProjection
        mediaProjection = null
        if (projection != null) {
            try {
                projection.unregisterCallback(projectionCallback)
            } catch (_: Exception) {
            }
            try {
                projection.stop()
            } catch (_: Exception) {
            }
        }
    }

    override fun onDestroy() {
        releaseResources()
        if (app.stateMachine.current == ListeningState.LISTENING ||
            app.stateMachine.current == ListeningState.PAUSED ||
            app.stateMachine.current == ListeningState.STOPPING
        ) {
            app.stateMachine.tryTransitionTo(ListeningState.STOPPING)
            app.stateMachine.tryTransitionTo(ListeningState.IDLE)
            app.contextStore.updateState(ListeningState.IDLE, "服务已销毁")
        }
        _telemetry.value = LiveTelemetry()
        super.onDestroy()
    }

    private fun promoteToForeground(notification: Notification) {
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
    }

    private fun updateNotification(paused: Boolean) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(paused))
    }

    private fun buildNotification(paused: Boolean): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val toggleActionIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, AudioCaptureService::class.java).apply {
                action = if (paused) ACTION_RESUME else ACTION_PAUSE
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopActionIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, AudioCaptureService::class.java).apply {
                action = ACTION_STOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val statusText = if (paused) "已暂停（授权保持活跃，点击继续）" else "正在本地静默识别系统播放音频"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("DSH Ears")
            .setContentText(statusText)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(
                0,
                if (paused) "继续" else "暂停",
                toggleActionIntent,
            )
            .addAction(0, "停止", stopActionIntent)
            .build()
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun getResultDataIntent(intent: Intent): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }
    }

    companion object {
        const val ACTION_START = "com.dsh.ears.action.START"
        const val ACTION_PAUSE = "com.dsh.ears.action.PAUSE"
        const val ACTION_RESUME = "com.dsh.ears.action.RESUME"
        const val ACTION_STOP = "com.dsh.ears.action.STOP"

        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        private const val CHANNEL_ID = "dsh_ears_capture"
        private const val NOTIFICATION_ID = 1001

        private val _telemetry = MutableStateFlow(LiveTelemetry())
        val telemetry: StateFlow<LiveTelemetry> = _telemetry.asStateFlow()

        fun startIntent(context: Context, resultCode: Int, data: Intent): Intent {
            return Intent(context, AudioCaptureService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
        }

        fun controlIntent(context: Context, action: String): Intent {
            return Intent(context, AudioCaptureService::class.java).apply {
                this.action = action
            }
        }
    }
}
