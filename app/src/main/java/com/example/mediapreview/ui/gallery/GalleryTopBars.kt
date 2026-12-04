package com.example.mediapreview.ui.gallery

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mediapreview.data.AlbumSortOrder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MainTopBar(
    state: GalleryState,
    inFolder: Boolean,
    inCustomAlbum: Boolean,
    showModeMenu: Boolean,
    showAlbumSortMenu: Boolean,
    onShowModeMenu: () -> Unit,
    onDismissModeMenu: () -> Unit,
    onSetDisplayMode: (DisplayMode) -> Unit,
    onShowAlbumSortMenu: () -> Unit,
    onDismissAlbumSortMenu: () -> Unit,
    onSetAlbumSortOrder: (AlbumSortOrder) -> Unit,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onStorageTools: () -> Unit = {},
    onSettings: () -> Unit = {},
) {
    val canChangeDisplayMode = !inFolder && !inCustomAlbum &&
        state.navigationTab != NavigationTab.ALBUMS &&
        state.navigationTab != NavigationTab.MUSIC &&
        state.navigationTab != NavigationTab.TRASH
    val canSortAlbums = !inFolder && !inCustomAlbum && state.navigationTab == NavigationTab.ALBUMS

    TopAppBar(
        navigationIcon = {
            if (inFolder || inCustomAlbum) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Quay lại")
                }
            }
        },
        title = {
            Text(
                when {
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
                },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        actions = {
            IconButton(onClick = onSearch) { Icon(Icons.Default.Search, "Tìm kiếm") }
            if (canChangeDisplayMode) {
                Box {
                    IconButton(onClick = onShowModeMenu) { Icon(state.displayMode.icon(), "Chế độ hiển thị") }
                    DropdownMenu(expanded = showModeMenu, onDismissRequest = onDismissModeMenu) {
                        DisplayModeMenuItem("Mới đến cũ", DisplayMode.FLAT.icon(), state.displayMode == DisplayMode.FLAT) { onSetDisplayMode(DisplayMode.FLAT) }
                        DisplayModeMenuItem("Theo ngày", DisplayMode.DATE.icon(), state.displayMode == DisplayMode.DATE) { onSetDisplayMode(DisplayMode.DATE) }
                        DisplayModeMenuItem("Theo tháng", DisplayMode.MONTH.icon(), state.displayMode == DisplayMode.MONTH) { onSetDisplayMode(DisplayMode.MONTH) }
                        DisplayModeMenuItem("Theo năm", DisplayMode.YEAR.icon(), state.displayMode == DisplayMode.YEAR) { onSetDisplayMode(DisplayMode.YEAR) }
                    }
                }
            }
            if (canSortAlbums) {
                Box {
                    IconButton(onClick = onShowAlbumSortMenu) {
                        Icon(Icons.AutoMirrored.Filled.Sort, "Sắp xếp album")
                    }
                    DropdownMenu(expanded = showAlbumSortMenu, onDismissRequest = onDismissAlbumSortMenu) {
                        AlbumSortMenuItem("Tên (A–Z)", state.albumSortOrder == AlbumSortOrder.NAME) {
                            onSetAlbumSortOrder(AlbumSortOrder.NAME)
                        }
                        AlbumSortMenuItem("Nhiều mục nhất", state.albumSortOrder == AlbumSortOrder.COUNT) {
                            onSetAlbumSortOrder(AlbumSortOrder.COUNT)
                        }
                        AlbumSortMenuItem("Mới cập nhật", state.albumSortOrder == AlbumSortOrder.RECENT) {
                            onSetAlbumSortOrder(AlbumSortOrder.RECENT)
                        }
                    }
                }
            }
            if (!inFolder && !inCustomAlbum) {
                IconButton(onClick = onStorageTools) { Icon(Icons.Default.CleaningServices, "Công cụ & Dọn dẹp") }
                IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Cài đặt") }
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SelectionTopBar(count: Int, total: Int, onClose: () -> Unit, onToggleSelectAll: () -> Unit) {
    TopAppBar(
        navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Bỏ chọn") } },
        title = { Text(if (count == 0) "Chọn mục" else "$count đã chọn", fontWeight = FontWeight.SemiBold) },
        actions = {
            TextButton(onClick = onToggleSelectAll) {
                Text(if (count == total && total > 0) "Bỏ chọn tất cả" else "Chọn tất cả")
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchTopBar(query: String, onQueryChange: (String) -> Unit, onClose: () -> Unit) {
    TopAppBar(
        navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Đóng") } },
        title = {
            TextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = { Text("Tìm theo tên tệp hoặc thư mục...") },
                singleLine = true,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth()
            )
        },
        actions = {
            if (query.isNotEmpty()) IconButton(onClick = { onQueryChange("") }) { Icon(Icons.Default.Clear, "Xóa") }
        }
    )
}

@Composable
internal fun LandscapeContentHeader(
    title: String,
    displayMode: DisplayMode,
    albumSortOrder: AlbumSortOrder,
    showModeMenu: Boolean,
    showAlbumSortMenu: Boolean,
    canChangeDisplayMode: Boolean,
    canSortAlbums: Boolean,
    onShowModeMenu: () -> Unit,
    onDismissModeMenu: () -> Unit,
    onSetDisplayMode: (DisplayMode) -> Unit,
    onShowAlbumSortMenu: () -> Unit,
    onDismissAlbumSortMenu: () -> Unit,
    onSetAlbumSortOrder: (AlbumSortOrder) -> Unit,
    onSearch: () -> Unit,
    onStorageTools: () -> Unit = {},
    onSettings: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 8.dp)
        )
        IconButton(onClick = onSearch) { Icon(Icons.Default.Search, "Tìm kiếm", modifier = Modifier.size(20.dp)) }
        if (canChangeDisplayMode) {
            Box {
                IconButton(onClick = onShowModeMenu) { Icon(displayMode.icon(), "Chế độ hiển thị", modifier = Modifier.size(20.dp)) }
                DropdownMenu(expanded = showModeMenu, onDismissRequest = onDismissModeMenu) {
                    DisplayModeMenuItem("Mới đến cũ", DisplayMode.FLAT.icon(), displayMode == DisplayMode.FLAT) { onSetDisplayMode(DisplayMode.FLAT) }
                    DisplayModeMenuItem("Theo ngày", DisplayMode.DATE.icon(), displayMode == DisplayMode.DATE) { onSetDisplayMode(DisplayMode.DATE) }
                    DisplayModeMenuItem("Theo tháng", DisplayMode.MONTH.icon(), displayMode == DisplayMode.MONTH) { onSetDisplayMode(DisplayMode.MONTH) }
                    DisplayModeMenuItem("Theo năm", DisplayMode.YEAR.icon(), displayMode == DisplayMode.YEAR) { onSetDisplayMode(DisplayMode.YEAR) }
                }
            }
        }
        if (canSortAlbums) {
            Box {
                IconButton(onClick = onShowAlbumSortMenu) {
                    Icon(Icons.AutoMirrored.Filled.Sort, "Sắp xếp album", modifier = Modifier.size(20.dp))
                }
                DropdownMenu(expanded = showAlbumSortMenu, onDismissRequest = onDismissAlbumSortMenu) {
                    AlbumSortMenuItem("Tên (A–Z)", albumSortOrder == AlbumSortOrder.NAME) { onSetAlbumSortOrder(AlbumSortOrder.NAME) }
                    AlbumSortMenuItem("Nhiều mục nhất", albumSortOrder == AlbumSortOrder.COUNT) { onSetAlbumSortOrder(AlbumSortOrder.COUNT) }
                    AlbumSortMenuItem("Mới cập nhật", albumSortOrder == AlbumSortOrder.RECENT) { onSetAlbumSortOrder(AlbumSortOrder.RECENT) }
                }
            }
        }
        IconButton(onClick = onStorageTools) { Icon(Icons.Default.CleaningServices, "Công cụ & Dọn dẹp", modifier = Modifier.size(20.dp)) }
        IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, "Cài đặt", modifier = Modifier.size(20.dp)) }
    }
}

@Composable
internal fun GlobalNavigationBar(currentTab: NavigationTab, onTabSelected: (NavigationTab) -> Unit) {
    NavigationBar {
        NavigationBarItem(selected = currentTab == NavigationTab.PHOTOS,
            onClick = { onTabSelected(NavigationTab.PHOTOS) },
            icon = { Icon(Icons.Default.PhotoLibrary, "Thư viện") }, label = { Text("Thư viện") })
        NavigationBarItem(selected = currentTab == NavigationTab.ALBUMS,
            onClick = { onTabSelected(NavigationTab.ALBUMS) },
            icon = { Icon(Icons.Default.PhotoAlbum, "Album") }, label = { Text("Album") })
        NavigationBarItem(selected = currentTab == NavigationTab.FAVORITES,
            onClick = { onTabSelected(NavigationTab.FAVORITES) },
            icon = { Icon(Icons.Default.FavoriteBorder, "Yêu thích") }, label = { Text("Yêu thích") })
        NavigationBarItem(selected = currentTab == NavigationTab.MUSIC,
            onClick = { onTabSelected(NavigationTab.MUSIC) },
            icon = { Icon(Icons.Default.MusicNote, "Nhạc") }, label = { Text("Nhạc") })
        NavigationBarItem(selected = currentTab == NavigationTab.TRASH,
            onClick = { onTabSelected(NavigationTab.TRASH) },
            icon = { Icon(Icons.Default.Delete, "Thùng rác") }, label = { Text("Thùng rác") })
    }
}

@Composable
internal fun GlobalNavigationRail(
    currentTab: NavigationTab,
    onTabSelected: (NavigationTab) -> Unit,
) {
    NavigationRail(
        containerColor = NavigationBarDefaults.containerColor,
        windowInsets = WindowInsets(0),
        modifier = Modifier.fillMaxHeight(),
    ) {
        NavigationRailItem(selected = currentTab == NavigationTab.PHOTOS, onClick = { onTabSelected(NavigationTab.PHOTOS) },
            icon = { Icon(Icons.Default.PhotoLibrary, "Thư viện") }, label = { Text("Thư viện") })
        NavigationRailItem(selected = currentTab == NavigationTab.ALBUMS, onClick = { onTabSelected(NavigationTab.ALBUMS) },
            icon = { Icon(Icons.Default.PhotoAlbum, "Album") }, label = { Text("Album") })
        NavigationRailItem(selected = currentTab == NavigationTab.FAVORITES, onClick = { onTabSelected(NavigationTab.FAVORITES) },
            icon = { Icon(Icons.Default.FavoriteBorder, "Yêu thích") }, label = { Text("Yêu thích") })
        NavigationRailItem(selected = currentTab == NavigationTab.MUSIC, onClick = { onTabSelected(NavigationTab.MUSIC) },
            icon = { Icon(Icons.Default.MusicNote, "Nhạc") }, label = { Text("Nhạc") })
        NavigationRailItem(selected = currentTab == NavigationTab.TRASH, onClick = { onTabSelected(NavigationTab.TRASH) },
            icon = { Icon(Icons.Default.Delete, "Thùng rác") }, label = { Text("Thùng rác") })
        Spacer(Modifier.weight(1f))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MediaTypeFilterRow(selectedIndex: Int, onAll: () -> Unit, onImages: () -> Unit, onVideos: () -> Unit) {
    PrimaryScrollableTabRow(selectedTabIndex = selectedIndex, edgePadding = 8.dp, divider = {}) {
        Tab(selected = selectedIndex == 0, onClick = onAll, text = { Text("Tất cả", style = MaterialTheme.typography.labelMedium) })
        Tab(selected = selectedIndex == 1, onClick = onImages, text = { Text("Ảnh", style = MaterialTheme.typography.labelMedium) })
        Tab(selected = selectedIndex == 2, onClick = onVideos, text = { Text("Video", style = MaterialTheme.typography.labelMedium) })
    }
}

@Composable
internal fun SelectionBottomBar(
    inCustomAlbum: Boolean = false,
    onShare: () -> Unit,
    onFavorite: () -> Unit,
    onAddToAlbum: () -> Unit,
    onRemoveFromAlbum: () -> Unit = {},
    onBatchRename: () -> Unit = {},
    onMoveToFolder: () -> Unit = {},
    onCopyToFolder: () -> Unit = {},
    onTrash: () -> Unit,
    onDelete: () -> Unit,
) {
    var showMore by remember { mutableStateOf(false) }
    BottomAppBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 3.dp) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            SelectionAction(Icons.Default.Share, "Chia sẻ", onShare)
            SelectionAction(Icons.Default.FavoriteBorder, "Yêu thích", onFavorite)
            if (inCustomAlbum) {
                SelectionAction(Icons.Default.RemoveCircleOutline, "Gỡ album", onRemoveFromAlbum)
            } else {
                SelectionAction(Icons.Default.CreateNewFolder, "Vào album", onAddToAlbum)
            }
            SelectionAction(Icons.Default.DeleteOutline, "Thùng rác", onTrash)
            Box {
                SelectionAction(Icons.Default.MoreVert, "Thêm", { showMore = true })
                DropdownMenu(expanded = showMore, onDismissRequest = { showMore = false }) {
                    if (inCustomAlbum) {
                        DropdownMenuItem(
                            text = { Text("Thêm vào album khác") },
                            leadingIcon = { Icon(Icons.Default.CreateNewFolder, null) },
                            onClick = { showMore = false; onAddToAlbum() },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Đổi tên hàng loạt") },
                        leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, null) },
                        onClick = { showMore = false; onBatchRename() },
                    )
                    DropdownMenuItem(
                        text = { Text("Di chuyển tới...") },
                        leadingIcon = { Icon(Icons.Default.DriveFileMove, null) },
                        onClick = { showMore = false; onMoveToFolder() },
                    )
                    DropdownMenuItem(
                        text = { Text("Sao chép tới...") },
                        leadingIcon = { Icon(Icons.Default.FileCopy, null) },
                        onClick = { showMore = false; onCopyToFolder() },
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("Xóa vĩnh viễn", color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { Icon(Icons.Default.DeleteForever, null, tint = MaterialTheme.colorScheme.error) },
                        onClick = { showMore = false; onDelete() },
                    )
                }
            }
        }
    }
}

@Composable
internal fun TrashSelectionBottomBar(onRestore: () -> Unit, onDelete: () -> Unit) {
    BottomAppBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 3.dp) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            SelectionAction(Icons.Default.RestoreFromTrash, "Khôi phục", onRestore)
            SelectionAction(Icons.Default.DeleteForever, "Xóa vĩnh viễn", onDelete, tint = MaterialTheme.colorScheme.error)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SelectionAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = LocalContentColor.current,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp)
    ) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(22.dp), tint = tint)
        Spacer(Modifier.height(3.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, fontSize = 10.sp, maxLines = 1, color = tint)
    }
}

internal fun DisplayMode.icon(): ImageVector = when (this) {
    DisplayMode.FLAT   -> Icons.Default.GridView
    DisplayMode.DATE   -> Icons.Default.CalendarToday
    DisplayMode.MONTH  -> Icons.Default.CalendarMonth
    DisplayMode.YEAR   -> Icons.Default.DateRange
    DisplayMode.FOLDER -> Icons.Default.Folder
}

@Composable
private fun DisplayModeMenuItem(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = { Icon(icon, label) },
        trailingIcon = if (selected) ({ Icon(Icons.Default.Check, "Đang chọn") }) else null,
        onClick = onClick
    )
}

@Composable
private fun AlbumSortMenuItem(label: String, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        trailingIcon = if (selected) ({ Icon(Icons.Default.Check, "Đang chọn") }) else null,
        onClick = onClick
    )
}
