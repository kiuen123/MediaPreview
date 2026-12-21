package com.example.mediapreview.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest

data class AppUpdateInfo(
    val tagName: String,
    val versionName: String,
    val releaseNotes: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val publishedAt: String,
    val sha256Hex: String? = null,
)

sealed class UpdateCheckResult {
    data object UpToDate : UpdateCheckResult()
    data class UpdateAvailable(val info: AppUpdateInfo) : UpdateCheckResult()
    data class Error(val message: String, val isTransientNetworkError: Boolean = false) : UpdateCheckResult()
}

class AppUpdateManager(private val context: Context) {

    suspend fun checkForUpdate(
        githubRepo: String,
        currentVersion: String,
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val cleanRepo = normalizeGithubRepo(githubRepo)
        if (!isValidGithubRepo(cleanRepo)) {
            return@withContext UpdateCheckResult.Error(
                "Repo GitHub không hợp lệ (dùng dạng owner/repo)"
            )
        }
        val url = URL("https://api.github.com/repos/$cleanRepo/releases/latest")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = false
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
            if (code == 403 || code == 429) {
                return@withContext UpdateCheckResult.Error(
                    "GitHub tạm thời giới hạn truy cập (HTTP $code). Hãy thử lại sau.",
                    isTransientNetworkError = true,
                )
            }
            if (code !in 200..299) {
                return@withContext UpdateCheckResult.Error(
                    "Lỗi máy chủ GitHub (HTTP $code)",
                    isTransientNetworkError = code >= 500,
                )
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val info = parseGitHubReleaseJson(body)
                ?: return@withContext UpdateCheckResult.Error("Không tìm thấy tệp .apk hợp lệ (HTTPS) trong bản phát hành mới nhất.")
            if (compareVersions(info.versionName, currentVersion) > 0) {
                UpdateCheckResult.UpdateAvailable(info)
            } else {
                UpdateCheckResult.UpToDate
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            UpdateCheckResult.Error(
                e.message ?: "Không thể kết nối kiểm tra cập nhật",
                isTransientNetworkError = true,
            )
        } finally {
            conn.disconnect()
        }
    }

    suspend fun downloadApk(
        apkUrl: String,
        versionName: String,
        expectedSha256: String? = null,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        if (!isAllowedDownloadUrl(apkUrl)) {
            throw SecurityException("Chỉ hỗ trợ tải bản cập nhật qua HTTPS từ GitHub.")
        }
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        // Clean previous APKs
        updatesDir.listFiles()?.forEach {
            if (it.isFile && (it.extension == "apk" || it.extension == "part")) it.delete()
        }

        val safeVersion = versionName.replace(Regex("[^a-zA-Z0-9._\\-]"), "_")
        val destFile = File(updatesDir, "MediaPreview-$safeVersion.apk")
        val tempFile = File(updatesDir, "MediaPreview-$safeVersion.apk.part")
        if (tempFile.exists()) tempFile.delete()

        var conn: HttpURLConnection? = null
        try {
            conn = openHttpsConnectionFollowingRedirects(apkUrl)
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
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        downloaded += read
                        onProgress(downloaded, total)
                    }
                }
            }

            if (!expectedSha256.isNullOrBlank()) {
                val actualSha256 = tempFile.inputStream().use { computeSha256Hex(it) }
                if (!verifySha256(expectedSha256, actualSha256)) {
                    throw SecurityException("Mã kiểm tra SHA-256 của tệp APK không khớp.")
                }
            }

