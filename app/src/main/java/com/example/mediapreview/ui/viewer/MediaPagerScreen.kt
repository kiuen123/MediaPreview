package com.example.mediapreview.ui.viewer

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.media.ExifInterface
import android.provider.MediaStore
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import com.example.mediapreview.data.GalleryItem
import com.example.mediapreview.data.GalleryPreferences
import com.example.mediapreview.ui.gallery.GalleryEvent
import com.example.mediapreview.ui.gallery.GalleryViewModel
import com.example.mediapreview.ui.gallery.MoveOrCopyDestinationDialog
import com.example.mediapreview.ui.gallery.RenameFileDialog
import com.example.mediapreview.ui.gallery.formatDuration
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.absoluteValue

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@androidx.annotation.OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaPagerScreen(
    initialIndex: Int,
    viewModel: GalleryViewModel,
    onCropClick: (Int) -> Unit = {},
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val items = state.viewerItems
    if (items.isEmpty()) { onBack(); return }

    val safeIndex = initialIndex.coerceIn(0, items.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeIndex) { items.size }

    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val galleryPrefs = remember(context) { GalleryPreferences(context) }
    val autoPlayVideo = remember { galleryPrefs.getAutoPlayVideo() }
    val muteVideoByDefault = remember { galleryPrefs.getMuteVideoByDefault() }

    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var barsVisible by remember { mutableStateOf(true) }
    var showInfoSheet by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showConfirmDelete by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var moveOrCopyIsCopy by remember { mutableStateOf<Boolean?>(null) }
    var currentScale by remember { mutableFloatStateOf(1f) }

    // Swipe-down to dismiss
    val dismissOffsetY = remember { Animatable(0f) }
    val dismissThresholdPx = with(density) { 140.dp.toPx() }

    // FLAG_SECURE while viewing locked folder
    val viewingLockedFolder = state.selectedFolder != null && state.selectedFolder in state.lockedFolderNames
    DisposableEffect(viewingLockedFolder, activity) {
        val window = activity?.window
        if (viewingLockedFolder) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    // Immersive fullscreen system bars synced with barsVisible
    DisposableEffect(barsVisible, activity) {
        val window = activity?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (barsVisible) {
                controller.show(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose { }
    }
    DisposableEffect(activity) {
        onDispose {
            val window = activity?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, window.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // Delete launcher (permanent delete)
    var pendingDeleteItem by remember { mutableStateOf<GalleryItem?>(null) }
    val deleteLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            pendingDeleteItem?.let { item ->
                viewModel.onDeleteCompleted(setOf(item.id))
            }
            pendingDeleteItem = null
        }
    }

    // Trash launcher (soft delete)
    var pendingTrashItem by remember { mutableStateOf<GalleryItem?>(null) }
    val trashLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            pendingTrashItem?.let { item ->
                viewModel.onTrashCompleted(setOf(item.id))
            }
            pendingTrashItem = null
        }
    }

    LaunchedEffect(items.size) {
        if (items.isEmpty()) onBack()
        else if (pagerState.currentPage >= items.size) {
            pagerState.scrollToPage(items.lastIndex)
        }
    }

    val currentItem = items.getOrNull(pagerState.currentPage) ?: return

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
                    pendingDeleteItem = event.items.firstOrNull()
                    val uris = event.items.map { it.uri }
                    val request = MediaStore.createDeleteRequest(context.contentResolver, uris)
                    deleteLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                }
                is GalleryEvent.RequestTrash -> {
                    pendingTrashItem = event.items.firstOrNull()
                    val uris = event.items.map { it.uri }
                    val request = MediaStore.createTrashRequest(context.contentResolver, uris, true)
                    trashLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                }
                is GalleryEvent.RequestRestore -> { /* handled in GalleryScreen */ }
            }
        }
    }

    val dismissProgress = (dismissOffsetY.value / (dismissThresholdPx * 2f)).coerceIn(0f, 1f)
    val bgAlpha = (1f - dismissProgress * 0.7f).coerceIn(0.2f, 1f)
    val contentScale = (1f - dismissProgress * 0.15f).coerceIn(0.85f, 1f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = bgAlpha))
            .then(
                if (currentScale <= 1.01f) {
                    Modifier.pointerInput(pagerState.currentPage) {
                        detectVerticalDragGestures(
                            onDragEnd = {
                                scope.launch {
                                    if (dismissOffsetY.value > dismissThresholdPx) {
                                        onBack()
                                    } else {
                                        dismissOffsetY.animateTo(0f, tween(180))
                                    }
                                }
                            },
                            onDragCancel = {
                                scope.launch { dismissOffsetY.animateTo(0f, tween(180)) }
                            },
                            onVerticalDrag = { _, dragAmount ->
                                val next = (dismissOffsetY.value + dragAmount).coerceAtLeast(0f)
                                scope.launch { dismissOffsetY.snapTo(next) }
                            },
                        )
                    }
                } else Modifier
            )
    ) {
        // ── Pager ──────────────────────────────────────────────────────────
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = currentScale <= 1.01f && dismissOffsetY.value == 0f,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = dismissOffsetY.value
                    scaleX = contentScale
                    scaleY = contentScale
                }
        ) { page ->
            val item = items.getOrNull(page) ?: return@HorizontalPager
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val pageOffset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction).absoluteValue
                        val fraction = pageOffset.coerceIn(0f, 1f)
                        scaleX = 1f - fraction * 0.08f
                        scaleY = 1f - fraction * 0.08f
                        alpha  = 1f - fraction * 0.40f
                    }
            ) {
                if (item.isVideo) {
                    if (page == pagerState.settledPage) {
                        VideoPage(
                            uri = item.uri,
                            isCurrentPage = page == pagerState.currentPage,
                            barsVisible = barsVisible,
                            autoPlay = autoPlayVideo,
                            muteByDefault = muteVideoByDefault,
                            onToggleBars = { barsVisible = !barsVisible },
                        )
                    } else {
                        Box(
                            Modifier.fillMaxSize().background(Color.Black),
                            contentAlignment = Alignment.Center,
                        ) {
                            AsyncImage(
                                model = item.uri,
                                contentDescription = null,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                            )
                            Icon(
                                Icons.Default.PlayCircle,
                                null,
                                tint = Color.White.copy(0.7f),
                                modifier = Modifier.size(72.dp),
                            )
                        }
                    }
                } else {
                    ImagePage(
                        item = item,
                        isCurrentPage = page == pagerState.currentPage,
                        onScaleChanged = { if (page == pagerState.currentPage) currentScale = it },
                        onTap = { barsVisible = !barsVisible },
                    )
                }
            }
        }

        // ── Compact Top Bar ────────────────────────────────────────────────
        AnimatedVisibility(
            visible = barsVisible && dismissOffsetY.value < 20f,
            enter = slideInVertically { -it } + fadeIn(animationSpec = tween(180)),
            exit  = slideOutVertically { -it } + fadeOut(animationSpec = tween(180)),
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent)
                        )
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 4.dp)
            ) {
                IconButton(onClick = onBack, modifier = Modifier.align(Alignment.CenterStart)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Quay lại", tint = Color.White)
                }
                Text(
                    text = "${pagerState.currentPage + 1} / ${items.size}",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.align(Alignment.Center),
                )
                Row(modifier = Modifier.align(Alignment.CenterEnd)) {
                    IconButton(onClick = { showInfoSheet = true }) {
                        Icon(Icons.Default.Info, "Thông tin", tint = Color.White)
                    }
                    Box {
                        IconButton(onClick = { showOverflowMenu = true }) {
                            Icon(Icons.Default.MoreVert, "Thêm", tint = Color.White)
                        }
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false },
                        ) {
                            if (!currentItem.isVideo) {
                                DropdownMenuItem(
                                    text = { Text("Chỉnh sửa bằng ứng dụng khác") },
                                    leadingIcon = { Icon(Icons.Default.Edit, null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        val intent = Intent(Intent.ACTION_EDIT).apply {
                                            setDataAndType(currentItem.uri, currentItem.mimeType)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(intent, "Chỉnh sửa ảnh"))
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Đặt làm hình nền") },
                                    leadingIcon = { Icon(Icons.Default.Wallpaper, null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        val intent = Intent(Intent.ACTION_ATTACH_DATA).apply {
                                            addCategory(Intent.CATEGORY_DEFAULT)
                                            setDataAndType(currentItem.uri, currentItem.mimeType)
                                            putExtra("mimeType", currentItem.mimeType)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(intent, "Đặt làm hình nền"))
                                    },
                                )
                            }
                            state.selectedCustomAlbum?.let { albumName ->
                                DropdownMenuItem(
                                    text = { Text("Đặt làm ảnh bìa album") },
                                    leadingIcon = { Icon(Icons.Default.PhotoAlbum, null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        viewModel.setAlbumCover(albumName, currentItem.id)
                                        Toast.makeText(context, "Đã đặt ảnh bìa cho \"$albumName\"", Toast.LENGTH_SHORT).show()
                                    },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Đổi tên tệp") },
                                leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, null) },
                                onClick = {
                                    showOverflowMenu = false
                                    showRenameDialog = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Di chuyển tới thư mục...") },
                                leadingIcon = { Icon(Icons.Default.DriveFileMove, null) },
                                onClick = {
                                    showOverflowMenu = false
                                    moveOrCopyIsCopy = false
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Sao chép tới thư mục...") },
                                leadingIcon = { Icon(Icons.Default.FileCopy, null) },
                                onClick = {
                                    showOverflowMenu = false
                                    moveOrCopyIsCopy = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Xóa vĩnh viễn", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = {
                                    Icon(Icons.Default.DeleteForever, null, tint = MaterialTheme.colorScheme.error)
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    showConfirmDelete = true
                                },
                            )
                        }
                    }
                }
            }
        }

        // ── Bottom Caption + Ergonomic Action Bar ──────────────────────────
        AnimatedVisibility(
            visible = barsVisible && dismissOffsetY.value < 20f,
            enter = slideInVertically { it } + fadeIn(animationSpec = tween(180)),
            exit  = slideOutVertically { it } + fadeOut(animationSpec = tween(180)),
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f))
                        )
                    )
                    .navigationBarsPadding()
                    .padding(top = 12.dp, bottom = 6.dp)
            ) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    if (currentItem.name.isNotBlank()) {
                        Text(
                            text = currentItem.name,
                            color = Color.White,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = formatDateFull(currentItem.effectiveTimeMs),
                        color = Color.White.copy(0.75f),
                        fontSize = 11.sp,
                    )
                }

                val isFav = currentItem.id in state.favoriteIds
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    ViewerBottomAction(
                        icon = Icons.Default.Share,
                        label = "Chia sẻ",
                        onClick = { viewModel.requestShareItem(currentItem) },
                    )
                    ViewerBottomAction(
                        icon = if (isFav) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        label = "Yêu thích",
                        tint = if (isFav) Color(0xFFFF4081) else Color.White,
                        onClick = { viewModel.toggleFavorite(currentItem.id) },
                    )
                    if (!currentItem.isVideo) {
                        ViewerBottomAction(
                            icon = Icons.Default.Crop,
                            label = "Cắt / Xoay",
                            onClick = { onCropClick(pagerState.currentPage) },
                        )
                    }
                    ViewerBottomAction(
                        icon = Icons.Default.DeleteOutline,
                        label = if (currentItem.id < 0L) "Xóa" else "Thùng rác",
                        onClick = {
                            if (currentItem.id < 0L) showConfirmDelete = true
                            else viewModel.requestTrashItem(currentItem)
                        },
                    )
                }
            }
        }
    }

    if (showInfoSheet) {
        MediaInfoSheet(
            item = currentItem,
            isFavorite = currentItem.id in state.favoriteIds,
            onDismiss = { showInfoSheet = false },
            onToggleFavorite = { viewModel.toggleFavorite(currentItem.id) },
        )
    }

    if (showConfirmDelete) {
        AlertDialog(
            onDismissRequest = { showConfirmDelete = false },
            title = { Text("Xóa vĩnh viễn?") },
            text = { Text("Xóa tệp \"${currentItem.name}\"? Hành động này không thể hoàn tác.") },
            confirmButton = {
                TextButton(onClick = {
                    showConfirmDelete = false
                    viewModel.requestDeleteItem(currentItem)
                }) { Text("Xóa", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showConfirmDelete = false }) { Text("Hủy") } },
        )
    }

    if (showRenameDialog) {
        val baseName = currentItem.name.substringBeforeLast('.', currentItem.name)
        RenameFileDialog(
            title = "Đổi tên tệp",
            initialName = baseName,
            label = "Tên tệp mới",
            onConfirm = { newBase ->
                showRenameDialog = false
                viewModel.renameSingleItem(currentItem, newBase) { ok ->
                    Toast.makeText(
                        context,
                        if (ok) "Đã đổi tên tệp" else "Đổi tên thất bại",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            },
            onDismiss = { showRenameDialog = false },
        )
    }

    moveOrCopyIsCopy?.let { isCopy ->
        val folders = remember(state.rawAllMedia) { viewModel.getAvailableFolderPaths() }
        MoveOrCopyDestinationDialog(
            folders = folders,
            isCopy = isCopy,
            onSelectPath = { path ->
                moveOrCopyIsCopy = null
                viewModel.moveOrCopyItems(listOf(currentItem), path, copy = isCopy) { count ->
                    Toast.makeText(
                        context,
                        if (count > 0) (if (isCopy) "Đã sao chép tệp" else "Đã di chuyển tệp") else "Thao tác thất bại",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            },
            onDismiss = { moveOrCopyIsCopy = null },
        )
    }
}

@Composable
private fun ViewerBottomAction(
    icon: ImageVector,
    label: String,
    tint: Color = Color.White,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(2.dp))
        Text(label, color = tint, fontSize = 11.sp, maxLines = 1)
    }
}

// ── Image page with pinch zoom + clamped pan + double tap at point ────────

internal fun clampPanOffset(offset: Offset, scale: Float, containerSize: IntSize): Offset {
    if (scale <= 1f || containerSize.width <= 0 || containerSize.height <= 0) return Offset.Zero
    val maxX = containerSize.width * (scale - 1f) / 2f
    val maxY = containerSize.height * (scale - 1f) / 2f
    return Offset(
        x = offset.x.coerceIn(-maxX, maxX),
        y = offset.y.coerceIn(-maxY, maxY),
    )
}

@Composable
private fun ImagePage(
    item: GalleryItem,
    isCurrentPage: Boolean,
    onScaleChanged: (Float) -> Unit,
    onTap: () -> Unit,
) {
    var scale by remember(item.id) { mutableFloatStateOf(1f) }
    var offset by remember(item.id) { mutableStateOf(Offset.Zero) }
    var containerSize by remember(item.id) { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(scale) {
        if (isCurrentPage) onScaleChanged(scale)
        if (scale <= 1f) offset = Offset.Zero
        else offset = clampPanOffset(offset, scale, containerSize)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { containerSize = it }
            .pointerInput(item.id) {
                coroutineScope {
                    launch {
                        detectTapGestures(
                            onTap = { onTap() },
                            onDoubleTap = { tapOffset ->
                                if (scale > 1f) {
                                    scale = 1f
                                    offset = Offset.Zero
                                } else {
                                    val targetScale = 2.5f
                                    val centerX = containerSize.width / 2f
                                    val centerY = containerSize.height / 2f
                                    val rawOffset = Offset(
                                        x = (centerX - tapOffset.x) * (targetScale - 1f),
                                        y = (centerY - tapOffset.y) * (targetScale - 1f),
                                    )
                                    scale = targetScale
                                    offset = clampPanOffset(rawOffset, targetScale, containerSize)
                                }
                            },
                        )
                    }
                    launch {
                        awaitEachGesture {
                            var pressedCount: Int
                            do {
                                val event = awaitPointerEvent()
                                pressedCount = event.changes.count { it.pressed }
                                when {
                                    pressedCount >= 2 -> {
                                        val newScale =
                                            (scale * event.calculateZoom()).coerceIn(1f, 8f)
                                        scale = newScale
                                        offset = if (newScale > 1f) {
                                            clampPanOffset(offset + event.calculatePan(), newScale, containerSize)
                                        } else {
                                            Offset.Zero
                                        }
                                        event.changes.forEach { it.consume() }
                                    }
                                    pressedCount == 1 && scale > 1f -> {
                                        offset = clampPanOffset(offset + event.calculatePan(), scale, containerSize)
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            } while (pressedCount > 0)
                        }
                    }
                }
            }
    ) {
        AsyncImage(
            model = item.uri,
            contentDescription = item.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offset.x,
                    translationY = offset.y,
                ),
        )
    }
}

// ── Video page with Compose HUD (double-tap ±10s, speed, mute, slider) ─────

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun VideoPage(
    uri: android.net.Uri,
    isCurrentPage: Boolean,
    barsVisible: Boolean,
    autoPlay: Boolean,
    muteByDefault: Boolean,
    onToggleBars: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var isPlaying by remember(uri) { mutableStateOf(autoPlay && isCurrentPage) }
    var isMuted by remember(uri) { mutableStateOf(muteByDefault) }
    var playbackSpeed by remember(uri) { mutableFloatStateOf(1f) }
    var positionMs by remember(uri) { mutableLongStateOf(0L) }
    var durationMs by remember(uri) { mutableLongStateOf(0L) }
    var scrubFraction by remember(uri) { mutableStateOf<Float?>(null) }
    var containerWidth by remember { mutableIntStateOf(0) }
    var seekIndicator by remember { mutableStateOf<String?>(null) }
    var seekIndicatorJob by remember { mutableStateOf<Job?>(null) }

    val exoPlayer = remember(uri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(uri))
            prepare()
            volume = if (muteByDefault) 0f else 1f
            playWhenReady = autoPlay && isCurrentPage
        }
    }

    DisposableEffect(lifecycleOwner, exoPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                exoPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val dur = exoPlayer.duration
                if (dur > 0) durationMs = dur
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            seekIndicatorJob?.cancel()
            exoPlayer.removeListener(listener)
            exoPlayer.stop()
            exoPlayer.release()
        }
    }

    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage) exoPlayer.pause()
    }

    LaunchedEffect(isPlaying, scrubFraction) {
        while (isPlaying && scrubFraction == null) {
            positionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            val dur = exoPlayer.duration
            if (dur > 0) durationMs = dur
            delay(250)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { containerWidth = it.width }
            .pointerInput(uri, containerWidth) {
                detectTapGestures(
                    onTap = { onToggleBars() },
                    onDoubleTap = { tapOffset ->
                        val isLeft = containerWidth > 0 && tapOffset.x < containerWidth / 2f
                        val delta = if (isLeft) -10_000L else 10_000L
                        val target = (exoPlayer.currentPosition + delta)
                            .coerceIn(0L, exoPlayer.duration.coerceAtLeast(0L))
                        exoPlayer.seekTo(target)
                        positionMs = target
                        seekIndicator = if (isLeft) "« 10s" else "10s »"
                        seekIndicatorJob?.cancel()
                        seekIndicatorJob = scope.launch {
                            delay(650)
                            seekIndicator = null
                        }
                    },
                )
            }
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = false
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        // Seek feedback badge
        seekIndicator?.let { text ->
            Surface(
                color = Color.Black.copy(alpha = 0.65f),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Text(
                    text = text,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                )
            }
        }

        // Play/Pause + Speed + Mute + Timeline controls positioned above bottom bar
        AnimatedVisibility(
            visible = barsVisible,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(150)),
            modifier = Modifier.align(Alignment.Center).fillMaxWidth(),
        ) {
            Box(Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .clickable {
                            if (exoPlayer.isPlaying) exoPlayer.pause()
                            else {
                                if (exoPlayer.playbackState == Player.STATE_ENDED) exoPlayer.seekTo(0L)
                                exoPlayer.play()
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "Tạm dừng" else "Phát",
                        tint = Color.White,
                        modifier = Modifier.size(36.dp),
                    )
                }

                // Video timeline + speed + mute strip above viewer bottom bar
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(bottom = 112.dp, start = 12.dp, end = 12.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val displayPosMs = scrubFraction?.let { (it * durationMs).toLong() } ?: positionMs
                    Text(
                        formatDuration(displayPosMs),
                        color = Color.White,
                        fontSize = 11.sp,
                    )
                    Slider(
                        value = scrubFraction
                            ?: if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f,
                        onValueChange = { frac ->
                            scrubFraction = frac.coerceIn(0f, 1f)
                        },
                        onValueChangeFinished = {
                            val frac = scrubFraction ?: return@Slider
                            val target = (frac * durationMs).toLong().coerceIn(0L, durationMs.coerceAtLeast(0L))
                            positionMs = target
                            scrubFraction = null
                            exoPlayer.seekTo(target)
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color.White,
                            inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                        ),
                        modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                    )
                    Text(
                        formatDuration(durationMs),
                        color = Color.White,
                        fontSize = 11.sp,
                    )
                    Spacer(Modifier.width(6.dp))
                    val speeds = listOf(0.5f, 1f, 1.25f, 1.5f, 2f)
                    TextButton(
                        onClick = {
                            val nextIdx = (speeds.indexOf(playbackSpeed) + 1) % speeds.size
                            playbackSpeed = speeds[nextIdx]
                            exoPlayer.setPlaybackSpeed(playbackSpeed)
                        },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                        modifier = Modifier.height(28.dp),
                    ) {
                        Text(
                            if (playbackSpeed == 1f) "1x" else "${playbackSpeed}x",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    IconButton(
                        onClick = {
                            isMuted = !isMuted
                            exoPlayer.volume = if (isMuted) 0f else 1f
                        },
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = if (isMuted) "Bật tiếng" else "Tắt tiếng",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

// ── Info bottom sheet ──────────────────────────────────────────────────────

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MediaInfoSheet(
    item: GalleryItem,
    isFavorite: Boolean,
    onDismiss: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val context = LocalContext.current
    var gpsText by remember { mutableStateOf<String?>(null) }
    var cameraInfo by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(item.uri) {
        if (!item.isVideo) {
            withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openInputStream(item.uri)?.use { stream ->
                        val exif = ExifInterface(stream)
                        val latLong = FloatArray(2)
                        if (exif.getLatLong(latLong)) {
                            gpsText = "%.5f, %.5f".format(latLong[0], latLong[1])
                        }
                        val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim()
                        val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim()
                        val fNumber = exif.getAttribute(ExifInterface.TAG_F_NUMBER)?.trim()
                        val exposure = exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.trim()
                        @Suppress("DEPRECATION")
                        val iso = exif.getAttribute("PhotographicSensitivity")?.trim()
                            ?: exif.getAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS)?.trim()
                        val focal = exif.getAttribute(ExifInterface.TAG_FOCAL_LENGTH)?.trim()

                        val device = listOfNotNull(make, model).distinct().joinToString(" ").ifBlank { null }
                        val specs = buildList {
                            if (!fNumber.isNullOrBlank()) add("f/$fNumber")
                            if (!exposure.isNullOrBlank()) add("${exposure}s")
                            if (!iso.isNullOrBlank()) add("ISO $iso")
                            if (!focal.isNullOrBlank()) add("${focal}mm")
                        }.joinToString(" • ").ifBlank { null }

                        cameraInfo = listOfNotNull(device, specs).joinToString("\n").ifBlank { null }
                    }
                } catch (_: Exception) {}
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp)
        ) {
            Text(
                "Thông tin tệp",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 16.dp),
            )

            InfoRow(Icons.AutoMirrored.Filled.InsertDriveFile, "Tên tệp", item.name)
            InfoRow(Icons.Default.CalendarToday, "Ngày chụp", formatDateFull(item.effectiveTimeMs))
            if (item.fileSize > 0) {
                InfoRow(Icons.Default.Storage, "Kích thước", formatFileSize(item.fileSize))
            }
            if (item.hasResolution) {
                InfoRow(Icons.Default.AspectRatio, "Độ phân giải", item.resolution)
            }
            if (item.folderName.isNotBlank()) {
                InfoRow(
                    Icons.Default.Folder,
                    "Thư mục",
                    if (item.relativePath.isNotBlank()) "${item.folderName} (${item.relativePath.trimEnd('/')})"
                    else item.folderName,
                )
            }
            if (item.isVideo && item.duration > 0) {
                InfoRow(Icons.Default.Timer, "Thời lượng", formatDuration(item.duration))
            }
            InfoRow(Icons.Default.Image, "Loại tệp", item.mimeType)
            if (cameraInfo != null) {
                InfoRow(Icons.Default.CameraAlt, "Máy ảnh", cameraInfo!!)
            }
            if (gpsText != null) {
                val lat = gpsText!!.substringBefore(",").trim().toFloatOrNull()
                val lon = gpsText!!.substringAfter(",").trim().toFloatOrNull()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Icon(
                        Icons.Default.LocationOn,
                        null,
                        modifier = Modifier.size(18.dp).padding(top = 1.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Vị trí GPS",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(gpsText!!, style = MaterialTheme.typography.bodyMedium)
                    }
                    if (lat != null && lon != null) {
                        TextButton(
                            onClick = {
                                val uri = android.net.Uri.parse("geo:$lat,$lon?q=$lat,$lon")
                                val intent = Intent(Intent.ACTION_VIEW, uri)
                                context.startActivity(intent)
                            },
                            modifier = Modifier.align(Alignment.CenterVertically),
                        ) {
                            Icon(Icons.Default.Map, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Xem bản đồ", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            HorizontalDivider()
            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        null,
                        tint = if (isFavorite) Color(0xFFFF4081) else MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.width(12.dp))
                    Text("Yêu thích")
                }
                Switch(checked = isFavorite, onCheckedChange = { onToggleFavorite() })
            }
        }
    }
}

@Composable
private fun InfoRow(icon: ImageVector, label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            icon,
            null,
            modifier = Modifier.size(18.dp).padding(top = 1.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(value, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private fun formatDateFull(ms: Long): String =
    SimpleDateFormat("dd/MM/yyyy, HH:mm", Locale.getDefault()).format(Date(ms))

private fun formatFileSize(bytes: Long): String = when {
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
    bytes >= 1_000     -> "%.1f KB".format(bytes / 1_000.0)
    else               -> "$bytes B"
}
