package com.inkleaf.reader.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppVersionComparatorTest {

    @Test
    fun normalizeVersionStripsLeadingVAndWhitespace() {
        assertEquals("1.2.0", AppVersionComparator.normalizeVersion("  v1.2.0  "))
        assertEquals("2.0.1-beta.1", AppVersionComparator.normalizeVersion("V2.0.1-beta.1"))
        assertEquals("1.1.0", AppVersionComparator.normalizeVersion("1.1.0"))
    }

    @Test
    fun comparesMultiDigitSemanticVersionsCorrectly() {
        assertTrue(AppVersionComparator.isNewerVersion("v1.2.0", "1.1.0"))
        assertTrue(AppVersionComparator.isNewerVersion("1.2.10", "1.2.2"))
        assertTrue(AppVersionComparator.isNewerVersion("2.0.0", "1.99.99"))
        assertFalse(AppVersionComparator.isNewerVersion("1.1.0", "1.2.0"))
        assertFalse(AppVersionComparator.isNewerVersion("1.2", "1.2.0"))
    }

    @Test
    fun handlesPreReleaseOrdering() {
        assertTrue(AppVersionComparator.isNewerVersion("1.2.0", "1.2.0-beta.1"))
        assertFalse(AppVersionComparator.isNewerVersion("1.2.0-beta.1", "1.2.0"))
        assertTrue(AppVersionComparator.isNewerVersion("1.2.0-beta.2", "1.2.0-beta.1"))
        assertTrue(AppVersionComparator.isNewerVersion("1.2.0-rc.1", "1.2.0-beta.9"))
    }

    @Test
    fun fallsBackToVersionCodeWhenVersionNamesMatch() {
        assertTrue(
            AppVersionComparator.isNewerVersion(
                candidateVersion = "v1.2.0",
                currentVersion = "1.2.0",
                candidateVersionCode = 10201,
                currentVersionCode = 10200
            )
        )
        assertFalse(
            AppVersionComparator.isNewerVersion(
                candidateVersion = "v1.2.0",
                currentVersion = "1.2.0",
                candidateVersionCode = 10200,
                currentVersionCode = 10200
            )
        )
    }
}
