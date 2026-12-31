package com.inkleaf.reader.ui.bookshelf

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.inkleaf.reader.data.local.BookWithProgress
import com.inkleaf.reader.data.repository.BookRepository
import com.inkleaf.reader.data.update.AppUpdateManager
import com.inkleaf.reader.model.AppReleaseInfo
import com.inkleaf.reader.model.AppUpdateState
import com.inkleaf.reader.model.BookFormat
import com.inkleaf.reader.model.DownloadState
import com.inkleaf.reader.model.UpdateSettings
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
 * ViewModel managing bookshelf filtering, local SAF import, online download/import, deletion,
 * and in-app update checking/downloading.
 */
class BookshelfViewModel(
    private val repository: BookRepository,
    private val appUpdateManager: AppUpdateManager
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

    private val _updateState = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val updateState: StateFlow<AppUpdateState> = _updateState.asStateFlow()

    private val _showUpdateDialog = MutableStateFlow(false)
    val showUpdateDialog: StateFlow<Boolean> = _showUpdateDialog.asStateFlow()

    val updateSettings: StateFlow<UpdateSettings> = appUpdateManager.settings

    val currentAppVersion: String = appUpdateManager.currentVersionName

    private var downloadJob: Job? = null
    private var updateCheckJob: Job? = null
    private var updateDownloadJob: Job? = null
    private var autoCheckTriggered = false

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

    fun maybeAutoCheckForUpdate() {
        if (autoCheckTriggered) return
        autoCheckTriggered = true
        if (!appUpdateManager.shouldRunAutoCheck()) return
        checkForUpdate(manual = false)
    }

    fun openUpdateDialogOrCheck() {
        when (val state = _updateState.value) {
            is AppUpdateState.UpdateAvailable,
            is AppUpdateState.Downloading -> {
                _showUpdateDialog.value = true
            }

            is AppUpdateState.ReadyToInstall -> {
                if (state.apkFile.exists()) {
                    _showUpdateDialog.value = true
                } else {
                    checkForUpdate(manual = true)
                }
            }

            else -> checkForUpdate(manual = true)
        }
    }

    fun checkForUpdate(manual: Boolean) {
        if (_updateState.value is AppUpdateState.Downloading) {
            if (manual) _showUpdateDialog.value = true
            return
        }
        val ready = _updateState.value as? AppUpdateState.ReadyToInstall
        if (manual && ready != null && ready.apkFile.exists()) {
            _showUpdateDialog.value = true
            return
        }

        updateCheckJob?.cancel()
        updateCheckJob = viewModelScope.launch {
            if (manual) {
                _showUpdateDialog.value = true
            }
            _updateState.value = AppUpdateState.Checking(isManual = manual)
            val result = appUpdateManager.checkForUpdate(manual = manual)
            _updateState.value = result
            if (!manual && result is AppUpdateState.UpdateAvailable) {
                _showUpdateDialog.value = true
            }
        }
    }

    fun downloadUpdateApk(release: AppReleaseInfo) {
        updateDownloadJob?.cancel()
        _showUpdateDialog.value = true
        updateDownloadJob = viewModelScope.launch {
            try {
                appUpdateManager.downloadReleaseApk(release).collect { state ->
                    _updateState.value = state
                }
            } catch (_: CancellationException) {
                _updateState.value = AppUpdateState.UpdateAvailable(
                    release = release,
                    currentVersion = currentAppVersion,
                    isManual = true
                )
            }
        }
    }

    fun cancelUpdateDownload() {
        val release = (_updateState.value as? AppUpdateState.Downloading)?.release
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        if (release != null) {
            _updateState.value = AppUpdateState.UpdateAvailable(
                release = release,
                currentVersion = currentAppVersion,
                isManual = true
            )
        } else {
            _updateState.value = AppUpdateState.Idle
        }
    }

    fun ignoreUpdateVersion(versionName: String) {
        appUpdateManager.ignoreVersion(versionName)
        _showUpdateDialog.value = false
        _updateState.value = AppUpdateState.Idle
        viewModelScope.launch {
            _snackbarMessages.emit("已忽略 v$versionName 提醒，后续仍可手动检查更新")
        }
    }

    fun dismissUpdateDialog() {
        if (_updateState.value is AppUpdateState.Downloading ||
            _updateState.value is AppUpdateState.Checking
        ) {
            return
        }
        _showUpdateDialog.value = false
        if (_updateState.value is AppUpdateState.UpToDate || _updateState.value is AppUpdateState.Error) {
            _updateState.value = AppUpdateState.Idle
        }
    }

    fun updateAutoCheckOnLaunch(enabled: Boolean) {
        appUpdateManager.updateAutoCheckOnLaunch(enabled)
    }

    fun saveMirrorPrefix(prefix: String): String? {
        val error = appUpdateManager.updateMirrorPrefix(prefix)
        if (error == null) {
            viewModelScope.launch {
                val msg = if (prefix.isBlank()) "已恢复直连 GitHub" else "已保存 GitHub 加速前缀"
                _snackbarMessages.emit(msg)
            }
        }
        return error
    }

    companion object {
        fun provideFactory(
            repository: BookRepository,
            appUpdateManager: AppUpdateManager
        ): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return BookshelfViewModel(repository, appUpdateManager) as T
                }
            }
    }
}
