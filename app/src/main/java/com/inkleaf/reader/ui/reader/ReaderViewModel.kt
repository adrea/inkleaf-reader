package com.inkleaf.reader.ui.reader

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.inkleaf.reader.data.local.BookEntity
import com.inkleaf.reader.data.local.ReaderPreferences
import com.inkleaf.reader.data.parser.EpubParser
import com.inkleaf.reader.data.parser.ProgressCalculator
import com.inkleaf.reader.data.repository.BookRepository
import com.inkleaf.reader.model.BookChapter
import com.inkleaf.reader.model.ChapterBlock
import com.inkleaf.reader.model.ComicPage
import com.inkleaf.reader.model.ComicReadingDirection
import com.inkleaf.reader.model.ReaderSettings
import com.inkleaf.reader.model.ReaderTheme
import com.inkleaf.reader.model.ReadingMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * UI state for the active book reader screen.
 */
data class ReaderUiState(
    val isLoading: Boolean = true,
    val book: BookEntity? = null,
    val chapters: List<BookChapter> = emptyList(),
    val currentChapterIndex: Int = 0,
    val blocks: List<ChapterBlock> = emptyList(),
    val isComicBook: Boolean = false,
    val isWebtoonComic: Boolean = false,
    val readingModeOverride: ReadingMode? = null,
    val comicPages: List<ComicPage> = emptyList(),
    val currentComicPageIndex: Int = 0,
    val comicJumpVersion: Int = 0,
    val restoreBlockIndex: Int = 0,
    val restoreOffset: Int = 0,
    val restoreAtChapterEnd: Boolean = false,
    val chapterLoadVersion: Int = 0,
    val progressPercent: Float = 0f,
    val errorMessage: String? = null
) {
    val currentChapter: BookChapter?
        get() = chapters.getOrNull(currentChapterIndex)

    val previousChapterTitle: String?
        get() = chapters.getOrNull(currentChapterIndex - 1)?.title

    val nextChapterTitle: String?
        get() = chapters.getOrNull(currentChapterIndex + 1)?.title

    fun effectiveReadingMode(globalMode: ReadingMode): ReadingMode {
        return readingModeOverride ?: if (isWebtoonComic) ReadingMode.VERTICAL_SCROLL else globalMode
    }
}

/**
 * ViewModel responsible for chapter loading, EPUB illustration loading,
 * typography/reading mode settings, and reading progress persistence.
 */
