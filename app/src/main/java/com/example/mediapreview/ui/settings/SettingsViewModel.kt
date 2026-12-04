package com.example.mediapreview.ui.settings

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.mediapreview.BuildConfig
import com.example.mediapreview.data.AppUpdateInfo
import com.example.mediapreview.data.AppUpdateManager
import com.example.mediapreview.data.GalleryPreferences
import com.example.mediapreview.data.ThemeMode
import com.example.mediapreview.data.ThemePreferences
import com.example.mediapreview.data.UpdateCheckResult
import com.example.mediapreview.data.UpdatePreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class AppUpdateUiState(
    val isChecking: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val availableUpdate: AppUpdateInfo? = null,
    val downloadedApk: File? = null,
    val needsInstallPermission: Boolean = false,
    val statusMessage: String? = null,
    val autoCheckEnabled: Boolean = true,
    val githubRepo: String = UpdatePreferences.DEFAULT_GITHUB_REPO,
)

class SettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = ThemePreferences(application)
    private val galleryPrefs = GalleryPreferences(application)
    private val updatePrefs = UpdatePreferences(application)
    private val updateManager = AppUpdateManager(application)

    private val _themeMode = MutableStateFlow(prefs.getThemeMode())
    val themeMode: StateFlow<ThemeMode> = _themeMode

    private val _autoPlayVideo = MutableStateFlow(galleryPrefs.getAutoPlayVideo())
    val autoPlayVideo: StateFlow<Boolean> = _autoPlayVideo

    private val _muteVideoByDefault = MutableStateFlow(galleryPrefs.getMuteVideoByDefault())
    val muteVideoByDefault: StateFlow<Boolean> = _muteVideoByDefault

    private val _updateState = MutableStateFlow(
        AppUpdateUiState(
            autoCheckEnabled = updatePrefs.isAutoCheckEnabled(),
            githubRepo = updatePrefs.getGithubRepo(),
        )
    )
    val updateState: StateFlow<AppUpdateUiState> = _updateState

    fun setThemeMode(mode: ThemeMode) {
        prefs.setThemeMode(mode)
        _themeMode.update { mode }
    }

    fun setAutoPlayVideo(enabled: Boolean) {
        galleryPrefs.setAutoPlayVideo(enabled)
        _autoPlayVideo.update { enabled }
    }

    fun setMuteVideoByDefault(muted: Boolean) {
        galleryPrefs.setMuteVideoByDefault(muted)
        _muteVideoByDefault.update { muted }
    }

    // ── App Update ─────────────────────────────────────────────────────────

    fun setAutoCheckUpdate(enabled: Boolean) {
        updatePrefs.setAutoCheckEnabled(enabled)
        _updateState.update { it.copy(autoCheckEnabled = enabled) }
    }

    fun setGithubRepo(repo: String) {
        updatePrefs.setGithubRepo(repo)
        _updateState.update { it.copy(githubRepo = updatePrefs.getGithubRepo()) }
    }

    fun checkForUpdateIfDue() {
        if (!updatePrefs.isAutoCheckDue()) return
        if (_updateState.value.isChecking || _updateState.value.isDownloading) return
        viewModelScope.launch {
            _updateState.update { it.copy(isChecking = true, statusMessage = null) }
            val result = updateManager.checkForUpdate(
                githubRepo = updatePrefs.getGithubRepo(),
                currentVersion = BuildConfig.VERSION_NAME,
            )
            updatePrefs.setLastCheckTimeMs(System.currentTimeMillis())
            when (result) {
                is UpdateCheckResult.UpdateAvailable -> {
                    val skipped = updatePrefs.getSkippedVersionTag()
                    if (result.info.tagName != skipped) {
                        _updateState.update {
                            it.copy(isChecking = false, availableUpdate = result.info)
                        }
                    } else {
                        _updateState.update { it.copy(isChecking = false) }
                    }
                }
                else -> _updateState.update { it.copy(isChecking = false) }
            }
        }
    }

    fun checkForUpdateManual() {
        if (_updateState.value.isChecking || _updateState.value.isDownloading) return
        viewModelScope.launch {
            _updateState.update { it.copy(isChecking = true, statusMessage = null) }
            val result = updateManager.checkForUpdate(
                githubRepo = updatePrefs.getGithubRepo(),
                currentVersion = BuildConfig.VERSION_NAME,
            )
            updatePrefs.setLastCheckTimeMs(System.currentTimeMillis())
            when (result) {
                is UpdateCheckResult.UpdateAvailable -> {
                    _updateState.update {
                        it.copy(
                            isChecking = false,
                            availableUpdate = result.info,
                            statusMessage = "Có bản mới: ${result.info.tagName}",
                        )
                    }
                }
                is UpdateCheckResult.UpToDate -> {
                    _updateState.update {
                        it.copy(
                            isChecking = false,
                            statusMessage = "Đang dùng phiên bản mới nhất (${BuildConfig.VERSION_NAME})",
                        )
                    }
                }
                is UpdateCheckResult.Error -> {
                    _updateState.update {
                        it.copy(isChecking = false, statusMessage = result.message)
                    }
                }
            }
        }
    }

    fun startDownloadAndInstall(info: AppUpdateInfo) {
        if (_updateState.value.isDownloading) return
        viewModelScope.launch {
            _updateState.update {
                it.copy(
                    isDownloading = true,
                    downloadProgress = 0f,
                    downloadedBytes = 0L,
                    totalBytes = info.apkSizeBytes,
                    statusMessage = null,
                    needsInstallPermission = false,
                )
            }
            try {
                val apkFile = updateManager.downloadApk(
                    apkUrl = info.apkUrl,
                    versionName = info.versionName,
                ) { read, total ->
                    val effectiveTotal = if (total > 0L) total else info.apkSizeBytes
                    val frac = if (effectiveTotal > 0L) (read.toFloat() / effectiveTotal).coerceIn(0f, 1f) else 0f
                    _updateState.update {
                        it.copy(
                            downloadProgress = frac,
                            downloadedBytes = read,
                            totalBytes = effectiveTotal,
                        )
                    }
                }
                val canInstall = updateManager.canRequestPackageInstalls()
                _updateState.update {
                    it.copy(
                        isDownloading = false,
                        downloadedApk = apkFile,
                        needsInstallPermission = !canInstall,
                    )
                }
            } catch (e: Exception) {
                _updateState.update {
                    it.copy(
                        isDownloading = false,
                        statusMessage = "Lỗi tải cập nhật: ${e.message}",
                    )
                }
            }
        }
    }

    fun canRequestPackageInstalls(): Boolean = updateManager.canRequestPackageInstalls()

    fun createInstallIntent(apkFile: File): Intent = updateManager.createInstallIntent(apkFile)

    fun createInstallPermissionIntent(): Intent = updateManager.createInstallPermissionIntent()

    fun clearInstallPermissionFlag() {
        _updateState.update { it.copy(needsInstallPermission = false) }
    }

    fun skipUpdate(tagName: String) {
        updatePrefs.setSkippedVersionTag(tagName)
        dismissUpdateDialog()
    }

    fun dismissUpdateDialog() {
        _updateState.update {
            it.copy(
                availableUpdate = null,
                downloadedApk = null,
                needsInstallPermission = false,
            )
        }
    }

    fun clearStatusMessage() {
        _updateState.update { it.copy(statusMessage = null) }
    }
}
