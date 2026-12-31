package com.inkleaf.reader.ui.bookshelf

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.inkleaf.reader.data.update.ApkInstaller
import com.inkleaf.reader.model.AppReleaseInfo
import com.inkleaf.reader.model.AppUpdateState
import com.inkleaf.reader.model.UpdateSettings
import java.io.File
import java.util.Locale

@Composable
fun AppUpdateDialog(
    updateState: AppUpdateState,
    currentVersion: String,
    mirrorPrefix: String,
    onDismiss: () -> Unit,
    onRetryCheck: () -> Unit,
    onStartDownload: (AppReleaseInfo) -> Unit,
    onCancelDownload: () -> Unit,
    onIgnoreVersion: (String) -> Unit,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    var pendingInstallFile by remember { mutableStateOf<File?>(null) }
    var hasPermission by remember(updateState) {
        mutableStateOf(ApkInstaller.canRequestPackageInstalls(context))
    }

    val unknownSourcesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        val granted = ApkInstaller.canRequestPackageInstalls(context)
        hasPermission = granted
        val targetFile = pendingInstallFile
        if (granted && targetFile != null && targetFile.exists()) {
            pendingInstallFile = null
            launchApkInstaller(context, targetFile)
        }
    }

    // Automatically launch the installer once right after a download finishes if permission is already granted.
    val readyState = updateState as? AppUpdateState.ReadyToInstall
    LaunchedEffect(readyState?.apkFile?.absolutePath) {
        if (readyState != null && readyState.apkFile.exists()) {
            val granted = ApkInstaller.canRequestPackageInstalls(context)
            hasPermission = granted
            if (granted) {
                launchApkInstaller(context, readyState.apkFile)
            }
        }
    }

    val isDownloading = updateState is AppUpdateState.Downloading
    val isChecking = updateState is AppUpdateState.Checking

    AlertDialog(
        onDismissRequest = {
            if (!isDownloading && !isChecking) onDismiss()
        },
        title = {
            val titleText = when (updateState) {
                is AppUpdateState.Checking -> "正在检查更新"
                is AppUpdateState.UpToDate -> "已是最新版本"
                is AppUpdateState.UpdateAvailable -> "发现新版本 v${updateState.release.versionName}"
                is AppUpdateState.Downloading -> "正在下载 v${updateState.release.versionName}"
                is AppUpdateState.ReadyToInstall -> "安装包已就绪"
                is AppUpdateState.Error -> "更新失败"
                AppUpdateState.Idle -> "检查更新"
            }
            Text(text = titleText)
        },
        text = {
            when (updateState) {
                is AppUpdateState.Checking -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.5.dp
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "正在获取最新 Release 信息...",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = if (mirrorPrefix.isNotBlank()) {
                                    "当前已启用加速前缀"
                                } else {
                                    "当前版本：v$currentVersion"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                is AppUpdateState.UpToDate -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "当前版本 v${updateState.currentVersion} 已是最新版本（云端最新：v${updateState.latestVersion}）。",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (mirrorPrefix.isNotBlank()) {
                            Text(
                                text = "加速前缀：$mirrorPrefix",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                is AppUpdateState.UpdateAvailable -> {
                    val release = updateState.release
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "版本变更：v${updateState.currentVersion} → v${release.versionName}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        val sizePart = if (release.apkSizeBytes > 0L) {
                            "安装包大小：${formatUpdateBytes(release.apkSizeBytes)}"
                        } else {
                            "安装包：${release.apkAssetName}"
                        }
                        val datePart = release.publishedAt?.take(10)?.let { " · 发布于 $it" }.orEmpty()
                        Text(
                            text = "$sizePart$datePart",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (mirrorPrefix.isNotBlank()) {
                            Text(
                                text = "将通过加速前缀下载：$mirrorPrefix",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 220.dp)
                                    .verticalScroll(rememberScrollState())
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "更新日志",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = release.releaseNotes.ifBlank { "本次更新包含稳定性改进与功能优化。" },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }

                is AppUpdateState.Downloading -> {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = updateState.release.apkAssetName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val progress = updateState.progress
                        if (progress != null) {
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = "${formatUpdateBytes(updateState.bytesRead)} / ${formatUpdateBytes(updateState.totalBytes)} (${(progress * 100).toInt()}%)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                text = "已下载：${formatUpdateBytes(updateState.bytesRead)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                is AppUpdateState.ReadyToInstall -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "v${updateState.release.versionName} 安装包已下载完成。",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (updateState.sha256Verified) {
                            Text(
                                text = "SHA-256 完整性校验已通过",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (!hasPermission) {
                            Text(
                                text = "Android 系统要求先授予本应用「安装未知应用」权限，授权后即可直接覆盖安装，不会清除本地书架和阅读进度。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            Text(
                                text = "如系统安装界面未自动弹出，可点击下方按钮手动调起安装（覆盖安装将保留本地书架与进度）。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                is AppUpdateState.Error -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = updateState.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        Text(
                            text = "如果直连 GitHub 较慢或超时，可在「更新设置」中配置加速前缀。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                AppUpdateState.Idle -> Unit
            }
        },
        confirmButton = {
            when (updateState) {
                is AppUpdateState.Checking -> Unit

                is AppUpdateState.UpToDate -> {
                    TextButton(onClick = onDismiss) {
                        Text("确定")
                    }
                }

                is AppUpdateState.UpdateAvailable -> {
                    TextButton(onClick = { onStartDownload(updateState.release) }) {
                        Text("立即更新")
                    }
                }

                is AppUpdateState.Downloading -> {
                    TextButton(onClick = onCancelDownload) {
                        Text("取消下载")
                    }
                }

                is AppUpdateState.ReadyToInstall -> {
                    TextButton(
                        onClick = {
                            val file = updateState.apkFile
                            if (!file.exists()) {
                                Toast.makeText(context, "安装包已失效，请重新下载", Toast.LENGTH_SHORT).show()
                                onStartDownload(updateState.release)
                            } else if (ApkInstaller.canRequestPackageInstalls(context)) {
                                hasPermission = true
                                launchApkInstaller(context, file)
                            } else {
                                pendingInstallFile = file
                                unknownSourcesLauncher.launch(
                                    ApkInstaller.createUnknownAppSourcesIntent(context)
                                )
                            }
                        }
                    ) {
                        Text(if (hasPermission) "立即安装" else "前往授权安装")
                    }
                }

                is AppUpdateState.Error -> {
                    TextButton(
                        onClick = {
                            val release = updateState.release
                            if (release != null) {
                                onStartDownload(release)
                            } else {
                                onRetryCheck()
                            }
                        }
                    ) {
                        Text("重试")
                    }
                }

                AppUpdateState.Idle -> {
                    TextButton(onClick = onDismiss) {
                        Text("关闭")
                    }
                }
            }
        },
        dismissButton = {
            when (updateState) {
                is AppUpdateState.UpdateAvailable -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (!updateState.isManual) {
                            TextButton(onClick = { onIgnoreVersion(updateState.release.versionName) }) {
                                Text("忽略此版")
                            }
                        }
                        TextButton(onClick = onDismiss) {
                            Text("稍后")
                        }
                    }
                }

                is AppUpdateState.Error -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = onOpenSettings) {
                            Text("更新设置")
                        }
                        TextButton(onClick = onDismiss) {
                            Text("关闭")
                        }
                    }
                }

                is AppUpdateState.ReadyToInstall -> {
                    TextButton(onClick = onDismiss) {
                        Text("稍后安装")
                    }
                }

                is AppUpdateState.UpToDate -> {
                    TextButton(onClick = onOpenSettings) {
                        Text("更新设置")
                    }
                }

                else -> Unit
            }
        }
    )
}

@Composable
fun UpdateSettingsDialog(
    settings: UpdateSettings,
    currentVersion: String,
    repository: String,
    onDismiss: () -> Unit,
    onToggleAutoCheck: (Boolean) -> Unit,
    onSaveMirrorPrefix: (String) -> String?,
    onCheckNow: () -> Unit
) {
    var mirrorInput by rememberSaveable(settings.mirrorPrefix) {
        mutableStateOf(settings.mirrorPrefix)
    }
    var validationError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("应用更新设置") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "当前版本：v$currentVersion · 仓库：$repository",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "启动时自动检查更新",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = "每 6 小时最多静默检查一次",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.autoCheckOnLaunch,
                        onCheckedChange = onToggleAutoCheck
                    )
                }

                OutlinedTextField(
                    value = mirrorInput,
                    onValueChange = {
                        mirrorInput = it
                        validationError = null
                    },
                    label = { Text("GitHub 加速前缀（可选）") },
                    placeholder = { Text("例如 https://gh-proxy.com/") },
                    supportingText = {
                        Text(
                            text = validationError
                                ?: "留空则直连 GitHub；支持前缀拼接或使用 {url} 占位符模板"
                        )
                    },
                    isError = validationError != null,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (mirrorInput.isNotBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = {
                                mirrorInput = ""
                                validationError = null
                            }
                        ) {
                            Text("清空（恢复直连）")
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = {
                        val err = onSaveMirrorPrefix(mirrorInput)
                        if (err != null) {
                            validationError = err
                        } else {
                            onDismiss()
                            onCheckNow()
                        }
                    }
                ) {
                    Text("保存并检查")
                }
                TextButton(
                    onClick = {
                        val err = onSaveMirrorPrefix(mirrorInput)
                        if (err != null) {
                            validationError = err
                        } else {
                            onDismiss()
                        }
                    }
                ) {
                    Text("保存")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

private fun launchApkInstaller(context: Context, apkFile: File) {
    runCatching {
        val intent = ApkInstaller.createInstallApkIntent(context, apkFile)
        context.startActivity(intent)
    }.onFailure { error ->
        Toast.makeText(
            context,
            "无法调起系统安装器：${error.message ?: "未知错误"}",
            Toast.LENGTH_LONG
        ).show()
    }
}

private fun formatUpdateBytes(bytes: Long): String {
    if (bytes < 0) return "0 B"
    return when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }
}
