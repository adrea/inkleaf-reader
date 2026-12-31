package com.inkleaf.reader.data.update

import com.inkleaf.reader.data.local.UpdatePreferences
import com.inkleaf.reader.model.AppReleaseInfo
import com.inkleaf.reader.model.AppUpdateState
import com.inkleaf.reader.model.UpdateSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/**
 * Coordinates checking GitHub Releases for newer APK builds, optional mirror acceleration,
 * streaming APK download with cancellation, ZIP/APK magic header check, and SHA-256 verification.
 */
class AppUpdateManager(
    private val client: OkHttpClient,
    private val cacheDir: File,
    private val preferences: UpdatePreferences,
    private val repository: String,
    val currentVersionName: String,
    val currentVersionCode: Int
) {
    val settings: StateFlow<UpdateSettings> = preferences.settings

    private val updatesDir: File
        get() = File(cacheDir, UPDATES_DIR_NAME).apply { mkdirs() }

    fun updateAutoCheckOnLaunch(enabled: Boolean) {
        preferences.updateAutoCheckOnLaunch(enabled)
    }

    fun updateMirrorPrefix(prefix: String): String? {
        val validationError = MirrorUrlResolver.validatePrefix(prefix)
        if (validationError != null) return validationError
        val normalized = MirrorUrlResolver.normalizePrefix(prefix)
        preferences.updateMirrorPrefix(normalized)
        return null
    }

    fun ignoreVersion(versionName: String) {
        preferences.setIgnoredVersion(AppVersionComparator.normalizeVersion(versionName))
    }

    fun shouldRunAutoCheck(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!preferences.settings.value.autoCheckOnLaunch) return false
        val lastCheck = preferences.getLastAutoCheckAt()
        return nowMs - lastCheck >= AUTO_CHECK_COOLDOWN_MS
    }

    suspend fun checkForUpdate(manual: Boolean): AppUpdateState = withContext(Dispatchers.IO) {
        try {
            val mirrorPrefix = preferences.settings.value.mirrorPrefix
            val release = fetchLatestRelease(mirrorPrefix)

            if (!manual) {
                preferences.markAutoChecked()
            }

            val isNewer = AppVersionComparator.isNewerVersion(
                candidateVersion = release.versionName,
                currentVersion = currentVersionName,
                candidateVersionCode = release.versionCode,
                currentVersionCode = currentVersionCode
            )

            if (!isNewer) {
                return@withContext AppUpdateState.UpToDate(
                    currentVersion = currentVersionName,
                    latestVersion = release.versionName
                )
            }

            if (!manual) {
                val ignored = preferences.getIgnoredVersion()
                if (ignored != null &&
                    AppVersionComparator.normalizeVersion(ignored) == release.versionName
                ) {
                    return@withContext AppUpdateState.Idle
                }
            }

            AppUpdateState.UpdateAvailable(
                release = release,
                currentVersion = currentVersionName,
                isManual = manual
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!manual) {
                // Keep silent background checks unobtrusive on temporary network errors.
                AppUpdateState.Idle
            } else {
                AppUpdateState.Error(
                    message = formatCheckError(e),
                    release = null
                )
            }
        }
    }

    fun downloadReleaseApk(release: AppReleaseInfo): Flow<AppUpdateState> = flow {
        val mirrorPrefix = preferences.settings.value.mirrorPrefix
        val downloadUrl = MirrorUrlResolver.applyMirror(release.apkDownloadUrl, mirrorPrefix)

        cleanOldUpdateFiles()

        val safeVersion = release.versionName.replace(Regex("[^0-9A-Za-z._-]"), "_")
        val tempFile = File(updatesDir, "inkleaf-reader-$safeVersion.apk.tmp")
        val targetFile = File(updatesDir, "inkleaf-reader-$safeVersion.apk")
        tempFile.delete()

        emit(
            AppUpdateState.Downloading(
                release = release,
                bytesRead = 0L,
                totalBytes = release.apkSizeBytes,
                progress = null
            )
        )

        val request = Request.Builder()
            .url(downloadUrl)
            .header("User-Agent", userAgent())
            .build()

        val call = client.newCall(request)
        val completionHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                call.cancel()
            }
        }

        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("APK 下载失败（HTTP ${response.code}）")
                }

                val body = response.body
                    ?: throw IllegalStateException("服务器未返回 APK 内容")

                val headerLength = body.contentLength()
                val expectedTotalBytes = when {
                    headerLength > 0L -> headerLength
                    release.apkSizeBytes > 0L -> release.apkSizeBytes
                    else -> -1L
                }

                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var bytesReadTotal = 0L
                var lastEmitTime = 0L
                var magicBytesChecked = false

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break

                            if (!magicBytesChecked && bytesReadTotal == 0L && read >= 4) {
                                verifyZipMagicHeader(buffer)
                                magicBytesChecked = true
                            }

                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            bytesReadTotal += read

                            val now = System.currentTimeMillis()
                            val progress = if (expectedTotalBytes > 0L) {
                                (bytesReadTotal.toFloat() / expectedTotalBytes.toFloat()).coerceIn(0f, 1f)
                            } else {
                                null
                            }
                            if (now - lastEmitTime >= PROGRESS_THROTTLE_MS ||
                                (expectedTotalBytes > 0L && bytesReadTotal >= expectedTotalBytes)
                            ) {
                                lastEmitTime = now
                                emit(
                                    AppUpdateState.Downloading(
                                        release = release,
                                        bytesRead = bytesReadTotal,
                                        totalBytes = expectedTotalBytes,
                                        progress = progress
                                    )
                                )
                            }
                        }
                        output.flush()
                    }
                }

                if (bytesReadTotal == 0L) {
                    throw IllegalStateException("下载的 APK 文件为空")
                }

                if (!magicBytesChecked) {
                    verifyZipMagicHeaderFromFile(tempFile)
                }

                val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
                val expectedSha256 = release.apkSha256?.lowercase()
                val shaVerified = if (expectedSha256 != null) {
                    if (actualSha256 != expectedSha256) {
                        throw IllegalStateException("APK SHA-256 校验失败，文件可能已损坏或被代理篡改")
                    }
                    true
                } else {
                    false
                }

                targetFile.delete()
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }

                emit(
                    AppUpdateState.ReadyToInstall(
                        release = release,
                        apkFile = targetFile,
                        sha256Verified = shaVerified
                    )
                )
            }
        } catch (e: CancellationException) {
            tempFile.delete()
            throw e
        } catch (e: Exception) {
            tempFile.delete()
            emit(
                AppUpdateState.Error(
                    message = formatDownloadError(e, mirrorPrefix.isNotBlank()),
                    release = release
                )
            )
        } finally {
            completionHandle?.dispose()
        }
    }.flowOn(Dispatchers.IO)

    private fun fetchLatestRelease(mirrorPrefix: String): AppReleaseInfo {
        val manifestDirectUrl = "https://github.com/$repository/releases/latest/download/$MANIFEST_FILE_NAME"
        val apiUrl = "https://api.github.com/repos/$repository/releases/latest"

        return if (mirrorPrefix.isNotBlank()) {
            // When user configures a mirror prefix, try the mirrored update.json first so checks
            // work smoothly even if api.github.com is slow or rate-limited.
            val mirroredManifestUrl = MirrorUrlResolver.applyMirror(manifestDirectUrl, mirrorPrefix)
            runCatching {
                val json = fetchText(mirroredManifestUrl, isGitHubApi = false)
                GitHubReleaseParser.parseUpdateManifestJson(json, repository)
            }.getOrElse { manifestError ->
                runCatching {
                    val json = fetchText(apiUrl, isGitHubApi = true)
                    GitHubReleaseParser.parseGitHubReleaseJson(json, repository)
                }.getOrElse { apiError ->
                    throw IllegalStateException(
                        "通过加速前缀和 GitHub API 均无法获取最新版本：${apiError.message ?: manifestError.message}",
                        apiError
                    )
                }
            }
        } else {
            runCatching {
                val json = fetchText(apiUrl, isGitHubApi = true)
                GitHubReleaseParser.parseGitHubReleaseJson(json, repository)
            }.getOrElse { apiError ->
                // Fall back to direct update.json if GitHub API is rate-limited (HTTP 403/429).
                runCatching {
                    val json = fetchText(manifestDirectUrl, isGitHubApi = false)
                    GitHubReleaseParser.parseUpdateManifestJson(json, repository)
                }.getOrElse {
                    throw apiError
                }
            }
        }
    }

    private fun fetchText(url: String, isGitHubApi: Boolean): String {
        val requestBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent())
        if (isGitHubApi) {
            requestBuilder
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
        }

        client.newCall(requestBuilder.build()).execute().use { response ->
            if (response.code == 404) {
                throw NoReleaseFoundException("仓库暂未发布任何 Release 版本")
            }
            if (response.code == 403 || response.code == 429) {
                throw IllegalStateException("GitHub API 请求频率受限（HTTP ${response.code}），可稍后再试或配置加速前缀")
            }
            if (!response.isSuccessful) {
                throw IllegalStateException("检查更新失败（HTTP ${response.code}）")
            }
            return response.body?.string()?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("服务器返回了空响应")
        }
    }

    private fun verifyZipMagicHeader(bytes: ByteArray) {
        if (bytes.size < 4 ||
            bytes[0] != 0x50.toByte() ||
            bytes[1] != 0x4B.toByte() ||
            bytes[2] != 0x03.toByte() ||
            bytes[3] != 0x04.toByte()
        ) {
            throw IllegalStateException("下载内容不是有效的 APK 安装包（可能是代理返回了错误页面）")
        }
    }

    private fun verifyZipMagicHeaderFromFile(file: File) {
        val header = ByteArray(4)
        val read = file.inputStream().use { it.read(header) }
        if (read < 4) {
            throw IllegalStateException("下载的 APK 文件不完整")
        }
        verifyZipMagicHeader(header)
    }

    private fun cleanOldUpdateFiles() {
        updatesDir.listFiles()?.forEach { file ->
            runCatching { file.delete() }
        }
    }

    private fun userAgent(): String = "InkLeafReader/$currentVersionName (Android)"

    private fun formatCheckError(e: Exception): String {
        return when (e) {
            is NoReleaseFoundException -> e.message ?: "仓库暂未发布任何 Release 版本"
            is IOException -> "网络连接失败，请检查网络或在「更新设置」中配置 GitHub 加速前缀"
            else -> e.message ?: "检查更新失败"
        }
    }

    private fun formatDownloadError(e: Exception, hasMirror: Boolean): String {
        return when (e) {
            is IOException -> if (hasMirror) {
                "通过当前加速前缀下载失败，可尝试更换或清空加速前缀后重试"
            } else {
                "下载 APK 时网络中断，可尝试在「更新设置」中配置 GitHub 加速前缀"
            }
            else -> e.message ?: "下载 APK 失败"
        }
    }

    private class NoReleaseFoundException(message: String) : IllegalStateException(message)

    companion object {
        private const val UPDATES_DIR_NAME = "updates"
        private const val MANIFEST_FILE_NAME = "update.json"
        private const val PROGRESS_THROTTLE_MS = 80L
        private const val AUTO_CHECK_COOLDOWN_MS = 6L * 60L * 60L * 1000L // 6 hours
    }
}
