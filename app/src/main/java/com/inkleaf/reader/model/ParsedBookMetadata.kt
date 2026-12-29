package com.inkleaf.reader.model

/**
 * Extracted metadata and optional cover image from an imported e-book.
 */
data class ParsedBookMetadata(
    val title: String,
    val author: String,
    val format: BookFormat,
    val totalChapters: Int,
    val coverBytes: ByteArray? = null,
    val coverExtension: String? = null
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as ParsedBookMetadata

        if (title != other.title) return false
        if (author != other.author) return false
        if (format != other.format) return false
        if (totalChapters != other.totalChapters) return false
        if (!coverBytes.contentEquals(other.coverBytes)) return false
        if (coverExtension != other.coverExtension) return false

        return true
    }

    override fun hashCode(): Int {
        var result = title.hashCode()
        result = 31 * result + author.hashCode()
        result = 31 * result + format.hashCode()
        result = 31 * result + totalChapters
        result = 31 * result + (coverBytes?.contentHashCode() ?: 0)
        result = 31 * result + (coverExtension?.hashCode() ?: 0)
        return result
    }
}
