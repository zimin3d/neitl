package com.neitl.launcher.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class SuiteApp(
    val id: String,
    val displayName: String,
    val packageName: String,
    val repo: String
)

data class ReleaseInfo(
    val tagName: String,
    val version: String,
    val title: String,
    val notes: String,
    val apkName: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val htmlUrl: String
)

sealed class UpdateCheckResult {
    data class UpdateAvailable(val release: ReleaseInfo) : UpdateCheckResult()
    data class UpToDate(val currentVersion: String, val latestVersion: String?) : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

sealed class SuiteAppStatus {
    object NotChecked : SuiteAppStatus()
    object Checking : SuiteAppStatus()
    data class NotInstalled(val release: ReleaseInfo) : SuiteAppStatus()
    data class UpdateAvailable(val installedVersion: String, val release: ReleaseInfo) : SuiteAppStatus()
    data class UpToDate(val installedVersion: String, val latestVersion: String?) : SuiteAppStatus()
    data class NoReleaseYet(val installedVersion: String?) : SuiteAppStatus()
    data class Downloading(val percent: Int) : SuiteAppStatus()
    data class Error(val message: String) : SuiteAppStatus()
}

object AppUpdater {

    const val LAUNCHER_PACKAGE = "com.neitl.launcher"
    const val PHONE_PACKAGE = "com.neitl.phone"
    const val SMS_PACKAGE = "com.neitl.sms"
    const val CLOCK_PACKAGE = "com.neitl.clock"

    val SUITE_APPS: List<SuiteApp> = listOf(
        SuiteApp("launcher", "NEITL Launcher", LAUNCHER_PACKAGE, "zimin3d/neitl"),
        SuiteApp("phone", "NEITL Phone", PHONE_PACKAGE, "zimin3d/neitl-phone"),
        SuiteApp("sms", "NEITL SMS", SMS_PACKAGE, "zimin3d/neitl-sms"),
        SuiteApp("clock", "NEITL Clock", CLOCK_PACKAGE, "zimin3d/neitl-clock")
    )

    const val RELEASES_LATEST_URL = "https://api.github.com/repos/zimin3d/neitl/releases/latest"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private const val DOWNLOAD_READ_TIMEOUT_MS = 30_000
    private const val MAX_REDIRECTS = 5
    private const val MAX_JSON_BYTES = 512 * 1024
    private const val MAX_APK_BYTES = 50L * 1024L * 1024L
    private const val UPDATES_DIR = "updates"

    internal val ALLOWED_HOSTS: Set<String> = setOf(
        "api.github.com",
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com"
    )

    internal val EXPECTED_CERT_SHA256: Map<String, String> = mapOf(
        LAUNCHER_PACKAGE to "645e41e1d4e9e5f8b673cc66a2f3c7d7414cf26b81eee826403cbc2d2104c575",
        PHONE_PACKAGE to "54a6b4235bf0ac5355fe91e0a59ea4d5b445c43a9927851b91975e1c832cded6",
        SMS_PACKAGE to "2c3728d874d810e5dc891575e7519b0c1cf9f6bd117002dbf6d3fca051bb0191",
        CLOCK_PACKAGE to "3931522551ec8321c3c085ea4311bfd6599e2624a4464e06d22ed74414732f8c"
    )

    fun latestReleaseUrl(repo: String): String =
        "https://api.github.com/repos/${repo.trim()}/releases/latest"