class ReaderViewModel(
    private val bookId: String,
    private val repository: BookRepository,
    private val preferences: ReaderPreferences
) : ViewModel() {

    private val _uiState = MutableStateFlow(ReaderUiState())
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    val settings: StateFlow<ReaderSettings> = preferences.settings

    private var saveProgressJob: Job? = null
    private var chapterLoadJob: Job? = null

    init {
        loadBook()
    }

    private fun loadBook() {
        chapterLoadJob?.cancel()
        chapterLoadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                val bookWithProgress = repository.getBookWithProgress(bookId)
                if (bookWithProgress == null) {
                    _uiState.update {
                        it.copy(isLoading = false, errorMessage = "未找到该书籍")
                    }
                    return@launch
                }

                val book = bookWithProgress.book
                val chapters = repository.loadChapters(book)
                if (chapters.isEmpty()) {
                    _uiState.update {
                        it.copy(isLoading = false, book = book, errorMessage = "未能解析出任何章节")
                    }
                    return@launch
                }

                val saved = bookWithProgress.progress

                if (chapters.any { it.isImageComic }) {
                    val comicPages = repository.loadComicPages(book, chapters)
                    if (comicPages.isNotEmpty()) {
                        val targetPageIndex = resolveInitialComicPage(
                            chapters = chapters,
                            comicPages = comicPages,
                            savedChapterIndex = saved?.chapterIndex,
                            savedPageInChapter = saved?.paragraphIndex
                        )
                        val activePage = comicPages[targetPageIndex]
                        val initialPercent = computeComicPercent(targetPageIndex, comicPages.size)
                        val isWebtoon = EpubParser.isWebtoonComic(comicPages)
                        _uiState.update { state ->
                            state.copy(
                                isLoading = false,
                                book = book,
                                chapters = chapters,
                                currentChapterIndex = activePage.chapterIndex.coerceIn(0, chapters.lastIndex),
                                blocks = emptyList(),
                                isComicBook = true,
                                isWebtoonComic = isWebtoon,
                                readingModeOverride = null,
                                comicPages = comicPages,
                                currentComicPageIndex = targetPageIndex,
                                comicJumpVersion = state.comicJumpVersion + 1,
                                progressPercent = initialPercent,
                                errorMessage = null
                            )
                        }
                        return@launch
                    }
                }

                val targetChapterIdx = (saved?.chapterIndex ?: 0).coerceIn(0, chapters.lastIndex)
                val targetBlockIdx = (saved?.paragraphIndex ?: 0).coerceAtLeast(0)
                val targetOffset = (saved?.scrollOffset ?: 0).coerceAtLeast(0)

                loadChapterContent(
                    book = book,
                    chapters = chapters,
                    chapterIndex = targetChapterIdx,
                    restoreBlock = targetBlockIdx,
                    restoreOffset = targetOffset,
                    openAtEnd = false
                )
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isLoading = false, errorMessage = e.message ?: "加载书籍失败")
                }
            }
        }
    }

    fun goToChapter(chapterIndex: Int, openAtEnd: Boolean = false) {
        val state = _uiState.value
        val book = state.book ?: return
        if (chapterIndex !in state.chapters.indices) return

        if (state.isComicBook && state.comicPages.isNotEmpty()) {
            val targetPage = if (openAtEnd) {
                state.comicPages.indexOfLast { it.chapterIndex == chapterIndex }
                    .takeIf { it >= 0 }
                    ?: state.chapters[chapterIndex].startPageIndex.coerceIn(0, state.comicPages.lastIndex)
            } else {
                state.comicPages.indexOfFirst { it.chapterIndex == chapterIndex }
                    .takeIf { it >= 0 }
                    ?: state.chapters[chapterIndex].startPageIndex.coerceIn(0, state.comicPages.lastIndex)
            }
            goToComicPage(targetPage)
            return
        }

        if (chapterIndex == state.currentChapterIndex && state.blocks.isNotEmpty() && !openAtEnd) return

        saveProgressJob?.cancel()
        chapterLoadJob?.cancel()
        chapterLoadJob = viewModelScope.launch {
            loadChapterContent(
                book = book,
                chapters = state.chapters,
                chapterIndex = chapterIndex,
                restoreBlock = 0,
                restoreOffset = 0,
                openAtEnd = openAtEnd
            )
            val updated = _uiState.value
            val chapter = updated.currentChapter ?: return@launch
            val savedBlock = if (openAtEnd) updated.blocks.lastIndex.coerceAtLeast(0) else 0
            repository.saveReadingProgress(
                bookId = book.id,
                chapterIndex = chapter.index,
                chapterTitle = chapter.title,
                totalChapters = updated.chapters.size,
                paragraphIndex = savedBlock,
                scrollOffset = 0,
                totalParagraphsInChapter = updated.blocks.size,
                isAtChapterEnd = openAtEnd
            )
        }
    }

    fun previousChapter(openAtEnd: Boolean = false) {
        val state = _uiState.value
        if (state.isComicBook && state.chapters.size <= 1) {
            if (state.currentComicPageIndex > 0) {
                goToComicPage(state.currentComicPageIndex - 1)
            }
            return
        }
        val prev = state.currentChapterIndex - 1
        if (prev >= 0) {
            goToChapter(prev, openAtEnd = openAtEnd)
        }
    }

    fun nextChapter() {
        val state = _uiState.value
        if (state.isComicBook && state.chapters.size <= 1) {
            if (state.currentComicPageIndex < state.comicPages.lastIndex) {
                goToComicPage(state.currentComicPageIndex + 1)
            }
            return
        }
        val next = state.currentChapterIndex + 1
        if (next <= state.chapters.lastIndex) {
            goToChapter(next, openAtEnd = false)
        }
    }

    fun goToComicPage(globalPageIndex: Int) {
        val state = _uiState.value
        val book = state.book ?: return
        if (!state.isComicBook || state.comicPages.isEmpty()) return

        val clamped = globalPageIndex.coerceIn(0, state.comicPages.lastIndex)
        val page = state.comicPages[clamped]
        val percent = computeComicPercent(clamped, state.comicPages.size)

        _uiState.update {
            it.copy(
                currentComicPageIndex = clamped,
                currentChapterIndex = page.chapterIndex.coerceIn(0, it.chapters.lastIndex),
                comicJumpVersion = it.comicJumpVersion + 1,
                progressPercent = percent
            )
        }

        saveProgressJob?.cancel()
        saveProgressJob = viewModelScope.launch {
            persistComicProgress(book.id, state.chapters.size, state.comicPages, page, percent)
        }
    }

    fun onComicPageChanged(globalPageIndex: Int) {
        val state = _uiState.value
        val book = state.book ?: return
        if (state.isLoading || !state.isComicBook || state.comicPages.isEmpty()) return

        val clamped = globalPageIndex.coerceIn(0, state.comicPages.lastIndex)
        val page = state.comicPages[clamped]
        val percent = computeComicPercent(clamped, state.comicPages.size)

        _uiState.update {
            it.copy(
                currentComicPageIndex = clamped,
                currentChapterIndex = page.chapterIndex.coerceIn(0, it.chapters.lastIndex),
                progressPercent = percent
            )
        }

        saveProgressJob?.cancel()
        saveProgressJob = viewModelScope.launch {
            delay(350L)
            persistComicProgress(book.id, state.chapters.size, state.comicPages, page, percent)
        }
    }

    fun flushComicProgress(globalPageIndex: Int) {
        saveProgressJob?.cancel()
        val state = _uiState.value
        val book = state.book ?: return
        if (state.isLoading || !state.isComicBook || state.comicPages.isEmpty()) return

        val clamped = globalPageIndex.coerceIn(0, state.comicPages.lastIndex)
        val page = state.comicPages[clamped]
        val percent = computeComicPercent(clamped, state.comicPages.size)
        viewModelScope.launch {
            persistComicProgress(book.id, state.chapters.size, state.comicPages, page, percent)
        }
    }

    private suspend fun persistComicProgress(
        bookId: String,
        totalChapters: Int,
        comicPages: List<ComicPage>,
        page: ComicPage,
        percent: Float
    ) {
        val pagesInChapter = comicPages.count { it.chapterIndex == page.chapterIndex }.coerceAtLeast(1)
        val label = "${page.chapterTitle} · 第 ${page.globalPageIndex + 1}/${comicPages.size} 页"
        repository.saveReadingProgress(
            bookId = bookId,
            chapterIndex = page.chapterIndex,
            chapterTitle = label,
            totalChapters = totalChapters,
            paragraphIndex = page.pageIndexInChapter,
            scrollOffset = 0,
            totalParagraphsInChapter = pagesInChapter,
            isAtChapterEnd = page.globalPageIndex == comicPages.lastIndex,
            progressPercentOverride = percent
        )
    }

    private fun resolveInitialComicPage(
        chapters: List<BookChapter>,
        comicPages: List<ComicPage>,
        savedChapterIndex: Int?,
        savedPageInChapter: Int?
    ): Int {
        if (savedChapterIndex == null) return 0
        if (savedChapterIndex in chapters.indices) {
            val chapterStart = comicPages.indexOfFirst { it.chapterIndex == savedChapterIndex }
                .takeIf { it >= 0 }
                ?: chapters[savedChapterIndex].startPageIndex
            val offset = (savedPageInChapter ?: 0).coerceAtLeast(0)
            return (chapterStart + offset).coerceIn(0, comicPages.lastIndex)
        }
        // Seamless compatibility for books previously saved when each page was treated as a chapter
        if (savedChapterIndex in comicPages.indices) {
            return savedChapterIndex
        }
        return comicPages.lastIndex
    }

    private fun computeComicPercent(globalPageIndex: Int, totalPages: Int): Float {
        if (totalPages <= 0) return 0f
        return ProgressCalculator.calculateOverallPercent(
            chapterIndex = 0,
            totalChapters = 1,
            paragraphIndex = globalPageIndex,
            totalParagraphsInChapter = totalPages,
            isAtChapterEnd = globalPageIndex >= totalPages - 1
        )
    }

    fun onPositionChanged(
        blockIndex: Int,
        scrollOffset: Int,
        isAtChapterEnd: Boolean,
        pageIndex: Int? = null,
        totalPages: Int? = null
    ) {
        val state = _uiState.value
        val book = state.book ?: return
        val chapter = state.currentChapter ?: return
        if (state.isLoading || state.blocks.isEmpty()) return

        val clampedBlock = blockIndex.coerceIn(0, state.blocks.lastIndex)
        val percent = computePercent(
            chapterIndex = chapter.index,
            totalChapters = state.chapters.size,
            blockIndex = clampedBlock,
            totalBlocks = state.blocks.size,
            isAtChapterEnd = isAtChapterEnd,
            pageIndex = pageIndex,
            totalPages = totalPages
        )

        _uiState.update {
            it.copy(
                restoreBlockIndex = clampedBlock,
                restoreOffset = scrollOffset.coerceAtLeast(0),
                restoreAtChapterEnd = false,
                progressPercent = percent
            )
        }

        saveProgressJob?.cancel()
        saveProgressJob = viewModelScope.launch {
            delay(350L)
            repository.saveReadingProgress(
                bookId = book.id,
                chapterIndex = chapter.index,
                chapterTitle = chapter.title,
                totalChapters = state.chapters.size,
                paragraphIndex = clampedBlock,
                scrollOffset = scrollOffset.coerceAtLeast(0),
                totalParagraphsInChapter = state.blocks.size,
                isAtChapterEnd = isAtChapterEnd,
                progressPercentOverride = percent
            )
        }
    }

    fun flushProgress(
        blockIndex: Int,
        scrollOffset: Int,
        isAtChapterEnd: Boolean,
        pageIndex: Int? = null,
        totalPages: Int? = null
    ) {
        saveProgressJob?.cancel()
        val state = _uiState.value
        val book = state.book ?: return
        val chapter = state.currentChapter ?: return
        if (state.isLoading || state.blocks.isEmpty()) return

        val clampedBlock = blockIndex.coerceIn(0, state.blocks.lastIndex)
        val percent = computePercent(
            chapterIndex = chapter.index,
            totalChapters = state.chapters.size,
            blockIndex = clampedBlock,
            totalBlocks = state.blocks.size,
            isAtChapterEnd = isAtChapterEnd,
            pageIndex = pageIndex,
            totalPages = totalPages
        )
        viewModelScope.launch {
            repository.saveReadingProgress(
                bookId = book.id,
                chapterIndex = chapter.index,
                chapterTitle = chapter.title,
                totalChapters = state.chapters.size,
                paragraphIndex = clampedBlock,
                scrollOffset = scrollOffset.coerceAtLeast(0),
                totalParagraphsInChapter = state.blocks.size,
                isAtChapterEnd = isAtChapterEnd,
                progressPercentOverride = percent
            )
        }
    }

    suspend fun loadIllustration(entryPath: String): Bitmap? {
        val book = _uiState.value.book ?: return null
        return repository.loadBookImage(book, entryPath)
    }

    suspend fun loadComicPage(page: ComicPage): Bitmap? {
        val book = _uiState.value.book ?: return null
        return repository.loadComicPageBitmap(book, page)
    }

    fun updateFontSize(sizeSp: Float) {
        preferences.updateFontSize(sizeSp)
    }

    fun updateLineHeight(multiplier: Float) {
        preferences.updateLineHeight(multiplier)
    }

    fun updateTheme(theme: ReaderTheme) {
        preferences.updateTheme(theme)
    }

    fun updateReadingMode(mode: ReadingMode) {
        if (_uiState.value.isWebtoonComic) {
            _uiState.update { it.copy(readingModeOverride = mode) }
        } else {
            preferences.updateReadingMode(mode)
        }
    }

    fun updateComicDirection(direction: ComicReadingDirection) {
        preferences.updateComicDirection(direction)
    }

    private fun computePercent(
        chapterIndex: Int,
        totalChapters: Int,
        blockIndex: Int,
        totalBlocks: Int,
        isAtChapterEnd: Boolean,
        pageIndex: Int?,
        totalPages: Int?
    ): Float {
        return if (pageIndex != null && totalPages != null && totalPages > 0) {
            ProgressCalculator.calculateOverallPercent(
                chapterIndex = chapterIndex,
                totalChapters = totalChapters,
                paragraphIndex = pageIndex,
                totalParagraphsInChapter = totalPages,
                isAtChapterEnd = isAtChapterEnd
            )
        } else {
            ProgressCalculator.calculateOverallPercent(
                chapterIndex = chapterIndex,
                totalChapters = totalChapters,
                paragraphIndex = blockIndex,
                totalParagraphsInChapter = totalBlocks,
                isAtChapterEnd = isAtChapterEnd
            )
        }
    }

    private suspend fun loadChapterContent(
        book: BookEntity,
        chapters: List<BookChapter>,
        chapterIndex: Int,
        restoreBlock: Int,
        restoreOffset: Int,
        openAtEnd: Boolean
    ) {
        _uiState.update {
            it.copy(
                isLoading = true,
                book = book,
                chapters = chapters,
                currentChapterIndex = chapterIndex,
                errorMessage = null
            )
        }

        val chapter = chapters[chapterIndex]
        val blocks = repository.loadChapterBlocks(book, chapter)
        val clampedBlock = when {
            blocks.isEmpty() -> 0
            openAtEnd -> blocks.lastIndex
            else -> restoreBlock.coerceIn(0, blocks.lastIndex)
        }
        val initialPercent = ProgressCalculator.calculateOverallPercent(
            chapterIndex = chapter.index,
            totalChapters = chapters.size,
            paragraphIndex = clampedBlock,
            totalParagraphsInChapter = blocks.size,
            isAtChapterEnd = openAtEnd
        )

        _uiState.update { state ->
            state.copy(
                isLoading = false,
                book = book,
                chapters = chapters,
                currentChapterIndex = chapterIndex,
                blocks = blocks,
                restoreBlockIndex = clampedBlock,
                restoreOffset = if (openAtEnd) 0 else restoreOffset,
                restoreAtChapterEnd = openAtEnd,
                chapterLoadVersion = state.chapterLoadVersion + 1,
                progressPercent = initialPercent
            )
        }
    }

    companion object {
        fun provideFactory(
            bookId: String,
            repository: BookRepository,
            preferences: ReaderPreferences
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return ReaderViewModel(bookId, repository, preferences) as T
            }
        }
    }
}
