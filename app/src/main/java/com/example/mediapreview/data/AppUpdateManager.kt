package com.example.mediapreview.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdateInfo(
    val tagName: String,
    val versionName: String,
    val releaseNotes: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val publishedAt: String,
)

sealed class UpdateCheckResult {
    data object UpToDate : UpdateCheckResult()
    data class UpdateAvailable(val info: AppUpdateInfo) : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

class AppUpdateManager(private val context: Context) {

    suspend fun checkForUpdate(
        githubRepo: String,
        currentVersion: String,
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val cleanRepo = githubRepo.trim().removePrefix("https://github.com/").trim('/')
        if (!cleanRepo.contains('/')) {
            return@withContext UpdateCheckResult.Error("Repo GitHub không hợp lệ (dùng dạng owner/repo)")
        }
        val url = URL("https://api.github.com/repos/$cleanRepo/releases/latest")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "MediaPreview-Android")
        }
        try {
            val code = conn.responseCode
            if (code == 404) {
                return@withContext UpdateCheckResult.Error("Chưa có bản phát hành (Release) nào trên GitHub.")
            }
            if (code !in 200..299) {
                return@withContext UpdateCheckResult.Error("Lỗi máy chủ GitHub (HTTP $code)")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val info = parseGitHubReleaseJson(body)
                ?: return@withContext UpdateCheckResult.Error("Không tìm thấy tệp .apk trong bản phát hành mới nhất.")
            if (compareVersions(info.versionName, currentVersion) > 0) {
                UpdateCheckResult.UpdateAvailable(info)
            } else {
                UpdateCheckResult.UpToDate
            }
        } catch (e: Exception) {
            UpdateCheckResult.Error(e.message ?: "Không thể kết nối kiểm tra cập nhật")
        } finally {
            conn.disconnect()
        }
    }

    suspend fun downloadApk(
        apkUrl: String,
        versionName: String,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        // Clean previous APKs
        updatesDir.listFiles()?.forEach { if (it.isFile && it.extension == "apk") it.delete() }

        val safeVersion = versionName.replace(Regex("[^a-zA-Z0-9._\\-]"), "_")
        val destFile = File(updatesDir, "MediaPreview-$safeVersion.apk")
        val tempFile = File(updatesDir, "MediaPreview-$safeVersion.apk.part")
        if (tempFile.exists()) tempFile.delete()

        val conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = true
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "MediaPreview-Android")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("Tải xuống thất bại (HTTP $code)")
            }
            val total = conn.contentLengthLong
            var downloaded = 0L
            conn.inputStream.use { input ->
                tempFile.outputStream().use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        downloaded += read
                        onProgress(downloaded, total)
                    }
                }
            }
            if (destFile.exists()) destFile.delete()
            if (!tempFile.renameTo(destFile)) {
                tempFile.copyTo(destFile, overwrite = true)
                tempFile.delete()
            }
            destFile
        } finally {
            conn.disconnect()
        }
    }

    fun canRequestPackageInstalls(): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun createInstallPermissionIntent(): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun createInstallIntent(apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.provider",
            apkFile,
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    companion object {
        internal fun parseGitHubReleaseJson(json: String): AppUpdateInfo? {
            return try {
                val root = JSONObject(json)
                if (root.optBoolean("draft", false)) return null
                val tagName = root.optString("tag_name", "").trim()
                if (tagName.isBlank()) return null

                val assets = root.optJSONArray("assets") ?: return null
                var apkUrl = ""
                var apkSize = 0L
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = asset.optString("browser_download_url", "")
                        apkSize = asset.optLong("size", 0L)
                        break
                    }
                }
                if (apkUrl.isBlank()) return null

                val normalizedVersion = tagName.trimStart('v', 'V')
                AppUpdateInfo(
                    tagName = tagName,
                    versionName = normalizedVersion,
                    releaseNotes = root.optString("body", "").trim(),
                    apkUrl = apkUrl,
                    apkSizeBytes = apkSize,
                    publishedAt = root.optString("published_at", ""),
                )
            } catch (_: Exception) {
                null
            }
        }

        /**
         * Compares semantic version strings (e.g. "1.0.1" vs "v1.0.0").
         * Returns > 0 if [v1] > [v2], < 0 if [v1] < [v2], 0 if equal.
         */
        internal fun compareVersions(v1: String, v2: String): Int {
            val parts1 = normalizeParts(v1)
            val parts2 = normalizeParts(v2)
            val maxLen = maxOf(parts1.size, parts2.size)
            for (i in 0 until maxLen) {
                val p1 = parts1.getOrElse(i) { 0 }
                val p2 = parts2.getOrElse(i) { 0 }
                if (p1 != p2) return p1.compareTo(p2)
            }
            return 0
        }

        private fun normalizeParts(version: String): List<Int> {
            val core = version.trim().trimStart('v', 'V').substringBefore('-')
            return core.split('.').map { seg ->
                seg.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
            }
        }
    }
}
