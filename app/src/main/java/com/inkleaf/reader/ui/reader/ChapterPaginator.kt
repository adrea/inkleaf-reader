package com.inkleaf.reader.ui.reader

import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import com.inkleaf.reader.model.ChapterBlock
import kotlin.math.ceil

/**
 * A renderable slice of a [ChapterBlock] assigned to a specific horizontal page.
 */
sealed interface PageSlice {
    val blockIndex: Int

    data class TextSlice(
        override val blockIndex: Int,
        val text: String,
        val isHeading: Boolean,
        val startChar: Int,
        val endChar: Int
    ) : PageSlice

    data class ImageSlice(
        override val blockIndex: Int,
        val image: ChapterBlock.Image,
        val maxHeightPx: Int
    ) : PageSlice
}

/**
 * A single screen-sized page within a chapter for horizontal page-turn reading mode.
 */
data class ReaderPage(
    val pageIndex: Int,
    val showChapterHeader: Boolean,
    val slices: List<PageSlice>
) {
    val firstBlockIndex: Int
        get() = slices.firstOrNull()?.blockIndex ?: 0

    val firstCharOffset: Int
        get() = (slices.firstOrNull() as? PageSlice.TextSlice)?.startChar ?: 0
}

/**
 * Measures and paginates chapter blocks accurately against the live viewport dimensions
 * using Compose [TextMeasurer], preventing clipped lines and accommodating EPUB illustrations.
 */
object ChapterPaginator {

