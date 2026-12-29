package com.inkleaf.reader.data.parser

/**
 * Computes overall book reading percentage cleanly across chapter and paragraph boundaries.
 */
object ProgressCalculator {
    fun calculateOverallPercent(
        chapterIndex: Int,
        totalChapters: Int,
        paragraphIndex: Int,
        totalParagraphsInChapter: Int,
        isAtChapterEnd: Boolean = false
    ): Float {
        if (totalChapters <= 0) return 0f

        val clampedChapter = chapterIndex.coerceIn(0, totalChapters - 1)
        val chapterFraction = when {
            isAtChapterEnd -> 1f
            totalParagraphsInChapter <= 1 -> 0f
            else -> paragraphIndex.coerceIn(0, totalParagraphsInChapter - 1)
                .toFloat() / (totalParagraphsInChapter - 1).toFloat()
        }

        val overall = ((clampedChapter.toFloat() + chapterFraction) / totalChapters.toFloat()) * 100f
        return overall.coerceIn(0f, 100f)
    }
}
