package com.example.mediapreview.ui.gallery

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
