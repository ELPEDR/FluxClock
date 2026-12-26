package com.example.depth

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.coroutines.coroutineContext

sealed interface ModelDownloadProgress {
    data class Downloading(
        val downloadedBytes: Long,
        val totalBytes: Long,
    ) : ModelDownloadProgress {
        val fraction: Float
            get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else -1f
    }

    data class Completed(val modelFile: File) : ModelDownloadProgress
    data class Failed(val message: String) : ModelDownloadProgress
}

/**
 * Manages optional downloading, local offline storage, validation, and deletion
 * of depth estimation model files inside app-private storage (`filesDir/depth_models`).
 */
class DepthModelManager(private val context: Context) {

    private val modelsDir: File
        get() = File(context.filesDir, MODELS_DIR_NAME).apply { mkdirs() }

    fun getModelFile(spec: DepthModelSpec): File {
        val safeName = spec.fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val candidate = File(modelsDir, safeName)
        return confineToModelsDir(candidate)
    }

    fun isModelDownloaded(spec: DepthModelSpec): Boolean {
        val file = getModelFile(spec)
        return file.exists() && file.isFile && file.length() >= spec.expectedMinBytes
    }

    fun getDownloadedSizeBytes(spec: DepthModelSpec): Long {
        val file = getModelFile(spec)
        return if (file.exists() && file.isFile) file.length() else 0L
    }

    fun deleteModel(spec: DepthModelSpec): Boolean {
        val file = getModelFile(spec)
        val tmp = confineToModelsDir(File(modelsDir, "${file.name}.tmp"))
        if (tmp.exists()) tmp.delete()
        return !file.exists() || file.delete()
    }

    suspend fun downloadModel(
        spec: DepthModelSpec,
        onProgress: (ModelDownloadProgress) -> Unit,
    ): ModelDownloadProgress = withContext(Dispatchers.IO) {
        val targetFile = getModelFile(spec)
        val tempFile = confineToModelsDir(File(modelsDir, "${targetFile.name}.tmp"))
        if (tempFile.exists()) tempFile.delete()

        var connection: HttpURLConnection? = null
        try {
            connection = openValidatedHttpsConnection(spec.downloadUrl, maxRedirects = 5)
            val totalBytes = connection.contentLengthLong
            if (totalBytes > spec.maxBytes) {
                throw IOException("Model file exceeds safety size limit")
            }

            var downloaded = 0L
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            val headerProbe = ByteArray(16)
            var headerCaptured = 0

            connection.inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break

                        if (headerCaptured < headerProbe.size) {
                            val toCopy = minOf(read, headerProbe.size - headerCaptured)
                            System.arraycopy(buffer, 0, headerProbe, headerCaptured, toCopy)
                            headerCaptured += toCopy
                        }

                        downloaded += read
                        if (downloaded > spec.maxBytes) {
                            throw IOException("Downloaded model exceeds allowed size")
                        }
                        output.write(buffer, 0, read)
                        onProgress(ModelDownloadProgress.Downloading(downloaded, totalBytes))
                    }
                    output.fd.sync()
                }
            }

            // Validate downloaded content is not truncated or an HTML error document
            if (downloaded < spec.expectedMinBytes) {
                tempFile.delete()
                throw IOException("Download appears incomplete (${downloaded / (1024 * 1024)} MB)")
            }
            val headerText = String(headerProbe, 0, headerCaptured, Charsets.UTF_8).trimStart().lowercase(Locale.US)
            if (headerText.startsWith("<!doctype") || headerText.startsWith("<html") || headerText.startsWith("{")) {
                tempFile.delete()
                throw IOException("Server returned an unexpected response instead of an ONNX model")
            }

            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }

            val completed = ModelDownloadProgress.Completed(targetFile)
            onProgress(completed)
            completed
        } catch (e: kotlinx.coroutines.CancellationException) {
            tempFile.delete()
            throw e
        } catch (e: Exception) {
            tempFile.delete()
            val msg = e.message?.takeIf { it.isNotBlank() } ?: "Model download failed"
            val failed = ModelDownloadProgress.Failed(msg)
            onProgress(failed)
            failed
        } finally {
            connection?.disconnect()
        }
    }

    private fun openValidatedHttpsConnection(initialUrl: String, maxRedirects: Int): HttpURLConnection {
        var currentUrl = initialUrl
        repeat(maxRedirects + 1) {
            val parsed = URL(currentUrl)
            if (!parsed.protocol.equals("https", ignoreCase = true)) {
                throw IOException("Only HTTPS downloads are permitted")
            }
            if (!isAllowedHost(parsed.host)) {
                throw IOException("Blocked untrusted download host: ${parsed.host}")
            }

            val conn = (parsed.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 20_000
                readTimeout = 60_000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/octet-stream, */*")
            }
            conn.connect()

            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IOException("Redirect response missing Location header")
                }
                currentUrl = URL(parsed, location).toString()
            } else if (code in 200..299) {
                return conn
            } else {
                conn.disconnect()
                throw IOException("Download server returned HTTP $code")
            }
        }
        throw IOException("Too many redirects while downloading model")
    }

    private fun isAllowedHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val lower = host.lowercase(Locale.US)
        return lower == "huggingface.co" ||
            lower.endsWith(".huggingface.co") ||
            lower.endsWith(".hf.co")
    }

    private fun confineToModelsDir(file: File): File {
        val baseCanonical = modelsDir.canonicalPath + File.separator
        val targetCanonical = file.canonicalPath
        if (!targetCanonical.startsWith(baseCanonical)) {
            throw SecurityException("Invalid model storage path")
        }
        return file
    }

    companion object {
        private const val MODELS_DIR_NAME = "depth_models"
        private const val DEFAULT_BUFFER_SIZE = 32 * 1024
    }
}
