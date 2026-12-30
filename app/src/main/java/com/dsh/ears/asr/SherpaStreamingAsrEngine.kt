package com.dsh.ears.asr

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig

/**
 * True low-latency streaming ASR engine powered by sherpa-onnx OnlineRecognizer (Zipformer zh-en)
 * gated by bundled Silero VAD with a 200ms pre-roll buffer to avoid clipping initial syllables.
 */
class SherpaStreamingAsrEngine(
    private val assetManager: AssetManager,
    override val modelId: String,
    private val files: ResolvedModelFiles,
    private val vadThreshold: Float = 0.50f,
    private val minSpeechDurationMs: Int = 250,
    private val numThreads: Int = 2,
    private val mergeWindowMs: Long = 1200L,
    private var preferredLanguage: String = "auto",
) : AsrEngine {

    override val engineType: AsrEngineType = AsrEngineType.STREAMING_ZIPFORMER

    private val postProcessor = TextPostProcessor(mergeWindowMs = mergeWindowMs)
    private var vad: Vad? = null
    private var recognizer: OnlineRecognizer? = null
    private var stream: OnlineStream? = null

    // 200ms pre-roll ring (7 * 512 samples ≈ 224ms) so onset syllables aren't clipped
    private val preRollFrames = ArrayDeque<FloatArray>()
    private var inSpeech = false
    private var speechStartMs = 0L
    private var lastSpeechActiveMs = 0L
    private var peakProb = 0f
    private var lastPartialText = ""
    private var lastVadEmitMs = 0L

    override fun initialize() {
        release()
        val vadConfig = VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = ModelCatalog.SILERO_VAD_ASSET,
                threshold = vadThreshold,
                minSilenceDuration = 0.35f,
                minSpeechDuration = (minSpeechDurationMs / 1000f).coerceAtLeast(0.1f),
                windowSize = 512,
                maxSpeechDuration = 15.0f,
            ),
            sampleRate = 16000,
            numThreads = 1,
            provider = "cpu",
            debug = false,
        )
        vad = Vad(assetManager = assetManager, config = vadConfig)

        val recConfig = OnlineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = files.encoderPath ?: error("Missing encoder.onnx"),
                    decoder = files.decoderPath ?: error("Missing decoder.onnx"),
                    joiner = files.joinerPath ?: error("Missing joiner.onnx"),
                ),
                tokens = files.tokensPath,
                numThreads = numThreads,
                debug = false,
                provider = "cpu",
                modelType = files.modelType,
            ),
            endpointConfig = EndpointConfig(
                rule1 = EndpointRule(mustContainNonSilence = false, minTrailingSilence = 2.4f, minUtteranceLength = 0.0f),
                rule2 = EndpointRule(mustContainNonSilence = true, minTrailingSilence = 1.0f, minUtteranceLength = 0.0f),
                rule3 = EndpointRule(mustContainNonSilence = false, minTrailingSilence = 0.0f, minUtteranceLength = 20.0f),
            ),
            enableEndpoint = true,
            decodingMethod = "greedy_search",
        )
        val rec = OnlineRecognizer(config = recConfig)
        recognizer = rec
        stream = rec.createStream()
        resetInternalState()
    }

    override fun processChunk(samples: FloatArray, sampleRate: Int, timestampMs: Long): List<AsrEvent> {
        val activeVad = vad ?: return emptyList()
        val rec = recognizer ?: return emptyList()
        val str = stream ?: return emptyList()
        val events = mutableListOf<AsrEvent>()

        val prob = activeVad.compute(samples)
        val aboveThreshold = prob >= vadThreshold

        if (aboveThreshold) {
            lastSpeechActiveMs = timestampMs
            if (prob > peakProb) peakProb = prob
        }

        if (!inSpeech) {
            preRollFrames.addLast(samples.copyOf())
            while (preRollFrames.size > PRE_ROLL_FRAMES) {
                preRollFrames.removeFirst()
            }
            if (aboveThreshold) {
                inSpeech = true
                speechStartMs = timestampMs
                peakProb = prob
                for (pre in preRollFrames) {
                    str.acceptWaveform(pre, sampleRate)
                }
                preRollFrames.clear()
                decodeReady(rec, str)
            }
        } else {
            str.acceptWaveform(samples, sampleRate)
            decodeReady(rec, str)

            val partialRaw = rec.getResult(str).text.trim()
            if (partialRaw.isNotEmpty() && partialRaw != lastPartialText) {
                val cleaned = postProcessor.clean(partialRaw, "", preferredLanguage)
                if (!postProcessor.isHallucinationOrLowInfo(cleaned.text)) {
                    lastPartialText = partialRaw
                    events.add(
                        AsrEvent.Partial(
                            text = cleaned.text,
                            language = cleaned.language,
                            timestampMs = timestampMs,
                            speechProb = prob,
                        )
                    )
                }
            }

            val trailingSilenceMs = timestampMs - lastSpeechActiveMs
            val isEndpoint = rec.isEndpoint(str) || trailingSilenceMs >= HANGOVER_MS
            if (isEndpoint) {
                finalizeCurrentStream(rec, str, timestampMs)?.let { events.add(it) }
                rec.reset(str)
                activeVad.reset()
                inSpeech = false
                speechStartMs = 0L
                peakProb = 0f
                lastPartialText = ""
            }
        }

        if (timestampMs - lastVadEmitMs >= VAD_EVENT_INTERVAL_MS || aboveThreshold) {
            lastVadEmitMs = timestampMs
            events.add(AsrEvent.VadState(isSpeech = inSpeech, probability = prob, timestampMs = timestampMs))
        }
        return events
    }

    override fun flush(timestampMs: Long): List<AsrEvent> {
        val rec = recognizer ?: return emptyList()
        val str = stream ?: return emptyList()
        if (!inSpeech) return emptyList()
        val events = mutableListOf<AsrEvent>()
        finalizeCurrentStream(rec, str, timestampMs)?.let { events.add(it) }
        rec.reset(str)
        vad?.reset()
        resetInternalState()
        return events
    }

    override fun setLanguage(language: String) {
        preferredLanguage = language
    }

    override fun reset() {
        val rec = recognizer
        val str = stream
        if (rec != null && str != null) {
            rec.reset(str)
        }
        vad?.reset()
        postProcessor.reset()
        resetInternalState()
    }

    override fun release() {
        try {
            stream?.release()
        } catch (_: Exception) {
        }
        stream = null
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
        resetInternalState()
    }

    private fun decodeReady(rec: OnlineRecognizer, str: OnlineStream) {
        while (rec.isReady(str)) {
            rec.decode(str)
        }
    }

    private fun finalizeCurrentStream(
        rec: OnlineRecognizer,
        str: OnlineStream,
        endMs: Long,
    ): AsrEvent.Final? {
        val durationMs = (endMs - speechStartMs).coerceAtLeast(0L)
        if (durationMs < minSpeechDurationMs) return null
        val text = rec.getResult(str).text.trim()
        if (text.isEmpty()) return null
        val processed = postProcessor.processFinal(
            rawText = text,
            rawLang = "",
            preferredLanguage = preferredLanguage,
            startMs = speechStartMs,
            endMs = endMs,
        ) ?: return null
        return AsrEvent.Final(
            text = processed.text,
            language = processed.language,
            timestampMs = endMs,
            startMs = processed.startMs,
            endMs = processed.endMs,
            speechProb = peakProb,
            mergedWithPrevious = processed.mergedWithPrevious,
        )
    }

    private fun resetInternalState() {
        preRollFrames.clear()
        inSpeech = false
        speechStartMs = 0L
        lastSpeechActiveMs = 0L
        peakProb = 0f
        lastPartialText = ""
    }

    companion object {
        private const val PRE_ROLL_FRAMES = 7 // ~224ms at 512 samples/frame, 16kHz
        private const val HANGOVER_MS = 900L
        private const val VAD_EVENT_INTERVAL_MS = 120L
    }
}
