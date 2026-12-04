package com.example.mediapreview.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.mediapreview.BuildConfig

@Composable
fun AppUpdateDialogHost(settingsViewModel: SettingsViewModel) {
    val context = LocalContext.current
    val updateState by settingsViewModel.updateState.collectAsState()

    // Automatically launch installer once APK finishes downloading if permission is already granted
    LaunchedEffect(updateState.downloadedApk, updateState.needsInstallPermission) {
        val apk = updateState.downloadedApk ?: return@LaunchedEffect
        if (!updateState.needsInstallPermission && settingsViewModel.canRequestPackageInstalls()) {
            context.startActivity(settingsViewModel.createInstallIntent(apk))
            settingsViewModel.dismissUpdateDialog()
        }
    }

    // Re-check install permission when returning from system Settings
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, updateState.downloadedApk, updateState.needsInstallPermission) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val apk = updateState.downloadedApk
            if (apk != null && updateState.needsInstallPermission && settingsViewModel.canRequestPackageInstalls()) {
                settingsViewModel.clearInstallPermissionFlag()
                context.startActivity(settingsViewModel.createInstallIntent(apk))
                settingsViewModel.dismissUpdateDialog()
            }
        }
    }

    val info = updateState.availableUpdate ?: return

    if (updateState.needsInstallPermission) {
        AlertDialog(
            onDismissRequest = { settingsViewModel.dismissUpdateDialog() },
            icon = { Icon(Icons.Default.Security, null) },
            title = { Text("Cần quyền cài đặt ứng dụng") },
            text = {
                Text(
                    "Bản cập nhật ${info.tagName} đã tải xong. Hãy bật \"Cho phép từ nguồn này\" để cài đặt MediaPreview."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    context.startActivity(settingsViewModel.createInstallPermissionIntent())
                }) { Text("Mở Cài đặt") }
            },
            dismissButton = {
                TextButton(onClick = { settingsViewModel.dismissUpdateDialog() }) { Text("Để sau") }
            },
        )
        return
    }

    AlertDialog(
        onDismissRequest = {
            if (!updateState.isDownloading) settingsViewModel.dismissUpdateDialog()
        },
        icon = { Icon(Icons.Default.SystemUpdate, null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text("Có bản cập nhật mới") },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    "${BuildConfig.VERSION_NAME} → ${info.versionName}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (info.apkSizeBytes > 0L) {
                    Text(
                        "Dung lượng: %.1f MB".format(info.apkSizeBytes / 1_000_000.0),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (info.releaseNotes.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        info.releaseNotes,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 200.dp)
                            .verticalScroll(rememberScrollState()),
                    )
                }
                if (updateState.isDownloading) {
                    Spacer(Modifier.height(14.dp))
                    LinearProgressIndicator(
                        progress = { updateState.downloadProgress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(4.dp))
                    val pct = (updateState.downloadProgress * 100).toInt()
                    val mbDone = updateState.downloadedBytes / 1_000_000.0
                    val mbTotal = updateState.totalBytes / 1_000_000.0
                    Text(
                        if (updateState.totalBytes > 0L) "Đang tải $pct% (%.1f / %.1f MB)".format(mbDone, mbTotal)
                        else "Đang tải %.1f MB...".format(mbDone),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            if (!updateState.isDownloading) {
                Button(onClick = { settingsViewModel.startDownloadAndInstall(info) }) {
                    Text("Cập nhật ngay")
                }
            }
        },
        dismissButton = {
            if (!updateState.isDownloading) {
                Row {
                    TextButton(onClick = { settingsViewModel.skipUpdate(info.tagName) }) {
                        Text("Bỏ qua bản này")
                    }
                    TextButton(onClick = { settingsViewModel.dismissUpdateDialog() }) {
                        Text("Để sau")
                    }
                }
            }
        },
    )
}
