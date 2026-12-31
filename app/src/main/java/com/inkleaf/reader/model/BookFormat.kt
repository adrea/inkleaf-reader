package com.inkleaf.reader.model

/**
 * Supported e-book file formats.
 */
enum class BookFormat(val fileExtension: String, val displayLabel: String) {
    TXT("txt", "TXT"),
    EPUB("epub", "EPUB"),
    CBZ("cbz", "CBZ")
}
