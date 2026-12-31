package com.inkleaf.reader.model

import java.io.File

/**
 * Metadata describing an installable APK release published on GitHub Releases.
 */
data class AppReleaseInfo(
    val tagName: String,
    val versionName: String,
    val versionCode: Int? = null,
    val releaseTitle: String,
    val releaseNotes: String,
    val publishedAt: String? = null,
    val htmlUrl: String,
    val apkAssetName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val apkSha256: String? = null
)

/**
 * User-configurable settings for in-app update checks and optional GitHub mirror acceleration.
 */
data class UpdateSettings(
    val autoCheckOnLaunch: Boolean = true,
    val mirrorPrefix: String = ""
)

/**
 * Lifecycle state for checking, downloading, and preparing an in-app APK update.
 */
sealed interface AppUpdateState {
    data object Idle : AppUpdateState

    data class Checking(val isManual: Boolean) : AppUpdateState

    data class UpToDate(
        val currentVersion: String,
        val latestVersion: String
    ) : AppUpdateState

    data class UpdateAvailable(
        val release: AppReleaseInfo,
        val currentVersion: String,
        val isManual: Boolean
    ) : AppUpdateState

    data class Downloading(
        val release: AppReleaseInfo,
        val bytesRead: Long,
        val totalBytes: Long,
        val progress: Float?
    ) : AppUpdateState

    data class ReadyToInstall(
        val release: AppReleaseInfo,
        val apkFile: File,
        val sha256Verified: Boolean
    ) : AppUpdateState

    data class Error(
        val message: String,
        val release: AppReleaseInfo? = null
    ) : AppUpdateState
}
