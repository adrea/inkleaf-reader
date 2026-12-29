package com.inkleaf.reader.data.local

import androidx.room.TypeConverter
import com.inkleaf.reader.model.BookFormat

/**
 * Room type converter for [BookFormat].
 */
class BookFormatConverter {
    @TypeConverter
    fun fromBookFormat(format: BookFormat): String = format.name

    @TypeConverter
    fun toBookFormat(value: String): BookFormat = BookFormat.valueOf(value)
}
