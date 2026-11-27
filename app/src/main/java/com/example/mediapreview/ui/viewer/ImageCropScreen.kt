package com.example.mediapreview.ui.viewer

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.mediapreview.ui.gallery.GalleryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class CropAspectRatio(val label: String, val ratio: Float?) {
    FREE("Tự do", null),
    SQUARE("1:1", 1f),
    RATIO_4_3("4:3", 4f / 3f),
    RATIO_3_4("3:4", 3f / 4f),
    RATIO_16_9("16:9", 16f / 9f),
    RATIO_9_16("9:16", 9f / 16f),
}

internal enum class DragTarget {
    NONE, MOVE, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT
}

internal data class CropBounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

internal data class PixelCropRect(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
)

internal fun computeFittedImageBounds(
    containerWidth: Float,
    containerHeight: Float,
    bitmapWidth: Int,
    bitmapHeight: Int,
): CropBounds {
    if (containerWidth <= 0f || containerHeight <= 0f || bitmapWidth <= 0 || bitmapHeight <= 0) {
        return CropBounds(0f, 0f, containerWidth.coerceAtLeast(0f), containerHeight.coerceAtLeast(0f))
    }
    val containerAspect = containerWidth / containerHeight
    val bitmapAspect = bitmapWidth.toFloat() / bitmapHeight.toFloat()
    val fittedW: Float
    val fittedH: Float
    if (bitmapAspect > containerAspect) {
        fittedW = containerWidth
        fittedH = containerWidth / bitmapAspect
    } else {
        fittedH = containerHeight
        fittedW = containerHeight * bitmapAspect
    }
    val left = (containerWidth - fittedW) / 2f
    val top = (containerHeight - fittedH) / 2f
    return CropBounds(left, top, left + fittedW, top + fittedH)
}

internal fun fitAspectRatioInBounds(
    imageBounds: CropBounds,
    aspectRatio: Float?,
): CropBounds {
    if (aspectRatio == null || aspectRatio <= 0f) return imageBounds
    val maxW = imageBounds.width
    val maxH = imageBounds.height
    if (maxW <= 0f || maxH <= 0f) return imageBounds

    val targetW: Float
    val targetH: Float
    if (maxW / maxH > aspectRatio) {
        targetH = maxH
        targetW = maxH * aspectRatio
    } else {
        targetW = maxW
        targetH = maxW / aspectRatio
    }
    val cx = (imageBounds.left + imageBounds.right) / 2f
    val cy = (imageBounds.top + imageBounds.bottom) / 2f
    return CropBounds(
        left = cx - targetW / 2f,
        top = cy - targetH / 2f,
        right = cx + targetW / 2f,
        bottom = cy + targetH / 2f,
    )
}

internal fun clampCropBounds(
    candidate: CropBounds,
    imageBounds: CropBounds,
    minSize: Float,
): CropBounds {
    val safeMin = minSize.coerceAtMost(min(imageBounds.width, imageBounds.height))
    var l = candidate.left.coerceIn(imageBounds.left, imageBounds.right - safeMin)
    var t = candidate.top.coerceIn(imageBounds.top, imageBounds.bottom - safeMin)
    var r = candidate.right.coerceIn(l + safeMin, imageBounds.right)
    var b = candidate.bottom.coerceIn(t + safeMin, imageBounds.bottom)
    if (r - l < safeMin) l = (r - safeMin).coerceAtLeast(imageBounds.left)
    if (b - t < safeMin) t = (b - safeMin).coerceAtLeast(imageBounds.top)
    return CropBounds(l, t, r, b)
}

internal fun mapCropBoundsToBitmapPixels(
    crop: CropBounds,
    imageBounds: CropBounds,
    bitmapWidth: Int,
    bitmapHeight: Int,
): PixelCropRect {
    if (imageBounds.width <= 0f || imageBounds.height <= 0f || bitmapWidth <= 0 || bitmapHeight <= 0) {
        return PixelCropRect(0, 0, bitmapWidth.coerceAtLeast(1), bitmapHeight.coerceAtLeast(1))
    }
    val normL = ((crop.left - imageBounds.left) / imageBounds.width).coerceIn(0f, 1f)
    val normT = ((crop.top - imageBounds.top) / imageBounds.height).coerceIn(0f, 1f)
    val normR = ((crop.right - imageBounds.left) / imageBounds.width).coerceIn(0f, 1f)
    val normB = ((crop.bottom - imageBounds.top) / imageBounds.height).coerceIn(0f, 1f)

    val left = (normL * bitmapWidth).roundToInt().coerceIn(0, (bitmapWidth - 1).coerceAtLeast(0))
    val top = (normT * bitmapHeight).roundToInt().coerceIn(0, (bitmapHeight - 1).coerceAtLeast(0))
    val right = (normR * bitmapWidth).roundToInt().coerceIn(left + 1, bitmapWidth)
    val bottom = (normB * bitmapHeight).roundToInt().coerceIn(top + 1, bitmapHeight)

    return PixelCropRect(
        left = left,
        top = top,
        width = (right - left).coerceAtLeast(1),
        height = (bottom - top).coerceAtLeast(1),
    )
}