    fun paginate(
        chapterTitle: String,
        blocks: List<ChapterBlock>,
        textMeasurer: TextMeasurer,
        bodyStyle: TextStyle,
        headingStyle: TextStyle,
        chapterHeaderStyle: TextStyle,
        contentWidthPx: Int,
        contentHeightPx: Int,
        paragraphSpacingPx: Int,
        headerExtraHeightPx: Int
    ): List<ReaderPage> {
        if (blocks.isEmpty()) {
            return listOf(ReaderPage(pageIndex = 0, showChapterHeader = true, slices = emptyList()))
        }
        if (contentWidthPx <= 0 || contentHeightPx <= 0) {
            val fallbackSlices = blocks.mapIndexed { idx, block ->
                when (block) {
                    is ChapterBlock.Text -> PageSlice.TextSlice(
                        blockIndex = idx,
                        text = block.text,
                        isHeading = block.isHeading,
                        startChar = 0,
                        endChar = block.text.length
                    )
                    is ChapterBlock.Image -> PageSlice.ImageSlice(
                        blockIndex = idx,
                        image = block,
                        maxHeightPx = 600
                    )
                }
            }
            return listOf(ReaderPage(pageIndex = 0, showChapterHeader = true, slices = fallbackSlices))
        }

        val widthConstraints = Constraints(maxWidth = contentWidthPx)
        val pages = mutableListOf<ReaderPage>()
        var currentSlices = mutableListOf<PageSlice>()
        var isFirstPage = true

        val headerHeightPx = if (chapterTitle.isNotBlank()) {
            val headerResult = textMeasurer.measure(
                text = chapterTitle,
                style = chapterHeaderStyle,
                constraints = widthConstraints
            )
            headerResult.size.height + headerExtraHeightPx
        } else {
            0
        }

        var remainingHeightPx = (contentHeightPx - headerHeightPx).coerceAtLeast(0)

        fun flushPage() {
            pages.add(
                ReaderPage(
                    pageIndex = pages.size,
                    showChapterHeader = isFirstPage,
                    slices = currentSlices.toList()
                )
            )
            currentSlices = mutableListOf()
            isFirstPage = false
            remainingHeightPx = contentHeightPx
        }

        val minImageHeightPx = (contentHeightPx * 0.42f).toInt().coerceAtLeast(180)
        val defaultImageHeightPx = (contentHeightPx * 0.58f).toInt().coerceAtLeast(minImageHeightPx)

        blocks.forEachIndexed { blockIndex, block ->
            when (block) {
                is ChapterBlock.Image -> {
                    if (currentSlices.isNotEmpty() && remainingHeightPx < minImageHeightPx) {
                        flushPage()
                    } else if (isFirstPage && currentSlices.isEmpty() && remainingHeightPx < minImageHeightPx) {
                        flushPage()
                    }

                    val nextBlock = blocks.getOrNull(blockIndex + 1)
                    val isStandaloneImagePage = currentSlices.isEmpty() &&
                        (!isFirstPage || blocks.size == 1) &&
                        (nextBlock == null || nextBlock is ChapterBlock.Image)

                    val captionReservePx = if (block.caption != null) 64 else 0
                    val allocatedHeight = if (isStandaloneImagePage) {
                        (remainingHeightPx - captionReservePx).coerceAtLeast(minImageHeightPx)
                    } else {
                        (defaultImageHeightPx - captionReservePx)
                            .coerceAtMost((remainingHeightPx - captionReservePx).coerceAtLeast(120))
                    }

                    currentSlices.add(
                        PageSlice.ImageSlice(
                            blockIndex = blockIndex,
                            image = block,
                            maxHeightPx = allocatedHeight
                        )
                    )
                    remainingHeightPx = (remainingHeightPx - allocatedHeight - captionReservePx - paragraphSpacingPx)
                        .coerceAtLeast(0)

                    if (isStandaloneImagePage || remainingHeightPx < paragraphSpacingPx * 2) {
                        flushPage()
                    }
                }

                is ChapterBlock.Text -> {
                    val style = if (block.isHeading) headingStyle else bodyStyle
                    val fullText = block.text
                    var cursor = 0

                    while (cursor < fullText.length) {
                        val segment = fullText.substring(cursor)
                        val layoutResult = textMeasurer.measure(
                            text = segment,
                            style = style,
                            constraints = widthConstraints
                        )

                        var lastFittingLine = -1
                        for (line in 0 until layoutResult.lineCount) {
                            if (ceil(layoutResult.getLineBottom(line)).toInt() <= remainingHeightPx) {
                                lastFittingLine = line
                            } else {
                                break
                            }
                        }

                        if (lastFittingLine == -1) {
                            if (currentSlices.isNotEmpty() || (isFirstPage && remainingHeightPx < contentHeightPx)) {
                                flushPage()
                                continue
                            } else {
                                // Viewport is smaller than a single line; force 1 line to guarantee forward progress
                                lastFittingLine = 0
                            }
                        }

                        val relativeEnd = layoutResult.getLineEnd(lastFittingLine, visibleEnd = false)
                            .coerceIn(1, segment.length)
                        val sliceText = segment.substring(0, relativeEnd).trimEnd('\n')

                        if (sliceText.isNotEmpty()) {
                            currentSlices.add(
                                PageSlice.TextSlice(
                                    blockIndex = blockIndex,
                                    text = sliceText,
                                    isHeading = block.isHeading,
                                    startChar = cursor,
                                    endChar = cursor + relativeEnd
                                )
                            )
                        }

                        val usedHeightPx = ceil(layoutResult.getLineBottom(lastFittingLine)).toInt()
                        remainingHeightPx = (remainingHeightPx - usedHeightPx - paragraphSpacingPx)
                            .coerceAtLeast(0)
                        cursor += relativeEnd

                        if (cursor < fullText.length) {
                            flushPage()
                        }
                    }
                }
            }
        }

        if (currentSlices.isNotEmpty() || pages.isEmpty()) {
            flushPage()
        }

        return pages
    }

    /**
     * Resolves the target page index for restoring saved progress or opening at the end of a chapter.
     */
    fun findPageIndexForPosition(
        pages: List<ReaderPage>,
        blockIndex: Int,
        charOffset: Int,
        openAtEnd: Boolean
    ): Int {
        if (pages.isEmpty()) return 0
        if (openAtEnd) return pages.lastIndex

        val targetBlock = blockIndex.coerceAtLeast(0)
        val targetChar = charOffset.coerceAtLeast(0)

        // First try an exact match on blockIndex + charOffset range
        pages.forEachIndexed { pageIdx, page ->
            val matched = page.slices.any { slice ->
                when (slice) {
                    is PageSlice.TextSlice -> {
                        slice.blockIndex == targetBlock &&
                            targetChar >= slice.startChar &&
                            targetChar < slice.endChar.coerceAtLeast(slice.startChar + 1)
                    }
                    is PageSlice.ImageSlice -> slice.blockIndex == targetBlock
                }
            }
            if (matched) return pageIdx
        }

        // Next try the first page containing the target block (or the next available block)
        pages.forEachIndexed { pageIdx, page ->
            if (page.slices.any { it.blockIndex >= targetBlock }) {
                return pageIdx
            }
        }

        return pages.lastIndex
    }
}
