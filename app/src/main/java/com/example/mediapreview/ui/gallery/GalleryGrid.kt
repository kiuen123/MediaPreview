package com.example.mediapreview.ui.gallery

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.example.mediapreview.data.GalleryItem
import com.example.mediapreview.data.GalleryPreferences
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun MediaGrid(
    items: List<GalleryListItem>,
    isFolderList: Boolean,
    gridColumns: Int,
    selectionMode: Boolean,
    selectedIds: Set<Long>,
    favoriteIds: Set<Long>,
    showTrashExpiry: Boolean = false,
    onColumnsChange: ((Int) -> Unit)? = null,
    onToggleGroupSelection: ((List<Long>) -> Unit)? = null,
    onItemClick: (GalleryItem) -> Unit,
    onItemLongClick: (GalleryItem) -> Unit,
    onFolderClick: (String, Long?) -> Unit,
    onFolderLongClick: (String) -> Unit,
    onCustomAlbumClick: (String) -> Unit,
    onCustomAlbumLongClick: (String) -> Unit,
) {
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val haptics = LocalHapticFeedback.current
    val gridState = rememberLazyGridState()
    val columns = when {
        isFolderList -> if (isLandscape) 4 else 3
        else         -> if (isLandscape) gridColumns + 2 else gridColumns
    }

    val pinchModifier = if (!isFolderList && onColumnsChange != null) {
        Modifier.pointerInput(gridColumns) {
            awaitEachGesture {
                var cumulativeZoom = 1f
                var changedThisGesture = false
                do {
                    val event = awaitPointerEvent()
                    val pressedCount = event.changes.count { it.pressed }
                    if (pressedCount >= 2 && !changedThisGesture) {
                        val zoom = event.calculateZoom()
                        cumulativeZoom *= zoom
                        if (cumulativeZoom > 1.28f) {
                            val target = (gridColumns - 1).coerceIn(
                                GalleryPreferences.MIN_GRID_COLUMNS,
                                GalleryPreferences.MAX_GRID_COLUMNS,
                            )
                            if (target != gridColumns) onColumnsChange(target)
                            changedThisGesture = true
                            event.changes.forEach { it.consume() }
                        } else if (cumulativeZoom < 0.78f) {
                            val target = (gridColumns + 1).coerceIn(
                                GalleryPreferences.MIN_GRID_COLUMNS,
                                GalleryPreferences.MAX_GRID_COLUMNS,
                            )
                            if (target != gridColumns) onColumnsChange(target)
                            changedThisGesture = true
                            event.changes.forEach { it.consume() }
                        }
                    }
                } while (pressedCount > 0)
            }
        }
    } else Modifier

    Box(modifier = Modifier.fillMaxSize().then(pinchModifier)) {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(columns),
            contentPadding = PaddingValues(
                start = if (isFolderList) 6.dp else 0.dp,
                end = if (isFolderList) 6.dp else 0.dp,
                top = if (isFolderList) 6.dp else 0.dp,
                bottom = 8.dp,
            ),
            horizontalArrangement = if (isFolderList) Arrangement.spacedBy(6.dp) else Arrangement.spacedBy(0.dp),
            verticalArrangement = if (isFolderList) Arrangement.spacedBy(6.dp) else Arrangement.spacedBy(0.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items.forEachIndexed { index, listItem ->
                when (listItem) {
                    is GalleryListItem.Header -> {
                        item(key = "header_${listItem.label}_$index", span = { GridItemSpan(maxLineSpan) }) {
                            val allSelected = listItem.itemIds.isNotEmpty() &&
                                listItem.itemIds.all { it in selectedIds }
                            GroupHeader(
                                label = listItem.label,
                                count = listItem.count,
                                showCheckbox = selectionMode && listItem.itemIds.isNotEmpty() && onToggleGroupSelection != null,
                                allSelected = allSelected,
                                onToggleGroup = { onToggleGroupSelection?.invoke(listItem.itemIds) },
                            )
                        }
                    }
                    is GalleryListItem.Media -> {
                        val media = listItem.item
                        item(key = "${media.isVideo}_${media.id}") {
                            val badge = if (showTrashExpiry && media.dateExpires > 0L) {
                                val daysLeft = ((media.dateExpires * 1000L - System.currentTimeMillis()) / 86_400_000L)
                                    .coerceAtLeast(0L)
                                "${daysLeft}d"
                            } else null
                            GalleryItemCell(
                                item = media,
                                isSelectionMode = selectionMode,
                                isSelected = media.id in selectedIds,
                                isFavorite = media.id in favoriteIds,
                                badgeText = badge,
                                onClick = { onItemClick(media) },
                                onLongClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onItemLongClick(media)
                                },
                            )
                        }
                    }
                    is GalleryListItem.FolderCard -> {
                        item(key = "folder_${listItem.bucketId ?: listItem.folderName}") {
                            FolderCardItem(
                                folderName = listItem.folderName,
                                count = listItem.count,
                                previewItems = listItem.previewItems,
                                isLocked = listItem.isLocked,
                                isPinned = listItem.isPinned,
                                disambiguationPath = listItem.disambiguationPath,
                                onClick = { onFolderClick(listItem.folderName, listItem.bucketId) },
                                onLongClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onFolderLongClick(listItem.folderName)
                                },
                            )
                        }
                    }
                    is GalleryListItem.CustomAlbumCard -> {
                        item(key = "custom_album_${listItem.albumName}") {
                            CustomAlbumCardItem(
                                albumName = listItem.albumName,
                                count = listItem.count,
                                previewItems = listItem.previewItems,
                                onClick = { onCustomAlbumClick(listItem.albumName) },
                                onLongClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onCustomAlbumLongClick(listItem.albumName)
                                },
                            )
                        }
                    }
                }
            }
        }

        if (!isFolderList && items.size > columns * 4) {
            FastScrollbar(
                gridState = gridState,
                items = items,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

@Composable
private fun FastScrollbar(
    gridState: LazyGridState,
    items: List<GalleryListItem>,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var trackHeightPx by remember { mutableIntStateOf(0) }
    var isDragging by remember { mutableStateOf(false) }

    val totalCount = items.size
    val firstVisible by remember { derivedStateOf { gridState.firstVisibleItemIndex } }
    val fraction = if (totalCount > 1) {
        (firstVisible.toFloat() / (totalCount - 1).coerceAtLeast(1)).coerceIn(0f, 1f)
    } else 0f

    val currentBubbleText = remember(firstVisible, items) {
        when (val current = items.getOrNull(firstVisible)) {
            is GalleryListItem.Header -> current.label
            is GalleryListItem.Media -> SimpleDateFormat("MM/yyyy", Locale.getDefault())
                .format(Date(current.item.effectiveTimeMs))
            else -> ""
        }
    }

    val isVisible = isDragging || gridState.isScrollInProgress

    AnimatedVisibility(
        visible = isVisible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
            .fillMaxHeight()
            .padding(vertical = 12.dp, horizontal = 4.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(180.dp)
                .onSizeChanged { trackHeightPx = it.height },
            contentAlignment = Alignment.TopEnd,
        ) {
            val thumbHeightPx = 96f
            val available = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
            val thumbY = (fraction * available).roundToInt()

            if (isDragging && currentBubbleText.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.inverseSurface,
                    tonalElevation = 4.dp,
                    modifier = Modifier
                        .offset { IntOffset(-34, (thumbY - 6).coerceAtLeast(0)) }
                        .padding(end = 28.dp),
                ) {
                    Text(
                        text = currentBubbleText,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }

            Box(
                modifier = Modifier
                    .offset { IntOffset(0, thumbY) }
                    .width(24.dp)
                    .height(44.dp)
                    .pointerInput(totalCount, trackHeightPx) {
                        detectVerticalDragGestures(
                            onDragStart = { isDragging = true },
                            onDragEnd = { isDragging = false },
                            onDragCancel = { isDragging = false },
                            onVerticalDrag = { _, dragAmount ->
                                val currentPx = fraction * available
                                val nextFrac = ((currentPx + dragAmount) / available).coerceIn(0f, 1f)
                                val targetIdx = (nextFrac * (totalCount - 1)).roundToInt()
                                    .coerceIn(0, (totalCount - 1).coerceAtLeast(0))
                                scope.launch { gridState.scrollToItem(targetIdx) }
                            },
                        )
                    },
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(
                    modifier = Modifier
                        .width(if (isDragging) 8.dp else 5.dp)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = if (isDragging) 0.95f else 0.65f))
                )
            }
        }
    }
}

// ── Custom Album Card ──────────────────────────────────────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CustomAlbumCardItem(
    albumName: String,
    count: Int,
    previewItems: List<GalleryItem>,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(8.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        border = CardDefaults.outlinedCardBorder(),
    ) {
        Column {
            Box(
                modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                    .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
            ) {
                if (previewItems.size >= 4) {
                    Column(Modifier.fillMaxSize()) {
                        Row(Modifier.weight(1f).fillMaxWidth()) {
                            AsyncImage(model = previewItems[0].uri, contentDescription = null,
                                contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight())
                            Spacer(Modifier.width(1.dp))
                            AsyncImage(model = previewItems[1].uri, contentDescription = null,
                                contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight())
                        }
                        Spacer(Modifier.height(1.dp))
                        Row(Modifier.weight(1f).fillMaxWidth()) {
                            AsyncImage(model = previewItems[2].uri, contentDescription = null,
                                contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight())
                            Spacer(Modifier.width(1.dp))
                            AsyncImage(model = previewItems[3].uri, contentDescription = null,
                                contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight())
                        }
                    }
                } else if (previewItems.isNotEmpty()) {
                    AsyncImage(model = previewItems[0].uri, contentDescription = null,
                        contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Collections, null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(32.dp))
                    }
                }
                Box(
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.9f), CircleShape).size(18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Collections, null, tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(11.dp))
                }
            }
            Column(modifier = Modifier.padding(horizontal = 5.dp, vertical = 4.dp)) {
                Text(text = albumName, style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(text = "$count mục", style = MaterialTheme.typography.labelSmall, fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ── Folder card ────────────────────────────────────────────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FolderCardItem(
    folderName: String,
    count: Int,
    previewItems: List<GalleryItem>,
    isLocked: Boolean,
    isPinned: Boolean,
    disambiguationPath: String? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(8.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column {
            Box(
                modifier = Modifier.fillMaxWidth().aspectRatio(1f)
                    .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                if (isLocked) {
                    Box(modifier = Modifier.fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Lock, "Thư mục đã khóa",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.size(40.dp))
                    }
                    Box(
                        modifier = Modifier.align(Alignment.BottomStart).padding(4.dp).size(20.dp)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.85f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.Lock, null, tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(12.dp))
                    }
                } else {
                    if (previewItems.size >= 4) {
                        Column(Modifier.fillMaxSize()) {
                            Row(Modifier.weight(1f).fillMaxWidth()) {
                                AsyncImage(model = previewItems[0].uri, contentDescription = null,
                                    contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight())
                                Spacer(Modifier.width(1.dp))
                                AsyncImage(model = previewItems[1].uri, contentDescription = null,
                                    contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight())
                            }
                            Spacer(Modifier.height(1.dp))
                            Row(Modifier.weight(1f).fillMaxWidth()) {
                                AsyncImage(model = previewItems[2].uri, contentDescription = null,
                                    contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight())
                                Spacer(Modifier.width(1.dp))
                                AsyncImage(model = previewItems[3].uri, contentDescription = null,
                                    contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight())
                            }
                        }
                    } else {
                        AsyncImage(model = previewItems.firstOrNull()?.uri, contentDescription = null,
                            contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                    Icon(Icons.Default.Folder, null, tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.align(Alignment.BottomStart).padding(4.dp).size(14.dp))
                }
            }
            Column(modifier = Modifier.padding(horizontal = 5.dp, vertical = 4.dp)) {
                Text(text = folderName, style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(text = if (isLocked) "🔒 $count mục" else "$count mục",
                    style = MaterialTheme.typography.labelSmall, fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!disambiguationPath.isNullOrBlank()) {
                    Text(
                        text = disambiguationPath,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 9.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    )
                }
                if (isPinned) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.PushPin, null,
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f), modifier = Modifier.size(10.dp))
                        Spacer(Modifier.width(2.dp))
                        Text("Đã ghim", style = MaterialTheme.typography.labelSmall, fontSize = 9.sp,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f))
                    }
                }
            }
        }
    }
}

