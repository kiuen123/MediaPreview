package com.example.mediapreview.ui.tools

import android.app.Activity
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.example.mediapreview.data.DuplicateGroup
import com.example.mediapreview.data.GalleryItem
import com.example.mediapreview.data.MediaAnalyzer
import com.example.mediapreview.data.StorageReport
import com.example.mediapreview.ui.gallery.GalleryEvent
import com.example.mediapreview.ui.gallery.GalleryViewModel
import com.example.mediapreview.ui.gallery.formatDuration
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageToolsScreen(
    galleryViewModel: GalleryViewModel,
    onBack: () -> Unit,
) {
    val state by galleryViewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedTab by remember { mutableIntStateOf(0) }

    // Duplicate finder state
    var isScanning by remember { mutableStateOf(false) }
    var scanProgress by remember { mutableFloatStateOf(0f) }
    var scanStatusText by remember { mutableStateOf("") }
    var hasScanned by remember { mutableStateOf(false) }
    var duplicateGroups by remember { mutableStateOf<List<DuplicateGroup>>(emptyList()) }
    var selectedDuplicateIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

    // Storage report
    val storageReport = remember(state.rawAllMedia) {
        MediaAnalyzer.analyzeStorage(state.rawAllMedia)
    }

    // Trash launcher
    var pendingTrashIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    val trashLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val trashedIds = pendingTrashIds
            galleryViewModel.onTrashCompleted(trashedIds)
            duplicateGroups = duplicateGroups
                .map { g -> g.copy(items = g.items.filter { it.id !in trashedIds }) }
                .filter { it.items.size >= 2 }
            selectedDuplicateIds = selectedDuplicateIds - trashedIds
            pendingTrashIds = emptySet()
            Toast.makeText(context, "Đã chuyển vào thùng rác", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(Unit) {
        galleryViewModel.events.collect { event ->
            if (event is GalleryEvent.RequestTrash) {
                val uris = event.items.map { it.uri }
                pendingTrashIds = event.items.map { it.id }.toSet()
                val request = MediaStore.createTrashRequest(context.contentResolver, uris, true)
                trashLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
            }
        }
    }

    fun startDuplicateScan() {
        if (isScanning) return
        isScanning = true
        scanProgress = 0f
        hasScanned = false
        scope.launch {
            val images = state.rawAllMedia.filter { !it.isVideo }
            val groups = MediaAnalyzer.findDuplicateGroups(
                context = context,
                images = images,
                maxHammingDistance = 5,
            ) { processed, total ->
                scanProgress = if (total > 0) processed.toFloat() / total else 1f
                scanStatusText = "Đang quét $processed / $total ảnh..."
            }
            duplicateGroups = groups
            // Pre-select all copies except the first (highest-resolution/newest) item in each group
            selectedDuplicateIds = groups.flatMap { it.items.drop(1).map { item -> item.id } }.toSet()
            isScanning = false
            hasScanned = true
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Quay lại")
                    }
                },
                title = { Text("Công cụ & Dọn dẹp", fontWeight = FontWeight.Bold) },
            )
        },
        bottomBar = {
            if (selectedTab == 0 && selectedDuplicateIds.isNotEmpty()) {
                val selectedItems = duplicateGroups.flatMap { it.items }.filter { it.id in selectedDuplicateIds }
                val totalSavings = selectedItems.sumOf { it.fileSize.coerceAtLeast(0L) }
                BottomAppBar {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${selectedItems.size} ảnh đã chọn",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                "Giải phóng ${formatBytes(totalSavings)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Button(
                            onClick = { galleryViewModel.trashItemsDirectly(selectedItems) },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        ) {
                            Icon(Icons.Default.DeleteOutline, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Xóa vào thùng rác")
                        }
                    }
                }
            }
        },
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Ảnh trùng lặp") },
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Dọn dẹp bộ nhớ") },
                )
            }

            if (selectedTab == 0) {
                DuplicatesTabContent(
                    isScanning = isScanning,
                    scanProgress = scanProgress,
                    scanStatusText = scanStatusText,
                    hasScanned = hasScanned,
                    groups = duplicateGroups,
                    selectedIds = selectedDuplicateIds,
                    onStartScan = ::startDuplicateScan,
                    onToggleSelect = { id ->
                        selectedDuplicateIds = if (id in selectedDuplicateIds) {
                            selectedDuplicateIds - id
                        } else {
                            selectedDuplicateIds + id
                        }
                    },
                )
            } else {
                StorageCleanupTabContent(
                    report = storageReport,
                    onTrashItems = { items -> galleryViewModel.trashItemsDirectly(items) },
                )
            }
        }
    }
}

