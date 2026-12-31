package com.inkleaf.reader.data.local

import android.content.Context
import android.content.SharedPreferences
import com.inkleaf.reader.model.ComicReadingDirection
import com.inkleaf.reader.model.ReaderSettings
import com.inkleaf.reader.model.ReaderTheme
import com.inkleaf.reader.model.ReadingMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persists reader typography, reading mode, comic paging direction, and theme preferences using SharedPreferences.
 */
class ReaderPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<ReaderSettings> = _settings.asStateFlow()

    fun updateFontSize(fontSizeSp: Float) {
        val clamped = fontSizeSp.coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE)
        prefs.edit().putFloat(KEY_FONT_SIZE, clamped).apply()
        _settings.value = _settings.value.copy(fontSizeSp = clamped)
    }

    fun updateLineHeight(multiplier: Float) {
        val clamped = multiplier.coerceIn(1.2f, 2.2f)
        prefs.edit().putFloat(KEY_LINE_HEIGHT, clamped).apply()
        _settings.value = _settings.value.copy(lineHeightMultiplier = clamped)
    }

    fun updateTheme(theme: ReaderTheme) {
        prefs.edit().putString(KEY_THEME, theme.name).apply()
        _settings.value = _settings.value.copy(theme = theme)
    }

    fun updateReadingMode(mode: ReadingMode) {
        prefs.edit().putString(KEY_READING_MODE, mode.name).apply()
        _settings.value = _settings.value.copy(readingMode = mode)
    }

    fun updateComicDirection(direction: ComicReadingDirection) {
        prefs.edit().putString(KEY_COMIC_DIRECTION, direction.name).apply()
        _settings.value = _settings.value.copy(comicDirection = direction)
    }

    private fun loadSettings(): ReaderSettings {
        val fontSize = prefs.getFloat(KEY_FONT_SIZE, 18f).coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE)
        val lineHeight = prefs.getFloat(KEY_LINE_HEIGHT, 1.6f).coerceIn(1.2f, 2.2f)
        val themeName = prefs.getString(KEY_THEME, ReaderTheme.SEPIA.name)
        val theme = runCatching {
            ReaderTheme.valueOf(themeName ?: ReaderTheme.SEPIA.name)
        }.getOrDefault(ReaderTheme.SEPIA)

        val modeName = prefs.getString(KEY_READING_MODE, ReadingMode.HORIZONTAL_PAGING.name)
        val readingMode = runCatching {
            ReadingMode.valueOf(modeName ?: ReadingMode.HORIZONTAL_PAGING.name)
        }.getOrDefault(ReadingMode.HORIZONTAL_PAGING)

        val directionName = prefs.getString(KEY_COMIC_DIRECTION, ComicReadingDirection.LTR.name)
        val comicDirection = runCatching {
            ComicReadingDirection.valueOf(directionName ?: ComicReadingDirection.LTR.name)
        }.getOrDefault(ComicReadingDirection.LTR)

        return ReaderSettings(
            fontSizeSp = fontSize,
            lineHeightMultiplier = lineHeight,
            theme = theme,
            readingMode = readingMode,
            comicDirection = comicDirection
        )
    }

    companion object {
        private const val PREFS_NAME = "reader_preferences"
        private const val KEY_FONT_SIZE = "font_size_sp"
        private const val KEY_LINE_HEIGHT = "line_height_multiplier"
        private const val KEY_THEME = "reader_theme"
        private const val KEY_READING_MODE = "reading_mode"
        private const val KEY_COMIC_DIRECTION = "comic_reading_direction"
        const val MIN_FONT_SIZE = 14f
        const val MAX_FONT_SIZE = 28f
    }
}
