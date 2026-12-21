package com.example.mediapreview.data

import android.content.Context
import android.content.SharedPreferences

class UpdatePreferences internal constructor(
    private val prefs: SharedPreferences,
) {
    constructor(context: Context) : this(
        context.getSharedPreferences("app_update_prefs", Context.MODE_PRIVATE)
    )

    fun getGithubRepo(): String =
        prefs.getString(KEY_GITHUB_REPO, DEFAULT_GITHUB_REPO)?.ifBlank { DEFAULT_GITHUB_REPO }
            ?: DEFAULT_GITHUB_REPO

    fun setGithubRepo(repo: String) {
        val cleaned = AppUpdateManager.normalizeGithubRepo(repo)
        val value = if (AppUpdateManager.isValidGithubRepo(cleaned)) cleaned else DEFAULT_GITHUB_REPO
        prefs.edit().putString(KEY_GITHUB_REPO, value).apply()
    }

    fun isAutoCheckEnabled(): Boolean = prefs.getBoolean(KEY_AUTO_CHECK, true)

    fun setAutoCheckEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_CHECK, enabled).apply()
    }

    fun getLastCheckTimeMs(): Long = prefs.getLong(KEY_LAST_CHECK_MS, 0L)

    fun setLastCheckTimeMs(timeMs: Long) {
        prefs.edit().putLong(KEY_LAST_CHECK_MS, timeMs).apply()
    }

    fun getSkippedVersionTag(): String? = prefs.getString(KEY_SKIPPED_TAG, null)

    fun setSkippedVersionTag(tag: String?) {
        val ed = prefs.edit()
        if (tag.isNullOrBlank()) ed.remove(KEY_SKIPPED_TAG)
        else ed.putString(KEY_SKIPPED_TAG, tag)
        ed.apply()
    }

    fun isAutoCheckDue(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!isAutoCheckEnabled()) return false
        val last = getLastCheckTimeMs()
        if (last <= 0L) return true
        return nowMs - last >= AUTO_CHECK_INTERVAL_MS
    }

    companion object {
        const val DEFAULT_GITHUB_REPO = "kiuen123/MediaPreview"
        private const val AUTO_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L // 24 hours

        private const val KEY_GITHUB_REPO = "github_repo"
        private const val KEY_AUTO_CHECK = "auto_check"
        private const val KEY_LAST_CHECK_MS = "last_check_ms"
        private const val KEY_SKIPPED_TAG = "skipped_tag"
    }
}
