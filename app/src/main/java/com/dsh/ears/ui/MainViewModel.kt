package com.dsh.ears.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dsh.ears.DshEarsApp
import com.dsh.ears.asr.ModelCatalog
import com.dsh.ears.asr.ModelInstallState
import com.dsh.ears.asr.ModelSpec
import com.dsh.ears.bridge.BridgeStatus
import com.dsh.ears.context.AudioContextSnapshot
import com.dsh.ears.data.db.TranscriptEntity
import com.dsh.ears.data.prefs.EarsSettings
import com.dsh.ears.service.AudioCaptureService
import com.dsh.ears.service.LiveTelemetry
import com.dsh.ears.state.ListeningState
import com.dsh.ears.state.ListeningStatusSnapshot
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app: DshEarsApp = application as DshEarsApp
    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    val listeningStatus: StateFlow<ListeningStatusSnapshot> = app.stateMachine.status
    val contextSnapshot: StateFlow<AudioContextSnapshot> = app.contextStore.snapshot
    val telemetry: StateFlow<LiveTelemetry> = AudioCaptureService.telemetry
    val modelStates: StateFlow<Map<String, ModelInstallState>> = app.modelManager.states
    val vadReady: StateFlow<Boolean> = app.modelManager.vadReady
    val bridgeStatus: StateFlow<BridgeStatus> = app.bridgeServer.status

    val settings: StateFlow<EarsSettings> = app.preferences.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = EarsSettings(),
    )

    val historyEntries: StateFlow<List<TranscriptEntity>> = app.database.transcriptDao()
        .observeRecent(300)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList(),
        )

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _languageFilter = MutableStateFlow("all")
    val languageFilter: StateFlow<String> = _languageFilter.asStateFlow()

    private val _toastMessage = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastMessage: SharedFlow<String> = _toastMessage.asSharedFlow()

    fun setSearchQuery(q: String) {
        _searchQuery.value = q
    }

    fun setLanguageFilter(lang: String) {
        _languageFilter.value = lang
    }

    fun isSelectedModelReady(): Boolean = app.modelManager.isModelReady(settings.value.selectedModelId)

    fun selectedModelSpec(): ModelSpec? = ModelCatalog.findById(settings.value.selectedModelId)

    fun requestConsentTransition(): Boolean {
        return app.stateMachine.tryTransitionTo(ListeningState.REQUESTING_CONSENT)
    }

    fun cancelConsent() {
        app.stateMachine.tryTransitionTo(ListeningState.IDLE)
        app.contextStore.updateState(ListeningState.IDLE, "用户已取消捕获授权")
    }

    fun reportError(message: String) {
        app.stateMachine.fail(message)
        app.contextStore.updateState(ListeningState.ERROR, message)
    }

    fun resetFromError() {
        if (app.stateMachine.current == ListeningState.ERROR) {
            app.stateMachine.tryTransitionTo(ListeningState.IDLE)
            app.contextStore.updateState(ListeningState.IDLE, "已重置状态")
        }
    }

    fun downloadModel(spec: ModelSpec) {
        viewModelScope.launch {
            val result = app.modelManager.downloadAndInstall(spec)
            result.onSuccess {
                _toastMessage.tryEmit("模型「${spec.displayName}」下载并校验完成")
            }.onFailure { err ->
                _toastMessage.tryEmit("模型安装失败：${err.message ?: "未知错误"}")
            }
        }
    }

    fun importModel(spec: ModelSpec, treeUri: Uri) {
        viewModelScope.launch {
            val result = app.modelManager.importFromTreeUri(spec, treeUri)
            result.onSuccess {
                _toastMessage.tryEmit("已导入「${spec.displayName}」")
            }.onFailure { err ->
                _toastMessage.tryEmit("导入失败：${err.message ?: "未知错误"}")
            }
        }
    }

    fun deleteModel(spec: ModelSpec) {
        if (listeningStatus.value.state == ListeningState.LISTENING ||
            listeningStatus.value.state == ListeningState.PAUSED
        ) {
            if (telemetry.value.activeModelId == spec.id) {
                _toastMessage.tryEmit("请先停止监听再删除当前正在使用的模型")
                return
            }
        }
        app.modelManager.deleteModel(spec.id)
        _toastMessage.tryEmit("已删除「${spec.displayName}」")
    }

    fun selectModel(modelId: String) {
        viewModelScope.launch {
            app.preferences.setSelectedModelId(modelId)
            val spec = ModelCatalog.findById(modelId)
            _toastMessage.tryEmit("已切换默认模型：${spec?.displayName ?: modelId}")
        }
    }

    fun setLanguage(lang: String) {
        viewModelScope.launch {
            app.preferences.setLanguage(lang)
            app.contextStore.updateLanguage(lang)
        }
    }

    fun setSaveHistory(enabled: Boolean) {
        viewModelScope.launch { app.preferences.setSaveHistory(enabled) }
    }

    fun setBridgeEnabled(enabled: Boolean) {
        viewModelScope.launch { app.preferences.setBridgeEnabled(enabled) }
    }

    fun setBridgePort(port: Int) {
        viewModelScope.launch { app.preferences.setBridgePort(port) }
    }

    fun regenerateBridgeToken() {
        viewModelScope.launch {
            app.preferences.regenerateBridgeToken()
            _toastMessage.tryEmit("已重新生成 Local Bridge Token")
        }
    }

    fun setVadThreshold(value: Float) {
        viewModelScope.launch { app.preferences.setVadThreshold(value) }
    }

    fun setNumThreads(threads: Int) {
        viewModelScope.launch { app.preferences.setNumThreads(threads) }
    }

    fun clearSessionContext() {
        app.contextStore.clearContext()
        _toastMessage.tryEmit("已清空当前会话上下文")
    }

    fun deleteHistoryEntry(id: String) {
        viewModelScope.launch { app.database.transcriptDao().deleteById(id) }
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            app.database.transcriptDao().deleteAll()
            _toastMessage.tryEmit("已清空全部本地转写历史")
        }
    }

    fun formatContextJson(): String {
        return prettyJson.encodeToString(contextSnapshot.value)
    }

    fun notifyMessage(msg: String) {
        _toastMessage.tryEmit(msg)
    }
}
