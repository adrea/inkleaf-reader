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
 * Represents a single full-page image inside a fixed-layout / comic EPUB.
 */
data class ComicPage(
    val globalPageIndex: Int,
    val chapterIndex: Int,
    val chapterTitle: String,
    val pageIndexInChapter: Int,
    val entryPath: String
)
