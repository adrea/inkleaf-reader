package com.inkleaf.reader.data.parser

import com.inkleaf.reader.model.BookChapter
import com.inkleaf.reader.model.BookFormat
import com.inkleaf.reader.model.ChapterBlock
import com.inkleaf.reader.model.ParsedBookMetadata
import java.io.File

/**
 * Pure JVM parser for plain TXT e-books with automatic chapter detection
 * and fallback virtual sectioning for unformatted text.
 */
class TxtParser {
    fun parseMetadata(file: File, fallbackTitle: String): ParsedBookMetadata {
        val chapters = parseChapters(file)
        val cleanTitle = fallbackTitle.removeSuffix(".txt").removeSuffix(".TXT").ifBlank { "未命名书籍" }
        return ParsedBookMetadata(
            title = cleanTitle,
            author = "未知作者",
            format = BookFormat.TXT,
            totalChapters = chapters.size.coerceAtLeast(1)
        )
    }

    fun parseChapters(file: File): List<BookChapter> {
        val normalized = readNormalizedText(file)
        if (normalized.isBlank()) {
            return listOf(
                BookChapter(
                    index = 0,
                    title = "正文",
                    startCharOffset = 0,
                    endCharOffset = normalized.length
                )
            )
        }

        val headingMatches = findHeadingOffsets(normalized)
        if (headingMatches.isNotEmpty()) {
            return buildChaptersFromHeadings(normalized, headingMatches)
        }

        return splitIntoVirtualChapters(normalized)
    }

    fun loadChapterParagraphs(file: File, chapter: BookChapter): List<String> {
        val normalized = readNormalizedText(file)
        if (normalized.isEmpty()) return emptyList()

        val start = chapter.startCharOffset.coerceIn(0, normalized.length)
        val end = chapter.endCharOffset.coerceIn(start, normalized.length)
        val chapterText = normalized.substring(start, end)

        val paragraphs = chapterText
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        return if (paragraphs.isNotEmpty()) paragraphs else listOf("[本章节暂无正文内容]")
    }

    fun loadChapterBlocks(file: File, chapter: BookChapter): List<ChapterBlock> {
        return loadChapterParagraphs(file, chapter).map { ChapterBlock.Text(text = it) }
    }

    private fun readNormalizedText(file: File): String {
        if (!file.exists()) return ""
        val decoded = CharsetDetector.decode(file.readBytes())
        return decoded
            .replace("\r\n", "\n")
            .replace('\r', '\n')
    }

    private fun findHeadingOffsets(text: String): List<Pair<Int, String>> {
        val matches = mutableListOf<Pair<Int, String>>()
        var lineStart = 0
        val length = text.length

        while (lineStart < length) {
            val newlineIdx = text.indexOf('\n', lineStart)
            val lineEnd = if (newlineIdx == -1) length else newlineIdx
            val rawLine = text.substring(lineStart, lineEnd)
            val trimmed = rawLine.trim()

            if (trimmed.isNotEmpty() && trimmed.length <= MAX_HEADING_LENGTH && isChapterHeading(trimmed)) {
                matches.add(lineStart to trimmed)
            }

            lineStart = if (newlineIdx == -1) length else newlineIdx + 1
        }
        return matches
    }

    private fun isChapterHeading(line: String): Boolean {
        return CHINESE_HEADING_REGEX.matches(line) ||
            SPECIAL_CHINESE_HEADING_REGEX.matches(line) ||
            ENGLISH_HEADING_REGEX.matches(line)
    }

    private fun buildChaptersFromHeadings(
        text: String,
        headings: List<Pair<Int, String>>
    ): List<BookChapter> {
        val chapters = mutableListOf<BookChapter>()

        val firstOffset = headings.first().first
        if (firstOffset > 0 && text.substring(0, firstOffset).isNotBlank()) {
            chapters.add(
                BookChapter(
                    index = 0,
                    title = "前言",
                    startCharOffset = 0,
                    endCharOffset = firstOffset
                )
            )
        }

        headings.forEachIndexed { idx, (offset, title) ->
            val nextOffset = if (idx + 1 < headings.size) headings[idx + 1].first else text.length
            chapters.add(
                BookChapter(
                    index = chapters.size,
                    title = title,
                    startCharOffset = offset,
                    endCharOffset = nextOffset
                )
            )
        }

        return chapters
    }

    private fun splitIntoVirtualChapters(text: String): List<BookChapter> {
        val totalLength = text.length
        if (totalLength <= VIRTUAL_CHAPTER_SIZE) {
            return listOf(
                BookChapter(
                    index = 0,
                    title = "第 1 节",
                    startCharOffset = 0,
                    endCharOffset = totalLength
                )
            )
        }

        val chapters = mutableListOf<BookChapter>()
        var start = 0
        while (start < totalLength) {
            val targetEnd = (start + VIRTUAL_CHAPTER_SIZE).coerceAtMost(totalLength)
            val end = if (targetEnd >= totalLength) {
                totalLength
            } else {
                val newlineAfter = text.indexOf('\n', targetEnd)
                if (newlineAfter != -1 && newlineAfter - targetEnd <= 500) {
                    newlineAfter + 1
                } else {
                    val newlineBefore = text.lastIndexOf('\n', targetEnd)
                    if (newlineBefore > start + VIRTUAL_CHAPTER_SIZE / 2) {
                        newlineBefore + 1
                    } else {
                        targetEnd
                    }
                }
            }

            chapters.add(
                BookChapter(
                    index = chapters.size,
                    title = "第 ${chapters.size + 1} 节",
                    startCharOffset = start,
                    endCharOffset = end
                )
            )
            start = end
        }
        return chapters
    }

    companion object {
        private const val MAX_HEADING_LENGTH = 60
        private const val VIRTUAL_CHAPTER_SIZE = 8000

        private val CHINESE_HEADING_REGEX = Regex(
            "^第[零一二三四五六七八九十百千万两0-9]{1,9}[章节回卷集部篇](\\s*.*)?$"
        )
        private val SPECIAL_CHINESE_HEADING_REGEX = Regex(
            "^(序章|序言|楔子|引子|前言|尾声|后记|番外)(\\s+.*|[:：].*)?$"
        )
        private val ENGLISH_HEADING_REGEX = Regex(
            "^(?i)(chapter|part|prologue|epilogue)\\s+[0-9ivxlcdm]+([:：.\\-\\s].*)?$"
        )
    }
}