    fun getInstalledVersion(context: Context, packageName: String): String? {
        return try {
            val info = context.packageManager.getPackageInfo(packageName, 0)
            info.versionName?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    fun checkSuiteApp(
        app: SuiteApp,
        installedVersion: String?,
        userAgentVersion: String
    ): SuiteAppStatus {
        val endpoint = latestReleaseUrl(app.repo)
        if (!isHttpsUrl(endpoint)) {
            return SuiteAppStatus.Error("Небезопасный URL")
        }
        var conn: HttpURLConnection? = null
        return try {
            conn = openHttpsConnection(endpoint, userAgentVersion, READ_TIMEOUT_MS, acceptJson = true)
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                return SuiteAppStatus.NoReleaseYet(installedVersion)
            }
            if (code !in 200..299) {
                return SuiteAppStatus.Error("GitHub API: HTTP $code")
            }
            val body = readUtf8Bounded(conn.inputStream, MAX_JSON_BYTES)
            val release = parseReleaseJson(body)
                ?: return SuiteAppStatus.Error("В релизе нет APK")
            resolveSuiteStatus(installedVersion, release)
        } catch (e: Exception) {
            SuiteAppStatus.Error(e.message?.takeIf { it.isNotBlank() } ?: "Ошибка сети")
        } finally {
            conn?.disconnect()
        }
    }

    internal fun resolveSuiteStatus(installedVersion: String?, release: ReleaseInfo?): SuiteAppStatus {
        if (release == null) return SuiteAppStatus.NoReleaseYet(installedVersion)
        val installed = installedVersion?.trim().orEmpty()
        if (installed.isEmpty()) return SuiteAppStatus.NotInstalled(release)
        return if (isNewerVersion(release.version, installed)) {
            SuiteAppStatus.UpdateAvailable(installed, release)
        } else {
            SuiteAppStatus.UpToDate(installed, release.version)
        }
    }

    fun checkForUpdate(
        currentVersion: String,
        endpointUrl: String = RELEASES_LATEST_URL
    ): UpdateCheckResult {
        if (!isHttpsUrl(endpointUrl)) {
            return UpdateCheckResult.Error("Небезопасный URL обновлений")
        }
        var conn: HttpURLConnection? = null
        return try {
            conn = openHttpsConnection(endpointUrl, currentVersion, READ_TIMEOUT_MS, acceptJson = true)
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                return UpdateCheckResult.UpToDate(currentVersion, null)
            }
            if (code !in 200..299) {
                return UpdateCheckResult.Error("GitHub API вернул код $code")
            }
            val body = readUtf8Bounded(conn.inputStream, MAX_JSON_BYTES)
            val release = parseReleaseJson(body)
                ?: return UpdateCheckResult.Error("В релизе не найден корректный APK-файл")

            if (isNewerVersion(release.version, currentVersion)) {
                UpdateCheckResult.UpdateAvailable(release)
            } else {
                UpdateCheckResult.UpToDate(currentVersion, release.version)
            }
        } catch (e: Exception) {
            UpdateCheckResult.Error(e.message?.takeIf { it.isNotBlank() } ?: "Ошибка сети")
        } finally {
            conn?.disconnect()
        }
    }

