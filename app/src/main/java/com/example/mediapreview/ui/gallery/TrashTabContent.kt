package com.example.mediapreview.ui.gallery

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.mediapreview.data.GalleryItem

@Composable
internal fun TrashContent(
    state: GalleryState,
    viewModel: GalleryViewModel,
    onItemClick: (GalleryItem) -> Unit,
) {
    var showConfirmEmptyTrash by remember { mutableStateOf(false) }

    if (showConfirmEmptyTrash) {
        AlertDialog(
            onDismissRequest = { showConfirmEmptyTrash = false },
            icon = { Icon(Icons.Default.DeleteForever, null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Dọn sạch thùng rác?") },
            text = { Text("Xóa vĩnh viễn toàn bộ ${state.trashedMedia.size} mục trong thùng rác? Hành động này không thể hoàn tác.") },
            confirmButton = {
                TextButton(onClick = {
                    showConfirmEmptyTrash = false
                    viewModel.requestEmptyTrash()
                }) { Text("Xóa tất cả", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showConfirmEmptyTrash = false }) { Text("Hủy") } },
        )
    }

    when {
        state.isLoadingTrash -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        state.displayItems.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Default.DeleteOutline,
                    null,
                    modifier = Modifier.size(64.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                )
                Spacer(Modifier.height(16.dp))
                Text("Thùng rác trống", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Các mục trong thùng rác sẽ bị xóa sau 30 ngày",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 32.dp),
                )
            }
        }
        else -> Column(Modifier.fillMaxSize()) {
            if (!state.selectionMode && state.trashedMedia.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${state.trashedMedia.size} mục • nhấn để xem, giữ lâu để chọn",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(
                        onClick = { viewModel.requestRestoreAllTrash() },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Icon(Icons.Default.RestoreFromTrash, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Khôi phục hết", style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = { showConfirmEmptyTrash = true },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Icon(
                            Icons.Default.DeleteForever,
                            null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.error,
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "Dọn sạch",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                HorizontalDivider(thickness = 0.5.dp)
            }
            MediaGrid(
                items = state.displayItems,
                isFolderList = false,
                gridColumns = state.gridColumns,
                selectionMode = state.selectionMode,
                selectedIds = state.selectedIds,
                favoriteIds = emptySet(),
                showTrashExpiry = true,
                onColumnsChange = { viewModel.setGridColumns(it) },
                onItemClick = { item ->
                    if (state.selectionMode) viewModel.toggleItemSelection(item.id)
                    else onItemClick(item)
                },
                onItemLongClick = { item -> if (!state.selectionMode) viewModel.enterSelectionMode(item.id) },
                onFolderClick = { _, _ -> },
                onFolderLongClick = {},
                onCustomAlbumClick = {},
                onCustomAlbumLongClick = {},
            )
        }
    }
}
