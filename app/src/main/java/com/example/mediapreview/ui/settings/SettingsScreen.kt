package com.example.mediapreview.ui.settings

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.mediapreview.BuildConfig
import com.example.mediapreview.data.GalleryPreferences
import com.example.mediapreview.data.ThemeMode
import com.example.mediapreview.ui.gallery.ChangePasswordDialog
import com.example.mediapreview.ui.gallery.EnterPasswordDialog
import com.example.mediapreview.ui.gallery.GalleryViewModel
import com.example.mediapreview.util.BiometricHelper

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    galleryViewModel: GalleryViewModel,
    onOpenStorageTools: () -> Unit = {},
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val autoPlayVideo by viewModel.autoPlayVideo.collectAsStateWithLifecycle()
    val muteVideoByDefault by viewModel.muteVideoByDefault.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val galleryState by galleryViewModel.state.collectAsStateWithLifecycle()
    val lockedFolders = remember(galleryState.lockedFolderNames) {
        galleryState.lockedFolderNames.sorted()
    }

    var showThemeDialog by remember { mutableStateOf(false) }
    var showColumnsDialog by remember { mutableStateOf(false) }
    var showSecurityDialog by remember { mutableStateOf(false) }
    var showRepoEditDialog by remember { mutableStateOf(false) }
    var folderToUnlock by remember { mutableStateOf<String?>(null) }
    var folderToChangePassword by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(updateState.statusMessage) {
        val msg = updateState.statusMessage ?: return@LaunchedEffect
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        viewModel.clearStatusMessage()
    }

    if (showThemeDialog) {
        ThemeModeDialog(
            current = themeMode,
            onSelect = { viewModel.setThemeMode(it); showThemeDialog = false },
            onDismiss = { showThemeDialog = false }
        )
    }

    if (showRepoEditDialog) {
        var repoInput by remember(updateState.githubRepo) { mutableStateOf(updateState.githubRepo) }
        AlertDialog(
            onDismissRequest = { showRepoEditDialog = false },
            icon = { Icon(Icons.Default.CloudDownload, null) },
            title = { Text("Kho GitHub cập nhật") },
            text = {
                OutlinedTextField(
                    value = repoInput,
                    onValueChange = { repoInput = it },
                    label = { Text("owner/repo") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (viewModel.setGithubRepo(repoInput)) {
                        showRepoEditDialog = false
                    }
                }) { Text("Lưu") }
            },
            dismissButton = {
                TextButton(onClick = { showRepoEditDialog = false }) { Text("Hủy") }
            },
        )
    }

    if (showColumnsDialog) {
        AlertDialog(
            onDismissRequest = { showColumnsDialog = false },
            icon = { Icon(Icons.Default.GridView, contentDescription = null) },
            title = { Text("Số cột lưới ảnh") },
            text = {
                Column {
                    (GalleryPreferences.MIN_GRID_COLUMNS..GalleryPreferences.MAX_GRID_COLUMNS).forEach { cols ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    galleryViewModel.setGridColumns(cols)
                                    showColumnsDialog = false
                                }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = galleryState.gridColumns == cols,
                                onClick = {
                                    galleryViewModel.setGridColumns(cols)
                                    showColumnsDialog = false
                                }
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("$cols cột", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showColumnsDialog = false }) { Text("Đóng") } }
        )
    }

    if (showSecurityDialog) {
        SecurityManagementDialog(
            lockedFolders = lockedFolders,
            isBiometricOnly = { galleryViewModel.isBiometricOnly(it) },
            onUnlockClick = { folderToUnlock = it },
            onChangePasswordClick = { folderToChangePassword = it },
            onDismiss = { showSecurityDialog = false }
        )
    }

    folderToUnlock?.let { folderName ->
        val bioOnly = galleryViewModel.isBiometricOnly(folderName)
        val activity = context as? FragmentActivity
        EnterPasswordDialog(
            title = "Mở khóa thư mục",
            message = "Xác nhận để bỏ khóa vĩnh viễn \"$folderName\".",
            confirmLabel = "Mở khóa",
            biometricOnly = bioOnly,
            onConfirm = { pwd ->
                val ok = galleryViewModel.permanentlyUnlockFolder(folderName, pwd)
                if (ok) folderToUnlock = null
                ok
            },
            onBiometricAuth = if (activity != null && BiometricHelper.isAvailable(context)) {
                {
                    BiometricHelper.authenticate(
                        activity = activity,
                        title = "Mở khóa \"$folderName\"",
                        subtitle = "Xác thực sinh trắc học để bỏ khóa thư mục",
                        onSuccess = {
                            galleryViewModel.permanentlyUnlockFolderWithoutPassword(folderName)
                            folderToUnlock = null
                        },
                        onError = { msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        },
                    )
                }
            } else null,
            onDismiss = { folderToUnlock = null }
        )
    }

    folderToChangePassword?.let { folderName ->
        ChangePasswordDialog(
            folderName = folderName,
            onConfirm = { oldPwd, newPwd ->
                val ok = galleryViewModel.changeFolderPassword(folderName, oldPwd, newPwd)
                if (ok) folderToChangePassword = null
                ok
            },
            onDismiss = { folderToChangePassword = null }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Quay lại")
                    }
                },
                title = {
                    Text("Cài đặt", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
            )
        }
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(vertical = 8.dp),
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            // ── Giao diện ───────────────────────────────────────────────────
            item {
                SettingsSectionHeader("Giao diện")
            }
            item {
                val themeName = when (themeMode) {
                    ThemeMode.SYSTEM -> "Theo hệ thống"
                    ThemeMode.LIGHT  -> "Sáng"
                    ThemeMode.DARK   -> "Tối"
                }
                SettingsRow(
                    icon = Icons.Default.Brightness6,
                    title = "Chủ đề",
                    subtitle = themeName,
                    onClick = { showThemeDialog = true }
                )
            }
            item {
                SettingsRow(
                    icon = Icons.Default.GridView,
                    title = "Số cột mặc định",
                    subtitle = "${galleryState.gridColumns} cột (hoặc chụm 2 ngón trên lưới)",
                    onClick = { showColumnsDialog = true }
                )
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp)) }

            // ── Trình xem & Video ────────────────────────────────────────────
            item {
                SettingsSectionHeader("Trình xem & Video")
            }
            item {
                SettingsToggleRow(
                    icon = Icons.Default.PlayCircleOutline,
                    title = "Tự động phát video",
                    subtitle = "Tự phát khi lướt tới video",
                    checked = autoPlayVideo,
                    onCheckedChange = { viewModel.setAutoPlayVideo(it) }
                )
            }
            item {
                SettingsToggleRow(
                    icon = Icons.AutoMirrored.Filled.VolumeOff,
                    title = "Tắt tiếng video mặc định",
                    subtitle = "Bắt đầu phát video ở chế độ im lặng",
                    checked = muteVideoByDefault,
                    onCheckedChange = { viewModel.setMuteVideoByDefault(it) }
                )
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp)) }

            // ── Công cụ ──────────────────────────────────────────────────────
            item {
                SettingsSectionHeader("Công cụ")
            }
            item {
                SettingsRow(
                    icon = Icons.Default.CleaningServices,
                    title = "Công cụ & Dọn dẹp bộ nhớ",
                    subtitle = "Tìm ảnh trùng lặp, xem video dung lượng lớn và ảnh chụp màn hình cũ",
                    onClick = onOpenStorageTools
                )
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp)) }

            // ── Cập nhật phần mềm ────────────────────────────────────────────
            item {
                SettingsSectionHeader("Cập nhật phần mềm")
            }
            item {
                SettingsRow(
                    icon = Icons.Default.SystemUpdate,
                    title = if (updateState.isChecking) "Đang kiểm tra cập nhật..." else "Kiểm tra cập nhật",
                    subtitle = "Phiên bản hiện tại: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    onClick = { viewModel.checkForUpdateManual() }
                )
            }
            item {
                SettingsToggleRow(
                    icon = Icons.Default.Autorenew,
                    title = "Tự động kiểm tra khi mở app",
                    subtitle = "Kiểm tra bản mới từ GitHub Releases (1 lần/ngày)",
                    checked = updateState.autoCheckEnabled,
                    onCheckedChange = { viewModel.setAutoCheckUpdate(it) }
                )
            }
            item {
                SettingsRow(
                    icon = Icons.Default.CloudDownload,
                    title = "Nguồn cập nhật (GitHub)",
                    subtitle = updateState.githubRepo,
                    onClick = { showRepoEditDialog = true }
                )
            }

            item { HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp)) }

            // ── Thông tin ────────────────────────────────────────────────────
            item {
                SettingsSectionHeader("Thông tin")
            }
            item {
                SettingsRow(
                    icon = Icons.Default.Info,
                    title = "Phiên bản",
                    subtitle = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    onClick = {}
                )
            }
            item {
                val lockSubtitle = if (lockedFolders.isEmpty()) {
                    "Chưa có thư mục nào bị khóa — giữ lâu vào thư mục trong tab Album để khóa"
                } else {
                    "${lockedFolders.size} thư mục đang khóa — nhấn để quản lý"
                }
                SettingsRow(
                    icon = Icons.Default.Security,
                    title = "Bảo mật",
                    subtitle = lockSubtitle,
                    onClick = { showSecurityDialog = true }
                )
            }
        }
    }
}

