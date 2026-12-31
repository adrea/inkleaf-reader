package com.inkleaf.reader.ui.bookshelf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.inkleaf.reader.BuildConfig
import com.inkleaf.reader.data.local.BookWithProgress
import com.inkleaf.reader.model.AppUpdateState
import com.inkleaf.reader.model.BookFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookshelfScreen(
    viewModel: BookshelfViewModel,
    onOpenBook: (bookId: String) -> Unit
) {
    val books by viewModel.books.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val selectedFormat by viewModel.selectedFormat.collectAsStateWithLifecycle()
    val downloadState by viewModel.downloadState.collectAsStateWithLifecycle()
    val isImportingLocal by viewModel.isImportingLocal.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val showUpdateDialog by viewModel.showUpdateDialog.collectAsStateWithLifecycle()
    val updateSettings by viewModel.updateSettings.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var showDownloadDialog by remember { mutableStateOf(false) }
    var showImportSheet by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showUpdateSettingsDialog by remember { mutableStateOf(false) }
    var detailBook by remember { mutableStateOf<BookWithProgress?>(null) }
    var deleteCandidate by remember { mutableStateOf<BookWithProgress?>(null) }

    val hasPendingUpdate = updateState is AppUpdateState.UpdateAvailable ||
        updateState is AppUpdateState.ReadyToInstall

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importLocalBook(uri)
        }
    }

    val launchLocalFilePicker = {
        filePickerLauncher.launch(
            arrayOf(
                "text/plain",
                "application/epub+zip",
                "application/vnd.comicbook+zip",
                "application/x-cbz",
                "application/zip",
                "application/x-zip-compressed",
                "application/octet-stream"
            )
        )
    }

    LaunchedEffect(Unit) {
        viewModel.maybeAutoCheckForUpdate()
    }

    LaunchedEffect(Unit) {
        viewModel.snackbarMessages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "墨叶阅读",
                        fontWeight = FontWeight.SemiBold
                    )
                },
                actions = {
                    IconButton(onClick = { showDownloadDialog = true }) {
                        Icon(
                            imageVector = Icons.Rounded.CloudDownload,
                            contentDescription = "下载在线书籍"
                        )
                    }
                    IconButton(onClick = launchLocalFilePicker) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = "导入本地文件"
                        )
                    }
                    Box {
                        IconButton(onClick = { showOverflowMenu = true }) {
                            Box {
                                Icon(
                                    imageVector = Icons.Rounded.MoreVert,
                                    contentDescription = "更多选项"
                                )
                                if (hasPendingUpdate) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .align(Alignment.TopEnd)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.error)
                                    )
                                }
                            }
                        }
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false }
                        ) {
                            val checkLabel = when (val state = updateState) {
                                is AppUpdateState.UpdateAvailable -> "发现新版本 v${state.release.versionName}"
                                is AppUpdateState.ReadyToInstall -> "安装新版本 v${state.release.versionName}"
                                else -> "检查更新（v${viewModel.currentAppVersion}）"
                            }
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = checkLabel,
                                        color = if (hasPendingUpdate) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.SystemUpdate,
                                        contentDescription = null,
                                        tint = if (hasPendingUpdate) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    viewModel.openUpdateDialogOrCheck()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("更新设置") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Settings,
                                        contentDescription = null
                                    )
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    showUpdateSettingsDialog = true
                                }
                            )
                        }
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        floatingActionButton = {
            FloatingActionButton(onClick = { showImportSheet = true }) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "添加书籍"
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (isImportingLocal) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = viewModel::onSearchQueryChange,
                placeholder = { Text("搜索书名或作者") },
                leadingIcon = {
                    Icon(imageVector = Icons.Rounded.Search, contentDescription = null)
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { viewModel.onSearchQueryChange("") }) {
                            Icon(imageVector = Icons.Rounded.Close, contentDescription = "清除")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selectedFormat == null,
                    onClick = { viewModel.onFormatFilterChange(null) },
                    label = { Text("全部") }
                )
                FilterChip(
                    selected = selectedFormat == BookFormat.TXT,
                    onClick = {
                        viewModel.onFormatFilterChange(
                            if (selectedFormat == BookFormat.TXT) null else BookFormat.TXT
                        )
                    },
                    label = { Text("TXT") }
                )
                FilterChip(
                    selected = selectedFormat == BookFormat.EPUB,
                    onClick = {
                        viewModel.onFormatFilterChange(
                            if (selectedFormat == BookFormat.EPUB) null else BookFormat.EPUB
                        )
                    },
                    label = { Text("EPUB") }
                )
                FilterChip(
                    selected = selectedFormat == BookFormat.CBZ,
                    onClick = {
                        viewModel.onFormatFilterChange(
                            if (selectedFormat == BookFormat.CBZ) null else BookFormat.CBZ
                        )
                    },
                    label = { Text("CBZ") }
                )
            }

            if (books.isEmpty()) {
                EmptyBookshelfState(
                    hasFilter = searchQuery.isNotBlank() || selectedFormat != null,
                    onImportLocal = launchLocalFilePicker,
                    onDownloadOnline = { showDownloadDialog = true },
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(books, key = { it.book.id }) { item ->
                        BookItemCard(
                            item = item,
                            onClick = { onOpenBook(item.book.id) },
                            onShowDetails = { detailBook = item },
                            onRequestDelete = { deleteCandidate = item }
                        )
                    }
                }
            }
        }
    }

    if (showImportSheet) {
        ModalBottomSheet(onDismissRequest = { showImportSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp)
            ) {
                Text(
                    text = "添加书籍到书架",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                )
                ListItem(
                    headlineContent = { Text("导入本地 TXT / EPUB / CBZ / ZIP") },
                    supportingContent = { Text("从手机存储中选择电子书或漫画压缩包") },
                    leadingContent = {
                        Icon(imageVector = Icons.Rounded.FolderOpen, contentDescription = null)
                    },
                    modifier = Modifier.clickable {
                        showImportSheet = false
                        launchLocalFilePicker()
                    }
                )
                ListItem(
                    headlineContent = { Text("下载并导入在线书籍") },
                    supportingContent = { Text("输入 HTTP/HTTPS 链接自动下载并导入") },
                    leadingContent = {
                        Icon(imageVector = Icons.Rounded.CloudDownload, contentDescription = null)
                    },
                    modifier = Modifier.clickable {
                        showImportSheet = false
                        showDownloadDialog = true
                    }
                )
            }
        }
    }

    if (showDownloadDialog) {
        OnlineDownloadDialog(
            downloadState = downloadState,
            onDismiss = {
                viewModel.resetDownloadState()
                showDownloadDialog = false
            },
            onStartDownload = viewModel::downloadOnlineBook,
            onCancelDownload = viewModel::cancelDownload
        )
    }

    detailBook?.let { item ->
        val book = item.book
        val progress = item.progress
        AlertDialog(
            onDismissRequest = { detailBook = null },
            title = { Text(book.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("作者：${book.author}")
                    Text("格式：${book.format.displayLabel}")
                    Text("章节数：${book.totalChapters} 章")
                    Text("大小：${formatFileSize(book.fileSizeBytes)}")
                    Text("来源：${if (book.sourceUrl != null) "在线下载" else "本地导入"}")
                    if (book.sourceUrl != null) {
                        Text(
                            text = "链接：${book.sourceUrl}",
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    val progressDesc = if (progress != null) {
                        "${progress.chapterTitle}（${String.format(Locale.US, "%.1f%%", progress.progressPercent)}）"
                    } else {
                        "尚未开始阅读"
                    }
                    Text("阅读进度：$progressDesc")
                }
            },
            confirmButton = {
                TextButton(onClick = { detailBook = null }) {
                    Text("确定")
                }
            }
        )
    }

    deleteCandidate?.let { item ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text("删除书籍") },
            text = { Text("确定要从书架中移除《${item.book.title}》并删除其本地缓存和阅读进度吗？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteBook(item.book.id)
                        deleteCandidate = null
                    }
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteCandidate = null }) {
                    Text("取消")
                }
            }
        )
    }

    if (showUpdateDialog) {
        AppUpdateDialog(
            updateState = updateState,
            currentVersion = viewModel.currentAppVersion,
            mirrorPrefix = updateSettings.mirrorPrefix,
            onDismiss = viewModel::dismissUpdateDialog,
            onRetryCheck = { viewModel.checkForUpdate(manual = true) },
            onStartDownload = viewModel::downloadUpdateApk,
            onCancelDownload = viewModel::cancelUpdateDownload,
            onIgnoreVersion = viewModel::ignoreUpdateVersion,
            onOpenSettings = {
                viewModel.dismissUpdateDialog()
                showUpdateSettingsDialog = true
            }
        )
    }

    if (showUpdateSettingsDialog) {
        UpdateSettingsDialog(
            settings = updateSettings,
            currentVersion = viewModel.currentAppVersion,
            repository = BuildConfig.GITHUB_REPO,
            onDismiss = { showUpdateSettingsDialog = false },
            onToggleAutoCheck = viewModel::updateAutoCheckOnLaunch,
            onSaveMirrorPrefix = viewModel::saveMirrorPrefix,
            onCheckNow = { viewModel.checkForUpdate(manual = true) }
        )
    }
}

