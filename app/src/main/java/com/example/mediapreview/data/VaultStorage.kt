package com.example.mediapreview.data

import android.content.Context
import android.os.Environment
import java.io.File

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

    fun sanitizeFolderName(name: String): String {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return "folder"
        return trimmed.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").ifBlank { "folder" }.take(64)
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

    /**
     * Returns the vault directory for [folderName].
     * Prefers `/Pictures/.MediaPreviewVault/<sanitized>` when MANAGE_EXTERNAL_STORAGE is held,
     * unless files still live only in the legacy `Android/data/.../locked/` directory.
     */
    fun getSecureDir(context: Context, folderName: String): File {
        val sanitized = sanitizeFolderName(folderName)
        val publicDir = File(vaultRootDir(), sanitized)
        val legacyDir = legacyVaultRootDir(context)?.let { File(it, sanitized) }

        if (Environment.isExternalStorageManager()) {
            val publicHasFiles = publicDir.listFiles()?.any { it.isFile && it.name != ".nomedia" } == true
            val legacyHasFiles = legacyDir?.listFiles()?.any { it.isFile && it.name != ".nomedia" } == true
            if (!publicHasFiles && legacyHasFiles && legacyDir != null) {
                return legacyDir
            }
            return publicDir
        }
        return legacyDir ?: publicDir
    }

    /**
     * Returns the preferred destination directory when locking a folder.
     */
    fun getTargetSecureDir(context: Context, folderName: String): File {
        val sanitized = sanitizeFolderName(folderName)
        return if (Environment.isExternalStorageManager()) {
            val root = vaultRootDir()
            ensureNomedia(root)
            File(root, sanitized).also { ensureNomedia(it) }
        } else {
            val root = legacyVaultRootDir(context) ?: File(context.filesDir, LEGACY_DIR_NAME)
            ensureNomedia(root)
            File(root, sanitized).also { ensureNomedia(it) }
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
     * Migrates files from legacy `Android/data/<pkg>/files/locked/<folder>/` to
     * `/Pictures/.MediaPreviewVault/<folder>/` when `MANAGE_EXTERNAL_STORAGE` is granted.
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

        lockedFoldersRepo.getLockedFolders().forEach { folderName ->
            val sanitized = sanitizeFolderName(folderName)
            val legacyDir = File(legacyRoot, sanitized)
            if (!legacyDir.exists() || !legacyDir.isDirectory) return@forEach

            val targetDir = File(publicRoot, sanitized)
            ensureNomedia(targetDir)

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

            // Update stored secure path if migration moved or target dir is active
            val remaining = legacyDir.listFiles()?.filter { it.isFile && it.name != ".nomedia" } ?: emptyList()
            if (remaining.isEmpty()) {
                legacyDir.listFiles()?.forEach { if (it.name == ".nomedia") it.delete() }
                legacyDir.delete()
                lockedFoldersRepo.saveSecurePath(folderName, targetDir.absolutePath)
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
