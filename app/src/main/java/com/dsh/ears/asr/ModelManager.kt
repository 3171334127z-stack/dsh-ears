package com.dsh.ears.asr

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

sealed interface ModelInstallState {
    data object NotInstalled : ModelInstallState
    data class Downloading(val downloadedBytes: Long, val totalBytes: Long) : ModelInstallState {
        val progress: Float
            get() = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
    }
    data class Verifying(val message: String = "正在校验 SHA-256 完整性…") : ModelInstallState
    data class Extracting(val fileCount: Int) : ModelInstallState
    data class Ready(val sizeBytes: Long, val files: ResolvedModelFiles) : ModelInstallState
    data class Error(val message: String) : ModelInstallState
}

/**
 * Manages bundled Silero VAD check, explicit user-triggered official model downloads
 * (with SHA-256 verification and Zip-Slip safe tar.bz2 extraction), and SAF local folder import.
 * Never performs background or automatic network access.
 */
class ModelManager(private val context: Context) {
    private val modelsRoot = File(context.filesDir, "models").apply { mkdirs() }
    private val tempDir = File(context.cacheDir, "model_downloads").apply { mkdirs() }

    private val _states = MutableStateFlow<Map<String, ModelInstallState>>(emptyMap())
    val states: StateFlow<Map<String, ModelInstallState>> = _states.asStateFlow()

    private val _vadReady = MutableStateFlow(false)
    val vadReady: StateFlow<Boolean> = _vadReady.asStateFlow()

    init {
        refreshAllStates()
    }

    fun refreshAllStates() {
        _vadReady.value = checkBundledSileroVad()
        val map = LinkedHashMap<String, ModelInstallState>()
        for (spec in ModelCatalog.models) {
            val current = _states.value[spec.id]
            if (current is ModelInstallState.Downloading ||
                current is ModelInstallState.Verifying ||
                current is ModelInstallState.Extracting
            ) {
                map[spec.id] = current
                continue
            }
            val dir = modelDir(spec.id)
            val resolved = resolveModelFiles(dir, spec.engineType, spec.modelTypeHint)
            map[spec.id] = if (resolved != null) {
                ModelInstallState.Ready(dirSizeBytes(dir), resolved)
            } else {
                ModelInstallState.NotInstalled
            }
        }
        _states.value = map
    }

    fun getResolvedFiles(modelId: String): ResolvedModelFiles? {
        val spec = ModelCatalog.findById(modelId) ?: return null
        return resolveModelFiles(modelDir(spec.id), spec.engineType, spec.modelTypeHint)
    }

    fun isModelReady(modelId: String): Boolean = getResolvedFiles(modelId) != null

    /** Downloads, verifies SHA-256, and extracts a model ONLY when invoked explicitly by the user. */
    suspend fun downloadAndInstall(spec: ModelSpec): Result<ResolvedModelFiles> = withContext(Dispatchers.IO) {
        val archiveFile = File(tempDir, spec.archiveFileName)
        val stageDir = File(tempDir, "${spec.id}_stage")
        val targetDir = modelDir(spec.id)
        try {
            if (archiveFile.exists()) archiveFile.delete()
            if (stageDir.exists()) stageDir.deleteRecursively()
            stageDir.mkdirs()

            setState(spec.id, ModelInstallState.Downloading(0L, spec.sizeBytes))

            val connection = openFollowingRedirects(spec.downloadUrl)
            try {
                val total = connection.contentLengthLong.takeIf { it > 0L } ?: spec.sizeBytes
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                var lastEmit = 0L
                val buf = ByteArray(64 * 1024)
                BufferedInputStream(connection.inputStream, 64 * 1024).use { input ->
                    FileOutputStream(archiveFile).use { output ->
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            digest.update(buf, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastEmit >= 120L) {
                                lastEmit = now
                                setState(spec.id, ModelInstallState.Downloading(downloaded, total))
                            }
                        }
                    }
                }
                setState(spec.id, ModelInstallState.Verifying("正在校验 SHA-256 完整性…"))
                val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actualSha.equals(spec.sha256, ignoreCase = true)) {
                    throw SecurityException("SHA-256 校验失败，文件可能损坏或被篡改（预期 ${spec.sha256.take(12)}…，实际 ${actualSha.take(12)}…）")
                }
            } finally {
                connection.disconnect()
            }

            setState(spec.id, ModelInstallState.Extracting(0))
            extractTarBz2Safely(archiveFile, stageDir) { count ->
                setState(spec.id, ModelInstallState.Extracting(count))
            }

