package com.inkleaf.reader.model

/**
 * Structured content element inside a parsed chapter, preserving document order
 * for both text paragraphs/headings and embedded EPUB illustrations.
 */
sealed interface ChapterBlock {
    data class Text(
        val text: String,
        val isHeading: Boolean = false
    ) : ChapterBlock

    data class Image(
        val entryPath: String,
        val caption: String? = null
    ) : ChapterBlock
}