@Composable
private fun DuplicatesTabContent(
    isScanning: Boolean,
    scanProgress: Float,
    scanStatusText: String,
    hasScanned: Boolean,
    groups: List<DuplicateGroup>,
    selectedIds: Set<Long>,
    onStartScan: () -> Unit,
    onToggleSelect: (Long) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Tìm ảnh trùng / gần giống", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "So sánh dHash trên máy, tự động giữ lại ảnh nét nhất.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Button(onClick = onStartScan, enabled = !isScanning) {
                Icon(Icons.Default.FindInPage, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (hasScanned) "Quét lại" else "Quét ngay")
            }
        }

        if (isScanning) {
            LinearProgressIndicator(
                progress = { scanProgress },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            Text(
                scanStatusText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        } else if (hasScanned && groups.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Default.CheckCircleOutline,
                        null,
                        modifier = Modifier.size(64.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.height(12.dp))
                    Text("Không phát hiện ảnh trùng lặp nào!", style = MaterialTheme.typography.bodyLarge)
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(groups, key = { it.groupId }) { group ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                "Nhóm #${group.groupId} • ${group.items.size} ảnh tương đồng",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(8.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(group.items, key = { it.id }) { item ->
                                    val isKeep = item.id == group.items.first().id
                                    val isSelected = item.id in selectedIds
                                    Column(
                                        modifier = Modifier
                                            .width(110.dp)
                                            .clickable { onToggleSelect(item.id) },
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(110.dp)
                                                .clip(RoundedCornerShape(8.dp)),
                                        ) {
                                            AsyncImage(
                                                model = item.uri,
                                                contentDescription = item.name,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                            if (isKeep) {
                                                Text(
                                                    "Giữ lại",
                                                    color = Color.White,
                                                    fontSize = 10.sp,
                                                    modifier = Modifier
                                                        .align(Alignment.TopStart)
                                                        .padding(4.dp)
                                                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp))
                                                        .padding(horizontal = 4.dp, vertical = 1.dp),
                                                )
                                            }
                                            Checkbox(
                                                checked = isSelected,
                                                onCheckedChange = { onToggleSelect(item.id) },
                                                modifier = Modifier.align(Alignment.TopEnd),
                                            )
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            if (item.hasResolution) item.resolution else formatBytes(item.fileSize),
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            formatBytes(item.fileSize),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
}

@Composable
private fun StorageCleanupTabContent(
    report: StorageReport,
    onTrashItems: (List<GalleryItem>) -> Unit,
) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Default.Storage,
                        null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(32.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            "Tổng dung lượng ảnh & video",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Text(
                            formatBytes(report.totalBytes),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }
        }

        if (report.largeVideos.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Video dung lượng lớn (≥ 50 MB) • ${report.largeVideos.size}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            items(report.largeVideos.take(15), key = { "lv_${it.id}" }) { video ->
                CleanupMediaRow(
                    item = video,
                    subtitle = "${formatBytes(video.fileSize)} • ${formatDuration(video.duration)}",
                    onTrash = { onTrashItems(listOf(video)) },
                )
            }
        }

        if (report.oldScreenshots.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Ảnh chụp màn hình cũ (> 30 ngày) • ${report.oldScreenshots.size}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    TextButton(onClick = { onTrashItems(report.oldScreenshots) }) {
                        Text("Dọn tất cả", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            items(report.oldScreenshots.take(15), key = { "ss_${it.id}" }) { shot ->
                CleanupMediaRow(
                    item = shot,
                    subtitle = formatBytes(shot.fileSize),
                    onTrash = { onTrashItems(listOf(shot)) },
                )
            }
        }

        item {
            Text(
                "Dung lượng theo thư mục",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        items(report.folderBreakdown.take(15), key = { "fb_${it.folderName}" }) { folder ->
            val ratio = if (report.totalBytes > 0L) {
                (folder.totalBytes.toFloat() / report.totalBytes).coerceIn(0f, 1f)
            } else 0f
            Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(folder.folderName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${folder.itemCount} mục • ${formatBytes(folder.totalBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { ratio },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                )
            }
        }
    }
}

@Composable
private fun CleanupMediaRow(
    item: GalleryItem,
    subtitle: String,
    onTrash: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AsyncImage(
                model = item.uri,
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(52.dp).clip(RoundedCornerShape(6.dp)),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(item.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onTrash) {
                Icon(Icons.Default.DeleteOutline, "Chuyển vào thùng rác", tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}

internal fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> "%.2f GB".format(bytes / 1_000_000_000.0)
    bytes >= 1_000_000L     -> "%.1f MB".format(bytes / 1_000_000.0)
    bytes >= 1_000L         -> "%.1f KB".format(bytes / 1_000.0)
    else                    -> "$bytes B"
}
