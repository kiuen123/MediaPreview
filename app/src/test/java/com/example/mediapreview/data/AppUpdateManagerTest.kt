package com.example.mediapreview.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateManagerTest {

    @Test
    fun compareVersions_handlesLeadingVAndDifferentLengths() {
        assertTrue(AppUpdateManager.compareVersions("v1.0.1", "1.0.0") > 0)
        assertTrue(AppUpdateManager.compareVersions("1.2.0", "1.10.0") < 0)
        assertTrue(AppUpdateManager.compareVersions("2.0", "1.9.9") > 0)
        assertEquals(0, AppUpdateManager.compareVersions("v1.0", "1.0.0"))
        assertEquals(0, AppUpdateManager.compareVersions("1.2.3-beta", "v1.2.3"))
    }

    @Test
    fun updatePreferences_persistsRepoAndAutoCheckInterval() {
        val prefs = UpdatePreferences(InMemorySharedPreferences())
        assertEquals(UpdatePreferences.DEFAULT_GITHUB_REPO, prefs.getGithubRepo())
        assertTrue(prefs.isAutoCheckEnabled())
        assertTrue(prefs.isAutoCheckDue(nowMs = 1_000_000L))

        prefs.setGithubRepo("https://github.com/myorg/MyRepo/")
        assertEquals("myorg/MyRepo", prefs.getGithubRepo())

        prefs.setLastCheckTimeMs(100_000_000L)
        assertFalse(prefs.isAutoCheckDue(nowMs = 100_000_000L + 3_600_000L))
        assertTrue(prefs.isAutoCheckDue(nowMs = 100_000_000L + 25L * 3_600_000L))

        prefs.setSkippedVersionTag("v1.0.1")
        assertEquals("v1.0.1", prefs.getSkippedVersionTag())
    }
}
