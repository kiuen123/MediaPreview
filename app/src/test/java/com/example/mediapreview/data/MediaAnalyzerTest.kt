package com.example.mediapreview.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaAnalyzerTest {

    @Test
    fun computeDHash_and_hammingDistance_workAsExpected() {
        val gradient = IntArray(72) { idx -> (idx % 9) * 20 }
        val reverse = IntArray(72) { idx -> (8 - (idx % 9)) * 20 }

        val h1 = MediaAnalyzer.computeDHash(gradient)
        val h2 = MediaAnalyzer.computeDHash(gradient.copyOf())
        val h3 = MediaAnalyzer.computeDHash(reverse)

        assertEquals(0, MediaAnalyzer.hammingDistance(h1, h2))
        assertEquals(64, MediaAnalyzer.hammingDistance(h1, h3))
    }

    @Test
    fun analyzeStorage_identifiesLargeVideosOldScreenshotsAndFolderBreakdown() {
        val nowMs = 1_800_000_000_000L
        val fortyDaysAgoMs = nowMs - 40L * 86_400_000L
        val fiveDaysAgoMs = nowMs - 5L * 86_400_000L

        val items = listOf(
            StorageMetric(
                id = 1L,
                name = "big_trip.mp4",
                folderName = "Movies",
                fileSize = 80L * 1024L * 1024L,
                isVideo = true,
                effectiveTimeMs = fiveDaysAgoMs,
            ),
            StorageMetric(
                id = 2L,
                name = "Screenshot_old.png",
                folderName = "Screenshots",
                fileSize = 2_000_000L,
                isVideo = false,
                effectiveTimeMs = fortyDaysAgoMs,
            ),
            StorageMetric(
                id = 3L,
                name = "Screenshot_new.png",
                folderName = "Screenshots",
                fileSize = 1_500_000L,
                isVideo = false,
                effectiveTimeMs = fiveDaysAgoMs,
            ),
        )

        val report = MediaAnalyzer.analyzeStorageItems(items, nowMs = nowMs) { it }

        assertEquals(80L * 1024L * 1024L + 3_500_000L, report.totalBytes)
        assertEquals(listOf(1L), report.largeVideos.map { it.id })
        assertEquals(listOf(2L), report.oldScreenshots.map { it.id })
        assertEquals("Movies", report.folderBreakdown.first().folderName)
        assertTrue(report.folderBreakdown.size == 2)
    }
}
