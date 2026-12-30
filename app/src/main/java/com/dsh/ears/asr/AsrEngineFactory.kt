package com.dsh.ears.asr

import android.content.Context
import com.dsh.ears.data.prefs.EarsSettings

object AsrEngineFactory {
    fun create(
        context: Context,
        spec: ModelSpec,
        files: ResolvedModelFiles,
        settings: EarsSettings,
    ): AsrEngine {
        return when (spec.engineType) {
            AsrEngineType.STREAMING_ZIPFORMER -> SherpaStreamingAsrEngine(
                assetManager = context.assets,
                modelId = spec.id,
                files = files,
                vadThreshold = settings.vadThreshold,
                minSpeechDurationMs = settings.minSpeechDurationMs,
                numThreads = settings.numThreads,
                mergeWindowMs = settings.mergeWindowMs.toLong(),
                preferredLanguage = settings.language,
            )
            AsrEngineType.OFFLINE_SENSE_VOICE -> SherpaOfflineSenseVoiceEngine(
                assetManager = context.assets,
                modelId = spec.id,
                files = files,
                vadThreshold = settings.vadThreshold,
                minSpeechDurationMs = settings.minSpeechDurationMs,
                numThreads = settings.numThreads.coerceAtLeast(2),
                mergeWindowMs = settings.mergeWindowMs.toLong(),
                preferredLanguage = settings.language,
            )
        }
    }
}
