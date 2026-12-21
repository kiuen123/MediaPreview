package com.example.mediapreview.data

import android.content.Context
import android.os.Environment
import java.io.File
import java.security.MessageDigest

/**
 * Centralizes locked-folder ("vault") storage paths and migrates legacy files
 * from `Android/data/<pkg>/files/locked/` to public hidden `/Pictures/.MediaPreviewVault/`.
 *
 * Keeping locked files in `/Pictures/.MediaPreviewVault/` with `.nomedia` files
 * ensures files are NOT deleted by Android if the user uninstalls or clears app data,
 * while still hiding them from MediaStore and standard gallery apps.
 */
object VaultStorage {

    private const val VAULT_DIR_NAME = ".MediaPreviewVault"
    private const val LEGACY_DIR_NAME = "locked"

    fun vaultRootDir(): File =
        File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            VAULT_DIR_NAME,
        )

    fun legacyVaultRootDir(context: Context): File? =
        context.getExternalFilesDir(LEGACY_DIR_NAME)

    /** Legacy ASCII-only sanitization retained for backward compatibility with older vault dirs. */
    fun sanitizeFolderName(name: String): String {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return "folder"
        return trimmed.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").ifBlank { "folder" }.take(64)
    }

    /**
     * Collision-free vault directory name: combines the sanitized slug with an 8-hex-char
     * SHA-256 suffix of the trimmed original name so distinct Vietnamese/Unicode folder names
     * (e.g. "Cá" vs "Cỏ") never map to the same directory.
     */
    fun vaultDirName(name: String): String {
        val trimmed = name.trim().ifEmpty { "folder" }
        val slug = sanitizeFolderName(trimmed).take(55).ifBlank { "folder" }
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(trimmed.toByteArray(Charsets.UTF_8))
            .take(4)
            .joinToString("") { "%02x".format(it) }
        return "${slug}_$hash"
    }

    fun ensureNomedia(dir: File) {
        try {
            if (!dir.exists()) dir.mkdirs()
            val nomedia = File(dir, ".nomedia")
            if (!nomedia.exists()) nomedia.createNewFile()
        } catch (_: Exception) {
            // Best-effort
        }
    }

    private fun hasRealFiles(dir: File?): Boolean =
        dir?.listFiles()?.any { it.isFile && it.name != ".nomedia" } == true

    /**
     * Returns the vault directory for [folderName].
     * Prefers the collision-free hashed directory, falling back to legacy sanitized names
     * when older locked folders still store files there.
     */
    fun getSecureDir(context: Context, folderName: String): File {
        val hashed = vaultDirName(folderName)
        val legacyName = sanitizeFolderName(folderName)
        val publicRoot = vaultRootDir()
        val legacyRoot = legacyVaultRootDir(context)

        val publicHashed = File(publicRoot, hashed)
        val publicLegacy = File(publicRoot, legacyName)
        val legacyHashed = legacyRoot?.let { File(it, hashed) }
        val legacyOld = legacyRoot?.let { File(it, legacyName) }

        if (Environment.isExternalStorageManager()) {
            return when {
                hasRealFiles(publicHashed) -> publicHashed
                hasRealFiles(publicLegacy) -> publicLegacy
                legacyHashed != null && hasRealFiles(legacyHashed) -> legacyHashed
                legacyOld != null && hasRealFiles(legacyOld) -> legacyOld
                else -> publicHashed
            }
        }
        return when {
            legacyHashed != null && hasRealFiles(legacyHashed) -> legacyHashed
            legacyOld != null && hasRealFiles(legacyOld) -> legacyOld
            legacyHashed != null -> legacyHashed
            else -> publicHashed
        }
    }

    /**
     * Returns the collision-free destination directory when locking a folder.
     */
    fun getTargetSecureDir(context: Context, folderName: String): File {
        val dirName = vaultDirName(folderName)
        return if (Environment.isExternalStorageManager()) {
            val root = vaultRootDir()
            ensureNomedia(root)
            File(root, dirName).also { ensureNomedia(it) }
        } else {
            val root = legacyVaultRootDir(context) ?: File(context.filesDir, LEGACY_DIR_NAME)
            ensureNomedia(root)
            File(root, dirName).also { ensureNomedia(it) }
        }
    }

    /** Path-traversal guard accepting files in either the public vault or legacy locked dir. */
    fun isInAnyVault(context: Context, file: File): Boolean {
        val canonical = try {
            file.canonicalPath
        } catch (_: Exception) {
            return false
        }
        val roots = listOfNotNull(
            vaultRootDir(),
            legacyVaultRootDir(context),
        )
        return roots.any { root ->
            try {
                val rootPath = root.canonicalPath
                canonical == rootPath || canonical.startsWith(rootPath + File.separator)
            } catch (_: Exception) {
                false
            }
        }
    }

    /**
     * Returns the set of legacy sanitized folder names that collide across two or more
     * distinct locked folder names (e.g. "Cá" and "Cỏ" both sanitize to "C_").
     * Colliding legacy folders must NOT be auto-migrated blindly to avoid mixing files.
     */
    internal fun findCollidingLegacySlugs(folderNames: Collection<String>): Set<String> =
        folderNames
            .distinct()
            .groupingBy { sanitizeFolderName(it) }
            .eachCount()
            .filterValues { it > 1 }
            .keys

    /**
     * Migrates files from legacy `Android/data/<pkg>/files/locked/<folder>/` to
     * `/Pictures/.MediaPreviewVault/<folder>_<hash>/` when `MANAGE_EXTERNAL_STORAGE` is granted.
     * Source files are only deleted after verifying destination size matches source size.
     */
    fun migrateLegacyVaultIfNeeded(
        context: Context,
        lockedFoldersRepo: LockedFoldersRepository,
    ) {
        if (!Environment.isExternalStorageManager()) return
        val legacyRoot = legacyVaultRootDir(context) ?: return
        if (!legacyRoot.exists()) return

        val publicRoot = vaultRootDir()
        ensureNomedia(publicRoot)

        val lockedFolders = lockedFoldersRepo.getLockedFolders()
        val collidingSlugs = findCollidingLegacySlugs(lockedFolders)

        lockedFolders.forEach { folderName ->
            val sanitized = sanitizeFolderName(folderName)
            val hashed = vaultDirName(folderName)
            val candidates = buildList {
                add(File(legacyRoot, hashed))
                // Skip ambiguous legacy slug directories when multiple folder names collide on it
                if (sanitized !in collidingSlugs) {
                    add(File(legacyRoot, sanitized))
                }
            }
            val sourceDirs = candidates
                .distinctBy { it.absolutePath }
                .filter { it.exists() && it.isDirectory }
            if (sourceDirs.isEmpty()) return@forEach

            val targetDir = File(publicRoot, hashed)
            ensureNomedia(targetDir)

            sourceDirs.forEach { legacyDir ->
                val files = legacyDir.listFiles()?.filter { it.isFile && it.name != ".nomedia" } ?: emptyList()
                files.forEach { src ->
                    val dst = File(targetDir, src.name)
                    try {
                        if (!dst.exists() || dst.length() != src.length()) {
                            src.copyTo(dst, overwrite = true)
                        }
                        if (dst.exists() && dst.length() == src.length()) {
                            src.delete()
                        }
                    } catch (_: Exception) {
                        // Keep source intact if copy failed
                    }
                }

                val remaining = legacyDir.listFiles()?.filter { it.isFile && it.name != ".nomedia" } ?: emptyList()
                if (remaining.isEmpty()) {
                    legacyDir.listFiles()?.forEach { if (it.name == ".nomedia") it.delete() }
                    legacyDir.delete()
                    lockedFoldersRepo.saveSecurePath(folderName, targetDir.absolutePath)
                }
            }
        }
    }

    /** Deterministic negative 64-bit FNV-1a ID so filesystem items never collide with MediaStore IDs. */
    fun stableNegativeId(path: String): Long {
        var hash = -3750763034362895579L // 0xcbf29ce484222325UL.toLong()
        val prime = 1099511628211L
        for (i in path.indices) {
            hash = hash xor path[i].code.toLong()
            hash *= prime
        }
        return if (hash >= 0L) -(hash + 1L) else hash
    }
}
