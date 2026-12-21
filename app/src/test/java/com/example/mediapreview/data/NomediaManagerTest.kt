package com.example.mediapreview.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class NomediaManagerTest {

    @Test
    fun escapeLikePattern_escapesBackslashPercentAndUnderscore() {
        assertEquals(
            "/storage/emulated/0/Pictures/IMG\\_2025/100\\%\\\\test",
            NomediaManager.escapeLikePattern("/storage/emulated/0/Pictures/IMG_2025/100%\\test"),
        )
    }

    @Test
    fun resolveDestinationFile_reusesSameSizeAndRenamesOnConflict() {
        val tempDir = createTempDirectory("nomedia_test").toFile()
        try {
            val destDir = File(tempDir, "dest").apply { mkdirs() }
            val srcDir = File(tempDir, "src").apply { mkdirs() }

            val src = File(srcDir, "photo.jpg").apply { writeText("12345") }
            // No conflict
            assertEquals("photo.jpg", NomediaManager.resolveDestinationFile(destDir, src).name)

            // Same name, same size -> reuse existing destination (idempotent retry)
            val existingSame = File(destDir, "photo.jpg").apply { writeText("12345") }
            assertEquals(existingSame.absolutePath, NomediaManager.resolveDestinationFile(destDir, src).absolutePath)

            // Same name, different size -> generate unique suffixed filename
            val differentSrc = File(srcDir, "photo.jpg").apply { writeText("123456789") }
            assertEquals("photo_1.jpg", NomediaManager.resolveDestinationFile(destDir, differentSrc).name)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
