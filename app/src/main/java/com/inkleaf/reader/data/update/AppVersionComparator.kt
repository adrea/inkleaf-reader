package com.inkleaf.reader.data.update

/**
 * Compares application version names (SemVer-style) with optional versionCode tie-breaking.
 */
object AppVersionComparator {

    fun normalizeVersion(raw: String): String {
        return raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .trim()
    }

    /**
     * Returns true when [candidateVersion] represents a newer release than [currentVersion].
     *
     * Rules:
     * 1. Compare dot-separated numeric core parts (e.g. `1.2.10` > `1.2.2`, `1.2` == `1.2.0`).
     * 2. If numeric cores are equal, a stable release (`1.2.0`) is newer than a pre-release (`1.2.0-beta.1`),
     *    and pre-release identifiers are compared segment by segment.
     * 3. If both version strings are identical and both version codes are provided, fall back to comparing
     *    `candidateVersionCode > currentVersionCode`.
     */
    fun isNewerVersion(
        candidateVersion: String,
        currentVersion: String,
        candidateVersionCode: Int? = null,
        currentVersionCode: Int? = null
    ): Boolean {
        val candidate = parse(candidateVersion)
        val current = parse(currentVersion)

        if (candidate != null && current != null) {
            val maxCore = maxOf(candidate.core.size, current.core.size)
            for (i in 0 until maxCore) {
                val cVal = candidate.core.getOrElse(i) { 0 }
                val curVal = current.core.getOrElse(i) { 0 }
                if (cVal != curVal) return cVal > curVal
            }

            val preCmp = comparePreRelease(candidate.preRelease, current.preRelease)
            if (preCmp != 0) return preCmp > 0
        }

        if (candidateVersionCode != null && currentVersionCode != null) {
            return candidateVersionCode > currentVersionCode
        }

        return false
    }

    private data class ParsedVersion(
        val core: List<Int>,
        val preRelease: List<String>
    )

    private fun parse(raw: String): ParsedVersion? {
        val cleaned = normalizeVersion(raw).substringBefore('+')
        if (cleaned.isEmpty()) return null

        val dashIndex = cleaned.indexOf('-')
        val corePart = if (dashIndex >= 0) cleaned.substring(0, dashIndex) else cleaned
        val prePart = if (dashIndex >= 0) cleaned.substring(dashIndex + 1) else ""

        val coreNumbers = corePart.split('.')
            .map { segment -> segment.toIntOrNull() ?: return null }
        if (coreNumbers.isEmpty()) return null

        val preIdentifiers = if (prePart.isBlank()) {
            emptyList()
        } else {
            prePart.split('.').filter { it.isNotEmpty() }
        }
        return ParsedVersion(core = coreNumbers, preRelease = preIdentifiers)
    }

    private fun comparePreRelease(a: List<String>, b: List<String>): Int {
        if (a.isEmpty() && b.isEmpty()) return 0
        if (a.isEmpty()) return 1 // stable > pre-release
        if (b.isEmpty()) return -1 // pre-release < stable

        val maxLen = maxOf(a.size, b.size)
        for (i in 0 until maxLen) {
            val aSeg = a.getOrNull(i) ?: return -1
            val bSeg = b.getOrNull(i) ?: return 1
            val aNum = aSeg.toIntOrNull()
            val bNum = bSeg.toIntOrNull()
            val cmp = when {
                aNum != null && bNum != null -> aNum.compareTo(bNum)
                aNum != null -> -1 // numeric identifiers have lower precedence than non-numeric
                bNum != null -> 1
                else -> aSeg.compareTo(bSeg, ignoreCase = true)
            }
            if (cmp != 0) return cmp
        }
        return 0
    }
}
