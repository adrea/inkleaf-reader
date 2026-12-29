package com.inkleaf.reader.ui.bookshelf

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.inkleaf.reader.data.local.BookWithProgress
import com.inkleaf.reader.data.repository.BookRepository
import com.inkleaf.reader.model.BookFormat
import com.inkleaf.reader.model.DownloadState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * ViewModel managing bookshelf filtering, local SAF import, online download/import, and deletion.
 */
class BookshelfViewModel(
    private val repository: BookRepository
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedFormat = MutableStateFlow<BookFormat?>(null)
    val selectedFormat: StateFlow<BookFormat?> = _selectedFormat.asStateFlow()

    private val _downloadState = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val downloadState: StateFlow<DownloadState> = _downloadState.asStateFlow()

    private val _isImportingLocal = MutableStateFlow(false)
    val isImportingLocal: StateFlow<Boolean> = _isImportingLocal.asStateFlow()

    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val snackbarMessages: SharedFlow<String> = _snackbarMessages.asSharedFlow()

    private var downloadJob: Job? = null

    val books: StateFlow<List<BookWithProgress>> = combine(
        repository.observeBooksWithProgress(),
        _searchQuery,
        _selectedFormat
    ) { allBooks, query, format ->
        val trimmedQuery = query.trim()
        allBooks.filter { item ->
            val matchesFormat = format == null || item.book.format == format
            val matchesQuery = trimmedQuery.isEmpty() ||
                item.book.title.contains(trimmedQuery, ignoreCase = true) ||
                item.book.author.contains(trimmedQuery, ignoreCase = true)
            matchesFormat && matchesQuery
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    fun onSearchQueryChange(query: String) {
        _searchQuery.value = query
    }

    fun onFormatFilterChange(format: BookFormat?) {
        _selectedFormat.value = format
    }

    fun importLocalBook(uri: Uri) {
        viewModelScope.launch {
            _isImportingLocal.value = true
            try {
                val result = repository.importLocalUri(uri)
                result.onSuccess { book ->
                    _snackbarMessages.emit("已成功导入：《${book.title}》")
                }.onFailure { error ->
                    _snackbarMessages.emit(error.message ?: "导入本地文件失败")
                }
            } finally {
                _isImportingLocal.value = false
            }
        }
    }

    fun downloadOnlineBook(url: String, customTitle: String? = null) {
        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            try {
                repository.downloadAndImport(url, customTitle).collect { state ->
                    _downloadState.value = state
                    if (state is DownloadState.Success) {
                        _snackbarMessages.emit("已下载并导入：《${state.title}》")
                    }
                }
            } catch (_: CancellationException) {
                _downloadState.value = DownloadState.Idle
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        _downloadState.value = DownloadState.Idle
    }

    fun resetDownloadState() {
        if (_downloadState.value !is DownloadState.Downloading &&
            _downloadState.value !is DownloadState.Importing
        ) {
            _downloadState.value = DownloadState.Idle
        }
    }

    fun deleteBook(bookId: String) {
        viewModelScope.launch {
            repository.deleteBook(bookId)
            _snackbarMessages.emit("已从书架删除书籍")
        }
    }

    companion object {
        fun provideFactory(repository: BookRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return BookshelfViewModel(repository) as T
                }
            }
    }
}
