package com.dsh.ears.context

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Exact Module C JSON schema for DSH Ears auditory context snapshot.
 */
@Serializable
data class AudioContextSnapshot(
    @SerialName("session_id")
    val sessionId: String,
    @SerialName("listening_status")
    val listeningStatus: String,
    @SerialName("language")
    val language: String,
    @SerialName("latest_transcript")
    val latestTranscript: String,
    @SerialName("latest_timestamp")
    val latestTimestamp: Long,
    @SerialName("rolling_summary")
    val rollingSummary: String,
    @SerialName("notification_policy")
    val notificationPolicy: String = "SILENT_PASSIVE",
    @SerialName("conversation_context")
    val conversationContext: List<ConversationEntry> = emptyList(),
)

@Serializable
data class ConversationEntry(
    @SerialName("id")
    val id: String,
    @SerialName("speaker")
    val speaker: String = "system_audio",
    @SerialName("text")
    val text: String,
    @SerialName("timestamp")
    val timestamp: Long,
    @SerialName("is_final")
    val isFinal: Boolean,
)

@Serializable
data class BridgeEvent(
    @SerialName("type")
    val type: String,
    @SerialName("timestamp")
    val timestamp: Long,
    @SerialName("snapshot")
    val snapshot: AudioContextSnapshot? = null,
    @SerialName("entry")
    val entry: ConversationEntry? = null,
    @SerialName("language")
    val language: String? = null,
    @SerialName("status")
    val status: String? = null,
    @SerialName("message")
    val message: String? = null,
)

@Serializable
data class HealthResponse(
    val ok: Boolean = true,
    val app: String = "DSH Ears",
    val version: String = "1.0.0",
    val status: String,
)

@Serializable
data class ControlResponse(
    val ok: Boolean,
    val status: String,
    val message: String,
)
