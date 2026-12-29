package com.inkleaf.reader.data.parser

import com.inkleaf.reader.model.BookChapter
import com.inkleaf.reader.model.BookFormat
import com.inkleaf.reader.model.ChapterBlock
import com.inkleaf.reader.model.ComicPage
import com.inkleaf.reader.model.ParsedBookMetadata
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile

/**
 * Facade delegating format detection, metadata extraction, chapter listing,
 * and paragraph loading to the appropriate parser implementation.
 */
class BookParserFacade(
    private val txtParser: TxtParser = TxtParser(),
    private val epubParser: EpubParser = EpubParser()
) {
    fun detectFormat(
        file: File,
        fileNameHint: String? = null,
        mimeTypeHint: String? = null
    ): BookFormat? {
        if (isZipEpub(file)) {
            return BookFormat.EPUB
        }

        val lowerName = (fileNameHint ?: file.name).lowercase(Locale.ROOT)
        if (lowerName.endsWith(".epub")) return BookFormat.EPUB
        if (lowerName.endsWith(".txt")) return BookFormat.TXT

        val lowerMime = mimeTypeHint?.lowercase(Locale.ROOT).orEmpty()
        if (lowerMime.contains("epub")) return BookFormat.EPUB
        if (lowerMime.startsWith("text/plain")) return BookFormat.TXT

        // If it's not a binary ZIP/PDF/image and looks like readable text, allow TXT fallback
        if (!hasBinarySignature(file)) {
            return BookFormat.TXT
        }
        return null
    }

    fun parseMetadata(file: File, format: BookFormat, fallbackTitle: String): ParsedBookMetadata {
        return when (format) {
            BookFormat.TXT -> txtParser.parseMetadata(file, fallbackTitle)
            BookFormat.EPUB -> epubParser.parseMetadata(file, fallbackTitle)
        }
    }

    fun parseChapters(file: File, format: BookFormat): List<BookChapter> {
        return when (format) {
            BookFormat.TXT -> txtParser.parseChapters(file)
            BookFormat.EPUB -> epubParser.parseChapters(file)
        }
    }

    fun loadChapterParagraphs(file: File, format: BookFormat, chapter: BookChapter): List<String> {
        return when (format) {
            BookFormat.TXT -> txtParser.loadChapterParagraphs(file, chapter)
            BookFormat.EPUB -> epubParser.loadChapterParagraphs(file, chapter)
        }
    }

    fun loadChapterBlocks(file: File, format: BookFormat, chapter: BookChapter): List<ChapterBlock> {
        return when (format) {
            BookFormat.TXT -> txtParser.loadChapterBlocks(file, chapter)
            BookFormat.EPUB -> epubParser.loadChapterBlocks(file, chapter)
        }
    }

    fun loadComicPages(file: File, format: BookFormat, chapters: List<BookChapter>): List<ComicPage> {
        return when (format) {
            BookFormat.TXT -> emptyList()
            BookFormat.EPUB -> epubParser.loadComicPages(file, chapters)
        }
    }

    fun loadImageBytes(file: File, format: BookFormat, entryPath: String): ByteArray? {
        return when (format) {
            BookFormat.TXT -> null
            BookFormat.EPUB -> epubParser.loadImageBytes(file, entryPath)
        }
    }

    private fun isZipEpub(file: File): Boolean {
        if (!file.exists() || file.length() < 4) return false
        val header = ByteArray(4)
        file.inputStream().use { if (it.read(header) < 4) return false }
        val isZipMagic = header[0] == 0x50.toByte() &&
            header[1] == 0x4B.toByte() &&
            header[2] == 0x03.toByte() &&
            header[3] == 0x04.toByte()
        if (!isZipMagic) return false

        return runCatching {
            ZipFile(file).use { zip ->
                zip.getEntry("META-INF/container.xml") != null
            }
        }.getOrDefault(false)
    }

    private fun hasBinarySignature(file: File): Boolean {
        if (!file.exists() || file.length() == 0L) return true
        val sampleSize = minOf(512L, file.length()).toInt()
        val buffer = ByteArray(sampleSize)
        val read = file.inputStream().use { it.read(buffer) }
        if (read <= 0) return true

        // PDF (%PDF), ZIP (PK), PNG, JPEG, GIF
        val isPdf = read >= 4 &&
            buffer[0] == 0x25.toByte() && buffer[1] == 0x50.toByte() &&
            buffer[2] == 0x44.toByte() && buffer[3] == 0x46.toByte()
        val isZip = read >= 2 && buffer[0] == 0x50.toByte() && buffer[1] == 0x4B.toByte()
        if (isPdf || isZip) return true

        // NUL byte check (ignore UTF-16 BOM files which legitimately contain NUL bytes)
        val hasUtf16Bom = read >= 2 && (
            (buffer[0] == 0xFF.toByte() && buffer[1] == 0xFE.toByte()) ||
                (buffer[0] == 0xFE.toByte() && buffer[1] == 0xFF.toByte())
            )
        if (!hasUtf16Bom) {
            for (i in 0 until read) {
                if (buffer[i] == 0.toByte()) return true
            }
        }
        return false
    }
}
