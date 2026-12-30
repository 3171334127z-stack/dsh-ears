package com.dsh.ears.asr

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig

/**
 * Multi-language (zh/en/ja/ko/yue) ASR engine powered by sherpa-onnx OfflineRecognizer (SenseVoice int8)
 * + Silero VAD speech segmentation + periodic sliding-window partial preview for quasi-streaming captions.
 */
class SherpaOfflineSenseVoiceEngine(
    private val assetManager: AssetManager,
    override val modelId: String,
    private val files: ResolvedModelFiles,
    private val vadThreshold: Float = 0.50f,
    private val minSpeechDurationMs: Int = 250,
    private val numThreads: Int = 4,
    private val mergeWindowMs: Long = 1200L,
    private var preferredLanguage: String = "auto",
) : AsrEngine {

    override val engineType: AsrEngineType = AsrEngineType.OFFLINE_SENSE_VOICE

    private val postProcessor = TextPostProcessor(mergeWindowMs = mergeWindowMs)
    private var vad: Vad? = null
    private var recognizer: OfflineRecognizer? = null

    private val activeSamples = ArrayList<Float>(16000 * 6)
    private var segmentStartMs = 0L
    private var wasSpeech = false
    private var lastPreviewAtSamples = 0
    private var lastVadEmitMs = 0L

    override fun initialize() {
        release()
        val vadConfig = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = ModelCatalog.SILERO_VAD_ASSET,
                threshold = vadThreshold,
                minSilenceDuration = 0.45f,
                minSpeechDuration = (minSpeechDurationMs / 1000f).coerceAtLeast(0.1f),
                windowSize = 512,
                maxSpeechDuration = 12.0f,
            ),
            sampleRate = 16000,
            numThreads = 1,
            provider = "cpu",
            debug = false,
        )
        vad = Vad(assetManager = assetManager, config = vadConfig)
        recognizer = buildRecognizer(preferredLanguage)
        activeSamples.clear()
        wasSpeech = false
        segmentStartMs = 0L
        lastPreviewAtSamples = 0
    }

    private fun buildRecognizer(lang: String): OfflineRecognizer {
        val senseVoiceLang = when (lang) {
            "zh", "en", "ja", "ko", "yue" -> lang
            else -> "auto"
        }
        val config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = OfflineModelConfig(
                senseVoice = OfflineSenseVoiceModelConfig(
                    model = files.modelPath ?: error("Missing model.int8.onnx / model.onnx"),
                    language = senseVoiceLang,
                    useInverseTextNormalization = true,
                ),
                tokens = files.tokensPath,
                numThreads = numThreads,
                debug = false,
                provider = "cpu",
            ),
            decodingMethod = "greedy_search",
        )
        return OfflineRecognizer(config = config)
    }

    override fun processChunk(samples: FloatArray, sampleRate: Int, timestampMs: Long): List<AsrEvent> {
        val activeVad = vad ?: return emptyList()
        val rec = recognizer ?: return emptyList()
        val events = mutableListOf<AsrEvent>()

        activeVad.acceptWaveform(samples)
        val isSpeech = activeVad.isSpeechDetected()

        if (isSpeech) {
            if (!wasSpeech) {
                segmentStartMs = timestampMs
                activeSamples.clear()
                lastPreviewAtSamples = 0
            }
            if (activeSamples.size < MAX_PREVIEW_BUFFER_SAMPLES) {
                for (s in samples) activeSamples.add(s)
            }
            // Emit quasi-streaming sliding-window preview every ~1.25s of active speech
            if (activeSamples.size - lastPreviewAtSamples >= PREVIEW_STEP_SAMPLES &&
                activeSamples.size >= MIN_PREVIEW_SAMPLES
            ) {
                lastPreviewAtSamples = activeSamples.size
                val previewWindow = activeSamples.takeLast(PREVIEW_WINDOW_SAMPLES).toFloatArray()
                val result = decodeBuffer(rec, previewWindow, sampleRate)
                val cleaned = postProcessor.clean(result.text, result.lang, preferredLanguage)
                if (!postProcessor.isHallucinationOrLowInfo(cleaned.text)) {
                    events.add(
                        AsrEvent.Partial(
                            text = cleaned.text,
                            language = cleaned.language,
                            timestampMs = timestampMs,
                            speechProb = vadThreshold,
                        )
                    )
                }
            }
        }
        wasSpeech = isSpeech

        // Consume completed speech segments from Silero VAD
        while (!activeVad.empty()) {
            val segment = activeVad.front()
            activeVad.pop()
            val segDurationMs = (segment.samples.size * 1000L) / sampleRate
            if (segDurationMs >= minSpeechDurationMs) {
                val result = decodeBuffer(rec, segment.samples, sampleRate)
                val startMs = if (segmentStartMs > 0L) segmentStartMs else (timestampMs - segDurationMs)
                val processed = postProcessor.processFinal(
                    rawText = result.text,
                    rawLang = result.lang,
                    preferredLanguage = preferredLanguage,
                    startMs = startMs,
                    endMs = timestampMs,
                )
                if (processed != null) {
                    events.add(
                        AsrEvent.Final(
                            text = processed.text,
                            language = processed.language,
                            timestampMs = timestampMs,
                            startMs = processed.startMs,
                            endMs = processed.endMs,
                            speechProb = vadThreshold,
                            mergedWithPrevious = processed.mergedWithPrevious,
                        )
                    )
                }
            }
            activeSamples.clear()
            lastPreviewAtSamples = 0
            segmentStartMs = 0L
        }

        if (timestampMs - lastVadEmitMs >= VAD_EVENT_INTERVAL_MS || isSpeech) {
            lastVadEmitMs = timestampMs
            events.add(
                AsrEvent.VadState(
                    isSpeech = isSpeech,
                    probability = if (isSpeech) vadThreshold else 0f,
                    timestampMs = timestampMs,
                )
            )
        }
        return events
    }

    override fun flush(timestampMs: Long): List<AsrEvent> {
        val activeVad = vad ?: return emptyList()
        val rec = recognizer ?: return emptyList()
        val events = mutableListOf<AsrEvent>()
        activeVad.flush()
        while (!activeVad.empty()) {
            val segment = activeVad.front()
            activeVad.pop()
            val segDurationMs = (segment.samples.size * 1000L) / 16000L
            if (segDurationMs >= minSpeechDurationMs) {
                val result = decodeBuffer(rec, segment.samples, 16000)
                val processed = postProcessor.processFinal(
                    rawText = result.text,
                    rawLang = result.lang,
                    preferredLanguage = preferredLanguage,
                    startMs = (timestampMs - segDurationMs).coerceAtLeast(0L),
                    endMs = timestampMs,
                )
                if (processed != null) {
                    events.add(
                        AsrEvent.Final(
                            text = processed.text,
                            language = processed.language,
                            timestampMs = timestampMs,
                            startMs = processed.startMs,
                            endMs = processed.endMs,
                            speechProb = vadThreshold,
                            mergedWithPrevious = processed.mergedWithPrevious,
                        )
                    )
                }
            }
        }
        activeSamples.clear()
        lastPreviewAtSamples = 0
        wasSpeech = false
        segmentStartMs = 0L
        return events
    }

    override fun setLanguage(language: String) {
        if (preferredLanguage == language) return
        preferredLanguage = language
        if (recognizer != null) {
            try {
                recognizer?.release()
            } catch (_: Exception) {
            }
            recognizer = buildRecognizer(language)
        }
    }

    override fun reset() {
        vad?.reset()
        postProcessor.reset()
        activeSamples.clear()
        wasSpeech = false
        segmentStartMs = 0L
        lastPreviewAtSamples = 0
    }

    override fun release() {
        try {
            recognizer?.release()
        } catch (_: Exception) {
        }
        recognizer = null
        try {
            vad?.release()
        } catch (_: Exception) {
        }
        vad = null
        activeSamples.clear()
        wasSpeech = false
        segmentStartMs = 0L
        lastPreviewAtSamples = 0
    }

    private fun decodeBuffer(
        rec: OfflineRecognizer,
        samples: FloatArray,
        sampleRate: Int,
    ): com.k2fsa.sherpa.onnx.OfflineRecognizerResult {
        val stream = rec.createStream()
        return try {
            stream.acceptWaveform(samples, sampleRate)
            rec.decode(stream)
            rec.getResult(stream)
        } finally {
            stream.release()
        }
    }

    companion object {
        private const val MIN_PREVIEW_SAMPLES = 16000 // 1.0s
        private const val PREVIEW_STEP_SAMPLES = 20000 // 1.25s
        private const val PREVIEW_WINDOW_SAMPLES = 16000 * 6 // 6.0s sliding window
        private const val MAX_PREVIEW_BUFFER_SAMPLES = 16000 * 14
        private const val VAD_EVENT_INTERVAL_MS = 120L
    }
}
