package com.inkleaf.reader.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.inkleaf.reader.model.BookFormat

/**
 * Database record for an imported e-book stored in app-private storage.
 */
@Entity(tableName = "books")
data class BookEntity(
    @PrimaryKey val id: String,
    val title: String,
    val author: String,
    val format: BookFormat,
    val filePath: String,
    val coverPath: String?,
    val sourceUrl: String?,
    val fileSizeBytes: Long,
    val fileHash: String,
    val totalChapters: Int,
    val addedAt: Long,
    val lastReadAt: Long?
)