            if (destFile.exists()) destFile.delete()
            if (!tempFile.renameTo(destFile)) {
                tempFile.copyTo(destFile, overwrite = true)
                tempFile.delete()
            }
            destFile
        } catch (e: Exception) {
            tempFile.delete()
            destFile.delete()
            throw e
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Verifies that the downloaded APK belongs to this app and matches the installed
     * app's signing certificate before passing it to the Android package installer.
     *
     * @return An error message if verification fails, or null when the APK is valid.
     */
    fun verifyDownloadedApk(apkFile: File): String? {
        if (!apkFile.exists() || apkFile.length() <= 0L) {
            return "Tệp APK không tồn tại hoặc bị trống."
        }
        val pm = context.packageManager
        val flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
        val archiveInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            ?: return "Không thể đọc thông tin tệp APK (tệp có thể bị hỏng)."
        if (archiveInfo.packageName != context.packageName) {
            return "Tệp APK không phải là bản cập nhật của ứng dụng này (${archiveInfo.packageName})."
        }
        val installedInfo = try {
            pm.getPackageInfo(context.packageName, flags)
        } catch (_: PackageManager.NameNotFoundException) {
            return "Không thể xác minh chữ ký ứng dụng đang cài đặt."
        }
        val installedDigests = extractSignerDigests(installedInfo)
        val archiveDigests = extractSignerDigests(archiveInfo)
        if (installedDigests.isEmpty() || archiveDigests.isEmpty()) {
            return "Không thể đọc chữ ký số của tệp APK để xác minh."
        }
        val matched = installedDigests.any { inst ->
            archiveDigests.any { arch -> MessageDigest.isEqual(inst, arch) }
        }
        if (!matched) {
            return "Chữ ký của tệp APK không khớp với ứng dụng đang cài đặt."
        }
        return null
    }

    private fun extractSignerDigests(info: android.content.pm.PackageInfo): List<ByteArray> {
        val signingInfo = info.signingInfo ?: return emptyList()
        val signatures = if (signingInfo.hasMultipleSigners()) {
            signingInfo.apkContentsSigners
        } else {
            signingInfo.signingCertificateHistory
        } ?: return emptyList()
        val md = MessageDigest.getInstance("SHA-256")
        return signatures.map { sig -> md.digest(sig.toByteArray()) }
    }

    private fun openHttpsConnectionFollowingRedirects(
        startUrl: String,
        maxRedirects: Int = 5,
    ): HttpURLConnection {
        var currentUrl = startUrl
        repeat(maxRedirects + 1) { hop ->
            if (!isAllowedDownloadUrl(currentUrl)) {
                throw SecurityException("Chuyển hướng tải cập nhật không an toàn (chỉ cho phép HTTPS từ GitHub).")
            }
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "MediaPreview-Android")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("Chuyển hướng tải xuống thiếu địa chỉ đích.")
                }
                if (hop == maxRedirects) {
                    throw IllegalStateException("Quá nhiều lần chuyển hướng khi tải cập nhật.")
                }
                currentUrl = URI(currentUrl).resolve(location).toString()
            } else {
                return conn
            }
        }
        throw IllegalStateException("Không thể mở kết nối tải bản cập nhật.")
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
        private val GITHUB_REPO_REGEX = Regex("^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$")
        private val SHA256_HEX_REGEX = Regex("^[0-9a-fA-F]{64}$")

        internal fun normalizeGithubRepo(raw: String): String =
            raw.trim()
                .removePrefix("https://github.com/")
                .removePrefix("http://github.com/")
                .removeSuffix(".git")
                .trim('/')

        internal fun isValidGithubRepo(raw: String): Boolean {
            val clean = normalizeGithubRepo(raw)
            if (!GITHUB_REPO_REGEX.matches(clean)) return false
            val (owner, repo) = clean.split('/')
            return owner != "." && owner != ".." && repo != "." && repo != ".."
        }

        internal fun isHttpsUrl(url: String): Boolean = try {
            val uri = URI(url.trim())
            uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }

        internal fun isAllowedDownloadUrl(url: String): Boolean = try {
            val uri = URI(url.trim())
            val host = uri.host?.lowercase() ?: return false
            uri.scheme.equals("https", ignoreCase = true) &&
                (host == "github.com" ||
                    host.endsWith(".github.com") ||
                    host == "githubusercontent.com" ||
                    host.endsWith(".githubusercontent.com"))
        } catch (_: Exception) {
            false
        }

        internal fun parseSha256Digest(rawDigest: String?): String? {
            if (rawDigest.isNullOrBlank()) return null
            val hex = rawDigest.trim().removePrefix("sha256:").removePrefix("SHA256:").trim()
            return hex.lowercase().takeIf { SHA256_HEX_REGEX.matches(it) }
        }

        internal fun computeSha256Hex(input: InputStream): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        internal fun verifySha256(expected: String, actual: String): Boolean {
            val normExpected = parseSha256Digest(expected) ?: return false
            val normActual = parseSha256Digest(actual) ?: return false
            return MessageDigest.isEqual(
                normExpected.toByteArray(Charsets.US_ASCII),
                normActual.toByteArray(Charsets.US_ASCII),
            )
        }

        internal fun parseGitHubReleaseJson(json: String): AppUpdateInfo? {
            return try {
                val root = JSONObject(json)
                if (root.optBoolean("draft", false)) return null
                val tagName = root.optString("tag_name", "").trim()
                if (tagName.isBlank()) return null

                val assets = root.optJSONArray("assets") ?: return null
                var fallbackInfo: Triple<String, Long, String?>? = null
                var preferredInfo: Triple<String, Long, String?>? = null

                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name", "")
                    if (!name.endsWith(".apk", ignoreCase = true)) continue
                    val url = asset.optString("browser_download_url", "").trim()
                    if (!isAllowedDownloadUrl(url)) continue
                    val size = asset.optLong("size", 0L)
                    val digest = parseSha256Digest(
                        if (asset.isNull("digest")) null else asset.optString("digest", "")
                    )
                    val candidate = Triple(url, size, digest)
                    if (fallbackInfo == null) fallbackInfo = candidate
                    if (name.startsWith("MediaPreview", ignoreCase = true)) {
                        preferredInfo = candidate
                        break
                    }
                }

                val selected = preferredInfo ?: fallbackInfo ?: return null
                val normalizedVersion = tagName.trimStart('v', 'V')
                AppUpdateInfo(
                    tagName = tagName,
                    versionName = normalizedVersion,
                    releaseNotes = root.optString("body", "").trim(),
                    apkUrl = selected.first,
                    apkSizeBytes = selected.second,
                    publishedAt = root.optString("published_at", ""),
                    sha256Hex = selected.third,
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
