package com.example.mediapreview.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultStorageTest {

    @Test
    fun sanitizeFolderName_removesUnsafeCharactersAndLimitsLength() {
        assertEquals("My_Secret_2026", VaultStorage.sanitizeFolderName("My/Secret:2026"))
        assertEquals("folder", VaultStorage.sanitizeFolderName("   "))
        val longName = "a".repeat(100)
        assertEquals(64, VaultStorage.sanitizeFolderName(longName).length)
    }

    @Test
    fun stableNegativeId_isDeterministicAlwaysNegativeAndDistinct() {
        val id1 = VaultStorage.stableNegativeId("/storage/emulated/0/Pictures/.MediaPreviewVault/Secret/a.jpg")
        val id1Again = VaultStorage.stableNegativeId("/storage/emulated/0/Pictures/.MediaPreviewVault/Secret/a.jpg")
        val id2 = VaultStorage.stableNegativeId("/storage/emulated/0/Pictures/.MediaPreviewVault/Secret/b.jpg")

        assertTrue(id1 < 0L)
        assertTrue(id2 < 0L)
        assertEquals(id1, id1Again)
        assertNotEquals(id1, id2)
    }
}
