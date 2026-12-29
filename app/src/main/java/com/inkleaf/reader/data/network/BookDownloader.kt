package com.inkleaf.reader.data.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * Result of downloading a remote e-book file to temporary cache storage.
 */
data class DownloadedFile(
    val file: File,
    val suggestedName: String,
    val contentType: String?
)

/**
 * Streams remote TXT or EPUB files over HTTP/HTTPS with progress reporting and cancellation support.
 */
class BookDownloader(
    private val client: OkHttpClient,
    private val cacheDir: File
) {
    suspend fun downloadToTempFile(
        url: String,
        onProgress: suspend (bytesRead: Long, totalBytes: Long) -> Unit
    ): DownloadedFile = withContext(Dispatchers.IO) {
        val trimmedUrl = url.trim()
        require(
            trimmedUrl.startsWith("http://", ignoreCase = true) ||
                trimmedUrl.startsWith("https://", ignoreCase = true)
        ) {
            "请输入以 http:// 或 https:// 开头的有效网址"
        }

        val downloadsDir = File(cacheDir, "downloads").apply { mkdirs() }
        val tempFile = File(downloadsDir, "dl_${UUID.randomUUID()}.tmp")

        val request = Request.Builder()
            .url(trimmedUrl)
            .header("User-Agent", "InkLeafReader/1.0 (Android)")
            .build()

        val call = client.newCall(request)
        val completionHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                call.cancel()
            }
        }

        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("下载失败（HTTP ${response.code}）")
                }

                val body = response.body
                    ?: throw IllegalStateException("服务器未返回任何文件内容")

                val contentType = response.header("Content-Type")
                val contentDisposition = response.header("Content-Disposition")
                val suggestedName = resolveFileName(trimmedUrl, contentDisposition)
                val totalBytes = body.contentLength()

                var bytesReadTotal = 0L
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            bytesReadTotal += read
                            onProgress(bytesReadTotal, totalBytes)
                        }
                        output.flush()
                    }
                }

                if (bytesReadTotal == 0L) {
                    throw IllegalStateException("下载的文件为空")
                }

                DownloadedFile(
                    file = tempFile,
                    suggestedName = suggestedName,
                    contentType = contentType
                )
            }
        } catch (t: Throwable) {
            tempFile.delete()
            throw t
        } finally {
            completionHandle?.dispose()
        }
    }

    private fun resolveFileName(url: String, contentDisposition: String?): String {
        parseContentDispositionFileName(contentDisposition)?.let { return sanitizeFileName(it) }

        val pathSegment = runCatching {
            val path = URI(url).path.orEmpty()
            val last = path.substringAfterLast('/')
            URLDecoder.decode(last, StandardCharsets.UTF_8.name())
        }.getOrNull()

        return sanitizeFileName(pathSegment.orEmpty().ifBlank { "online_book" })
    }

    private fun parseContentDispositionFileName(header: String?): String? {
        if (header.isNullOrBlank()) return null

        val utf8Match = UTF8_FILENAME_REGEX.find(header)
        if (utf8Match != null) {
            val encoded = utf8Match.groupValues[1].trim()
            return runCatching {
                URLDecoder.decode(encoded, StandardCharsets.UTF_8.name())
            }.getOrNull()?.takeIf { it.isNotBlank() }
        }

        val plainMatch = PLAIN_FILENAME_REGEX.find(header)
        if (plainMatch != null) {
            return plainMatch.groupValues[1].trim().trim('"').takeIf { it.isNotBlank() }
        }

        return null
    }

    private fun sanitizeFileName(name: String): String {
        return name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "book" }
    }

    companion object {
        private val UTF8_FILENAME_REGEX =
            Regex("filename\\*\\s*=\\s*(?:UTF-8|utf-8)''([^;]+)")
        private val PLAIN_FILENAME_REGEX =
            Regex("filename\\s*=\\s*\"?([^\";]+)\"?")
    }
}
