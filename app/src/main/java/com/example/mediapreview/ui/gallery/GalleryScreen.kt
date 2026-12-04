package com.example.mediapreview.ui.gallery

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.example.mediapreview.data.GalleryItem
import com.example.mediapreview.ui.music.MusicScreen
import com.example.mediapreview.ui.music.MusicViewModel
import com.example.mediapreview.util.BiometricHelper
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryScreen(
    viewModel: GalleryViewModel,
    musicViewModel: MusicViewModel,
    onOpenSettings: () -> Unit = {},
    onOpenStorageTools: () -> Unit = {},
    onItemClick: (GalleryItem) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val useNavigationRail = isLandscape
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var permissionGranted by remember { mutableStateOf(false) }
    var partialPermissionOnly by remember { mutableStateOf(false) }
    var partialBannerDismissed by remember { mutableStateOf(false) }
    var isPullRefreshing by remember { mutableStateOf(false) }

    var showModeMenu by remember { mutableStateOf(false) }
    var showAlbumSortMenu by remember { mutableStateOf(false) }
    var searchActive by remember { mutableStateOf(false) }
    var searchText by remember { mutableStateOf("") }

    // ── Custom album dialog states ──────────────────────────────────────────
    var showCreateAlbumDialog by remember { mutableStateOf(false) }
    var longPressedCustomAlbum by remember { mutableStateOf<String?>(null) }
    var albumToRename by remember { mutableStateOf<String?>(null) }
    var albumToConfirmDelete by remember { mutableStateOf<String?>(null) }
    var showConfirmPermanentDelete by remember { mutableStateOf(false) }
    var showAddToAlbumDialog by remember { mutableStateOf(false) }
    var showBatchRenameDialog by remember { mutableStateOf(false) }
    var moveOrCopyIsCopy by remember { mutableStateOf<Boolean?>(null) }

    // ── Undo buffer for Trash ───────────────────────────────────────────────
    var lastTrashedItems by remember { mutableStateOf<List<GalleryItem>>(emptyList()) }

    // ── FLAG_SECURE while viewing a locked folder ───────────────────────────
    val viewingLockedFolder = state.selectedFolder != null && state.selectedFolder in state.lockedFolderNames
    DisposableEffect(viewingLockedFolder, context) {
        val window = (context as? Activity)?.window
        if (viewingLockedFolder) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    // ── Folder lock dialog states ───────────────────────────────────────────
    var longPressedFolder by remember { mutableStateOf<String?>(null) }
    var folderToSetPassword by remember { mutableStateOf<String?>(null) }
    var folderToRemoveLock by remember { mutableStateOf<String?>(null) }
    var folderToChangePassword by remember { mutableStateOf<String?>(null) }
    var pendingLockAfterPermission by remember { mutableStateOf<String?>(null) }
    var showStoragePermissionDialog by remember { mutableStateOf(false) }
    var folderToManageAppPermissions by remember { mutableStateOf<String?>(null) }

    fun refreshPermissionFlags() {
        val hasImages = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) ==
            PackageManager.PERMISSION_GRANTED
        val hasVideos = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) ==
            PackageManager.PERMISSION_GRANTED
        val hasSelected = if (Build.VERSION.SDK_INT >= 34) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) ==
                PackageManager.PERMISSION_GRANTED
        } else false
        permissionGranted = hasImages || hasVideos || hasSelected
        partialPermissionOnly = hasSelected && !hasImages && !hasVideos
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val pending = pendingLockAfterPermission
            if (pending != null && Environment.isExternalStorageManager()) {
                folderToSetPassword = pending
                pendingLockAfterPermission = null
            }
            refreshPermissionFlags()
            if (permissionGranted) viewModel.loadMedia(forceLoading = false)
        }
    }

    LaunchedEffect(state.isLoading) {
        if (!state.isLoading) isPullRefreshing = false
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        refreshPermissionFlags()
        if (results.values.any { it } || permissionGranted) {
            permissionGranted = true
            viewModel.loadMedia(forceLoading = false)
        }
    }

    // ── Delete launcher ────────────────────────────────────────────────────
    var pendingDeleteIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    val deleteLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.onDeleteCompleted(pendingDeleteIds)
            pendingDeleteIds = emptySet()
        }
    }

    // ── Trash launcher ─────────────────────────────────────────────────────
    var pendingTrashItems by remember { mutableStateOf<List<GalleryItem>>(emptyList()) }
    val trashLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val items = pendingTrashItems
            viewModel.onTrashCompleted(items.map { it.id }.toSet())
            pendingTrashItems = emptyList()
            lastTrashedItems = items
            if (items.isNotEmpty()) {
                scope.launch {
                    val res = snackbarHostState.showSnackbar(
                        message = "Đã chuyển ${items.size} mục vào thùng rác",
                        actionLabel = "Hoàn tác",
                        duration = SnackbarDuration.Short,
                    )
                    if (res == SnackbarResult.ActionPerformed && lastTrashedItems.isNotEmpty()) {
                        viewModel.requestRestoreItems(lastTrashedItems)
                        lastTrashedItems = emptyList()
                    }
                }
            }
        }
    }

    // ── Restore launcher ───────────────────────────────────────────────────
    var pendingRestoreIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.onRestoreCompleted(pendingRestoreIds)
            pendingRestoreIds = emptySet()
        }
    }

    // ── Collect events ─────────────────────────────────────────────────────
    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is GalleryEvent.RequestShare -> {
                    val uris = event.items.map { it.uri }
                    val intent = Intent().apply {
                        action = if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE
                        type = "*/*"
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        if (uris.size == 1) {
                            putExtra(Intent.EXTRA_STREAM, uris[0])
                            clipData = ClipData.newRawUri(null, uris[0])
                        } else {
                            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                            clipData = ClipData.newRawUri(null, uris[0]).also { cd ->
                                uris.drop(1).forEach { cd.addItem(ClipData.Item(it)) }
                            }
                        }
                    }
                    context.startActivity(Intent.createChooser(intent, "Chia sẻ"))
                }
                is GalleryEvent.RequestDelete -> {
                    val uris = event.items.map { it.uri }
                    pendingDeleteIds = event.items.map { it.id }.toSet()
                    val request = MediaStore.createDeleteRequest(context.contentResolver, uris)
                    deleteLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                }
                is GalleryEvent.RequestTrash -> {
                    val uris = event.items.map { it.uri }
                    pendingTrashItems = event.items
                    val request = MediaStore.createTrashRequest(context.contentResolver, uris, true)
                    trashLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                }
                is GalleryEvent.RequestRestore -> {
                    val uris = event.items.map { it.uri }
                    pendingRestoreIds = event.items.map { it.id }.toSet()
                    val request = MediaStore.createTrashRequest(context.contentResolver, uris, false)
                    restoreLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                }
            }
        }
    }

    fun requestMediaPermissions() {
        val perms = buildList {
            add(Manifest.permission.READ_MEDIA_IMAGES)
            add(Manifest.permission.READ_MEDIA_VIDEO)
            add(Manifest.permission.READ_MEDIA_AUDIO)
            if (Build.VERSION.SDK_INT >= 34) {
                add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            }
        }
        permissionLauncher.launch(perms.toTypedArray())
    }

    LaunchedEffect(Unit) {
        requestMediaPermissions()
    }

    // ── Back handlers ──────────────────────────────────────────────────────
    BackHandler(enabled = state.selectionMode) { viewModel.clearSelection() }
    BackHandler(enabled = searchActive) {
        searchActive = false; searchText = ""; viewModel.setSearchQuery("")
    }
    val inFolder = state.selectedFolder != null
    val inCustomAlbum = state.selectedCustomAlbum != null
    BackHandler(enabled = inCustomAlbum && !state.selectionMode && !searchActive) {
        viewModel.selectCustomAlbum(null)
    }
    BackHandler(enabled = inFolder && !state.selectionMode && !searchActive) {
        viewModel.selectFolder(null)
    }

    // ── Password & folder dialogs ──────────────────────────────────────────

    state.pendingPasswordFolder?.let { folderName ->
        val isBiometricOnly = viewModel.isBiometricOnly(folderName)
        EnterPasswordDialog(
            title = "Mở thư mục đã khóa",
            message = if (isBiometricOnly) "Xác thực để xem nội dung của \"$folderName\""
            else "Nhập mật khẩu để xem nội dung của \"$folderName\"",
            confirmLabel = "Mở",
            onConfirm = { pwd ->
                if (viewModel.verifyFolderPassword(folderName, pwd)) { viewModel.openLockedFolder(folderName); true }
                else false
            },
            onBiometricAuth = if (BiometricHelper.isAvailable(context)) ({
                (context as? FragmentActivity)?.let { activity ->
                    BiometricHelper.authenticate(
                        activity,
                        "Mở thư mục \"$folderName\"",
                        onSuccess = { viewModel.openLockedFolder(folderName) },
                        onError = {},
                    )
                }
            }) else null,
            biometricOnly = isBiometricOnly,
            onDismiss = { viewModel.clearPendingPasswordFolder() },
        )
    }

    folderToSetPassword?.let { folderName ->
        SetPasswordDialog(
            folderName = folderName,
            onConfirm = { pwd -> viewModel.lockFolder(folderName, pwd); folderToSetPassword = null },
            onBiometricLock = if (BiometricHelper.isAvailable(context)) ({
                (context as? FragmentActivity)?.let { activity ->
                    BiometricHelper.authenticate(
                        activity = activity,
                        title = "Khóa \"$folderName\"",
                        subtitle = "Xác nhận sinh trắc học để khóa thư mục",
                        onSuccess = {
                            viewModel.lockFolderWithBiometric(folderName)
                            folderToSetPassword = null
                        },
                        onError = {},
                    )
                }
            }) else null,
            onDismiss = { folderToSetPassword = null },
        )
    }

    folderToChangePassword?.let { folderName ->
        ChangePasswordDialog(
            folderName = folderName,
            onConfirm = { oldPwd, newPwd ->
                if (viewModel.changeFolderPassword(folderName, oldPwd, newPwd)) { folderToChangePassword = null; true }
                else false
            },
            onDismiss = { folderToChangePassword = null },
        )
    }

    folderToRemoveLock?.let { folderName ->
        val isBiometricOnly = viewModel.isBiometricOnly(folderName)
        EnterPasswordDialog(
            title = "Gỡ khóa thư mục",
            message = if (isBiometricOnly) "Xác thực để gỡ khóa \"$folderName\""
            else "Nhập mật khẩu hiện tại để gỡ khóa \"$folderName\"",
            confirmLabel = "Gỡ khóa",
            onConfirm = { pwd ->
                if (viewModel.permanentlyUnlockFolder(folderName, pwd)) { folderToRemoveLock = null; true }
                else false
            },
            onBiometricAuth = if (BiometricHelper.isAvailable(context)) ({
                (context as? FragmentActivity)?.let { activity ->
                    BiometricHelper.authenticate(
                        activity = activity,
                        title = "Gỡ khóa \"$folderName\"",
                        onSuccess = {
                            viewModel.permanentlyUnlockFolderWithoutPassword(folderName)
                            folderToRemoveLock = null
                        },
                        onError = {},
                    )
                }
            }) else null,
            biometricOnly = isBiometricOnly,
            onDismiss = { folderToRemoveLock = null },
        )
    }

    longPressedFolder?.let { folderName ->
        val isLocked = folderName in state.lockedFolderNames
        val isBiometricOnly = isLocked && viewModel.isBiometricOnly(folderName)
        val isPinned = folderName in state.pinnedFolderNames
        val grantedApps = remember(folderName, state.lockedFolderNames) {
            if (isLocked) viewModel.getGrantedAppsForFolder(folderName) else emptySet()
        }
        AlertDialog(
            onDismissRequest = { longPressedFolder = null },
            title = { Text(folderName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    TextButton(
                        onClick = { viewModel.togglePinFolder(folderName); longPressedFolder = null },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.PushPin, null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (isPinned) "Bỏ ghim thư mục" else "Ghim thư mục lên đầu")
                    }
                    if (isLocked) {
                        if (!isBiometricOnly) {
                            TextButton(
                                onClick = { longPressedFolder = null; folderToChangePassword = folderName },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Default.Key, null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp)); Text("Đổi mật khẩu")
                            }
                        }
                        TextButton(
                            onClick = { longPressedFolder = null; folderToManageAppPermissions = folderName },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.PhoneAndroid, null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp)); Text("Cấp quyền cho ứng dụng")
                        }
                        if (grantedApps.isNotEmpty()) {
                            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                            val pm = context.packageManager
                            grantedApps.forEach { pkg ->
                                val appLabel = remember(pkg) {
                                    try {
                                        @Suppress("DEPRECATION")
                                        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                                    } catch (_: Exception) { pkg }
                                }
                                TextButton(
                                    onClick = {
                                        longPressedFolder = null
                                        val uris = buildFileUrisForFolder(context, folderName)
                                        openFilesInApp(context, pkg, uris)
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.OpenInNew, null, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Mở trong $appLabel", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                        }
                        TextButton(
                            onClick = { longPressedFolder = null; folderToRemoveLock = folderName },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.LockOpen, null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp)); Text("Gỡ khóa thư mục")
                        }
                    } else {
                        TextButton(
                            onClick = {
                                longPressedFolder = null
                                if (Environment.isExternalStorageManager()) folderToSetPassword = folderName
                                else { pendingLockAfterPermission = folderName; showStoragePermissionDialog = true }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Default.Lock, null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp)); Text("Khóa bằng mật khẩu")
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { longPressedFolder = null }) { Text("Đóng") } },
        )
    }

    longPressedCustomAlbum?.let { albumName ->
        AlertDialog(
            onDismissRequest = { longPressedCustomAlbum = null },
            title = { Text(albumName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    TextButton(
                        onClick = {
                            longPressedCustomAlbum = null
                            albumToRename = albumName
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.Edit, null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Đổi tên album")
                    }
                    TextButton(
                        onClick = {
                            longPressedCustomAlbum = null
                            albumToConfirmDelete = albumName
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.Delete, null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error)
                        Spacer(Modifier.width(8.dp))
                        Text("Xóa album", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { longPressedCustomAlbum = null }) { Text("Đóng") } },
        )
    }

    albumToRename?.let { oldName ->
        RenameCustomAlbumDialog(
            currentName = oldName,
            onConfirm = { newName ->
                val ok = viewModel.renameCustomAlbum(oldName, newName)
                if (!ok) {
                    scope.launch { snackbarHostState.showSnackbar("Không thể đổi tên album (trùng tên hoặc không hợp lệ)") }
                }
                albumToRename = null
            },
            onDismiss = { albumToRename = null },
        )
    }

    if (showBatchRenameDialog) {
        RenameFileDialog(
            title = "Đổi tên hàng loạt (${state.selectedIds.size} mục)",
            initialName = "IMG",
            label = "Tiền tố tên tệp",
            onConfirm = { prefix ->
                showBatchRenameDialog = false
                viewModel.batchRenameSelected(prefix) { count ->
                    scope.launch { snackbarHostState.showSnackbar("Đã đổi tên $count tệp") }
                }
            },
            onDismiss = { showBatchRenameDialog = false },
        )
    }

    moveOrCopyIsCopy?.let { isCopy ->
        val folders = remember(state.rawAllMedia) { viewModel.getAvailableFolderPaths() }
        MoveOrCopyDestinationDialog(
            folders = folders,
            isCopy = isCopy,
            onSelectPath = { path ->
                moveOrCopyIsCopy = null
                viewModel.moveOrCopySelected(path, copy = isCopy) { count ->
                    val verb = if (isCopy) "sao chép" else "di chuyển"
                    scope.launch { snackbarHostState.showSnackbar("Đã $verb $count tệp") }
                }
            },
            onDismiss = { moveOrCopyIsCopy = null },
        )
    }

    albumToConfirmDelete?.let { albumName ->
        AlertDialog(
            onDismissRequest = { albumToConfirmDelete = null },
            icon = { Icon(Icons.Default.DeleteForever, null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Xóa album?") },
            text = { Text("Bạn có chắc muốn xóa album \"$albumName\"? Ảnh gốc trên thiết bị sẽ không bị xóa.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteCustomAlbum(albumName)
                    albumToConfirmDelete = null
                }) { Text("Xóa", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { albumToConfirmDelete = null }) { Text("Hủy") } },
        )
    }

    if (showConfirmPermanentDelete) {
        AlertDialog(
            onDismissRequest = { showConfirmPermanentDelete = false },
            icon = { Icon(Icons.Default.DeleteForever, null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Xóa vĩnh viễn?") },
            text = { Text("Xóa vĩnh viễn ${state.selectedIds.size} mục đã chọn? Hành động này không thể hoàn tác.") },
            confirmButton = {
                TextButton(onClick = {
                    showConfirmPermanentDelete = false
                    viewModel.requestDeleteSelected()
                }) { Text("Xóa vĩnh viễn", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showConfirmPermanentDelete = false }) { Text("Hủy") } },
        )
    }

    if (showCreateAlbumDialog) {
        CreateCustomAlbumDialog(
            onConfirm = { name -> viewModel.createCustomAlbum(name); showCreateAlbumDialog = false },
            onDismiss = { showCreateAlbumDialog = false },
        )
    }

    if (showAddToAlbumDialog) {
        AddToCustomAlbumDialog(
            albums = state.customAlbums,
            onSelect = { albumName -> viewModel.addSelectedToCustomAlbum(albumName); showAddToAlbumDialog = false },
            onCreate = { name -> viewModel.createCustomAlbum(name); viewModel.addSelectedToCustomAlbum(name); showAddToAlbumDialog = false },
            onDismiss = { showAddToAlbumDialog = false },
        )
    }

    if (showStoragePermissionDialog) {
        ManageStoragePermissionDialog(
            context = context,
            onDismiss = { showStoragePermissionDialog = false; pendingLockAfterPermission = null },
        )
    }

    folderToManageAppPermissions?.let { folderName ->
        AppPermissionManagerDialog(
            folderName = folderName,
            viewModel = viewModel,
            onDismiss = { folderToManageAppPermissions = null },
        )
    }

    val railTitle = when {
        inCustomAlbum -> state.selectedCustomAlbum ?: ""
        inFolder      -> state.selectedFolder ?: ""
        state.navigationTab == NavigationTab.ALBUMS    -> "Album"
        state.navigationTab == NavigationTab.FAVORITES -> "Yêu thích"
        state.navigationTab == NavigationTab.MUSIC     -> "Nhạc"
        state.navigationTab == NavigationTab.TRASH     -> "Thùng rác"
        else -> when (state.mediaFilter) {
            MediaTypeFilter.ALL    -> "Thư viện"
            MediaTypeFilter.IMAGES -> "Ảnh"
            MediaTypeFilter.VIDEOS -> "Video"
        }
    }
    val showingRailWithTitle = useNavigationRail && !state.selectionMode && !searchActive && !inFolder && !inCustomAlbum

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            if (!showingRailWithTitle) {
                when {
                    state.selectionMode -> SelectionTopBar(
                        count = state.selectedIds.size,
                        total = state.displayItems.filterIsInstance<GalleryListItem.Media>().size,
                        onClose = { viewModel.clearSelection() },
                        onToggleSelectAll = {
                            val total = state.displayItems.filterIsInstance<GalleryListItem.Media>().size
                            if (state.selectedIds.size >= total && total > 0) viewModel.clearSelection()
                            else viewModel.selectAll()
                        },
                    )
                    searchActive -> SearchTopBar(
                        query = searchText,
                        onQueryChange = { q -> searchText = q; viewModel.setSearchQuery(q) },
                        onClose = { searchActive = false; searchText = ""; viewModel.setSearchQuery("") },
                    )
                    else -> MainTopBar(
                        state = state,
                        inFolder = inFolder,
                        inCustomAlbum = inCustomAlbum,
                        showModeMenu = showModeMenu,
                        showAlbumSortMenu = showAlbumSortMenu,
                        onShowModeMenu = { showModeMenu = true },
                        onDismissModeMenu = { showModeMenu = false },
                        onSetDisplayMode = { viewModel.setDisplayMode(it); showModeMenu = false },
                        onShowAlbumSortMenu = { showAlbumSortMenu = true },
                        onDismissAlbumSortMenu = { showAlbumSortMenu = false },
                        onSetAlbumSortOrder = { viewModel.setAlbumSortOrder(it); showAlbumSortMenu = false },
                        onBack = {
                            if (inCustomAlbum) viewModel.selectCustomAlbum(null)
                            else viewModel.selectFolder(null)
                        },
                        onSearch = { searchActive = true },
                        onStorageTools = onOpenStorageTools,
                        onSettings = onOpenSettings,
                    )
                }
            }
        },
        floatingActionButton = {
            if (!state.selectionMode && !searchActive
                && state.navigationTab == NavigationTab.ALBUMS
                && state.selectedFolder == null && state.selectedCustomAlbum == null
            ) {
                FloatingActionButton(onClick = { showCreateAlbumDialog = true }) {
                    Icon(Icons.Default.CreateNewFolder, "Tạo album tùy chỉnh")
                }
            }
        },
        bottomBar = {
            when {
                state.selectionMode -> {
                    if (state.navigationTab == NavigationTab.TRASH) {
                        TrashSelectionBottomBar(
                            onRestore = { viewModel.requestRestoreSelected() },
                            onDelete = { showConfirmPermanentDelete = true },
                        )
                    } else {
                        SelectionBottomBar(
                            inCustomAlbum = inCustomAlbum,
                            onShare = { viewModel.requestShareSelected() },
                            onFavorite = {
                                val count = state.selectedIds.size
                                viewModel.addSelectedToFavorites()
                                scope.launch {
                                    snackbarHostState.showSnackbar("Đã thêm $count mục vào Yêu thích")
                                }
                            },
                            onAddToAlbum = { showAddToAlbumDialog = true },
                            onRemoveFromAlbum = {
                                val count = state.selectedIds.size
                                viewModel.removeSelectedFromCurrentCustomAlbum()
                                scope.launch {
                                    snackbarHostState.showSnackbar("Đã gỡ $count mục khỏi album")
                                }
                            },
                            onBatchRename = { showBatchRenameDialog = true },
                            onMoveToFolder = { moveOrCopyIsCopy = false },
                            onCopyToFolder = { moveOrCopyIsCopy = true },
                            onTrash = { viewModel.requestTrashSelected() },
                            onDelete = { showConfirmPermanentDelete = true },
                        )
                    }
                }
                !searchActive && !inFolder && !inCustomAlbum && !useNavigationRail -> GlobalNavigationBar(
                    currentTab = state.navigationTab,
                    onTabSelected = { tab ->
                        viewModel.setNavigationTab(tab)
                        if (tab == NavigationTab.MUSIC) musicViewModel.loadMusic()
                    },
                )
            }
        },
    ) { paddingValues ->
        Row(modifier = Modifier.padding(paddingValues).fillMaxSize()) {
            if (showingRailWithTitle) {
                GlobalNavigationRail(
                    currentTab = state.navigationTab,
                    onTabSelected = { tab ->
                        viewModel.setNavigationTab(tab)
                        if (tab == NavigationTab.MUSIC) musicViewModel.loadMusic()
                    },
                )
            }

            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                if (showingRailWithTitle) {
                    val canChangeDisplayMode = state.navigationTab != NavigationTab.ALBUMS &&
                        state.navigationTab != NavigationTab.MUSIC &&
                        state.navigationTab != NavigationTab.TRASH
                    LandscapeContentHeader(
                        title = railTitle,
                        displayMode = state.displayMode,
                        albumSortOrder = state.albumSortOrder,
                        showModeMenu = showModeMenu,
                        showAlbumSortMenu = showAlbumSortMenu,
                        canChangeDisplayMode = canChangeDisplayMode,
                        canSortAlbums = state.navigationTab == NavigationTab.ALBUMS,
                        onShowModeMenu = { showModeMenu = true },
                        onDismissModeMenu = { showModeMenu = false },
                        onSetDisplayMode = { viewModel.setDisplayMode(it); showModeMenu = false },
                        onShowAlbumSortMenu = { showAlbumSortMenu = true },
                        onDismissAlbumSortMenu = { showAlbumSortMenu = false },
                        onSetAlbumSortOrder = { viewModel.setAlbumSortOrder(it); showAlbumSortMenu = false },
                        onSearch = { searchActive = true },
                        onStorageTools = onOpenStorageTools,
                        onSettings = onOpenSettings,
                    )
                    HorizontalDivider(thickness = 0.5.dp)
                }

                if (partialPermissionOnly && !partialBannerDismissed && state.navigationTab != NavigationTab.MUSIC) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.Info, null, modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSecondaryContainer)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Đang chỉ hiển thị ảnh đã chọn",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { requestMediaPermissions() }) {
                                Text("Cấp toàn bộ")
                            }
                            IconButton(onClick = { partialBannerDismissed = true }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.Close, "Ẩn", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                if (!searchActive && !state.selectionMode
                    && state.navigationTab == NavigationTab.PHOTOS && !inFolder
                ) {
                    val selectedTabIndex = when (state.mediaFilter) {
                        MediaTypeFilter.ALL    -> 0
                        MediaTypeFilter.IMAGES -> 1
                        MediaTypeFilter.VIDEOS -> 2
                    }
                    MediaTypeFilterRow(
                        selectedIndex = selectedTabIndex,
                        onAll    = { viewModel.setMediaFilterFromTab(MediaTypeFilter.ALL) },
                        onImages = { viewModel.setMediaFilterFromTab(MediaTypeFilter.IMAGES) },
                        onVideos = { viewModel.setMediaFilterFromTab(MediaTypeFilter.VIDEOS) },
                    )
                    HorizontalDivider(thickness = 1.dp)
                }

                AnimatedContent(
                    targetState = state.navigationTab,
                    transitionSpec = {
                        val direction = targetState.ordinal - initialState.ordinal
                        (slideInHorizontally { if (direction > 0) it else -it } + fadeIn()) togetherWith
                            (slideOutHorizontally { if (direction > 0) -it / 3 else it / 3 } + fadeOut(targetAlpha = 0.5f))
                    },
                    label = "tab_content",
                ) { tab ->
                    when (tab) {
                        NavigationTab.MUSIC -> MusicScreen(viewModel = musicViewModel)
                        NavigationTab.TRASH -> TrashContent(state = state, viewModel = viewModel, onItemClick = onItemClick)
                        else -> PullToRefreshBox(
                            isRefreshing = isPullRefreshing,
                            onRefresh = {
                                isPullRefreshing = true
                                viewModel.loadMedia(forceLoading = false)
                            },
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            when {
                                state.isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator()
                                }
                                !permissionGranted && state.rawAllMedia.isEmpty() && !state.isLoading ->
                                    PermissionPlaceholder { requestMediaPermissions() }
                                state.error != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text(
                                        "Lỗi tải media:\n${state.error}",
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(16.dp),
                                    )
                                }
                                state.displayItems.isEmpty() -> EmptyPlaceholder(state)
                                else -> {
                                    val isFolderList = (state.navigationTab == NavigationTab.ALBUMS ||
                                        state.displayMode == DisplayMode.FOLDER) && state.selectedFolder == null
                                        && state.selectedCustomAlbum == null
                                    MediaGrid(
                                        items = state.displayItems,
                                        isFolderList = isFolderList,
                                        gridColumns = state.gridColumns,
                                        selectionMode = state.selectionMode,
                                        selectedIds = state.selectedIds,
                                        favoriteIds = state.favoriteIds,
                                        onColumnsChange = { viewModel.setGridColumns(it) },
                                        onToggleGroupSelection = { ids -> viewModel.toggleGroupSelection(ids) },
                                        onItemClick = { item ->
                                            if (state.selectionMode) viewModel.toggleItemSelection(item.id)
                                            else onItemClick(item)
                                        },
                                        onItemLongClick = { item ->
                                            if (!state.selectionMode) viewModel.enterSelectionMode(item.id)
                                        },
                                        onFolderClick = { name, bucketId -> viewModel.selectFolder(name, bucketId) },
                                        onFolderLongClick = { folderName -> longPressedFolder = folderName },
                                        onCustomAlbumClick = { viewModel.selectCustomAlbum(it) },
                                        onCustomAlbumLongClick = { longPressedCustomAlbum = it },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionPlaceholder(onGrant: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Default.LockOpen,
                null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(16.dp))
            Text(
                "Cần cấp quyền truy cập bộ nhớ\nđể xem ảnh và video.",
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(16.dp),
            )
            Button(onClick = onGrant) { Text("Cấp quyền") }
        }
    }
}

@Composable
private fun EmptyPlaceholder(state: GalleryState) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = when (state.navigationTab) {
                    NavigationTab.FAVORITES -> Icons.Default.FavoriteBorder
                    NavigationTab.ALBUMS -> Icons.Default.PhotoAlbum
                    else -> Icons.Default.PhotoLibrary
                },
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
            )
            Spacer(Modifier.height(16.dp))
            Text(
                text = when (state.navigationTab) {
                    NavigationTab.FAVORITES -> "Chưa có ảnh yêu thích"
                    else -> if (state.searchQuery.isNotBlank()) "Không tìm thấy kết quả"
                    else "Không tìm thấy ảnh hoặc video nào."
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
