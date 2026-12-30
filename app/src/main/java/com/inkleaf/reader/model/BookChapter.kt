package com.inkleaf.reader.model

/**
 * Represents a single navigable chapter within a TXT or EPUB book.
 * For fixed-layout / comic EPUBs, multiple spine XHTML pages may be grouped into one chapter.
 */
data class BookChapter(
    val index: Int,
    val title: String,
    val href: String? = null,
    val startCharOffset: Int = 0,
    val endCharOffset: Int = 0,
    val pageHrefs: List<String> = emptyList(),
    val startPageIndex: Int = 0,
    val isImageComic: Boolean = false
)

/**
 * Represents a single renderable image page (or vertical tile slice of a tall webtoon strip)
 * inside a fixed-layout / comic / webtoon EPUB.
 */
data class ComicPage(
    val globalPageIndex: Int,
    val chapterIndex: Int,
    val chapterTitle: String,
    val pageIndexInChapter: Int,
    val entryPath: String,
    val imageWidth: Int = 0,
    val imageHeight: Int = 0,
    val cropTopPx: Int = 0,
    val cropHeightPx: Int = 0
) {
    val hasCropRegion: Boolean
        get() = cropHeightPx > 0 && imageWidth > 0 && imageHeight > 0

    val displayWidth: Int
        get() = imageWidth

    val displayHeight: Int
        get() = if (cropHeightPx > 0) cropHeightPx else imageHeight

    val cacheKey: String
        get() = if (hasCropRegion) "$entryPath#$cropTopPx:$cropHeightPx" else entryPath
}
