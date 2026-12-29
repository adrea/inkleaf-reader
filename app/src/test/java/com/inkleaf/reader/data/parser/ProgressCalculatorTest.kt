package com.inkleaf.reader.data.parser

import org.junit.Assert.assertEquals
import org.junit.Test

class ProgressCalculatorTest {

    @Test
    fun `returns zero at start of first chapter`() {
        val percent = ProgressCalculator.calculateOverallPercent(
            chapterIndex = 0,
            totalChapters = 10,
            paragraphIndex = 0,
            totalParagraphsInChapter = 20
        )
        assertEquals(0f, percent, 0.01f)
    }

    @Test
    fun `returns 100 at end of last chapter`() {
        val percent = ProgressCalculator.calculateOverallPercent(
            chapterIndex = 9,
            totalChapters = 10,
            paragraphIndex = 19,
            totalParagraphsInChapter = 20,
            isAtChapterEnd = true
        )
        assertEquals(100f, percent, 0.01f)
    }

    @Test
    fun `handles single chapter book`() {
        val mid = ProgressCalculator.calculateOverallPercent(
            chapterIndex = 0,
            totalChapters = 1,
            paragraphIndex = 5,
            totalParagraphsInChapter = 11
        )
        assertEquals(50f, mid, 0.01f)
    }

    @Test
    fun `computes fractional progress within middle chapter`() {
        val percent = ProgressCalculator.calculateOverallPercent(
            chapterIndex = 1,
            totalChapters = 4,
            paragraphIndex = 2,
            totalParagraphsInChapter = 5
        )
        // Chapter 1 (index 1) + 2/4 (0.5) = 1.5 / 4 = 37.5%
        assertEquals(37.5f, percent, 0.01f)
    }
}
