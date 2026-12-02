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

    @Test
    fun configuresFourSuiteAppsAndResolvesInstallUpdateStates() {
        assertEquals(4, AppUpdater.SUITE_APPS.size)
        assertEquals(
            listOf("com.neitl.launcher", "com.neitl.phone", "com.neitl.sms", "com.neitl.clock"),
            AppUpdater.SUITE_APPS.map { it.packageName }
        )
        assertEquals(
            listOf("zimin3d/neitl", "zimin3d/neitl-phone", "zimin3d/neitl-sms", "zimin3d/neitl-clock"),
            AppUpdater.SUITE_APPS.map { it.repo }
        )
        assertEquals(
            "https://api.github.com/repos/zimin3d/neitl-clock/releases/latest",
            AppUpdater.latestReleaseUrl("zimin3d/neitl-clock")
        )

        val rel = ReleaseInfo(
            tagName = "v1.0.0",
            version = "1.0.0",
            title = "NEITL Phone v1.0.0",
            notes = "Initial release",
            apkName = "NEITL-Phone-v1.0.0.apk",
            downloadUrl = "https://github.com/zimin3d/neitl-phone/releases/download/v1.0.0/NEITL-Phone-v1.0.0.apk",
            sizeBytes = 500_000L,
            htmlUrl = "https://github.com/zimin3d/neitl-phone/releases/tag/v1.0.0"
        )

        assertTrue(AppUpdater.resolveSuiteStatus(null, rel) is SuiteAppStatus.NotInstalled)
        assertTrue(AppUpdater.resolveSuiteStatus("0.9.0", rel) is SuiteAppStatus.UpdateAvailable)
        assertTrue(AppUpdater.resolveSuiteStatus("1.0.0", rel) is SuiteAppStatus.UpToDate)
        assertTrue(AppUpdater.resolveSuiteStatus("1.1.0", rel) is SuiteAppStatus.UpToDate)
        assertTrue(AppUpdater.resolveSuiteStatus(null, null) is SuiteAppStatus.NoReleaseYet)
        assertTrue(AppUpdater.resolveSuiteStatus("1.0.0", null) is SuiteAppStatus.NoReleaseYet)
    }

    @Test
    fun enforcesStrictRedirectHostAllowlist() {
        assertTrue(AppUpdater.isAllowedHost("https://api.github.com/repos/zimin3d/neitl/releases/latest"))
        assertTrue(AppUpdater.isAllowedHost("https://github.com/zimin3d/neitl/releases/download/v1.0.0/NEITL.apk"))
        assertTrue(AppUpdater.isAllowedHost("https://objects.githubusercontent.com/foo/bar.apk"))
        assertTrue(AppUpdater.isAllowedHost("https://release-assets.githubusercontent.com/foo/bar.apk"))

        assertFalse(AppUpdater.isAllowedHost("https://evil.example.com/NEITL.apk"))
        assertFalse(AppUpdater.isAllowedHost("https://github.com.evil.com/NEITL.apk"))
        assertFalse(AppUpdater.isAllowedHost("not-a-url"))
    }
}
