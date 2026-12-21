package com.example.mediapreview.data

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class LockedFoldersRepository internal constructor(
    private val prefs: SharedPreferences,
) {
    constructor(context: Context) : this(
        context.getSharedPreferences("locked_folders", Context.MODE_PRIVATE)
    )

    /** Returns names of all locked folders (excludes internal path/count/securePath/biometric storage keys). */
    fun getLockedFolders(): Set<String> =
        prefs.all.keys
            .filter { key ->
                !key.endsWith(PATH_SUFFIX) &&
                !key.endsWith(COUNT_SUFFIX) &&
                !key.endsWith(SECURE_PATH_SUFFIX) &&
                !key.endsWith(BIOMETRIC_SUFFIX)
            }
            .toSet()

    fun isLocked(folderName: String): Boolean = prefs.contains(folderName)

    /**
     * Lock a folder: save salted PBKDF2 password hash, the real filesystem path, and item count
     * (so we can still display the folder card after files are hidden from MediaStore).
     */
    fun lockFolder(
        folderName: String,
        password: String,
        folderPath: String? = null,
        itemCount: Int = 0,
    ) {
        prefs.edit()
            .putString(folderName, hashPbkdf2(password))
            .remove(folderName + BIOMETRIC_SUFFIX)
            .also { ed ->
                if (folderPath != null) ed.putString(folderName + PATH_SUFFIX, folderPath)
                ed.putInt(folderName + COUNT_SUFFIX, itemCount)
            }
            .apply()
    }

    /** Returns the stored filesystem path for the folder, if any. */
    fun getFolderPath(folderName: String): String? =
        prefs.getString(folderName + PATH_SUFFIX, null)

    /** Returns the item count stored when the folder was locked. */
    fun getItemCount(folderName: String): Int =
        prefs.getInt(folderName + COUNT_SUFFIX, 0)

    /**
     * Saves the path inside app-private external storage where the locked files
     * physically reside (Android/data/<package>/files/locked/<folder>/).
     * Other apps cannot access this directory on Android 11+ (scoped storage).
     */
    fun saveSecurePath(folderName: String, securePath: String) {
        prefs.edit().putString(folderName + SECURE_PATH_SUFFIX, securePath).apply()
    }

    /**
     * Returns the secure storage path where a locked folder's files have been
     * moved to, or null if the folder was locked before the move-to-secure-storage
     * feature was added (legacy entry — files may still be at [getFolderPath]).
     */
    fun getSecurePath(folderName: String): String? =
        prefs.getString(folderName + SECURE_PATH_SUFFIX, null)

    /**
     * Lock a folder using biometric-only authentication.
     * An internal random UUID is used as the password (user never sees it).
     * The folder is flagged as biometric-only so the UI can skip the password field.
     */
    fun lockFolderBiometric(
        folderName: String,
        folderPath: String? = null,
        itemCount: Int = 0,
    ) {
        val internalPassword = java.util.UUID.randomUUID().toString()
        prefs.edit()
            .putString(folderName, hashPbkdf2(internalPassword))
            .putBoolean(folderName + BIOMETRIC_SUFFIX, true)
            .also { ed ->
                if (folderPath != null) ed.putString(folderName + PATH_SUFFIX, folderPath)
                ed.putInt(folderName + COUNT_SUFFIX, itemCount)
            }
            .apply()
    }

    /** Returns true if this folder was locked with biometrics only (no user-known password). */
    fun isBiometricOnly(folderName: String): Boolean =
        prefs.getBoolean(folderName + BIOMETRIC_SUFFIX, false)

    /** Change password without unlocking the folder (and clear biometric-only flag if set). */
    fun changePassword(folderName: String, newPassword: String) {
        prefs.edit()
            .putString(folderName, hashPbkdf2(newPassword))
            .remove(folderName + BIOMETRIC_SUFFIX)
            .apply()
    }

    fun verifyPassword(folderName: String, password: String): Boolean {
        val stored = prefs.getString(folderName, null) ?: return false
        return if (stored.startsWith(PBKDF2_PREFIX)) {
            verifyPbkdf2(password, stored)
        } else {
            // Backward compatibility with legacy SHA-256 hashes
            MessageDigest.isEqual(
                stored.toByteArray(Charsets.UTF_8),
                legacySha256(folderName, password).toByteArray(Charsets.UTF_8)
            )
        }
    }

    fun unlockFolder(folderName: String) {
        prefs.edit()
            .remove(folderName)
            .remove(folderName + PATH_SUFFIX)
            .remove(folderName + COUNT_SUFFIX)
            .remove(folderName + SECURE_PATH_SUFFIX)
            .remove(folderName + BIOMETRIC_SUFFIX)
            .apply()
    }

    private fun hashPbkdf2(password: String): String {
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val derived = derivePbkdf2(password, salt, PBKDF2_ITERATIONS)
        return "$PBKDF2_PREFIX$PBKDF2_ITERATIONS:${salt.toHex()}:${derived.toHex()}"
    }

    private fun verifyPbkdf2(password: String, stored: String): Boolean {
        val parts = stored.removePrefix(PBKDF2_PREFIX).split(':')
        val iterations: Int
        val saltHex: String
        val hashHex: String
        when (parts.size) {
            // Legacy format: pbkdf2:<salt>:<hash>
            2 -> {
                iterations = LEGACY_PBKDF2_ITERATIONS
                saltHex = parts[0]
                hashHex = parts[1]
            }
            // Current format: pbkdf2:<iterations>:<salt>:<hash>
            3 -> {
                iterations = parts[0].toIntOrNull()?.takeIf { it > 0 } ?: return false
                saltHex = parts[1]
                hashHex = parts[2]
            }
            else -> return false
        }
        val salt = saltHex.hexToBytes() ?: return false
        val expected = hashHex.hexToBytes() ?: return false
        val actual = derivePbkdf2(password, salt, iterations)
        return MessageDigest.isEqual(actual, expected)
    }

    private fun derivePbkdf2(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_LENGTH_BITS)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec)
            .encoded
    }

    private fun legacySha256(folderName: String, password: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest("$folderName:$password".toByteArray(Charsets.UTF_8))
        return bytes.toHex()
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.hexToBytes(): ByteArray? {
        if (length % 2 != 0) return null
        return try {
            ByteArray(length / 2) { i ->
                substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        } catch (_: NumberFormatException) {
            null
        }
    }

    companion object {
        private const val PATH_SUFFIX        = "\u0000path"
        private const val COUNT_SUFFIX       = "\u0000count"
        /** Path inside Android/data/<package>/files/locked/ where files were moved. */
        private const val SECURE_PATH_SUFFIX = "\u0000securePath"
        /** Flag indicating the folder was locked with biometric-only (no user-known password). */
        private const val BIOMETRIC_SUFFIX   = "\u0000biometric"

        private const val PBKDF2_PREFIX            = "pbkdf2:"
        private const val LEGACY_PBKDF2_ITERATIONS = 10_000
        private const val PBKDF2_ITERATIONS        = 120_000
        private const val SALT_BYTES        = 16
        private const val KEY_LENGTH_BITS   = 256
    }
}
