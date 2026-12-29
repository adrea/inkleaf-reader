package com.inkleaf.reader.ui.reader

import com.inkleaf.reader.model.ChapterBlock
import org.junit.Assert.assertEquals
import org.junit.Test

class ChapterPaginatorTest {

    private fun samplePages(): List<ReaderPage> = listOf(
        ReaderPage(
            pageIndex = 0,
            showChapterHeader = true,
            slices = listOf(
                PageSlice.TextSlice(blockIndex = 0, text = "First part ", isHeading = false, startChar = 0, endChar = 11),
            )
        ),
        ReaderPage(
            pageIndex = 1,
            showChapterHeader = false,
            slices = listOf(
                PageSlice.TextSlice(blockIndex = 0, text = "second part", isHeading = false, startChar = 11, endChar = 22),
                PageSlice.ImageSlice(blockIndex = 1, image = ChapterBlock.Image("OEBPS/img.png"), maxHeightPx = 400)
            )
        ),
        ReaderPage(
            pageIndex = 2,
            showChapterHeader = false,
            slices = listOf(
                PageSlice.TextSlice(blockIndex = 2, text = "Final paragraph", isHeading = false, startChar = 0, endChar = 15)
            )
        )
    )

    @Test
    fun `opens at last page when openAtEnd is true`() {
        val page = ChapterPaginator.findPageIndexForPosition(
            pages = samplePages(),
            blockIndex = 0,
            charOffset = 0,
            openAtEnd = true
        )
        assertEquals(2, page)
    }

    @Test
    fun `restores exact page for split paragraph char offset`() {
        val firstSlicePage = ChapterPaginator.findPageIndexForPosition(
            pages = samplePages(),
            blockIndex = 0,
            charOffset = 4,
            openAtEnd = false
        )
        val secondSlicePage = ChapterPaginator.findPageIndexForPosition(
            pages = samplePages(),
            blockIndex = 0,
            charOffset = 15,
            openAtEnd = false
        )
        assertEquals(0, firstSlicePage)
        assertEquals(1, secondSlicePage)
    }

    @Test
    fun `restores page containing image block`() {
        val page = ChapterPaginator.findPageIndexForPosition(
            pages = samplePages(),
            blockIndex = 1,
            charOffset = 0,
            openAtEnd = false
        )
        assertEquals(1, page)
    }

    @Test
    fun `clamps out of range block index to last page`() {
        val page = ChapterPaginator.findPageIndexForPosition(
            pages = samplePages(),
            blockIndex = 99,
            charOffset = 0,
            openAtEnd = false
        )
        assertEquals(2, page)
    }
}
