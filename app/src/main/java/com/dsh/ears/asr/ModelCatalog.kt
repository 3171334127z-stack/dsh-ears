package com.dsh.ears.asr

data class ModelSpec(
    val id: String,
    val displayName: String,
    val description: String,
    val languages: String,
    val engineType: AsrEngineType,
    val downloadUrl: String,
    val archiveFileName: String,
    val sizeBytes: Long,
    val sha256: String,
    val modelTypeHint: String,
    val recommended: Boolean = false,
)

data class ResolvedModelFiles(
    val modelDir: String,
    val tokensPath: String,
    val encoderPath: String? = null,
    val decoderPath: String? = null,
    val joinerPath: String? = null,
    val modelPath: String? = null,
    val modelType: String = "",
)

/**
 * Verified catalog of official k2-fsa/sherpa-onnx pre-trained models and SHA-256 digests
 * sourced directly from https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/checksum.txt
 */
object ModelCatalog {
    const val SILERO_VAD_ASSET = "silero_vad.onnx"
    const val SILERO_VAD_SIZE_BYTES = 643_854L
    const val SILERO_VAD_SHA256 = "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"

    val models: List<ModelSpec> = listOf(
        ModelSpec(
            id = "zipformer-small-bilingual-zh-en",
            displayName = "Zipformer Small 流式（中/英）",
            description = "轻量低延迟真流式识别，内含 int8 量化权重，适合持续后台听写。",
            languages = "zh / en",
            engineType = AsrEngineType.STREAMING_ZIPFORMER,
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-streaming-zipformer-small-bilingual-zh-en-2023-02-16-mobile.tar.bz2",
            archiveFileName = "sherpa-onnx-streaming-zipformer-small-bilingual-zh-en-2023-02-16-mobile.tar.bz2",
            sizeBytes = 357_630_934L,
            sha256 = "fcb4d28973a13d8b32bb363df56e3b15b173c64c00837139b9ea3f212659d14c",
            modelTypeHint = "zipformer",
            recommended = true,
        ),
        ModelSpec(
            id = "sense-voice-zh-en-ja-ko-yue-int8",
            displayName = "SenseVoice int8（中/英/日/韩/粤）",
            description = "体积精简的高精度多语种模型，配合 Silero VAD 与滑窗预览实现准流式输出。",
            languages = "zh / en / ja / ko / yue",
            engineType = AsrEngineType.OFFLINE_SENSE_VOICE,
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09.tar.bz2",
            archiveFileName = "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09.tar.bz2",
            sizeBytes = 165_783_878L,
            sha256 = "7305f7905bfcf77fa0b39388a313f3da35c68d971661a65475b56fb2162c8e63",
            modelTypeHint = "",
            recommended = true,
        ),
        ModelSpec(
            id = "zipformer-bilingual-zh-en-20230220",
            displayName = "Zipformer 标准流式（中/英）",
            description = "官方双语流式 transducer mobile 包，识别率略优于 Small 版。",
            languages = "zh / en",
            engineType = AsrEngineType.STREAMING_ZIPFORMER,
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-streaming-zipformer-bilingual-zh-en-2023-02-20-mobile.tar.bz2",
            archiveFileName = "sherpa-onnx-streaming-zipformer-bilingual-zh-en-2023-02-20-mobile.tar.bz2",
            sizeBytes = 346_965_352L,
            sha256 = "45b8d04fe8faf5146397ff2e71d90ca8effdfcbe9adc30fdce769e92cabd6b03",
            modelTypeHint = "zipformer",
            recommended = false,
        ),
    )

    fun findById(id: String): ModelSpec? = models.find { it.id == id }
}
