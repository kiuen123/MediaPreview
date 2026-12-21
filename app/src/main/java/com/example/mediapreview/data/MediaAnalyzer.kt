package com.example.mediapreview.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.max

data class DuplicateGroup(
    val groupId: Int,
    val items: List<GalleryItem>,
)

data class FolderStorageSummary(
    val folderName: String,
    val totalBytes: Long,
    val itemCount: Int,
)

data class StorageReportGeneric<T>(
    val totalBytes: Long,
    val folderBreakdown: List<FolderStorageSummary>,
    val largeVideos: List<T>,
    val oldScreenshots: List<T>,
)

typealias StorageReport = StorageReportGeneric<GalleryItem>

data class StorageMetric(
    val id: Long,
    val name: String,
    val folderName: String,
    val fileSize: Long,
    val isVideo: Boolean,
    val effectiveTimeMs: Long,
)

object MediaAnalyzer {

    private const val LARGE_VIDEO_THRESHOLD_BYTES = 50L * 1024L * 1024L // 50 MB
    private const val OLD_SCREENSHOT_AGE_MS = 30L * 24L * 60L * 60L * 1000L // 30 days

    /**
     * Computes a 64-bit difference hash (dHash) from a 9x8 grayscale pixel array (length >= 72).
     * Each bit compares horizontal luminance gradient `pixel(x, y) > pixel(x + 1, y)`.
     */
    fun computeDHash(grayscale9x8: IntArray): Long {
        require(grayscale9x8.size >= 72) { "Expected 9x8 (72) grayscale values" }
        var hash = 0L
        var bitIndex = 0
        for (y in 0 until 8) {
            val rowStart = y * 9
            for (x in 0 until 8) {
                if (grayscale9x8[rowStart + x] > grayscale9x8[rowStart + x + 1]) {
                    hash = hash or (1L shl bitIndex)
                }
                bitIndex++
            }
        }
        return hash
    }

    fun hammingDistance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    suspend fun findDuplicateGroups(
        context: Context,
        images: List<GalleryItem>,
        maxHammingDistance: Int = 5,
        onProgress: (processed: Int, total: Int) -> Unit = { _, _ -> },
    ): List<DuplicateGroup> = withContext(Dispatchers.Default) {
        val candidates = images.filter { !it.isVideo }
        if (candidates.size < 2) {
            onProgress(candidates.size, candidates.size)
            return@withContext emptyList()
        }

        val hashed = mutableListOf<Pair<GalleryItem, Long>>()
        candidates.forEachIndexed { idx, item ->
            currentCoroutineContext().ensureActive()
            computeImageDHash(context, item)?.let { h ->
                hashed += item to h
            }
            if (idx % 10 == 0 || idx == candidates.lastIndex) {
                onProgress(idx + 1, candidates.size)
            }
        }

        val visited = BooleanArray(hashed.size)
        val groups = mutableListOf<DuplicateGroup>()
        var nextGroupId = 1

        for (i in hashed.indices) {
            currentCoroutineContext().ensureActive()
            if (visited[i]) continue
            val (anchorItem, anchorHash) = hashed[i]
            val cluster = mutableListOf(anchorItem)
            visited[i] = true

            for (j in i + 1 until hashed.size) {
                if (visited[j]) continue
                if (hammingDistance(anchorHash, hashed[j].second) <= maxHammingDistance) {
                    cluster += hashed[j].first
                    visited[j] = true
                }
            }

            if (cluster.size >= 2) {
                // Put highest resolution & newest item first (suggested to keep)
                val sorted = cluster.sortedWith(
                    compareByDescending<GalleryItem> { it.width.toLong() * it.height.toLong() }
                        .thenByDescending { it.effectiveTimeMs }
                )
                groups += DuplicateGroup(groupId = nextGroupId++, items = sorted)
            }
        }

        groups
    }

    fun analyzeStorage(
        allMedia: List<GalleryItem>,
        nowMs: Long = System.currentTimeMillis(),
    ): StorageReport = analyzeStorageItems(
        items = allMedia,
        nowMs = nowMs,
        metricOf = {
            StorageMetric(
                id = it.id,
                name = it.name,
                folderName = it.folderName,
                fileSize = it.fileSize,
                isVideo = it.isVideo,
                effectiveTimeMs = it.effectiveTimeMs,
            )
        },
    )

    internal fun <T> analyzeStorageItems(
        items: List<T>,
        nowMs: Long = System.currentTimeMillis(),
        metricOf: (T) -> StorageMetric,
    ): StorageReportGeneric<T> {
        val paired = items.map { it to metricOf(it) }
        val totalBytes = paired.sumOf { it.second.fileSize.coerceAtLeast(0L) }
        val folderBreakdown = paired
            .groupBy { it.second.folderName.ifBlank { "Khác" } }
            .map { (name, group) ->
                FolderStorageSummary(
                    folderName = name,
                    totalBytes = group.sumOf { it.second.fileSize.coerceAtLeast(0L) },
                    itemCount = group.size,
                )
            }
            .sortedByDescending { it.totalBytes }

        val largeVideos = paired
            .filter { it.second.isVideo && it.second.fileSize >= LARGE_VIDEO_THRESHOLD_BYTES }
            .sortedByDescending { it.second.fileSize }
            .map { it.first }

        val cutoffMs = nowMs - OLD_SCREENSHOT_AGE_MS
        val oldScreenshots = paired
            .filter { (_, m) ->
                !m.isVideo &&
                    (m.folderName.contains("screenshot", ignoreCase = true) ||
                        m.name.contains("screenshot", ignoreCase = true)) &&
                    m.effectiveTimeMs in 1L..cutoffMs
            }
            .sortedBy { it.second.effectiveTimeMs }
            .map { it.first }

        return StorageReportGeneric(
            totalBytes = totalBytes,
            folderBreakdown = folderBreakdown,
            largeVideos = largeVideos,
            oldScreenshots = oldScreenshots,
        )
    }

    private fun computeImageDHash(context: Context, item: GalleryItem): Long? {
        return try {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(item.uri)?.use {
                BitmapFactory.decodeStream(it, null, boundsOpts)
            }
            val maxDim = max(boundsOpts.outWidth, boundsOpts.outHeight)
            var sampleSize = 1
            while (maxDim / sampleSize > 128) sampleSize *= 2

            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = context.contentResolver.openInputStream(item.uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            } ?: return null

            val scaled = Bitmap.createScaledBitmap(bmp, 9, 8, true)
            if (scaled !== bmp) bmp.recycle()

            val pixels = IntArray(72)
            scaled.getPixels(pixels, 0, 9, 0, 0, 9, 8)
            scaled.recycle()

            val gray = IntArray(72) { i ->
                val p = pixels[i]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                (r * 299 + g * 587 + b * 114) / 1000
            }
            computeDHash(gray)
        } catch (_: Exception) {
            null
        }
    }
}