    fun downloadApk(
        context: Context,
        release: ReleaseInfo,
        currentVersion: String,
        appPrefix: String = "launcher",
        expectedPackageName: String? = null,
        onProgress: (Int) -> Unit
    ): File {
        if (!isHttpsUrl(release.downloadUrl) || !isAllowedHost(release.downloadUrl)) {
            throw IOException("Неразрешённый URL загрузки")
        }

        val updatesDir = File(context.cacheDir, UPDATES_DIR)
        if (!updatesDir.exists()) {
            updatesDir.mkdirs()
        }
        val cleanPrefix = appPrefix.replace(Regex("[^A-Za-z0-9_-]"), "_").ifEmpty { "app" }
        cleanOldApks(updatesDir, "${cleanPrefix}_")

        val safeName = "${cleanPrefix}_${sanitizeApkFileName(release.apkName)}"
        val partFile = File(updatesDir, "$safeName.part")
        val targetFile = File(updatesDir, safeName)

        var conn: HttpURLConnection? = null
        try {
            conn = openHttpsConnection(
                release.downloadUrl,
                currentVersion,
                DOWNLOAD_READ_TIMEOUT_MS,
                acceptJson = false
            )
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("Ошибка загрузки APK (HTTP $code)")
            }

            val total = conn.contentLengthLong.takeIf { it > 0L } ?: release.sizeBytes
            var downloaded = 0L
            var lastPct = -1

            conn.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        downloaded += n
                        if (downloaded > MAX_APK_BYTES) {
                            throw IOException("Размер APK превышает допустимый лимит (50 МБ)")
                        }
                        output.write(buf, 0, n)
                        if (total > 0L) {
                            val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        } else if (lastPct == -1) {
                            lastPct = 0
                            onProgress(-1)
                        }
                    }
                    output.flush()
                }
            }

            if (targetFile.exists()) targetFile.delete()
            if (!partFile.renameTo(targetFile)) {
                throw IOException("Не удалось сохранить APK-файл")
            }
            if (!expectedPackageName.isNullOrBlank()) {
                @Suppress("DEPRECATION")
                val archiveInfo = context.packageManager
                    .getPackageArchiveInfo(
                        targetFile.absolutePath,
                        PackageManager.GET_SIGNATURES
                    )
                val archivePkg = archiveInfo?.packageName
                if (archivePkg != expectedPackageName) {
                    targetFile.delete()
                    throw IOException("Несовпадение пакета APK ($archivePkg != $expectedPackageName)")
                }
                if (!verifyMatchesExpectedSignature(context, expectedPackageName, archiveInfo)) {
                    targetFile.delete()
                    throw IOException("Подпись скачанного APK не совпадает с ключом NEITL")
                }
            }
            onProgress(100)
            return targetFile
        } catch (e: Exception) {
            partFile.delete()
            throw e
        } finally {
            conn?.disconnect()
        }
    }

    fun installApk(activity: Activity, apkFile: File): Boolean {
        if (!activity.packageManager.canRequestPackageInstalls()) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${activity.packageName}")
            )
            try {
                activity.startActivity(intent)
            } catch (_: Exception) {
            }
            return false
        }

        val uri = FileProvider.getUriForFile(
            activity,
            "${activity.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activity.startActivity(installIntent)
        return true
    }

    internal fun parseReleaseJson(rawJson: String): ReleaseInfo? {
        return try {
            val root = JSONObject(rawJson)
            if (root.optBoolean("draft", false)) return null

            val tagName = root.optString("tag_name", "").trim()
            if (tagName.isEmpty()) return null

            val assets = root.optJSONArray("assets") ?: return null
            var bestName = ""
            var bestUrl = ""
            var bestSize = 0L

            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name", "").trim()
                val url = asset.optString("browser_download_url", "").trim()
                if (!name.lowercase().endsWith(".apk")) continue
                if (!isHttpsUrl(url)) continue

                val isPreferred = name.lowercase().contains("neitl")
                if (bestUrl.isEmpty() || isPreferred) {
                    bestName = name
                    bestUrl = url
                    bestSize = asset.optLong("size", 0L)
                    if (isPreferred) break
                }
            }

            if (bestUrl.isEmpty()) return null

            val title = root.optString("name", "").trim().ifEmpty { tagName }
            val notes = root.optString("body", "").trim()
            val htmlUrl = root.optString("html_url", "").trim()

            ReleaseInfo(
                tagName = tagName,
                version = normalizeVersion(tagName),
                title = title,
                notes = notes,
                apkName = bestName,
                downloadUrl = bestUrl,
                sizeBytes = bestSize,
                htmlUrl = htmlUrl
            )
        } catch (_: Exception) {
            null
        }
    }

    internal fun isHttpsUrl(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.startsWith("https://", ignoreCase = true) && trimmed.length > "https://".length
    }

    internal fun isAllowedHost(url: String): Boolean {
        return try {
            val host = URL(url.trim()).host.lowercase()
            host in ALLOWED_HOSTS
        } catch (_: Exception) {
            false
        }
    }

    internal fun normalizeVersion(raw: String): String {
        return raw.trim().removePrefix("v").removePrefix("V")
    }

    internal fun isNewerVersion(remote: String, current: String): Boolean {
        return compareVersions(remote, current) > 0
    }

    /**
     * Compares two semantic version strings (e.g. "v1.2.3", "1.2.3-rc1", "1.2").
     * Returns > 0 if [a] > [b], < 0 if [a] < [b], 0 if equal.
     */
    internal fun compareVersions(a: String, b: String): Int {
        val normA = normalizeVersion(a).substringBefore("+")
        val normB = normalizeVersion(b).substringBefore("+")

        val baseA = normA.substringBefore("-")
        val baseB = normB.substringBefore("-")
        val preA = normA.substringAfter("-", "")
        val preB = normB.substringAfter("-", "")

        val partsA = baseA.split(".").map { it.toIntOrNull() ?: 0 }
        val partsB = baseB.split(".").map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(partsA.size, partsB.size)

        for (i in 0 until maxLen) {
            val va = partsA.getOrElse(i) { 0 }
            val vb = partsB.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }

        // Same numeric base: stable release > prerelease
        return when {
            preA.isEmpty() && preB.isEmpty() -> 0
            preA.isEmpty() -> 1
            preB.isEmpty() -> -1
            else -> preA.compareTo(preB)
        }
    }

    internal fun sanitizeApkFileName(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_')
        val resolved = if (base.isEmpty()) "neitl-update.apk" else base
        return if (resolved.lowercase().endsWith(".apk")) resolved else "$resolved.apk"
    }

    private fun readUtf8Bounded(stream: InputStream, maxBytes: Int): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8 * 1024)
        var total = 0
        stream.use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) {
                    throw IOException("Ответ сервера превышает лимит размера")
                }
                out.write(buf, 0, n)
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    @Suppress("DEPRECATION")
    private fun verifyMatchesExpectedSignature(
        context: Context,
        expectedPackageName: String,
        archiveInfo: android.content.pm.PackageInfo?
    ): Boolean {
        val archiveSigs = archiveInfo?.signatures ?: return false
        if (archiveSigs.isEmpty()) return false
        val md = MessageDigest.getInstance("SHA-256")
        val archiveHashes = archiveSigs.map { sig ->
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }
        val pinned = EXPECTED_CERT_SHA256[expectedPackageName]
        if (pinned != null) {
            return archiveHashes.any { MessageDigest.isEqual(it.toByteArray(), pinned.toByteArray()) }
        }
        val ownSigs = try {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNATURES
            ).signatures
        } catch (_: Exception) {
            null
        } ?: return false
        val ownHashes = ownSigs.map { sig ->
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }
        return archiveHashes.any { h ->
            ownHashes.any { MessageDigest.isEqual(it.toByteArray(), h.toByteArray()) }
        }
    }

    private fun cleanOldApks(dir: File, prefix: String) {
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith(prefix) &&
                (file.name.endsWith(".apk") || file.name.endsWith(".part"))
            ) {
                file.delete()
            }
        }
    }

    private fun openHttpsConnection(
        initialUrl: String,
        currentVersion: String,
        readTimeoutMs: Int,
        acceptJson: Boolean
    ): HttpURLConnection {
        var currentUrl = initialUrl
        for (hop in 0..MAX_REDIRECTS) {
            if (!isHttpsUrl(currentUrl) || !isAllowedHost(currentUrl)) {
                throw IOException("Редирект на неразрешённый хост отклонён")
            }
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = readTimeoutMs
                setRequestProperty("User-Agent", "NEITL/$currentVersion")
                if (acceptJson) {
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")?.trim()
                conn.disconnect()
                if (location.isNullOrEmpty()) {
                    throw IOException("Пустой редирект (HTTP $code)")
                }
                currentUrl = URL(URL(currentUrl), location).toString()
                continue
            }
            return conn
        }
        throw IOException("Слишком много редиректов")
    }
}
