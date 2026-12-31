package com.inkleaf.reader.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.LruCache
import com.inkleaf.reader.data.local.BookDao
import com.inkleaf.reader.data.local.BookEntity
import com.inkleaf.reader.data.local.BookWithProgress
import com.inkleaf.reader.data.local.ReadingProgressEntity
import com.inkleaf.reader.data.network.BookDownloader
import com.inkleaf.reader.data.parser.BookParserFacade
import com.inkleaf.reader.data.parser.ProgressCalculator
import com.inkleaf.reader.model.BookChapter
import com.inkleaf.reader.model.ChapterBlock
import com.inkleaf.reader.model.ComicPage
import com.inkleaf.reader.model.DownloadState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

/**
 * Result of importing or opening a local book file.
 */
data class BookImportOutcome(
    val book: BookEntity,
    val alreadyExisted: Boolean
)

/**
 * Central repository managing local import, online download/import, file storage,
 * chapter parsing, and reading progress persistence.
 */
class BookRepository(
    private val context: Context,
    private val bookDao: BookDao,
    private val parserFacade: BookParserFacade,
    private val downloader: BookDownloader
) {
    private val booksDir: File
        get() = File(context.filesDir, "books").apply { mkdirs() }

    private val coversDir: File
        get() = File(context.filesDir, "covers").apply { mkdirs() }

    private val tempImportsDir: File
        get() = File(context.cacheDir, "imports").apply { mkdirs() }

    private val imageCache = object : LruCache<String, Bitmap>(computeImageCacheMaxKb()) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    private val importMutex = Mutex()

    fun observeBooksWithProgress(): Flow<List<BookWithProgress>> = bookDao.observeBooksWithProgress()

    suspend fun getBookWithProgress(bookId: String): BookWithProgress? =
        withContext(Dispatchers.IO) {
            bookDao.getBookWithProgress(bookId)
        }

    suspend fun importLocalUri(uri: Uri): Result<BookEntity> =
        importLocalUriInternal(
            uri = uri,
            fallbackMimeType = null,
            reuseExisting = false
        ).map { it.book }

    suspend fun importOrOpenLocalUri(
        uri: Uri,
        fallbackMimeType: String? = null
    ): Result<BookImportOutcome> =
        importLocalUriInternal(
            uri = uri,
            fallbackMimeType = fallbackMimeType,
            reuseExisting = true
        )

    private suspend fun importLocalUriInternal(
        uri: Uri,
        fallbackMimeType: String?,
        reuseExisting: Boolean
    ): Result<BookImportOutcome> = withContext(Dispatchers.IO) {
        var tempFile: File? = null
        try {
            val displayName = queryDisplayName(uri) ?: "imported_book"
            val mimeType = context.contentResolver.getType(uri) ?: fallbackMimeType
            tempFile = File(tempImportsDir, "local_${UUID.randomUUID()}.tmp")

            val inputStream = context.contentResolver.openInputStream(uri)
                ?: return@withContext Result.failure(IllegalStateException("无法读取所选文件"))

            inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output)
                    output.flush()
                }
            }

            if (tempFile.length() == 0L) {
                return@withContext Result.failure(IllegalStateException("所选文件为空"))
            }

            val outcome = importTempFile(
                tempFile = tempFile,
                fileNameHint = displayName,
                mimeTypeHint = mimeType,
                sourceUrl = null,
                customTitle = null,
                reuseExisting = reuseExisting
            )
            Result.success(outcome)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            tempFile?.delete()
        }
    }

    fun downloadAndImport(url: String, customTitle: String? = null): Flow<DownloadState> = flow {
        var downloadedTempFile: File? = null
        try {
            emit(DownloadState.Downloading(bytesRead = 0L, totalBytes = -1L, progress = null))

            var lastEmitTime = 0L
            val downloaded = downloader.downloadToTempFile(url) { bytesRead, totalBytes ->
                val now = System.currentTimeMillis()
                val progress = if (totalBytes > 0L) {
                    (bytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                } else {
                    null
                }
                if (now - lastEmitTime >= 80L || (totalBytes > 0L && bytesRead >= totalBytes)) {
                    lastEmitTime = now
                    emit(DownloadState.Downloading(bytesRead, totalBytes, progress))
                }
            }
            downloadedTempFile = downloaded.file

            emit(DownloadState.Importing)
            val outcome = importTempFile(
                tempFile = downloaded.file,
                fileNameHint = downloaded.suggestedName,
                mimeTypeHint = downloaded.contentType,
                sourceUrl = url.trim(),
                customTitle = customTitle?.trim()?.takeIf { it.isNotEmpty() },
                reuseExisting = false
            )
            emit(DownloadState.Success(bookId = outcome.book.id, title = outcome.book.title))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(DownloadState.Error(e.message ?: "下载或导入失败"))
        } finally {
            downloadedTempFile?.delete()
        }
    }.flowOn(Dispatchers.IO)

    suspend fun deleteBook(bookId: String) = withContext(Dispatchers.IO) {
        val existing = bookDao.getBookWithProgress(bookId)?.book
        bookDao.deleteBookById(bookId)
        if (existing != null) {
            runCatching { File(existing.filePath).delete() }
            existing.coverPath?.let { path -> runCatching { File(path).delete() } }
        }
    }

    suspend fun loadChapters(book: BookEntity): List<BookChapter> = withContext(Dispatchers.IO) {
        val file = File(book.filePath)
        if (!file.exists()) {
            throw IllegalStateException("书籍文件已丢失，请重新导入")
        }
        val chapters = parserFacade.parseChapters(file, book.format)
        if (chapters.isNotEmpty() && chapters.size != book.totalChapters) {
            bookDao.updateTotalChapters(book.id, chapters.size)
        }
        chapters
    }

    suspend fun loadComicPages(book: BookEntity, chapters: List<BookChapter>): List<ComicPage> =
        withContext(Dispatchers.IO) {
            val file = File(book.filePath)
            if (!file.exists()) {
                throw IllegalStateException("书籍文件已丢失，请重新导入")
            }
            parserFacade.loadComicPages(file, book.format, chapters)
        }

    suspend fun loadChapterParagraphs(book: BookEntity, chapter: BookChapter): List<String> =
        withContext(Dispatchers.IO) {
            val file = File(book.filePath)
            if (!file.exists()) {
                throw IllegalStateException("书籍文件已丢失，请重新导入")
            }
            parserFacade.loadChapterParagraphs(file, book.format, chapter)
        }

    suspend fun loadChapterBlocks(book: BookEntity, chapter: BookChapter): List<ChapterBlock> =
        withContext(Dispatchers.IO) {
            val file = File(book.filePath)
            if (!file.exists()) {
                throw IllegalStateException("书籍文件已丢失，请重新导入")
            }
            parserFacade.loadChapterBlocks(file, book.format, chapter)
        }

    suspend fun loadBookImage(
        book: BookEntity,
        entryPath: String,
        maxDimensionPx: Int = DEFAULT_IMAGE_MAX_DIMENSION_PX
    ): Bitmap? = withContext(Dispatchers.IO) {
        val cacheKey = "${book.id}:$entryPath:$maxDimensionPx"
        imageCache.get(cacheKey)?.let { return@withContext it }

        val file = File(book.filePath)
        if (!file.exists()) return@withContext null

        val bytes = parserFacade.loadImageBytes(file, book.format, entryPath) ?: return@withContext null
        val decoded = decodeSampledBitmap(bytes, maxDimensionPx) ?: return@withContext null
        imageCache.put(cacheKey, decoded)
        decoded
    }

    suspend fun loadComicPageBitmap(
        book: BookEntity,
        page: ComicPage,
        maxDimensionPx: Int = DEFAULT_IMAGE_MAX_DIMENSION_PX
    ): Bitmap? {
        if (!page.hasCropRegion) {
            return loadBookImage(book, page.entryPath, maxDimensionPx)
        }
        return withContext(Dispatchers.IO) {
            val cacheKey = "${book.id}:${page.cacheKey}:$maxDimensionPx"
            imageCache.get(cacheKey)?.let { return@withContext it }

            val file = File(book.filePath)
            if (!file.exists()) return@withContext null

            val bytes = parserFacade.loadImageBytes(file, book.format, page.entryPath) ?: return@withContext null
            val decoded = decodeRegionBitmap(
                bytes = bytes,
                cropTopPx = page.cropTopPx,
                cropHeightPx = page.cropHeightPx,
                sourceHeightPx = page.imageHeight,
                maxDimensionPx = maxDimensionPx
            ) ?: return@withContext null
            imageCache.put(cacheKey, decoded)
            decoded
        }
    }

    private fun decodeRegionBitmap(
        bytes: ByteArray,
        cropTopPx: Int,
        cropHeightPx: Int,
        sourceHeightPx: Int,
        maxDimensionPx: Int
    ): Bitmap? {
        val regionDecoded = runCatching {
            val decoder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                BitmapRegionDecoder.newInstance(ByteArrayInputStream(bytes))
            } else {
                @Suppress("DEPRECATION")
                BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false)
            } ?: return@runCatching null

            try {
                val imgWidth = decoder.width
                val imgHeight = decoder.height
                if (imgWidth <= 0 || imgHeight <= 0) return@runCatching null

                val top = cropTopPx.coerceIn(0, (imgHeight - 1).coerceAtLeast(0))
                val bottom = (top + cropHeightPx).coerceIn(top + 1, imgHeight)
                val rect = Rect(0, top, imgWidth, bottom)

                var sampleSize = 1
                while (rect.width() / sampleSize > maxDimensionPx || rect.height() / sampleSize > maxDimensionPx) {
                    sampleSize *= 2
                }
                val options = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                decoder.decodeRegion(rect, options)
            } finally {
                decoder.recycle()
            }
        }.getOrNull()

        if (regionDecoded != null) return regionDecoded

        // Fallback for image formats unsupported by BitmapRegionDecoder (e.g. GIF)
        return runCatching {
            val full = decodeSampledBitmap(bytes, maxDimensionPx * 2) ?: return@runCatching null
            if (sourceHeightPx <= 0 || full.height <= 1) return@runCatching full
            val scale = full.height.toFloat() / sourceHeightPx.toFloat()
            val top = (cropTopPx * scale).toInt().coerceIn(0, full.height - 1)
            val height = (cropHeightPx * scale).toInt().coerceIn(1, full.height - top)
            val cropped = Bitmap.createBitmap(full, 0, top, full.width, height)
            if (cropped !== full) full.recycle()
            cropped
        }.getOrNull()
    }

    private fun decodeSampledBitmap(bytes: ByteArray, maxDimensionPx: Int): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val width = bounds.outWidth
            val height = bounds.outHeight
            if (width <= 0 || height <= 0) return@runCatching null

            var sampleSize = 1
            while (width / sampleSize > maxDimensionPx || height / sampleSize > maxDimensionPx) {
                sampleSize *= 2
            }

            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        }.getOrNull()
    }

    suspend fun saveReadingProgress(
        bookId: String,
        chapterIndex: Int,
        chapterTitle: String,
        totalChapters: Int,
        paragraphIndex: Int,
        scrollOffset: Int,
        totalParagraphsInChapter: Int,
        isAtChapterEnd: Boolean = false,
        progressPercentOverride: Float? = null
    ) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val percent = progressPercentOverride?.coerceIn(0f, 100f)
            ?: ProgressCalculator.calculateOverallPercent(
                chapterIndex = chapterIndex,
                totalChapters = totalChapters,
                paragraphIndex = paragraphIndex,
                totalParagraphsInChapter = totalParagraphsInChapter,
                isAtChapterEnd = isAtChapterEnd
            )
        val progress = ReadingProgressEntity(
            bookId = bookId,
            chapterIndex = chapterIndex.coerceAtLeast(0),
            chapterTitle = chapterTitle,
            paragraphIndex = paragraphIndex.coerceAtLeast(0),
            scrollOffset = scrollOffset.coerceAtLeast(0),
            progressPercent = percent,
            updatedAt = now
        )
        bookDao.upsertProgress(progress)
        bookDao.updateLastReadAt(bookId, now)
    }

    private suspend fun importTempFile(
        tempFile: File,
        fileNameHint: String,
        mimeTypeHint: String?,
        sourceUrl: String?,
        customTitle: String?,
        reuseExisting: Boolean
    ): BookImportOutcome = importMutex.withLock {
        val format = parserFacade.detectFormat(tempFile, fileNameHint, mimeTypeHint)
            ?: throw IllegalArgumentException("仅支持导入 TXT、EPUB 或 CBZ / ZIP 漫画包文件")

        val hash = computeSha256(tempFile)
        val duplicate = bookDao.findByHash(hash)
        if (duplicate != null) {
            if (reuseExisting) {
                val existingFile = File(duplicate.filePath)
                if (!existingFile.exists()) {
                    existingFile.parentFile?.mkdirs()
                    tempFile.copyTo(existingFile, overwrite = true)
                }
                return@withLock BookImportOutcome(book = duplicate, alreadyExisted = true)
            }
            throw IllegalStateException("书架中已存在相同的书籍：《${duplicate.title}》")
        }

        val fallbackTitle = customTitle ?: fileNameHint
        val metadata = parserFacade.parseMetadata(tempFile, format, fallbackTitle)
        val finalTitle = customTitle ?: metadata.title

        val bookId = UUID.randomUUID().toString()
        val destBookFile = File(booksDir, "$bookId.${format.fileExtension}")
        tempFile.copyTo(destBookFile, overwrite = true)

        val coverPath = if (metadata.coverBytes != null && metadata.coverBytes.isNotEmpty()) {
            val ext = metadata.coverExtension ?: "jpg"
            val coverFile = File(coversDir, "$bookId.$ext")
            runCatching {
                coverFile.writeBytes(metadata.coverBytes)
                coverFile.absolutePath
            }.getOrNull()
        } else {
            null
        }

        val entity = BookEntity(
            id = bookId,
            title = finalTitle,
            author = metadata.author,
            format = format,
            filePath = destBookFile.absolutePath,
            coverPath = coverPath,
            sourceUrl = sourceUrl,
            fileSizeBytes = destBookFile.length(),
            fileHash = hash,
            totalChapters = metadata.totalChapters,
            addedAt = System.currentTimeMillis(),
            lastReadAt = null
        )
        bookDao.insertBook(entity)
        BookImportOutcome(book = entity, alreadyExisted = false)
    }

    private fun queryDisplayName(uri: Uri): String? {
        if (uri.scheme == "file") {
            return uri.lastPathSegment
        }
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        }.getOrNull() ?: uri.lastPathSegment
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val DEFAULT_IMAGE_MAX_DIMENSION_PX = 2400
        private const val MIN_IMAGE_CACHE_KB = 32 * 1024
        private const val MAX_IMAGE_CACHE_KB = 96 * 1024

        private fun computeImageCacheMaxKb(): Int {
            val maxHeapKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
            return (maxHeapKb / 8).coerceIn(MIN_IMAGE_CACHE_KB, MAX_IMAGE_CACHE_KB)
        }
    }
}
