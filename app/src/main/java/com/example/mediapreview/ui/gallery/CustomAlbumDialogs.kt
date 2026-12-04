package com.example.mediapreview.ui.gallery

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.mediapreview.data.CustomAlbumInfo

@Composable
fun CreateCustomAlbumDialog(onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Collections, null) },
        title = { Text("Tạo album tùy chỉnh") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it; error = false },
                label = { Text("Tên album") },
                singleLine = true,
                isError = error,
                supportingText = if (error) ({ Text("Tên không được để trống") }) else null,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { if (name.isBlank()) error = true else onConfirm(name.trim()) }) {
                Text("Tạo")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Hủy") } },
    )
}

@Composable
fun RenameCustomAlbumDialog(
    currentName: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(currentName) { mutableStateOf(currentName) }
    var error by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Edit, null) },
        title = { Text("Đổi tên album") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it; error = false },
                label = { Text("Tên album mới") },
                singleLine = true,
                isError = error,
                supportingText = if (error) ({ Text("Tên không được để trống") }) else null,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { if (name.isBlank()) error = true else onConfirm(name.trim()) }) {
                Text("Lưu")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Hủy") } },
    )
}

@Composable
fun AddToCustomAlbumDialog(
    albums: List<CustomAlbumInfo>,
    onSelect: (String) -> Unit,
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var showCreate by remember { mutableStateOf(false) }
    if (showCreate) {
        CreateCustomAlbumDialog(onConfirm = { onCreate(it) }, onDismiss = { showCreate = false })
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Thêm vào album") },
        text = {
            Column {
                TextButton(onClick = { showCreate = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Add, null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Tạo album mới")
                }
                if (albums.isEmpty()) {
                    Text(
                        "Chưa có album tùy chỉnh",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(8.dp),
                    )
                } else {
                    albums.forEach { album ->
                        TextButton(onClick = { onSelect(album.name) }, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Default.Collections, null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(album.name)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Đóng") } },
    )
}

@Composable
fun RenameFileDialog(
    title: String,
    initialName: String,
    label: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember(initialName) { mutableStateOf(initialName) }
    var error by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.DriveFileRenameOutline, null) },
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it; error = false },
                label = { Text(label) },
                singleLine = true,
                isError = error,
                supportingText = if (error) ({ Text("Không được để trống") }) else null,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { if (text.isBlank()) error = true else onConfirm(text.trim()) }) {
                Text("Xác nhận")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Hủy") } },
    )
}

@Composable
fun MoveOrCopyDestinationDialog(
    folders: List<Pair<String, String>>,
    isCopy: Boolean,
    onSelectPath: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(if (isCopy) Icons.Default.FileCopy else Icons.Default.DriveFileMove, null) },
        title = { Text(if (isCopy) "Sao chép tới thư mục" else "Di chuyển tới thư mục") },
        text = {
            if (folders.isEmpty()) {
                Text("Không tìm thấy thư mục đích.", style = MaterialTheme.typography.bodyMedium)
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                    items(folders, key = { it.second }) { (name, path) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectPath(path) }
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.Folder, null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(name, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    path,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        HorizontalDivider(thickness = 0.5.dp)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Đóng") } },
    )
}
