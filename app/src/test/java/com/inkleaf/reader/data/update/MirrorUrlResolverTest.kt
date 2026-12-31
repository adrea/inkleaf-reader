package com.inkleaf.reader.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MirrorUrlResolverTest {

    private val sampleUrl =
        "https://github.com/adrea/inkleaf-reader/releases/download/v1.2.0/inkleaf-reader-v1.2.0.apk"

    @Test
    fun blankPrefixReturnsOriginalUrl() {
        assertEquals(sampleUrl, MirrorUrlResolver.applyMirror(sampleUrl, ""))
        assertEquals(sampleUrl, MirrorUrlResolver.applyMirror(sampleUrl, "   "))
    }

    @Test
    fun normalizesPrefixAndConcatenatesOriginalUrl() {
        assertEquals(
            "https://gh-proxy.com/$sampleUrl",
            MirrorUrlResolver.applyMirror(sampleUrl, "gh-proxy.com")
        )
        assertEquals(
            "https://gh-proxy.com/$sampleUrl",
            MirrorUrlResolver.applyMirror(sampleUrl, "https://gh-proxy.com")
        )
        assertEquals(
            "https://gh-proxy.com/$sampleUrl",
            MirrorUrlResolver.applyMirror(sampleUrl, "https://gh-proxy.com/")
        )
    }

    @Test
    fun supportsUrlTemplatePlaceholder() {
        assertEquals(
            "https://proxy.example.com/get?target=$sampleUrl",
            MirrorUrlResolver.applyMirror(sampleUrl, "https://proxy.example.com/get?target={url}")
        )
    }

    @Test
    fun validatesPrefixInput() {
        assertNull(MirrorUrlResolver.validatePrefix(""))
        assertNull(MirrorUrlResolver.validatePrefix("https://gh-proxy.com/"))
        assertNull(MirrorUrlResolver.validatePrefix("mirror.example.com"))
        assertNotNull(MirrorUrlResolver.validatePrefix("https://"))
        assertNotNull(MirrorUrlResolver.validatePrefix("https://bad host/"))
    }
}
