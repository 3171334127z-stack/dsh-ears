package com.dsh.ears.asr

enum class AsrEngineType(val displayName: String) {
    STREAMING_ZIPFORMER("流式 Zipformer（中/英）"),
    OFFLINE_SENSE_VOICE("多语种 SenseVoice（中/英/日）"),
}

sealed interface AsrEvent {
    data class VadState(
        val isSpeech: Boolean,
        val probability: Float,
        val timestampMs: Long,
    ) : AsrEvent

    data class Partial(
        val text: String,
        val language: String,
        val timestampMs: Long,
        val speechProb: Float = 0f,
    ) : AsrEvent

    data class Final(
        val text: String,
        val language: String,
        val timestampMs: Long,
        val startMs: Long,
        val endMs: Long,
        val speechProb: Float = 0f,
        val mergedWithPrevious: Boolean = false,
    ) : AsrEvent
}

interface AsrEngine {
    val engineType: AsrEngineType
    val modelId: String

    fun initialize()
    fun processChunk(samples: FloatArray, sampleRate: Int, timestampMs: Long): List<AsrEvent>
    fun flush(timestampMs: Long = System.currentTimeMillis()): List<AsrEvent>
    fun setLanguage(language: String)
    fun reset()
    fun release()
}
