package com.dsh.ears.context

import com.dsh.ears.state.ListeningState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Thread-safe sliding window context store implementing Module C.
 * Generates lightweight local extractive rolling summaries with zero cloud calls.
 */
class ContextStore(
    private val maxEntries: Int = 50,
    private val summaryMaxChars: Int = 240,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private val lock = Any()
    private var sessionId: String = UUID.randomUUID().toString()
    private var listeningStatus: String = ListeningState.IDLE.toContextStatus()
    private var language: String = "auto"
    private var latestTranscript: String = ""
    private var latestTimestamp: Long = clock()
    private var activePartial: ConversationEntry? = null
    private val finalEntries = ArrayDeque<ConversationEntry>()
    private var maxWindowSize = maxEntries.coerceIn(10, 200)

    private val _snapshot = MutableStateFlow(buildSnapshotLocked())
    val snapshot: StateFlow<AudioContextSnapshot> = _snapshot.asStateFlow()

    private val _events = MutableSharedFlow<BridgeEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<BridgeEvent> = _events.asSharedFlow()

    fun setMaxEntries(limit: Int) {
        synchronized(lock) {
            maxWindowSize = limit.coerceIn(10, 200)
            while (finalEntries.size > maxWindowSize) {
                finalEntries.removeFirst()
            }
            publishLocked(eventType = null)
        }
    }

    fun startNewSession(language: String = this.language) {
        synchronized(lock) {
            sessionId = UUID.randomUUID().toString()
            this.language = language
            latestTranscript = ""
            latestTimestamp = clock()
            activePartial = null
            finalEntries.clear()
            publishLocked(eventType = "session_started")
        }
    }

    fun updateState(state: ListeningState, message: String? = null) {
        synchronized(lock) {
            listeningStatus = state.toContextStatus()
            if (state != ListeningState.LISTENING) {
                activePartial = null
            }
            latestTimestamp = clock()
            val snap = publishLocked(eventType = null)
            _events.tryEmit(
                BridgeEvent(
                    type = "state",
                    timestamp = latestTimestamp,
                    status = listeningStatus,
                    message = message,
                    snapshot = snap,
                )
            )
        }
    }

    fun updateLanguage(language: String) {
        synchronized(lock) {
            this.language = language
            latestTimestamp = clock()
            publishLocked(eventType = "config")
        }
    }

    fun updatePartial(text: String, detectedLanguage: String?, timestampMs: Long = clock()) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        synchronized(lock) {
            if (!detectedLanguage.isNullOrBlank() && detectedLanguage != "auto") {
                language = detectedLanguage
            }
            val partialId = activePartial?.id ?: "partial-${UUID.randomUUID()}"
            val entry = ConversationEntry(
                id = partialId,
                speaker = "system_audio",
                text = cleaned,
                timestamp = timestampMs,
                isFinal = false,
            )
            activePartial = entry
            latestTranscript = cleaned
            latestTimestamp = timestampMs
            val snap = publishLocked(eventType = null)
            _events.tryEmit(
                BridgeEvent(
                    type = "partial",
                    timestamp = timestampMs,
                    entry = entry,
                    language = language,
                    snapshot = snap,
                )
            )
        }
    }

    fun appendFinal(
        id: String = UUID.randomUUID().toString(),
        text: String,
        detectedLanguage: String?,
        timestampMs: Long = clock(),
    ): ConversationEntry? {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return null
        synchronized(lock) {
            if (!detectedLanguage.isNullOrBlank() && detectedLanguage != "auto") {
                language = detectedLanguage
            }
            activePartial = null
            val entry = ConversationEntry(
                id = id,
                speaker = "system_audio",
                text = cleaned,
                timestamp = timestampMs,
                isFinal = true,
            )
            finalEntries.addLast(entry)
            while (finalEntries.size > maxWindowSize) {
                finalEntries.removeFirst()
            }
            latestTranscript = cleaned
            latestTimestamp = timestampMs
            val snap = publishLocked(eventType = null)
            _events.tryEmit(
                BridgeEvent(
                    type = "final",
                    timestamp = timestampMs,
                    entry = entry,
                    language = language,
                    snapshot = snap,
                )
            )
            return entry
        }
    }

    /** Replaces the most recent finalized entry when post-processing merges short fragments. */
    fun replaceLastFinal(
        updatedText: String,
        detectedLanguage: String?,
        timestampMs: Long = clock(),
    ): ConversationEntry? {
        val cleaned = updatedText.trim()
        if (cleaned.isEmpty()) return null
        synchronized(lock) {
            val prev = finalEntries.removeLastOrNull()
                ?: return appendFinal(
                    text = cleaned,
                    detectedLanguage = detectedLanguage,
                    timestampMs = timestampMs,
                )
            if (!detectedLanguage.isNullOrBlank() && detectedLanguage != "auto") {
                language = detectedLanguage
            }
            activePartial = null
            val merged = prev.copy(text = cleaned, timestamp = timestampMs, isFinal = true)
            finalEntries.addLast(merged)
            latestTranscript = cleaned
            latestTimestamp = timestampMs
            val snap = publishLocked(eventType = null)
            _events.tryEmit(
                BridgeEvent(
                    type = "final_merged",
                    timestamp = timestampMs,
                    entry = merged,
                    language = language,
                    snapshot = snap,
                )
            )
            return merged
        }
    }

    fun clearContext() {
        synchronized(lock) {
            finalEntries.clear()
            activePartial = null
            latestTranscript = ""
            latestTimestamp = clock()
            publishLocked(eventType = "cleared")
        }
    }

    fun currentSessionId(): String = synchronized(lock) { sessionId }

    fun recentFinalEntries(limit: Int = 50): List<ConversationEntry> = synchronized(lock) {
        finalEntries.takeLast(limit.coerceIn(1, 200))
    }

    private fun publishLocked(eventType: String?): AudioContextSnapshot {
        val snap = buildSnapshotLocked()
        _snapshot.value = snap
        if (eventType != null) {
            _events.tryEmit(
                BridgeEvent(
                    type = eventType,
                    timestamp = snap.latestTimestamp,
                    status = snap.listeningStatus,
                    language = snap.language,
                    snapshot = snap,
                )
            )
        }
        return snap
    }

    private fun buildSnapshotLocked(): AudioContextSnapshot {
        val combined = buildList(finalEntries.size + 1) {
            addAll(finalEntries)
            activePartial?.let { add(it) }
        }
        return AudioContextSnapshot(
            sessionId = sessionId,
            listeningStatus = listeningStatus,
            language = language,
            latestTranscript = latestTranscript,
            latestTimestamp = latestTimestamp,
            rollingSummary = buildRollingSummary(finalEntries, summaryMaxChars),
            notificationPolicy = "SILENT_PASSIVE",
            conversationContext = combined,
        )
    }

    private fun buildRollingSummary(entries: Collection<ConversationEntry>, maxChars: Int): String {
        if (entries.isEmpty()) return ""
        val selected = mutableListOf<String>()
        var totalLen = 0
        for (entry in entries.reversed()) {
            val snippet = entry.text.trim()
            if (snippet.isEmpty()) continue
            val cost = snippet.length + if (selected.isEmpty()) 0 else 3
            if (totalLen + cost > maxChars && selected.isNotEmpty()) break
            selected.add(snippet)
            totalLen += cost
        }
        val joined = selected.asReversed().joinToString(" / ")
        return if (joined.length > maxChars) {
            joined.take((maxChars - 1).coerceAtLeast(1)) + "…"
        } else {
            joined
        }
    }
}
