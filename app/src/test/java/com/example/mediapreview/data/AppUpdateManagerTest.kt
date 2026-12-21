package com.example.mediapreview.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class AppUpdateManagerTest {

    @Test
    fun compareVersions_handlesLeadingVAndDifferentLengths() {
        assertTrue(AppUpdateManager.compareVersions("v1.0.1", "1.0.0") > 0)
        assertTrue(AppUpdateManager.compareVersions("v0.0.10", "v0.0.9") > 0)
        assertTrue(AppUpdateManager.compareVersions("1.2.0", "1.10.0") < 0)
        assertTrue(AppUpdateManager.compareVersions("2.0", "1.9.9") > 0)
        assertEquals(0, AppUpdateManager.compareVersions("v1.0", "1.0.0"))
        assertEquals(0, AppUpdateManager.compareVersions("1.2.3-beta", "v1.2.3"))
    }

    @Test
    fun validateGithubRepo_acceptsValidAndRejectsInvalid() {
        assertTrue(AppUpdateManager.isValidGithubRepo("kiuen123/MediaPreview"))
        assertTrue(AppUpdateManager.isValidGithubRepo("https://github.com/kiuen123/MediaPreview.git"))
        assertTrue(AppUpdateManager.isValidGithubRepo("https://github.com/my-org/my_repo.android/"))

        assertFalse(AppUpdateManager.isValidGithubRepo("onlyowner"))
        assertFalse(AppUpdateManager.isValidGithubRepo("owner/repo?foo=bar"))
        assertFalse(AppUpdateManager.isValidGithubRepo("../evil"))
        assertFalse(AppUpdateManager.isValidGithubRepo("owner/repo/extra"))
        assertFalse(AppUpdateManager.isValidGithubRepo(""))
    }

    @Test
    fun isHttpsUrl_requiresHttpsSchemeAndHost() {
        assertTrue(AppUpdateManager.isHttpsUrl("https://github.com/kiuen123/MediaPreview/releases/download/v0.0.8/MediaPreview-v0.0.8.apk"))
        assertFalse(AppUpdateManager.isHttpsUrl("http://github.com/kiuen123/MediaPreview/releases/download/v0.0.8/MediaPreview-v0.0.8.apk"))
        assertFalse(AppUpdateManager.isHttpsUrl("file:///sdcard/app.apk"))
        assertFalse(AppUpdateManager.isHttpsUrl("https://"))
    }

    @Test
    fun isAllowedDownloadUrl_onlyAllowsHttpsGithubDomains() {
        assertTrue(AppUpdateManager.isAllowedDownloadUrl("https://github.com/kiuen123/MediaPreview/releases/download/v0.0.8/MediaPreview-v0.0.8.apk"))
        assertTrue(AppUpdateManager.isAllowedDownloadUrl("https://objects.githubusercontent.com/github-production-release-asset/12345"))
        assertTrue(AppUpdateManager.isAllowedDownloadUrl("https://release-assets.githubusercontent.com/some/path"))

        assertFalse(AppUpdateManager.isAllowedDownloadUrl("https://evil.example.com/MediaPreview.apk"))
        assertFalse(AppUpdateManager.isAllowedDownloadUrl("https://notgithub.com/MediaPreview.apk"))
        assertFalse(AppUpdateManager.isAllowedDownloadUrl("http://github.com/kiuen123/MediaPreview/releases/download/v0.0.8/MediaPreview-v0.0.8.apk"))
    }

    @Test
    fun sha256Helpers_computeAndVerifyDigests() {
        val hex = AppUpdateManager.computeSha256Hex(ByteArrayInputStream("hello".toByteArray()))
        assertEquals("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824", hex)
        assertTrue(AppUpdateManager.verifySha256("sha256:$hex", hex))
        assertTrue(AppUpdateManager.verifySha256(hex.uppercase(), hex))
        assertFalse(AppUpdateManager.verifySha256("sha256:0000", hex))
        assertFalse(AppUpdateManager.verifySha256("0".repeat(64), hex))
    }

    @Test
    fun parseGitHubReleaseJson_prefersMediaPreviewApkAndParsesDigest() {
        val sha = "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824"
        val json = """
            {
              "tag_name": "v0.0.8",
              "draft": false,
              "body": "Bug fixes",
              "published_at": "2026-12-21T00:00:00Z",
              "assets": [
                {
                  "name": "other.apk",
                  "browser_download_url": "https://github.com/kiuen123/MediaPreview/releases/download/v0.0.8/other.apk",
                  "size": 100
                },
                {
                  "name": "insecure.apk",
                  "browser_download_url": "http://github.com/kiuen123/MediaPreview/releases/download/v0.0.8/MediaPreview-insecure.apk",
                  "size": 200
                },
                {
                  "name": "MediaPreview-v0.0.8.apk",
                  "browser_download_url": "https://github.com/kiuen123/MediaPreview/releases/download/v0.0.8/MediaPreview-v0.0.8.apk",
                  "size": 1234567,
                  "digest": "sha256:$sha"
                }
              ]
            }
        """.trimIndent()

        val info = AppUpdateManager.parseGitHubReleaseJson(json)
        assertNotNull(info)
        assertEquals("v0.0.8", info!!.tagName)
        assertEquals("0.0.8", info.versionName)
        assertEquals("https://github.com/kiuen123/MediaPreview/releases/download/v0.0.8/MediaPreview-v0.0.8.apk", info.apkUrl)
        assertEquals(1234567L, info.apkSizeBytes)
        assertEquals(sha, info.sha256Hex)
    }

    @Test
    fun parseGitHubReleaseJson_rejectsDraftAndHttpOnlyAssets() {
        val draftJson = """
            {
              "tag_name": "v0.0.9",
              "draft": true,
              "assets": [
                {
                  "name": "MediaPreview-v0.0.9.apk",
                  "browser_download_url": "https://github.com/kiuen123/MediaPreview/releases/download/v0.0.9/MediaPreview-v0.0.9.apk"
                }
              ]
            }
        """.trimIndent()
        assertNull(AppUpdateManager.parseGitHubReleaseJson(draftJson))

        val httpOnlyJson = """
            {
              "tag_name": "v0.0.9",
              "draft": false,
              "assets": [
                {
                  "name": "MediaPreview-v0.0.9.apk",
                  "browser_download_url": "http://github.com/kiuen123/MediaPreview/releases/download/v0.0.9/MediaPreview-v0.0.9.apk"
                }
              ]
            }
        """.trimIndent()
        assertNull(AppUpdateManager.parseGitHubReleaseJson(httpOnlyJson))
    }

    @Test
    fun updatePreferences_persistsRepoAndAutoCheckInterval() {
        val prefs = UpdatePreferences(InMemorySharedPreferences())
        assertEquals(UpdatePreferences.DEFAULT_GITHUB_REPO, prefs.getGithubRepo())
        assertTrue(prefs.isAutoCheckEnabled())
        assertTrue(prefs.isAutoCheckDue(nowMs = 1_000_000L))

        prefs.setGithubRepo("https://github.com/myorg/MyRepo/")
        assertEquals("myorg/MyRepo", prefs.getGithubRepo())

        prefs.setGithubRepo("invalid-repo")
        assertEquals(UpdatePreferences.DEFAULT_GITHUB_REPO, prefs.getGithubRepo())

        prefs.setLastCheckTimeMs(100_000_000L)
        assertFalse(prefs.isAutoCheckDue(nowMs = 100_000_000L + 3_600_000L))
        assertTrue(prefs.isAutoCheckDue(nowMs = 100_000_000L + 25L * 3_600_000L))

        prefs.setSkippedVersionTag("v1.0.1")
        assertEquals("v1.0.1", prefs.getSkippedVersionTag())
    }
}