@Composable
fun ImageCropScreen(
    initialIndex: Int,
    viewModel: GalleryViewModel,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val item = remember(initialIndex) { viewModel.state.value.viewerItems.getOrNull(initialIndex) }

    if (item == null || item.isVideo) {
        LaunchedEffect(Unit) { onBack() }
        return
    }

    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    var selectedAspect by remember { mutableStateOf(CropAspectRatio.FREE) }
    var cropBounds by remember { mutableStateOf<CropBounds?>(null) }

    LaunchedEffect(item.uri) {
        val loaded = withContext(Dispatchers.IO) {
            try {
                val source = ImageDecoder.createSource(context.contentResolver, item.uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val maxDim = 2048
                    val w = info.size.width
                    val h = info.size.height
                    if (w > maxDim || h > maxDim) {
                        val scale = max(w, h).toFloat() / maxDim.toFloat()
                        decoder.setTargetSize(
                            (w / scale).roundToInt().coerceAtLeast(1),
                            (h / scale).roundToInt().coerceAtLeast(1),
                        )
                    }
                }
            } catch (_: Exception) {
                null
            }
        }
        if (loaded == null) {
            Toast.makeText(context, "Không thể mở ảnh để cắt", Toast.LENGTH_SHORT).show()
            onBack()
        } else {
            bitmap = loaded
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // ── Top Bar ────────────────────────────────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, enabled = !isSaving) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Quay lại", tint = Color.White)
            }
            Text(
                text = "Cắt ảnh",
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f).padding(start = 8.dp),
            )
            IconButton(
                enabled = bitmap != null && !isSaving,
                onClick = {
                    val current = bitmap ?: return@IconButton
                    val matrix = Matrix().apply { postRotate(90f) }
                    bitmap = Bitmap.createBitmap(current, 0, 0, current.width, current.height, matrix, true)
                    cropBounds = null
                },
            ) {
                Icon(Icons.AutoMirrored.Filled.RotateRight, "Xoay 90°", tint = Color.White)
            }
            IconButton(
                enabled = bitmap != null && !isSaving,
                onClick = { cropBounds = null },
            ) {
                Icon(Icons.Default.Refresh, "Đặt lại", tint = Color.White)
            }
            IconButton(
                enabled = bitmap != null && cropBounds != null && !isSaving,
                onClick = {
                    val bmp = bitmap ?: return@IconButton
                    val crop = cropBounds ?: return@IconButton
                    isSaving = true
                    scope.launch {
                        val saved = saveCroppedBitmap(
                            context = context,
                            source = bmp,
                            cropBounds = crop,
                            containerWidth = lastContainerSize.width,
                            containerHeight = lastContainerSize.height,
                        )
                        isSaving = false
                        if (saved) {
                            viewModel.loadMedia()
                            Toast.makeText(context, "Đã lưu ảnh đã cắt", Toast.LENGTH_SHORT).show()
                            onBack()
                        } else {
                            Toast.makeText(context, "Lưu ảnh thất bại", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp),
                    )
                } else {
                    Icon(Icons.Default.Check, "Lưu", tint = Color.White)
                }
            }
        }

        // ── Crop Canvas Area ───────────────────────────────────────────────
        val bmp = bitmap
        if (bmp == null) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Color.White)
            }
        } else {
            var containerSize by remember { mutableStateOf(Size.Zero) }
            val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
            val handleRadiusPx = with(LocalDensity.current) { 24.dp.toPx() }
            val minCropPx = with(LocalDensity.current) { 48.dp.toPx() }

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                val cw = constraints.maxWidth.toFloat()
                val ch = constraints.maxHeight.toFloat()
                containerSize = Size(cw, ch)
                lastContainerSize = containerSize

                val imageBounds = remember(cw, ch, bmp.width, bmp.height) {
                    computeFittedImageBounds(cw, ch, bmp.width, bmp.height)
                }

                LaunchedEffect(imageBounds, selectedAspect, cropBounds == null) {
                    if (cropBounds == null || selectedAspect.ratio != null) {
                        cropBounds = fitAspectRatioInBounds(imageBounds, selectedAspect.ratio)
                    }
                }

                val activeCrop = cropBounds ?: imageBounds
                var dragTarget by remember { mutableStateOf(DragTarget.NONE) }

                Image(
                    bitmap = imageBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )

                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(imageBounds, selectedAspect) {
                            detectDragGestures(
                                onDragStart = { offset ->
                                    val c = cropBounds ?: imageBounds
                                    dragTarget = detectDragTarget(offset, c, handleRadiusPx)
                                },
                                onDragEnd = { dragTarget = DragTarget.NONE },
                                onDragCancel = { dragTarget = DragTarget.NONE },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    val c = cropBounds ?: imageBounds
                                    cropBounds = applyDrag(
                                        current = c,
                                        imageBounds = imageBounds,
                                        target = dragTarget,
                                        delta = dragAmount,
                                        aspectRatio = selectedAspect.ratio,
                                        minSize = minCropPx,
                                    )
                                },
                            )
                        },
                ) {
                    val rectPath = Path().apply {
                        addRect(Rect(activeCrop.left, activeCrop.top, activeCrop.right, activeCrop.bottom))
                    }
                    clipPath(rectPath, clipOp = ClipOp.Difference) {
                        drawRect(Color.Black.copy(alpha = 0.6f))
                    }

                    // Crop border
                    drawRect(
                        color = Color.White,
                        topLeft = Offset(activeCrop.left, activeCrop.top),
                        size = Size(activeCrop.width, activeCrop.height),
                        style = Stroke(width = 2.dp.toPx()),
                    )

                    // Rule-of-thirds grid
                    val thirdW = activeCrop.width / 3f
                    val thirdH = activeCrop.height / 3f
                    for (i in 1..2) {
                        drawLine(
                            color = Color.White.copy(alpha = 0.4f),
                            start = Offset(activeCrop.left + thirdW * i, activeCrop.top),
                            end = Offset(activeCrop.left + thirdW * i, activeCrop.bottom),
                            strokeWidth = 1.dp.toPx(),
                        )
                        drawLine(
                            color = Color.White.copy(alpha = 0.4f),
                            start = Offset(activeCrop.left, activeCrop.top + thirdH * i),
                            end = Offset(activeCrop.right, activeCrop.top + thirdH * i),
                            strokeWidth = 1.dp.toPx(),
                        )
                    }

                    // Corner handles
                    val cornerLen = 18.dp.toPx()
                    val strokeW = 3.5.dp.toPx()
                    val corners = listOf(
                        Offset(activeCrop.left, activeCrop.top) to Pair(1f, 1f),
                        Offset(activeCrop.right, activeCrop.top) to Pair(-1f, 1f),
                        Offset(activeCrop.left, activeCrop.bottom) to Pair(1f, -1f),
                        Offset(activeCrop.right, activeCrop.bottom) to Pair(-1f, -1f),
                    )
                    corners.forEach { (pt, dirs) ->
                        drawLine(
                            color = Color.White,
                            start = pt,
                            end = Offset(pt.x + cornerLen * dirs.first, pt.y),
                            strokeWidth = strokeW,
                        )
                        drawLine(
                            color = Color.White,
                            start = pt,
                            end = Offset(pt.x, pt.y + cornerLen * dirs.second),
                            strokeWidth = strokeW,
                        )
                    }
                }
            }
        }

        // ── Aspect Ratio Selector ──────────────────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CropAspectRatio.entries.forEach { aspect ->
                FilterChip(
                    selected = selectedAspect == aspect,
                    onClick = {
                        selectedAspect = aspect
                        if (aspect == CropAspectRatio.FREE) {
                            // Keep current crop bounds when switching to free
                        } else {
                            cropBounds = null
                        }
                    },
                    label = { Text(aspect.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        labelColor = Color.White,
                        selectedLabelColor = Color.Black,
                        selectedContainerColor = Color.White,
                    ),
                )
            }
        }
    }
}

