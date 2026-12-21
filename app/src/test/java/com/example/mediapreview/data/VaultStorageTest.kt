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
    fun vaultDirName_avoidsCollisionsForVietnameseFolderNames() {
        val ca1 = VaultStorage.vaultDirName("Cá")
        val ca2 = VaultStorage.vaultDirName("Cỏ")
        val bo1 = VaultStorage.vaultDirName("Bố")
        val bo2 = VaultStorage.vaultDirName("Bồ")

        assertNotEquals(ca1, ca2)
        assertNotEquals(bo1, bo2)
        assertEquals(ca1, VaultStorage.vaultDirName("  Cá  "))
        assertTrue(VaultStorage.vaultDirName("a".repeat(100)).length <= 64)
    }

    @Test
    fun findCollidingLegacySlugs_flagsOnlyAmbiguousFolderNames() {
        val colliding = VaultStorage.findCollidingLegacySlugs(listOf("Cá", "Cỏ", "Secret"))
        assertEquals(setOf("C_"), colliding)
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
