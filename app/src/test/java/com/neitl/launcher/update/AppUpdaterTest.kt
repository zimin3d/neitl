package com.neitl.launcher.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun comparesSemanticVersionsCorrectly() {
        assertTrue(AppUpdater.isNewerVersion("v1.0.1", "1.0.0"))
        assertTrue(AppUpdater.isNewerVersion("1.10.0", "1.2.9"))
        assertTrue(AppUpdater.isNewerVersion("2.0", "1.9.9"))
        assertTrue(AppUpdater.isNewerVersion("1.0.0", "1.0.0-rc1"))

        assertFalse(AppUpdater.isNewerVersion("v1.0.0", "1.0.0"))
        assertFalse(AppUpdater.isNewerVersion("1.0", "1.0.0"))
        assertFalse(AppUpdater.isNewerVersion("1.0.0-beta1", "1.0.0"))
        assertFalse(AppUpdater.isNewerVersion("0.9.9", "1.0.0"))
        assertEquals(0, AppUpdater.compareVersions("V1.2.0", "1.2"))
    }

    @Test
    fun parsesValidReleaseAndSelectsPreferredApkAsset() {
        val json = """
            {
              "tag_name": "v1.2.0",
              "name": "NEITL v1.2.0",
              "body": "- Self-update from GitHub Releases\n- Lock screen fixes",
              "html_url": "https://github.com/zimin3d/neitl/releases/tag/v1.2.0",
              "draft": false,
              "assets": [
                {
                  "name": "checksums.txt",
                  "size": 256,
                  "browser_download_url": "https://github.com/zimin3d/neitl/releases/download/v1.2.0/checksums.txt"
                },
                {
                  "name": "app-release.apk",
                  "size": 800000,
                  "browser_download_url": "https://github.com/zimin3d/neitl/releases/download/v1.2.0/app-release.apk"
                },
                {
                  "name": "NEITL-v1.2.0.apk",
                  "size": 812345,
                  "browser_download_url": "https://github.com/zimin3d/neitl/releases/download/v1.2.0/NEITL-v1.2.0.apk"
                }
              ]
            }
        """.trimIndent()

        val release = AppUpdater.parseReleaseJson(json)
        assertNotNull(release)
        assertEquals("v1.2.0", release!!.tagName)
        assertEquals("1.2.0", release.version)
        assertEquals("NEITL-v1.2.0.apk", release.apkName)
        assertEquals(812345L, release.sizeBytes)
        assertTrue(release.downloadUrl.startsWith("https://"))
        assertTrue(release.notes.contains("Self-update"))
    }

    @Test
    fun rejectsDraftMissingApkNonHttpsAndInvalidJson() {
        val draftJson = """
            {
              "tag_name": "v1.2.0",
              "draft": true,
              "assets": [
                {"name": "NEITL-v1.2.0.apk", "browser_download_url": "https://example.com/a.apk"}
              ]
            }
        """.trimIndent()
        assertNull(AppUpdater.parseReleaseJson(draftJson))

        val httpAssetJson = """
            {
              "tag_name": "v1.2.0",
              "draft": false,
              "assets": [
                {"name": "NEITL-v1.2.0.apk", "browser_download_url": "http://example.com/a.apk"}
              ]
            }
        """.trimIndent()
        assertNull(AppUpdater.parseReleaseJson(httpAssetJson))

        val noApkJson = """
            {
              "tag_name": "v1.2.0",
              "draft": false,
              "assets": [
                {"name": "source.zip", "browser_download_url": "https://example.com/source.zip"}
              ]
            }
        """.trimIndent()
        assertNull(AppUpdater.parseReleaseJson(noApkJson))

        assertNull(AppUpdater.parseReleaseJson("{not-valid-json"))
    }

    @Test
    fun validatesHttpsEndpointAndSanitizesApkFilename() {
        assertTrue(AppUpdater.isHttpsUrl("https://api.github.com/repos/zimin3d/neitl/releases/latest"))
        assertFalse(AppUpdater.isHttpsUrl("http://api.github.com/repos/zimin3d/neitl/releases/latest"))
        assertFalse(AppUpdater.isHttpsUrl("file:///etc/passwd"))
        assertFalse(AppUpdater.isHttpsUrl(""))

        val err = AppUpdater.checkForUpdate("1.0.0", endpointUrl = "http://insecure.example/latest")
        assertTrue(err is UpdateCheckResult.Error)

        assertEquals("NEITL-v1.2.0.apk", AppUpdater.sanitizeApkFileName("NEITL-v1.2.0.apk"))
        assertEquals("evil.apk", AppUpdater.sanitizeApkFileName("../../evil.apk"))
        assertEquals("update.apk", AppUpdater.sanitizeApkFileName("update"))
    }
}
