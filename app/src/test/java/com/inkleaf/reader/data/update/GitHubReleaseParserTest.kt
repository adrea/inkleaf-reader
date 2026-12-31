package com.inkleaf.reader.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class GitHubReleaseParserTest {

    private val repo = "adrea/inkleaf-reader"
    private val sampleSha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    @Test
    fun parsesGitHubReleaseJsonAndPrefersReleaseApk() {
        val json = """
            {
              "tag_name": "v1.2.0",
              "name": "墨叶阅读 v1.2.0",
              "draft": false,
              "prerelease": false,
              "published_at": "2026-12-30T12:00:00Z",
              "html_url": "https://github.com/adrea/inkleaf-reader/releases/tag/v1.2.0",
              "body": "<!-- versionCode: 10200 -->\n- 新增内置检查更新\n- 优化漫画翻页体验",
              "assets": [
                {
                  "name": "update.json",
                  "size": 512,
                  "browser_download_url": "https://github.com/adrea/inkleaf-reader/releases/download/v1.2.0/update.json"
                },
                {
                  "name": "inkleaf-reader-v1.2.0-debug.apk",
                  "size": 9000000,
                  "browser_download_url": "https://github.com/adrea/inkleaf-reader/releases/download/v1.2.0/inkleaf-reader-v1.2.0-debug.apk"
                },
                {
                  "name": "inkleaf-reader-v1.2.0.apk",
                  "size": 6543210,
                  "digest": "sha256:$sampleSha",
                  "browser_download_url": "https://github.com/adrea/inkleaf-reader/releases/download/v1.2.0/inkleaf-reader-v1.2.0.apk"
                }
              ]
            }
        """.trimIndent()

        val release = GitHubReleaseParser.parseGitHubReleaseJson(json, repo)

        assertEquals("v1.2.0", release.tagName)
        assertEquals("1.2.0", release.versionName)
        assertEquals(10200, release.versionCode)
        assertEquals("墨叶阅读 v1.2.0", release.releaseTitle)
        assertEquals("inkleaf-reader-v1.2.0.apk", release.apkAssetName)
        assertEquals(6543210L, release.apkSizeBytes)
        assertEquals(sampleSha, release.apkSha256)
        assertFalse(release.releaseNotes.contains("versionCode"))
        assertEquals("- 新增内置检查更新\n- 优化漫画翻页体验", release.releaseNotes)
    }

    @Test
    fun extractsSha256FromReleaseBodyWhenDigestMissing() {
        val json = """
            {
              "tag_name": "v1.2.1",
              "name": "v1.2.1",
              "draft": false,
              "body": "修复若干问题\nSHA-256: `$sampleSha`",
              "assets": [
                {
                  "name": "app-release.apk",
                  "size": 123456,
                  "browser_download_url": "https://github.com/adrea/inkleaf-reader/releases/download/v1.2.1/app-release.apk"
                }
              ]
            }
        """.trimIndent()

        val release = GitHubReleaseParser.parseGitHubReleaseJson(json, repo)
        assertEquals(sampleSha, release.apkSha256)
        assertEquals("1.2.1", release.versionName)
    }

    @Test
    fun parsesCompanionUpdateManifestJson() {
        val json = """
            {
              "tagName": "v1.3.0",
              "versionName": "1.3.0",
              "versionCode": 10300,
              "releaseTitle": "\u58a8\u53f6\u9605\u8bfb v1.3.0",
              "releaseNotes": "- 支持加速前缀\n- 校验 SHA-256",
              "publishedAt": "2026-12-31T08:00:00Z",
              "apkAssetName": "inkleaf-reader-v1.3.0.apk",
              "apkSizeBytes": 7340032,
              "apkSha256": "$sampleSha"
            }
        """.trimIndent()

        val release = GitHubReleaseParser.parseUpdateManifestJson(json, repo)

        assertEquals("v1.3.0", release.tagName)
        assertEquals("1.3.0", release.versionName)
        assertEquals(10300, release.versionCode)
        assertEquals("墨叶阅读 v1.3.0", release.releaseTitle)
        assertEquals(
            "https://github.com/adrea/inkleaf-reader/releases/download/v1.3.0/inkleaf-reader-v1.3.0.apk",
            release.apkDownloadUrl
        )
        assertEquals(7340032L, release.apkSizeBytes)
        assertEquals(sampleSha, release.apkSha256)
    }

    @Test(expected = IllegalStateException::class)
    fun throwsWhenNoApkAssetPresent() {
        val json = """
            {
              "tag_name": "v1.2.0",
              "draft": false,
              "assets": [
                {
                  "name": "source.zip",
                  "size": 1000,
                  "browser_download_url": "https://example.com/source.zip"
                }
              ]
            }
        """.trimIndent()

        GitHubReleaseParser.parseGitHubReleaseJson(json, repo)
    }
}