            val resolvedStage = resolveModelFiles(stageDir, spec.engineType, spec.modelTypeHint)
                ?: throw IllegalStateException("解压完成，但未检测到完整的 .onnx 与 tokens.txt 文件")

            // Move resolved directory atomically into app-private models folder
            val contentRoot = File(resolvedStage.modelDir)
            if (targetDir.exists()) targetDir.deleteRecursively()
            targetDir.mkdirs()
            contentRoot.copyRecursively(targetDir, overwrite = true)

            val resolvedFinal = resolveModelFiles(targetDir, spec.engineType, spec.modelTypeHint)
                ?: throw IllegalStateException("模型安装验证失败")

            setState(spec.id, ModelInstallState.Ready(dirSizeBytes(targetDir), resolvedFinal))
            Result.success(resolvedFinal)
        } catch (e: Exception) {
            setState(spec.id, ModelInstallState.Error(e.message ?: "下载或安装失败"))
            Result.failure(e)
        } finally {
            archiveFile.delete()
            if (stageDir.exists()) stageDir.deleteRecursively()
        }
    }

    /**
     * Imports a user-selected local directory (via Android SAF OpenDocumentTree) into the chosen model slot.
     * Copies only tokens.txt and .onnx files to stay lightweight and require zero legacy storage permissions.
     */
    suspend fun importFromTreeUri(spec: ModelSpec, treeUri: Uri): Result<ResolvedModelFiles> =
        withContext(Dispatchers.IO) {
            val stageDir = File(tempDir, "${spec.id}_import")
            val targetDir = modelDir(spec.id)
            try {
                if (stageDir.exists()) stageDir.deleteRecursively()
                stageDir.mkdirs()
                setState(spec.id, ModelInstallState.Verifying("正在扫描并导入本地模型文件…"))

                val docId = DocumentsContract.getTreeDocumentId(treeUri)
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
                var copied = 0
                context.contentResolver.query(
                    childrenUri,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE,
                    ),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val childId = cursor.getString(0)
                        val name = cursor.getString(1) ?: continue
                        val mime = cursor.getString(2) ?: ""
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                        val lower = name.lowercase()
                        if (!lower.endsWith(".onnx") && lower != "tokens.txt" && lower != "bpe.model") {
                            continue
                        }
                        val safeName = File(name).name
                        val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                        context.contentResolver.openInputStream(childUri)?.use { input ->
                            FileOutputStream(File(stageDir, safeName)).use { output ->
                                input.copyTo(output, bufferSize = 64 * 1024)
                            }
                            copied++
                            setState(spec.id, ModelInstallState.Extracting(copied))
                        }
                    }
                }

                if (copied == 0) {
                    throw IllegalArgumentException("所选目录中未找到 .onnx 或 tokens.txt 模型文件")
                }

                val resolved = resolveModelFiles(stageDir, spec.engineType, spec.modelTypeHint)
                    ?: throw IllegalStateException("所选目录缺少必需的模型权重或 tokens.txt")

                if (targetDir.exists()) targetDir.deleteRecursively()
                targetDir.mkdirs()
                File(resolved.modelDir).copyRecursively(targetDir, overwrite = true)

                val finalResolved = resolveModelFiles(targetDir, spec.engineType, spec.modelTypeHint)
                    ?: throw IllegalStateException("导入后模型校验失败")

                setState(spec.id, ModelInstallState.Ready(dirSizeBytes(targetDir), finalResolved))
                Result.success(finalResolved)
            } catch (e: Exception) {
                setState(spec.id, ModelInstallState.Error(e.message ?: "导入失败"))
                Result.failure(e)
            } finally {
                if (stageDir.exists()) stageDir.deleteRecursively()
            }
        }

    fun deleteModel(modelId: String) {
        val dir = modelDir(modelId)
        if (dir.exists()) dir.deleteRecursively()
        setState(modelId, ModelInstallState.NotInstalled)
    }

    private fun checkBundledSileroVad(): Boolean {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            context.assets.open(ModelCatalog.SILERO_VAD_ASSET).use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val r = input.read(buf)
                    if (r <= 0) break
                    digest.update(buf, 0, r)
                }
            }
            val hex = digest.digest().joinToString("") { "%02x".format(it) }
            hex.equals(ModelCatalog.SILERO_VAD_SHA256, ignoreCase = true)
        } catch (_: Exception) {
            false
        }
    }

    private fun openFollowingRedirects(urlStr: String, maxRedirects: Int = 5): HttpURLConnection {
        var currentUrl = urlStr
        repeat(maxRedirects) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "DSH-Ears-Android/1.0")
            }
            conn.connect()
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("下载重定向地址为空 (HTTP $code)")
                }
                currentUrl = location
            } else if (code in 200..299) {
                return conn
            } else {
                conn.disconnect()
                throw IllegalStateException("下载失败 (HTTP $code)")
            }
        }
        throw IllegalStateException("下载重定向次数过多")
    }

    private fun extractTarBz2Safely(
        archive: File,
        destDir: File,
        onProgress: (Int) -> Unit,
    ) {
        val canonicalDest = destDir.canonicalFile
        var extracted = 0
        FileInputStream(archive).use { fis ->
            BufferedInputStream(fis, 64 * 1024).use { bis ->
                BZip2CompressorInputStream(bis).use { bzis ->
                    TarArchiveInputStream(bzis).use { tar ->
                        while (true) {
                            val entry = tar.nextEntry ?: break
                            val outFile = File(canonicalDest, entry.name).canonicalFile
                            if (!outFile.path.startsWith(canonicalDest.path + File.separator) &&
                                outFile.path != canonicalDest.path
                            ) {
                                throw SecurityException("检测到非法压缩包路径 (Zip Slip): ${entry.name}")
                            }
                            if (entry.isDirectory) {
                                outFile.mkdirs()
                            } else {
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { fos ->
                                    tar.copyTo(fos, bufferSize = 64 * 1024)
                                }
                                extracted++
                                if (extracted % 3 == 0) onProgress(extracted)
                            }
                        }
                    }
                }
            }
        }
        onProgress(extracted)
    }

    private fun modelDir(modelId: String): File = File(modelsRoot, modelId)

    private fun setState(modelId: String, state: ModelInstallState) {
        _states.value = _states.value.toMutableMap().apply { put(modelId, state) }
    }

    private fun dirSizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    companion object {
        /**
         * Discovers required ONNX files inside [root] (or a single nested directory).
         * Prefers quantized int8 weights at the model root (skips test_wavs / chunk subdirs).
         */
        fun resolveModelFiles(
            root: File,
            engineType: AsrEngineType,
            modelTypeHint: String,
        ): ResolvedModelFiles? {
            if (!root.exists()) return null
            val candidateDirs = buildList {
                add(root)
                root.listFiles()?.filter { it.isDirectory && it.name != "test_wavs" }?.forEach { add(it) }
            }
            for (dir in candidateDirs) {
                val files = dir.listFiles()?.filter { it.isFile } ?: continue
                val tokens = files.firstOrNull { it.name.equals("tokens.txt", ignoreCase = true) } ?: continue
                when (engineType) {
                    AsrEngineType.STREAMING_ZIPFORMER -> {
                        val encoder = pickBestOnnx(files, "encoder")
                        val decoder = pickBestOnnx(files, "decoder")
                        val joiner = pickBestOnnx(files, "joiner")
                        if (encoder != null && decoder != null && joiner != null) {
                            return ResolvedModelFiles(
                                modelDir = dir.absolutePath,
                                tokensPath = tokens.absolutePath,
                                encoderPath = encoder.absolutePath,
                                decoderPath = decoder.absolutePath,
                                joinerPath = joiner.absolutePath,
                                modelType = modelTypeHint,
                            )
                        }
                    }
                    AsrEngineType.OFFLINE_SENSE_VOICE -> {
                        val model = files.firstOrNull { it.name.equals("model.int8.onnx", ignoreCase = true) }
                            ?: files.firstOrNull { it.name.equals("model.onnx", ignoreCase = true) }
                            ?: files.firstOrNull { it.name.endsWith(".onnx", ignoreCase = true) }
                        if (model != null) {
                            return ResolvedModelFiles(
                                modelDir = dir.absolutePath,
                                tokensPath = tokens.absolutePath,
                                modelPath = model.absolutePath,
                                modelType = modelTypeHint,
                            )
                        }
                    }
                }
            }
            return null
        }

        private fun pickBestOnnx(files: List<File>, prefix: String): File? {
            val matches = files.filter {
                it.name.lowercase().startsWith(prefix) && it.name.lowercase().endsWith(".onnx")
            }
            return matches.firstOrNull { it.name.lowercase().contains(".int8.") }
                ?: matches.firstOrNull()
        }
    }
}
