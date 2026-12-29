package com.inkleaf.reader

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.inkleaf.reader.data.repository.BookRepository
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * One-shot navigation and feedback events produced when handling external file intents.
 */
sealed interface ExternalImportEvent {
    data class OpenBook(
        val bookId: String,
        val title: String,
        val alreadyExisted: Boolean
    ) : ExternalImportEvent

    data class ShowError(val message: String) : ExternalImportEvent
}

/**
 * Activity-scoped ViewModel coordinating external VIEW/SEND book imports so they survive
 * configuration changes and work regardless of which destination is currently active.
 */
class ExternalImportViewModel(
    private val repository: BookRepository
) : ViewModel() {

    private val _isImporting = MutableStateFlow(false)
    val isImporting: StateFlow<Boolean> = _isImporting.asStateFlow()

    private val _events = Channel<ExternalImportEvent>(Channel.BUFFERED)
    val events: Flow<ExternalImportEvent> = _events.receiveAsFlow()

    fun handleRequest(request: ExternalBookRequest) {
        when (request) {
            is ExternalBookRequest.Unsupported -> {
                _events.trySend(ExternalImportEvent.ShowError(request.message))
            }

            is ExternalBookRequest.OpenFile -> {
                importAndOpen(request.uri, request.mimeType)
            }
        }
    }

    private fun importAndOpen(uri: Uri, mimeType: String?) {
        viewModelScope.launch {
            _isImporting.value = true
            try {
                val result = repository.importOrOpenLocalUri(
                    uri = uri,
                    fallbackMimeType = mimeType
                )
                result.onSuccess { outcome ->
                    _events.send(
                        ExternalImportEvent.OpenBook(
                            bookId = outcome.book.id,
                            title = outcome.book.title,
                            alreadyExisted = outcome.alreadyExisted
                        )
                    )
                }.onFailure { error ->
                    _events.send(
                        ExternalImportEvent.ShowError(
                            error.message ?: "导入外部文件失败"
                        )
                    )
                }
            } finally {
                _isImporting.value = false
            }
        }
    }

    companion object {
        fun provideFactory(repository: BookRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return ExternalImportViewModel(repository) as T
                }
            }
    }
}
