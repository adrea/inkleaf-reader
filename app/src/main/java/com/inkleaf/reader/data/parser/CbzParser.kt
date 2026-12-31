package com.inkleaf.reader.data.parser

import com.inkleaf.reader.model.BookChapter
import com.inkleaf.reader.model.BookFormat
import com.inkleaf.reader.model.ChapterBlock
import com.inkleaf.reader.model.ComicPage
import com.inkleaf.reader.model.ParsedBookMetadata
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Parser for CBZ and ZIP comic archives.
 *
 * Features:
 * - Supports UTF-8, GB18030, and Shift_JIS archive entry encodings.
 * - Filters out macOS metadata (`__MACOSX/`, `._*`) and non-image files.
 * - Natural numeric sorting (`2.jpg` before `10.jpg`, `Ch2` before `Ch10`).
 * - Automatic multi-chapter grouping by subfolder (stripping a single shared root folder).
 * - Optional `ComicInfo.xml` metadata extraction (Title/Series/Number/Writer).
 * - Reuses webtoon long-strip tiling and seam-sliver filtering from [EpubParser].
 */
class CbzParser(
    private val tileHelper: EpubParser = EpubParser()
) {
    private data class ComicArchiveInfo(
        val title: String?,
        val author: String?
    )

    private data class ImageArchiveEntry(
        val rawName: String,
        val normalizedPath: String,
        val segments: List<String>
    )

    fun containsComicImages(file: File): Boolean {
        return runCatching {
            openZipFile(file).use { zip ->
                collectSortedImageEntries(zip).isNotEmpty()
            }
        }.getOrDefault(false)
    }

    fun parseMetadata(file: File, fallbackTitle: String): ParsedBookMetadata {
        return openZipFile(file).use { zip ->
            val images = collectSortedImageEntries(zip)
            if (images.isEmpty()) {
                throw IllegalArgumentException("压缩包内未找到可阅读的漫画图片（支持 JPG / PNG / WebP / GIF / BMP）")
            }

            val comicInfo = parseComicInfo(zip)
            val fallbackCleanTitle = cleanFallbackTitle(fallbackTitle)
            val title = comicInfo?.title?.takeIf { it.isNotBlank() } ?: fallbackCleanTitle
            val author = comicInfo?.author?.takeIf { it.isNotBlank() } ?: "未知作者"

            val coverEntry = selectCoverEntry(images)
            val coverBytes = readEntryBytes(zip, coverEntry.rawName)
            val coverExt = coverEntry.normalizedPath
                .substringAfterLast('.', "jpg")
                .lowercase(Locale.ROOT)
                .ifBlank { "jpg" }

            val chapters = buildChapters(images, title)

            ParsedBookMetadata(
                title = title,
                author = author,
                format = BookFormat.CBZ,
                totalChapters = chapters.size.coerceAtLeast(1),
                coverBytes = coverBytes,
                coverExtension = coverExt
            )
        }
    }

    fun parseChapters(file: File): List<BookChapter> {
        return openZipFile(file).use { zip ->
            val images = collectSortedImageEntries(zip)
            if (images.isEmpty()) return emptyList()
            val comicInfo = parseComicInfo(zip)
            val defaultTitle = comicInfo?.title?.takeIf { it.isNotBlank() }
                ?: cleanFallbackTitle(file.name)
            buildChapters(images, defaultTitle)
        }
    }

    fun loadComicPages(file: File, chapters: List<BookChapter>): List<ComicPage> {
        if (chapters.isEmpty()) return emptyList()
        return openZipFile(file).use { zip ->
            val pages = mutableListOf<ComicPage>()
            val dimensionCache = mutableMapOf<String, ImageDimensionReader.Dimensions?>()

            for (chapter in chapters) {
                val entryPaths = chapter.pageHrefs.ifEmpty { listOfNotNull(chapter.href) }
                var pageIndexInChapter = 0

                for (entryPath in entryPaths) {
                    val dims = dimensionCache.getOrPut(entryPath) {
                        readImageDimensions(zip, entryPath)
                    }
                    if (dims != null && tileHelper.isDegenerateSeamSliver(dims)) {
                        continue
                    }

                    val slices = tileHelper.computeVerticalTileSlices(dims)
                    for ((cropTop, cropHeight) in slices) {
                        pages.add(
                            ComicPage(
                                globalPageIndex = pages.size,
                                chapterIndex = chapter.index,
                                chapterTitle = chapter.title,
                                pageIndexInChapter = pageIndexInChapter++,
                                entryPath = entryPath,
                                imageWidth = dims?.width ?: 0,
                                imageHeight = dims?.height ?: 0,
                                cropTopPx = cropTop,
                                cropHeightPx = cropHeight
                            )
                        )
                    }
                }
            }
            pages
        }
    }

    fun loadChapterBlocks(chapter: BookChapter): List<ChapterBlock> {
        val entryPaths = chapter.pageHrefs.ifEmpty { listOfNotNull(chapter.href) }
        return entryPaths.map { ChapterBlock.Image(entryPath = it) }
    }

    fun loadImageBytes(file: File, entryPath: String): ByteArray? {
        return runCatching {
            openZipFile(file).use { zip ->
                readEntryBytes(zip, entryPath)
            }
        }.getOrNull()
    }

    private fun buildChapters(
        images: List<ImageArchiveEntry>,
        defaultTitle: String
    ): List<BookChapter> {
        if (images.isEmpty()) return emptyList()

        // Strip common leading folder segments shared by every image (e.g. a single wrapper folder)
        val commonPrefixLen = computeCommonDirPrefixLength(images.map { it.segments })

        val grouped = linkedMapOf<String, MutableList<ImageArchiveEntry>>()
        for (entry in images) {
            val relativeSegments = entry.segments.drop(commonPrefixLen)
            val dirSegments = if (relativeSegments.size > 1) {
                relativeSegments.dropLast(1)
            } else {
                emptyList()
            }
            val groupKey = dirSegments.joinToString(" / ")
            grouped.getOrPut(groupKey) { mutableListOf() }.add(entry)
        }

        if (grouped.size <= 1) {
            val onlyGroupName = grouped.keys.firstOrNull().orEmpty()
            val chapterTitle = onlyGroupName.ifBlank { defaultTitle.ifBlank { "正文" } }
            return listOf(
                BookChapter(
                    index = 0,
                    title = chapterTitle,
                    href = images.first().rawName,
                    pageHrefs = images.map { it.rawName },
                    startPageIndex = 0,
                    isImageComic = true
                )
            )
        }

        val chapters = mutableListOf<BookChapter>()
        var runningPageIndex = 0
        for ((groupKey, entries) in grouped) {
            val title = groupKey.ifBlank {
                if (chapters.isEmpty()) "封面" else "其他"
            }
            chapters.add(
                BookChapter(
                    index = chapters.size,
                    title = title,
                    href = entries.first().rawName,
                    pageHrefs = entries.map { it.rawName },
                    startPageIndex = runningPageIndex,
                    isImageComic = true
                )
            )
            runningPageIndex += entries.size
        }
        return chapters
    }

    private fun computeCommonDirPrefixLength(allSegments: List<List<String>>): Int {
        if (allSegments.isEmpty()) return 0
        val maxDirDepth = allSegments.minOf { (it.size - 1).coerceAtLeast(0) }
        var prefix = 0
        while (prefix < maxDirDepth) {
            val candidate = allSegments.first()[prefix]
            if (allSegments.all { it[prefix] == candidate }) {
                prefix++
            } else {
                break
            }
        }
        return prefix
    }

    private fun collectSortedImageEntries(zip: ZipFile): List<ImageArchiveEntry> {
        val entries = mutableListOf<ImageArchiveEntry>()
        val enumeration = zip.entries()
        while (enumeration.hasMoreElements()) {
            val entry = enumeration.nextElement()
            if (entry.isDirectory) continue

            val rawName = entry.name
            val normalized = rawName.replace('\\', '/').trimStart('/')
            if (normalized.isEmpty()) continue

            val segments = normalized.split('/').filter { it.isNotEmpty() }
            if (segments.isEmpty()) continue
            if (shouldIgnoreEntry(segments)) continue

            val fileName = segments.last()
            val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            if (ext !in SUPPORTED_IMAGE_EXTENSIONS) continue

            entries.add(
                ImageArchiveEntry(
                    rawName = rawName,
                    normalizedPath = normalized,
                    segments = segments
                )
            )
        }

        entries.sortWith { a, b -> compareSegmentListsNaturally(a.segments, b.segments) }
        return entries
    }

    private fun shouldIgnoreEntry(segments: List<String>): Boolean {
        for (segment in segments) {
            if (segment.equals("__MACOSX", ignoreCase = true)) return true
            if (segment.startsWith(".")) return true
        }
        val fileName = segments.last()
        if (fileName.startsWith("._")) return true
        if (fileName.equals("Thumbs.db", ignoreCase = true)) return true
        return false
    }

    private fun selectCoverEntry(images: List<ImageArchiveEntry>): ImageArchiveEntry {
        // Prefer an explicit cover image near the beginning of the archive if present.
        val searchLimit = minOf(images.size, 5)
        for (i in 0 until searchLimit) {
            val nameWithoutExt = images[i].segments.last().substringBeforeLast('.').lowercase(Locale.ROOT)
            if (nameWithoutExt == "cover" ||
                nameWithoutExt.startsWith("cover_") ||
                nameWithoutExt.startsWith("cover-") ||
                nameWithoutExt.endsWith("_cover") ||
                nameWithoutExt.endsWith("-cover")
            ) {
                return images[i]
            }
        }
        return images.first()
    }

    private fun parseComicInfo(zip: ZipFile): ComicArchiveInfo? {
        val entry = findEntry(zip, "ComicInfo.xml") ?: return null
        val bytes = runCatching { zip.getInputStream(entry).use { it.readBytes() } }.getOrNull()
            ?: return null
        return runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            }
            val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))

            fun tagText(name: String): String? {
                val nodes = doc.getElementsByTagName(name)
                if (nodes.length == 0) return null
                return nodes.item(0)?.textContent?.trim()?.takeIf { it.isNotEmpty() }
            }

            val series = tagText("Series")
            val number = tagText("Number")
            val rawTitle = tagText("Title")

            val combinedTitle = when {
                series != null && number != null && rawTitle != null && !rawTitle.contains(series, ignoreCase = true) ->
                    "$series #$number - $rawTitle"
                series != null && number != null -> "$series #$number"
                rawTitle != null -> rawTitle
                else -> series
            }

            val author = tagText("Writer")
                ?: tagText("Penciller")
                ?: tagText("Author")
                ?: tagText("Publisher")

            ComicArchiveInfo(title = combinedTitle, author = author)
        }.getOrNull()
    }

    private fun readImageDimensions(zip: ZipFile, entryPath: String): ImageDimensionReader.Dimensions? {
        val entry = findEntry(zip, entryPath) ?: return null
        return runCatching {
            zip.getInputStream(entry).use { ImageDimensionReader.readDimensions(it) }
        }.getOrNull()
    }

    private fun readEntryBytes(zip: ZipFile, entryPath: String): ByteArray? {
        val entry = findEntry(zip, entryPath) ?: return null
        return runCatching {
            zip.getInputStream(entry).use { it.readBytes() }
        }.getOrNull()
    }

    private fun findEntry(zip: ZipFile, entryPath: String): ZipEntry? {
        zip.getEntry(entryPath)?.let { return it }
        val target = entryPath.replace('\\', '/').trimStart('/')
        val enumeration = zip.entries()
        while (enumeration.hasMoreElements()) {
            val candidate = enumeration.nextElement()
            val normalized = candidate.name.replace('\\', '/').trimStart('/')
            if (normalized.equals(target, ignoreCase = true)) {
                return candidate
            }
        }
        return null
    }

    private fun cleanFallbackTitle(rawName: String): String {
        val base = rawName.substringAfterLast('/').substringAfterLast('\\')
        return base
            .replace(Regex("\\.(cbz|zip)$", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifBlank { "未命名漫画" }
    }

    companion object {
        private val SUPPORTED_IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")

        private val FALLBACK_CHARSETS: List<Charset> by lazy {
            listOfNotNull(
                StandardCharsets.UTF_8,
                runCatching { Charset.forName("GB18030") }.getOrNull(),
                runCatching { Charset.forName("Shift_JIS") }.getOrNull(),
                StandardCharsets.ISO_8859_1
            )
        }

        /**
         * Opens a ZIP archive trying UTF-8 first, then falling back to GB18030 / Shift_JIS / ISO-8859-1
         * for archives packed on Windows with non-UTF-8 entry names.
         */
        internal fun openZipFile(file: File): ZipFile {
            var lastError: Throwable? = null
            for (charset in FALLBACK_CHARSETS) {
                try {
                    val zip = ZipFile(file, charset)
                    // Touch entry enumeration to trigger decoding errors eagerly before returning.
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        entries.nextElement()
                    }
                    return zip
                } catch (e: IllegalArgumentException) {
                    lastError = e
                }
            }
            throw lastError ?: IllegalArgumentException("无法读取压缩包目录编码")
        }

        internal fun compareSegmentListsNaturally(a: List<String>, b: List<String>): Int {
            val minLen = minOf(a.size, b.size)
            for (i in 0 until minLen) {
                // Keep directory entries grouped before deeper subdirectories or compare segment-by-segment
                val cmp = compareStringsNaturally(a[i], b[i])
                if (cmp != 0) return cmp
            }
            return a.size.compareTo(b.size)
        }

        /**
         * Natural alphanumeric comparator: `page2.jpg` < `page10.jpg`, `01` < `2`.
         */
        internal fun compareStringsNaturally(a: String, b: String): Int {
            var i = 0
            var j = 0
            val lenA = a.length
            val lenB = b.length

            while (i < lenA && j < lenB) {
                val chA = a[i]
                val chB = b[j]

                if (chA.isAsciiDigit() && chB.isAsciiDigit()) {
                    val startA = i
                    while (i < lenA && a[i].isAsciiDigit()) i++
                    val startB = j
                    while (j < lenB && b[j].isAsciiDigit()) j++

                    val numA = a.substring(startA, i).trimStart('0')
                    val numB = b.substring(startB, j).trimStart('0')

                    if (numA.length != numB.length) {
                        return numA.length.compareTo(numB.length)
                    }
                    val digitCmp = numA.compareTo(numB)
                    if (digitCmp != 0) return digitCmp

                    // Tie-break equal numeric values by shorter leading-zero representation first
                    val rawLenCmp = (i - startA).compareTo(j - startB)
                    if (rawLenCmp != 0) return rawLenCmp
                } else {
                    val lowerA = chA.lowercaseChar()
                    val lowerB = chB.lowercaseChar()
                    if (lowerA != lowerB) {
                        return lowerA.compareTo(lowerB)
                    }
                    i++
                    j++
                }
            }
            return (lenA - i).compareTo(lenB - j)
        }

        private fun Char.isAsciiDigit(): Boolean = this in '0'..'9'
    }
}