// ── Section header ──────────────────────────────────────────────────────────

@Composable
private fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    )
}

// ── Settings row ─────────────────────────────────────────────────────────────

@Composable
private fun SettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp)
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Icon(
            Icons.Default.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        )
    }
}

@Composable
private fun SettingsToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp)
        )
        Spacer(Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

// ── Theme mode dialog ────────────────────────────────────────────────────────

@Composable
private fun ThemeModeDialog(
    current: ThemeMode,
    onSelect: (ThemeMode) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Brightness6, contentDescription = null) },
        title = { Text("Chủ đề") },
        text = {
            Column {
                ThemeModeOption("Theo hệ thống", ThemeMode.SYSTEM, current, onSelect)
                ThemeModeOption("Sáng", ThemeMode.LIGHT, current, onSelect)
                ThemeModeOption("Tối", ThemeMode.DARK, current, onSelect)
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Đóng") } }
    )
}

@Composable
private fun ThemeModeOption(
    label: String,
    mode: ThemeMode,
    current: ThemeMode,
    onSelect: (ThemeMode) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSelect(mode) }
            .padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = current == mode, onClick = { onSelect(mode) })
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}


// ── Security management dialog ───────────────────────────────────────────────

@Composable
private fun SecurityManagementDialog(
    lockedFolders: List<String>,
    isBiometricOnly: (String) -> Boolean,
    onUnlockClick: (String) -> Unit,
    onChangePasswordClick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Security, contentDescription = null) },
        title = { Text("Quản lý thư mục khóa") },
        text = {
            if (lockedFolders.isEmpty()) {
                Text(
                    "Chưa có thư mục nào bị khóa.\n\n" +
                        "Giữ lâu vào một thư mục trong tab Album để đặt mật khẩu hoặc khóa bằng sinh trắc học.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(lockedFolders.size) { index ->
                        val folder = lockedFolders[index]
                        val bioOnly = isBiometricOnly(folder)
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    if (bioOnly) Icons.Default.Fingerprint else Icons.Default.Lock,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(folder, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                    Text(
                                        if (bioOnly) "Sinh trắc học" else "Mật khẩu",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (!bioOnly) {
                                    IconButton(onClick = { onChangePasswordClick(folder) }) {
                                        Icon(Icons.Default.Key, contentDescription = "Đổi mật khẩu")
                                    }
                                }
                                IconButton(onClick = { onUnlockClick(folder) }) {
                                    Icon(Icons.Default.LockOpen, contentDescription = "Bỏ khóa")
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Đóng") } },
    )
}