@Composable
private fun BookItemCard(
    item: BookWithProgress,
    onClick: () -> Unit,
    onShowDetails: () -> Unit,
    onRequestDelete: () -> Unit
) {
    val book = item.book
    val progress = item.progress
    var menuExpanded by remember { mutableStateOf(false) }

    Card(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BookCoverThumbnail(
                coverPath = book.coverPath,
                title = book.title,
                format = book.format
            )

            Spacer(modifier = Modifier.width(14.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = book.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    FormatBadge(label = book.format.displayLabel)
                    if (book.sourceUrl != null) {
                        FormatBadge(label = "在线")
                    }
                }

                Text(
                    text = book.author,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                val statusText = if (progress != null) {
                    "已读至：${progress.chapterTitle}"
                } else {
                    "共 ${book.totalChapters} 章 · 尚未开始"
                }

                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(2.dp))

                val percent = progress?.progressPercent ?: 0f
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LinearProgressIndicator(
                        progress = { (percent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .weight(1f)
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                    Text(
                        text = String.format(Locale.US, "%.1f%%", percent),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "更多操作"
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("书籍详情") },
                        onClick = {
                            menuExpanded = false
                            onShowDetails()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("删除书籍", color = MaterialTheme.colorScheme.error) },
                        onClick = {
                            menuExpanded = false
                            onRequestDelete()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun BookCoverThumbnail(
    coverPath: String?,
    title: String,
    format: BookFormat
) {
    val bitmap by produceState<Bitmap?>(initialValue = null, coverPath) {
        value = if (coverPath != null) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(coverPath)
                    if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
                }.getOrNull()
            }
        } else {
            null
        }
    }

    val coverModifier = Modifier
        .size(width = 58.dp, height = 82.dp)
        .clip(RoundedCornerShape(8.dp))

    if (bitmap != null) {
        Image(
            bitmap = bitmap!!.asImageBitmap(),
            contentDescription = title,
            contentScale = ContentScale.Crop,
            modifier = coverModifier
        )
    } else {
        val bgColor = when (format) {
            BookFormat.EPUB -> MaterialTheme.colorScheme.primaryContainer
            BookFormat.CBZ -> MaterialTheme.colorScheme.secondaryContainer
            BookFormat.TXT -> MaterialTheme.colorScheme.surfaceVariant
        }
        val fgColor = when (format) {
            BookFormat.EPUB -> MaterialTheme.colorScheme.onPrimaryContainer
            BookFormat.CBZ -> MaterialTheme.colorScheme.onSecondaryContainer
            BookFormat.TXT -> MaterialTheme.colorScheme.onSurfaceVariant
        }

        Box(
            modifier = coverModifier.background(bgColor),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = title.take(1).ifEmpty { "书" },
                    style = MaterialTheme.typography.titleLarge,
                    color = fgColor
                )
                Text(
                    text = format.displayLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = fgColor
                )
            }
        }
    }
}

@Composable
private fun FormatBadge(label: String) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun EmptyBookshelfState(
    hasFilter: Boolean,
    onImportLocal: () -> Unit,
    onDownloadOnline: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.Book,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(64.dp)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = if (hasFilter) "没有找到匹配的书籍" else "书架空空如也",
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = if (hasFilter) {
                "尝试调整搜索关键词或格式筛选条件"
            } else {
                "支持导入本地 TXT / EPUB / CBZ / ZIP 文件，或直接通过链接下载并导入在线书籍"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!hasFilter) {
            Spacer(modifier = Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = onImportLocal) {
                    Text("导入本地书籍")
                }
                OutlinedButton(onClick = onDownloadOnline) {
                    Text("下载在线书籍")
                }
            }
        }
    }
}

private fun formatFileSize(bytes: Long): String {
    return when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }
}
