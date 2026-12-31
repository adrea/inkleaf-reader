package com.inkleaf.reader.data.update

import com.inkleaf.reader.model.AppReleaseInfo

/**
 * Parses release metadata from either:
 * 1. GitHub Releases REST API (`/repos/{owner}/{repo}/releases/latest`), or
 * 2. Companion `update.json` manifest attached to each GitHub Release (mirror-friendly).
 */
object GitHubReleaseParser {

    fun parseGitHubReleaseJson(json: String, repository: String): AppReleaseInfo {
        val root = SimpleJsonParser.parseObject(json)

        val isDraft = root["draft"] as? Boolean ?: false
        if (isDraft) {
            throw IllegalStateException("最新 Release 仍为草稿状态")
        }

        val tagName = (root["tag_name"] as? String)?.trim().orEmpty()
        if (tagName.isEmpty()) {
            throw IllegalStateException("无法解析版本标签（tag_name 缺失）")
        }

        val versionName = AppVersionComparator.normalizeVersion(tagName)
        val releaseName = (root["name"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: tagName
        val rawBody = (root["body"] as? String).orEmpty()
        val publishedAt = (root["published_at"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val htmlUrl = (root["html_url"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: "https://github.com/$repository/releases/tag/$tagName"

        @Suppress("UNCHECKED_CAST")
        val assets = (root["assets"] as? List<Any?>)
            ?.mapNotNull { it as? Map<String, Any?> }
            .orEmpty()

        val apkAsset = selectBestApkAsset(assets)
            ?: throw IllegalStateException("最新版本 $tagName 未附带可安装的 APK 文件")

        val assetName = (apkAsset["name"] as? String)?.trim().orEmpty()
        val downloadUrl = (apkAsset["browser_download_url"] as? String)?.trim().orEmpty()
        if (downloadUrl.isEmpty()) {
            throw IllegalStateException("APK 附件缺少下载地址")
        }
        val sizeBytes = (apkAsset["size"] as? Number)?.toLong() ?: -1L
        val sha256 = extractSha256FromDigest(apkAsset["digest"] as? String)
            ?: extractSha256FromBody(rawBody)
        val versionCode = extractVersionCodeFromBody(rawBody)

        return AppReleaseInfo(
            tagName = tagName,
            versionName = versionName,
            versionCode = versionCode,
            releaseTitle = releaseName,
            releaseNotes = cleanReleaseNotes(rawBody),
            publishedAt = publishedAt,
            htmlUrl = htmlUrl,
            apkAssetName = assetName.ifBlank { "inkleaf-reader-$tagName.apk" },
            apkDownloadUrl = downloadUrl,
            apkSizeBytes = sizeBytes,
            apkSha256 = sha256
        )
    }

    fun parseUpdateManifestJson(json: String, repository: String): AppReleaseInfo {
        val root = SimpleJsonParser.parseObject(json)

        val tagName = (root["tagName"] as? String)?.trim().orEmpty()
        val versionName = (root["versionName"] as? String)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { AppVersionComparator.normalizeVersion(it) }
            ?: AppVersionComparator.normalizeVersion(tagName)

        if (versionName.isEmpty()) {
            throw IllegalStateException("更新清单缺少版本号")
        }

        val resolvedTag = tagName.ifEmpty { "v$versionName" }
        val versionCode = (root["versionCode"] as? Number)?.toInt()
        val releaseTitle = (root["releaseTitle"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: resolvedTag
        val releaseNotes = cleanReleaseNotes((root["releaseNotes"] as? String).orEmpty())
        val publishedAt = (root["publishedAt"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val htmlUrl = (root["htmlUrl"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
            ?: "https://github.com/$repository/releases/tag/$resolvedTag"

        val apkAssetName = (root["apkAssetName"] as? String)?.trim().orEmpty()
        val apkDownloadUrl = (root["apkDownloadUrl"] as? String)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: if (apkAssetName.isNotEmpty()) {
                "https://github.com/$repository/releases/download/$resolvedTag/$apkAssetName"
            } else {
                ""
            }
        if (apkDownloadUrl.isEmpty()) {
            throw IllegalStateException("更新清单缺少 APK 下载地址")
        }

        val apkSizeBytes = (root["apkSizeBytes"] as? Number)?.toLong() ?: -1L
        val apkSha256 = (root["apkSha256"] as? String)?.trim()
            ?.lowercase()
            ?.takeIf { SHA256_HEX_REGEX.matches(it) }

        return AppReleaseInfo(
            tagName = resolvedTag,
            versionName = versionName,
            versionCode = versionCode,
            releaseTitle = releaseTitle,
            releaseNotes = releaseNotes,
            publishedAt = publishedAt,
            htmlUrl = htmlUrl,
            apkAssetName = apkAssetName.ifBlank { "inkleaf-reader-$resolvedTag.apk" },
            apkDownloadUrl = apkDownloadUrl,
            apkSizeBytes = apkSizeBytes,
            apkSha256 = apkSha256
        )
    }

    private fun selectBestApkAsset(assets: List<Map<String, Any?>>): Map<String, Any?>? {
        val apkAssets = assets.filter { asset ->
            val name = (asset["name"] as? String).orEmpty()
            name.endsWith(".apk", ignoreCase = true)
        }
        if (apkAssets.isEmpty()) return null

        // Prefer release APKs over debug/unsigned builds when multiple APK assets exist.
        return apkAssets.firstOrNull { asset ->
            val name = (asset["name"] as? String).orEmpty().lowercase()
            !name.contains("debug") && !name.contains("unsigned")
        } ?: apkAssets.first()
    }

    private fun extractSha256FromDigest(digest: String?): String? {
        if (digest.isNullOrBlank()) return null
        val candidate = digest.trim().removePrefix("sha256:").removePrefix("SHA256:").lowercase()
        return candidate.takeIf { SHA256_HEX_REGEX.matches(it) }
    }

    private fun extractSha256FromBody(body: String): String? {
        val match = BODY_SHA256_REGEX.find(body) ?: return null
        return match.groupValues[1].lowercase().takeIf { SHA256_HEX_REGEX.matches(it) }
    }

    private fun extractVersionCodeFromBody(body: String): Int? {
        val match = VERSION_CODE_COMMENT_REGEX.find(body) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    private fun cleanReleaseNotes(rawBody: String): String {
        return rawBody
            .replace(VERSION_CODE_COMMENT_REGEX, "")
            .trim()
    }

    private val SHA256_HEX_REGEX = Regex("^[0-9a-f]{64}$")
    private val BODY_SHA256_REGEX = Regex("(?i)sha-?256\\s*[:：]\\s*`?([0-9a-f]{64})`?")
    private val VERSION_CODE_COMMENT_REGEX = Regex("<!--\\s*versionCode\\s*:\\s*(\\d+)\\s*-->")
}
