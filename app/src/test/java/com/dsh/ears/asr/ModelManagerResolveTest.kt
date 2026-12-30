package com.dsh.ears.asr

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class ModelManagerResolveTest {

    @Test
    fun prefersInt8OnnxForStreamingZipformerInNestedDir() {
        val root = createTempDirectory("dsh_model_test").toFile()
        try {
            val nested = File(root, "sherpa-onnx-streaming-zipformer-small").apply { mkdirs() }
            File(nested, "tokens.txt").writeText("a 0\n")
            File(nested, "encoder-epoch-99.onnx").writeText("fp32")
            File(nested, "encoder-epoch-99.int8.onnx").writeText("int8")
            File(nested, "decoder-epoch-99.onnx").writeText("fp32")
            File(nested, "decoder-epoch-99.int8.onnx").writeText("int8")
            File(nested, "joiner-epoch-99.onnx").writeText("fp32")
            File(nested, "joiner-epoch-99.int8.onnx").writeText("int8")

            val resolved = ModelManager.resolveModelFiles(
                root,
                AsrEngineType.STREAMING_ZIPFORMER,
                "zipformer",
            )
            assertNotNull(resolved)
            assertTrue(resolved!!.encoderPath!!.endsWith(".int8.onnx"))
            assertTrue(resolved.decoderPath!!.endsWith(".int8.onnx"))
            assertTrue(resolved.joinerPath!!.endsWith(".int8.onnx"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun returnsNullWhenTokensMissingForSenseVoice() {
        val root = createTempDirectory("dsh_sv_test").toFile()
        try {
            File(root, "model.int8.onnx").writeText("weights")
            val resolved = ModelManager.resolveModelFiles(
                root,
                AsrEngineType.OFFLINE_SENSE_VOICE,
                "",
            )
            assertNull(resolved)

            File(root, "tokens.txt").writeText("tok 0\n")
            assertNotNull(
                ModelManager.resolveModelFiles(root, AsrEngineType.OFFLINE_SENSE_VOICE, "")
            )
        } finally {
            root.deleteRecursively()
        }
    }
}
