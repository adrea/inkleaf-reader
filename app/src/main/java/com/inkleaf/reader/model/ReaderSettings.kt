package com.inkleaf.reader.model

/**
 * Color themes available inside the reader view.
 */
enum class ReaderTheme(val label: String) {
    LIGHT("纸白"),
    SEPIA("羊皮纸"),
    DARK("夜间")
}

/**
 * Navigation / pagination modes supported by the reader view.
 */
enum class ReadingMode(val label: String) {
    HORIZONTAL_PAGING("左右翻页"),
    VERTICAL_SCROLL("上下滚动")
}

/**
 * Horizontal paging direction for manga / comic books.
 */
enum class ComicReadingDirection(val label: String) {
    LTR("从左到右"),
    RTL("从右到左（日漫）")
}

/**
 * User-configurable typography and appearance settings for the reader.
 */
data class ReaderSettings(
    val fontSizeSp: Float = 18f,
    val lineHeightMultiplier: Float = 1.6f,
    val theme: ReaderTheme = ReaderTheme.SEPIA,
    val readingMode: ReadingMode = ReadingMode.HORIZONTAL_PAGING,
    val comicDirection: ComicReadingDirection = ComicReadingDirection.LTR
)
