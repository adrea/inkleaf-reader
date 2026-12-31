package com.inkleaf.reader.data.update

/**
 * Resolves optional GitHub download acceleration / reverse-proxy prefixes.
 *
 * Supported formats for [mirrorPrefix]:
 * - Empty / blank: returns [originalUrl] directly.
 * - Standard prefix (e.g. `https://gh-proxy.com/` or `https://ghfast.top`):
 *   produces `https://gh-proxy.com/https://github.com/...`
 * - Template prefix containing `{url}` (e.g. `https://proxy.example.com/fetch?url={url}`):
 *   replaces `{url}` with [originalUrl].
 */
object MirrorUrlResolver {

    const val URL_PLACEHOLDER = "{url}"

    fun normalizePrefix(rawPrefix: String): String {
        val trimmed = rawPrefix.trim()
        if (trimmed.isEmpty()) return ""

        val withScheme = if (
            trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }

        return if (withScheme.contains(URL_PLACEHOLDER)) {
            withScheme
        } else if (withScheme.endsWith("/")) {
            withScheme
        } else {
            "$withScheme/"
        }
    }

    fun applyMirror(originalUrl: String, rawPrefix: String): String {
        val normalized = normalizePrefix(rawPrefix)
        if (normalized.isEmpty()) return originalUrl

        return if (normalized.contains(URL_PLACEHOLDER)) {
            normalized.replace(URL_PLACEHOLDER, originalUrl)
        } else {
            "$normalized$originalUrl"
        }
    }

    fun validatePrefix(rawPrefix: String): String? {
        val trimmed = rawPrefix.trim()
        if (trimmed.isEmpty()) return null
        val normalized = normalizePrefix(trimmed)
        val afterScheme = normalized
            .removePrefix("https://")
            .removePrefix("http://")
            .removePrefix("HTTPS://")
            .removePrefix("HTTP://")
        if (afterScheme.isBlank() || afterScheme.startsWith("/") || afterScheme.contains(' ')) {
            return "加速前缀格式无效，请输入有效的域名或完整 URL（如 https://gh-proxy.com/）"
        }
        return null
    }
}
