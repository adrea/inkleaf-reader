package com.inkleaf.reader.model

/**
 * Represents the lifecycle state of an online book download and import operation.
 */
sealed interface DownloadState {
    data object Idle : DownloadState

    data class Downloading(
        val bytesRead: Long,
        val totalBytes: Long,
        val progress: Float?
    ) : DownloadState

    data object Importing : DownloadState

    data class Success(
        val bookId: String,
        val title: String
    ) : DownloadState

    data class Error(
        val message: String
    ) : DownloadState
}
