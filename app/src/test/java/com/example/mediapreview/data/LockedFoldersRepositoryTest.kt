package com.example.mediapreview.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

class LockedFoldersRepositoryTest {

    @Test
    fun lockFolder_hashesWithRandomSaltAndVerifiesPassword() {
        val prefs = InMemorySharedPreferences()
        val repo = LockedFoldersRepository(prefs)

        repo.lockFolder("Private", "secret123", folderPath = "/storage/Private", itemCount = 5)
        val firstHash = prefs.getString("Private", null)!!

        assertTrue(firstHash.startsWith("pbkdf2:"))
        assertTrue(repo.isLocked("Private"))
        assertFalse(repo.isBiometricOnly("Private"))
        assertEquals("/storage/Private", repo.getFolderPath("Private"))
        assertEquals(5, repo.getItemCount("Private"))
        assertTrue(repo.verifyPassword("Private", "secret123"))
        assertFalse(repo.verifyPassword("Private", "wrong"))

        // Re-locking with the same password produces a different salted hash
        repo.lockFolder("Private", "secret123")
        val secondHash = prefs.getString("Private", null)!!
        assertNotEquals(firstHash, secondHash)
        assertTrue(repo.verifyPassword("Private", "secret123"))
    }

    @Test
    fun verifyPassword_supportsLegacySha256Hash() {
        val prefs = InMemorySharedPreferences()
        val legacyDigest = MessageDigest.getInstance("SHA-256")
            .digest("Vacation:pass1234".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        prefs.edit().putString("Vacation", legacyDigest).apply()

        val repo = LockedFoldersRepository(prefs)
        assertTrue(repo.verifyPassword("Vacation", "pass1234"))
        assertFalse(repo.verifyPassword("Vacation", "wrong"))
    }

    @Test
    fun changePassword_clearsBiometricOnlyFlag() {
        val prefs = InMemorySharedPreferences()
        val repo = LockedFoldersRepository(prefs)

        repo.lockFolderBiometric("Secret", folderPath = "/storage/Secret", itemCount = 2)
        assertTrue(repo.isLocked("Secret"))
        assertTrue(repo.isBiometricOnly("Secret"))

        repo.changePassword("Secret", "newPass99")
        assertFalse(repo.isBiometricOnly("Secret"))
        assertTrue(repo.verifyPassword("Secret", "newPass99"))
    }

    @Test
    fun unlockFolder_removesAllMetadataKeys() {
        val prefs = InMemorySharedPreferences()
        val repo = LockedFoldersRepository(prefs)

        repo.lockFolder("Temp", "1234", folderPath = "/storage/Temp", itemCount = 3)
        repo.saveSecurePath("Temp", "/data/locked/Temp")
        assertEquals(setOf("Temp"), repo.getLockedFolders())

        repo.unlockFolder("Temp")
        assertFalse(repo.isLocked("Temp"))
        assertTrue(repo.getLockedFolders().isEmpty())
        assertNull(repo.getFolderPath("Temp"))
        assertNull(repo.getSecurePath("Temp"))
        assertEquals(0, repo.getItemCount("Temp"))
    }
}