private var lastContainerSize: Size = Size.Zero

private fun detectDragTarget(
    offset: Offset,
    crop: CropBounds,
    radius: Float,
): DragTarget {
    fun near(x: Float, y: Float) = abs(offset.x - x) <= radius && abs(offset.y - y) <= radius
    return when {
        near(crop.left, crop.top) -> DragTarget.TOP_LEFT
        near(crop.right, crop.top) -> DragTarget.TOP_RIGHT
        near(crop.left, crop.bottom) -> DragTarget.BOTTOM_LEFT
        near(crop.right, crop.bottom) -> DragTarget.BOTTOM_RIGHT
        offset.x in crop.left..crop.right && offset.y in crop.top..crop.bottom -> DragTarget.MOVE
        else -> DragTarget.NONE
    }
}

private fun applyDrag(
    current: CropBounds,
    imageBounds: CropBounds,
    target: DragTarget,
    delta: Offset,
    aspectRatio: Float?,
    minSize: Float,
): CropBounds {
    if (target == DragTarget.NONE) return current
    if (target == DragTarget.MOVE) {
        val dx = delta.x.coerceIn(imageBounds.left - current.left, imageBounds.right - current.right)
        val dy = delta.y.coerceIn(imageBounds.top - current.top, imageBounds.bottom - current.bottom)
        return CropBounds(
            left = current.left + dx,
            top = current.top + dy,
            right = current.right + dx,
            bottom = current.bottom + dy,
        )
    }

    var l = current.left
    var t = current.top
    var r = current.right
    var b = current.bottom

    when (target) {
        DragTarget.TOP_LEFT -> { l += delta.x; t += delta.y }
        DragTarget.TOP_RIGHT -> { r += delta.x; t += delta.y }
        DragTarget.BOTTOM_LEFT -> { l += delta.x; b += delta.y }
        DragTarget.BOTTOM_RIGHT -> { r += delta.x; b += delta.y }
        else -> Unit
    }

    if (aspectRatio != null && aspectRatio > 0f) {
        val rawW = (r - l).coerceAtLeast(minSize)
        val newH = rawW / aspectRatio
        when (target) {
            DragTarget.TOP_LEFT -> t = b - newH
            DragTarget.TOP_RIGHT -> t = b - newH
            DragTarget.BOTTOM_LEFT -> b = t + newH
            DragTarget.BOTTOM_RIGHT -> b = t + newH
            else -> Unit
        }
        val clamped = clampCropBounds(CropBounds(l, t, r, b), imageBounds, minSize)
        val finalW = min(clamped.width, clamped.height * aspectRatio)
        val finalH = finalW / aspectRatio
        return when (target) {
            DragTarget.TOP_LEFT -> CropBounds(clamped.right - finalW, clamped.bottom - finalH, clamped.right, clamped.bottom)
            DragTarget.TOP_RIGHT -> CropBounds(clamped.left, clamped.bottom - finalH, clamped.left + finalW, clamped.bottom)
            DragTarget.BOTTOM_LEFT -> CropBounds(clamped.right - finalW, clamped.top, clamped.right, clamped.top + finalH)
            DragTarget.BOTTOM_RIGHT -> CropBounds(clamped.left, clamped.top, clamped.left + finalW, clamped.top + finalH)
            else -> clamped
        }
    }

    return clampCropBounds(CropBounds(l, t, r, b), imageBounds, minSize)
}

private suspend fun saveCroppedBitmap(
    context: Context,
    source: Bitmap,
    cropBounds: CropBounds,
    containerWidth: Float,
    containerHeight: Float,
): Boolean = withContext(Dispatchers.IO) {
    try {
        val imageBounds = computeFittedImageBounds(
            containerWidth = containerWidth,
            containerHeight = containerHeight,
            bitmapWidth = source.width,
            bitmapHeight = source.height,
        )
        val px = mapCropBoundsToBitmapPixels(cropBounds, imageBounds, source.width, source.height)
        val cropped = Bitmap.createBitmap(source, px.left, px.top, px.width, px.height)

        val fileName = "crop_${System.currentTimeMillis()}.jpg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/MediaPreview")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }

        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return@withContext false

        resolver.openOutputStream(uri)?.use { out ->
            cropped.compress(Bitmap.CompressFormat.JPEG, 95, out)
        } ?: return@withContext false

        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        true
    } catch (_: Exception) {
        false
    }
}