// ── Section header ─────────────────────────────────────────────────────────────

@Composable
fun GroupHeader(
    label: String,
    count: Int,
    showCheckbox: Boolean = false,
    allSelected: Boolean = false,
    onToggleGroup: () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .then(if (showCheckbox) Modifier.clickable(onClick = onToggleGroup) else Modifier)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$count", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (showCheckbox) {
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = if (allSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    contentDescription = if (allSelected) "Bỏ chọn nhóm" else "Chọn cả nhóm",
                    tint = if (allSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

// ── Media cell ─────────────────────────────────────────────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GalleryItemCell(
    item: GalleryItem,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    isFavorite: Boolean,
    badgeText: String? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .padding(1.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        AsyncImage(
            model = item.uri,
            contentDescription = item.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        if (item.isVideo) {
            Box(
                modifier = Modifier.align(Alignment.Center).size(36.dp)
                    .background(Color.Black.copy(alpha = 0.50f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.PlayArrow, "Video", tint = Color.White, modifier = Modifier.size(22.dp))
            }
            if (item.duration > 0) {
                Text(
                    text = formatDuration(item.duration),
                    color = Color.White,
                    fontSize = 10.sp,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                        .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(3.dp))
                        .padding(horizontal = 3.dp, vertical = 1.dp),
                )
            }
        } else if (item.mimeType.equals("image/gif", ignoreCase = true)) {
            Text(
                text = "GIF",
                color = Color.White,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.TopStart).padding(4.dp)
                    .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(3.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }
        if (badgeText != null) {
            Text(
                text = badgeText,
                color = Color.White,
                fontSize = 9.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.TopStart).padding(4.dp)
                    .background(MaterialTheme.colorScheme.error.copy(alpha = 0.85f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }
        AnimatedVisibility(
            visible = isFavorite && !isSelectionMode,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomStart).padding(4.dp),
        ) {
            Icon(Icons.Default.Favorite, "Yêu thích", tint = Color(0xFFFF4081), modifier = Modifier.size(14.dp))
        }
        AnimatedVisibility(visible = isSelectionMode, enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize()) {
                if (!isSelected) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.15f)))
                Box(
                    modifier = Modifier.align(Alignment.TopEnd).padding(5.dp).size(22.dp)
                        .background(if (isSelected) MaterialTheme.colorScheme.primary else Color.White.copy(0.85f), CircleShape)
                        .border(
                            width = if (isSelected) 0.dp else 1.5.dp,
                            color = if (isSelected) Color.Transparent else Color.Gray,
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSelected) Icon(Icons.Default.Check, null, tint = Color.White, modifier = Modifier.size(14.dp))
                }
            }
        }
    }
}

fun formatDuration(millis: Long): String {
    val totalSeconds = millis / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
}
