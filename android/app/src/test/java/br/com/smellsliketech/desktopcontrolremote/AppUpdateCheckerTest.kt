package br.com.smellsliketech.desktopcontrolremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateCheckerTest {
    @Test
    fun versionComparator_detectsNewerCurrentAndEquivalentReleases() {
        assertTrue(VersionComparator.compare("1.1.0", "1.0.1") > 0)
        assertTrue(VersionComparator.compare("v1.0.1", "1.1.0") < 0)
        assertEquals(0, VersionComparator.compare("v1.1.0", "1.1"))
        assertEquals(0, VersionComparator.compare("1.1.0-beta.1", "1.1.0"))
    }
}
