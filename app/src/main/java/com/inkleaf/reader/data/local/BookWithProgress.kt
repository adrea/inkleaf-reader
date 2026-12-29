package com.inkleaf.reader.data.local

import androidx.room.Embedded
import androidx.room.Relation

/**
 * Combined view of a book and its latest reading progress.
 */
data class BookWithProgress(
    @Embedded val book: BookEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "bookId"
    )
    val progress: ReadingProgressEntity?
)
