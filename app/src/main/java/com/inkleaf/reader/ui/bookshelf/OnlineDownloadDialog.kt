package com.inkleaf.reader.ui.bookshelf

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.inkleaf.reader.model.DownloadState
import java.util.Locale

private data class SampleBookLink(
    val label: String,
    val title: String,
    val url: String
)

private val SAMPLE_LINKS = listOf(
    SampleBookLink(
        label = "爱丽丝梦游仙境 (EPUB)",
        title = "Alice's Adventures in Wonderland",
        url = "https://www.gutenberg.org/ebooks/11.epub3.images"
    ),
    SampleBookLink(
        label = "傲慢与偏见 (TXT)",
        title = "Pride and Prejudice",
        url = "https://www.gutenberg.org/cache/epub/1342/pg1342.txt"
    )
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnlineDownloadDialog(
    downloadState: DownloadState,
    onDismiss: () -> Unit,
    onStartDownload: (url: String, customTitle: String?) -> Unit,
    onCancelDownload: () -> Unit
) {
    var urlInput by rememberSaveable { mutableStateOf("") }
    var titleInput by rememberSaveable { mutableStateOf("") }

    val isBusy = downloadState is DownloadState.Downloading || downloadState is DownloadState.Importing

    LaunchedEffect(downloadState) {
        if (downloadState is DownloadState.Success) {
            onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = {
            if (!isBusy) onDismiss()
        },
        title = {
            Text(text = "下载并导入在线书籍")
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("书籍下载链接 (TXT / EPUB / CBZ / ZIP)") },
                    placeholder = { Text("https://example.com/book.epub") },
                    singleLine = true,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = titleInput,
                    onValueChange = { titleInput = it },
                    label = { Text("自定义书名（可选）") },
                    placeholder = { Text("留空则自动解析书名") },
                    singleLine = true,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = "公版示例书籍（点击快速填充）：",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    SAMPLE_LINKS.forEach { sample ->
                        AssistChip(
                            onClick = {
                                if (!isBusy) {
                                    urlInput = sample.url
                                    titleInput = sample.title
                                }
                            },
                            label = { Text(sample.label) },
                            enabled = !isBusy
                        )
                    }
                }

                when (downloadState) {
                    is DownloadState.Downloading -> {
                        Spacer(modifier = Modifier.height(4.dp))
                        val progress = downloadState.progress
                        if (progress != null) {
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = "正在下载：${formatBytes(downloadState.bytesRead)} / ${formatBytes(downloadState.totalBytes)} (${(progress * 100).toInt()}%)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                text = "正在下载：${formatBytes(downloadState.bytesRead)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    is DownloadState.Importing -> {
                        Spacer(modifier = Modifier.height(4.dp))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            text = "下载完成，正在解析并导入书架...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    is DownloadState.Error -> {
                        Text(
                            text = downloadState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    else -> Unit
                }
            }
        },
        confirmButton = {
            if (isBusy) {
                TextButton(onClick = onCancelDownload) {
                    Text("取消下载")
                }
            } else {
                TextButton(
                    onClick = {
                        onStartDownload(urlInput.trim(), titleInput.trim().ifEmpty { null })
                    },
                    enabled = urlInput.isNotBlank()
                ) {
                    Text("开始下载")
                }
            }
        },
        dismissButton = {
            if (!isBusy) {
                TextButton(onClick = onDismiss) {
                    Text("关闭")
                }
            }
        }
    )
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 0) return "0 B"
    return when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }
}
