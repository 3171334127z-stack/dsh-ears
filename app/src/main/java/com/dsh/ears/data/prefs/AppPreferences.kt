package com.dsh.ears.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.SecureRandom
import java.util.Base64

private val Context.dshDataStore: DataStore<Preferences> by preferencesDataStore(name = "dsh_ears_prefs")

data class EarsSettings(
    val selectedModelId: String = "zipformer-small-bilingual-zh-en",
    val language: String = "auto",
    val saveHistory: Boolean = true,
    val bridgeEnabled: Boolean = true,
    val bridgePort: Int = 18765,
    val bridgeToken: String = "",
    val vadThreshold: Float = 0.50f,
    val minSpeechDurationMs: Int = 250,
    val maxContextEntries: Int = 50,
    val numThreads: Int = 2,
    val mergeWindowMs: Int = 1200,
)

class AppPreferences(private val context: Context) {
    private object Keys {
        val SELECTED_MODEL_ID = stringPreferencesKey("selected_model_id")
        val LANGUAGE = stringPreferencesKey("language")
        val SAVE_HISTORY = booleanPreferencesKey("save_history")
        val BRIDGE_ENABLED = booleanPreferencesKey("bridge_enabled")
        val BRIDGE_PORT = intPreferencesKey("bridge_port")
        val BRIDGE_TOKEN = stringPreferencesKey("bridge_token")
        val VAD_THRESHOLD = floatPreferencesKey("vad_threshold")
        val MIN_SPEECH_MS = intPreferencesKey("min_speech_ms")
        val MAX_CONTEXT_ENTRIES = intPreferencesKey("max_context_entries")
        val NUM_THREADS = intPreferencesKey("num_threads")
        val MERGE_WINDOW_MS = intPreferencesKey("merge_window_ms")
    }

    val settings: Flow<EarsSettings> = context.dshDataStore.data.map { prefs ->
        EarsSettings(
            selectedModelId = prefs[Keys.SELECTED_MODEL_ID] ?: "zipformer-small-bilingual-zh-en",
            language = prefs[Keys.LANGUAGE] ?: "auto",
            saveHistory = prefs[Keys.SAVE_HISTORY] ?: true,
            bridgeEnabled = prefs[Keys.BRIDGE_ENABLED] ?: true,
            bridgePort = (prefs[Keys.BRIDGE_PORT] ?: 18765).coerceIn(1024, 65535),
            bridgeToken = prefs[Keys.BRIDGE_TOKEN] ?: "",
            vadThreshold = (prefs[Keys.VAD_THRESHOLD] ?: 0.50f).coerceIn(0.25f, 0.90f),
            minSpeechDurationMs = (prefs[Keys.MIN_SPEECH_MS] ?: 250).coerceIn(100, 1500),
            maxContextEntries = (prefs[Keys.MAX_CONTEXT_ENTRIES] ?: 50).coerceIn(10, 200),
            numThreads = (prefs[Keys.NUM_THREADS] ?: 2).coerceIn(1, 6),
            mergeWindowMs = (prefs[Keys.MERGE_WINDOW_MS] ?: 1200).coerceIn(300, 4000),
        )
    }

    suspend fun ensureBridgeToken(): String {
        val current = context.dshDataStore.data.first()[Keys.BRIDGE_TOKEN]
        if (!current.isNullOrBlank()) return current
        val token = generateSecureToken()
        context.dshDataStore.edit { it[Keys.BRIDGE_TOKEN] = token }
        return token
    }

    suspend fun regenerateBridgeToken(): String {
        val token = generateSecureToken()
        context.dshDataStore.edit { it[Keys.BRIDGE_TOKEN] = token }
        return token
    }

    suspend fun setSelectedModelId(modelId: String) {
        context.dshDataStore.edit { it[Keys.SELECTED_MODEL_ID] = modelId }
    }

    suspend fun setLanguage(language: String) {
        context.dshDataStore.edit { it[Keys.LANGUAGE] = language }
    }

    suspend fun setSaveHistory(enabled: Boolean) {
        context.dshDataStore.edit { it[Keys.SAVE_HISTORY] = enabled }
    }

    suspend fun setBridgeEnabled(enabled: Boolean) {
        context.dshDataStore.edit { it[Keys.BRIDGE_ENABLED] = enabled }
    }

    suspend fun setBridgePort(port: Int) {
        context.dshDataStore.edit { it[Keys.BRIDGE_PORT] = port.coerceIn(1024, 65535) }
    }

    suspend fun setVadThreshold(threshold: Float) {
        context.dshDataStore.edit { it[Keys.VAD_THRESHOLD] = threshold.coerceIn(0.25f, 0.90f) }
    }

    suspend fun setNumThreads(threads: Int) {
        context.dshDataStore.edit { it[Keys.NUM_THREADS] = threads.coerceIn(1, 6) }
    }

    private fun generateSecureToken(): String {
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}
