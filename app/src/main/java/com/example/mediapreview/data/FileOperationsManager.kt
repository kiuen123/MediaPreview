package com.example.mediapreview.data

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

class FileOperationsManager(private val context: Context) {

    fun hasAllFilesAccess(): Boolean = Environment.isExternalStorageManager()

    suspend fun renameFile(item: GalleryItem, newBaseName: String): Boolean = withContext(Dispatchers.IO) {
        val cleanBase = newBaseName.trim().replace(Regex("[/\\\\:*?\"<>|]"), "_")
        if (cleanBase.isEmpty()) return@withContext false

        val oldExt = item.name.substringAfterLast('.', "")
        val newFullName = if (oldExt.isNotBlank() && !cleanBase.endsWith(".$oldExt", ignoreCase = true)) {
            "$cleanBase.$oldExt"
        } else {
            cleanBase
        }

        val srcFile = item.filePath.takeIf { it.isNotBlank() }?.let { File(it) }
        if (srcFile != null && srcFile.exists() && (hasAllFilesAccess() || VaultStorage.isInAnyVault(context, srcFile))) {
            val destFile = File(srcFile.parentFile, newFullName)
            if (destFile.exists() && destFile.absolutePath != srcFile.absolutePath) {
                return@withContext false
            }
            val renamed = srcFile.renameTo(destFile)
            if (renamed) {
                if (!VaultStorage.isInAnyVault(context, destFile)) {
                    scanPathsAndWait(listOf(srcFile.absolutePath, destFile.absolutePath))
                }
                return@withContext true
            }
        }

        // Fallback via ContentResolver DISPLAY_NAME update for MediaStore items
        if (item.id > 0L) {
            return@withContext try {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, newFullName)
                }
                context.contentResolver.update(item.uri, values, null, null) > 0
            } catch (_: Exception) {
                false
            }
        }
        false
    }

    suspend fun batchRenameFiles(items: List<GalleryItem>, prefix: String): Int = withContext(Dispatchers.IO) {
        val cleanPrefix = prefix.trim().replace(Regex("[/\\\\:*?\"<>|]"), "_")
        if (cleanPrefix.isEmpty()) return@withContext 0
        var count = 0
        items.forEachIndexed { idx, item ->
            val numbered = "%s_%03d".format(cleanPrefix, idx + 1)
            if (renameFile(item, numbered)) count++
        }
        count
    }

    suspend fun moveOrCopyFiles(
        items: List<GalleryItem>,
        destFolderPath: String,
        copy: Boolean,
    ): Int = withContext(Dispatchers.IO) {
        val destDir = File(destFolderPath)
        if (!destDir.exists()) destDir.mkdirs()
        if (!destDir.exists() || !destDir.isDirectory) return@withContext 0

        val pathsToScan = mutableListOf<String>()
        var successCount = 0

        items.forEach { item ->
            try {
                val srcFile = item.filePath.takeIf { it.isNotBlank() }?.let { File(it) }
                val baseName = srcFile?.name ?: item.name.ifBlank { "media_${item.id}" }
                val targetFile = uniqueDestinationFile(destDir, baseName)

                if (srcFile != null && srcFile.exists() && hasAllFilesAccess()) {
                    if (srcFile.parentFile?.absolutePath == destDir.absolutePath && !copy) {
                        return@forEach
                    }
                    srcFile.copyTo(targetFile, overwrite = false)
                    if (targetFile.exists() && targetFile.length() == srcFile.length()) {
                        if (!copy) {
                            srcFile.delete()
                            pathsToScan += srcFile.absolutePath
                        }
                        pathsToScan += targetFile.absolutePath
                        successCount++
                    }
                } else {
                    // Stream copy fallback using ContentResolver
                    context.contentResolver.openInputStream(item.uri)?.use { input ->
                        targetFile.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                    if (targetFile.exists() && targetFile.length() > 0L) {
                        pathsToScan += targetFile.absolutePath
                        successCount++
                    }
                }
            } catch (_: Exception) {
                // Skip failed item
            }
        }

        if (pathsToScan.isNotEmpty()) {
            scanPathsAndWait(pathsToScan)
        }
        successCount
    }

    fun getAvailableFolders(allMedia: List<GalleryItem>): List<Pair<String, String>> {
        val map = linkedMapOf<String, String>()
        allMedia.forEach { item ->
            if (item.filePath.isNotBlank()) {
                val parent = File(item.filePath).parent
                val label = item.folderName.ifBlank { File(parent ?: "").name }
                if (!parent.isNullOrBlank() && label.isNotBlank() && parent !in map.values) {
                    map[label] = parent
                }
            }
        }
        val pictures = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
        if (pictures != null && pictures.absolutePath !in map.values) {
            map["Pictures"] = pictures.absolutePath
        }
        return map.entries.map { it.key to it.value }.sortedBy { it.first.lowercase() }
    }

    private fun uniqueDestinationFile(dir: File, fileName: String): File {
        var candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val base = fileName.substringBeforeLast('.', fileName)
        val ext = fileName.substringAfterLast('.', "")
        var counter = 1
        while (candidate.exists()) {
            val name = if (ext.isNotBlank() && fileName.contains('.')) "${base}_$counter.$ext" else "${base}_$counter"
            candidate = File(dir, name)
            counter++
        }
        return candidate
    }

    private suspend fun scanPathsAndWait(paths: List<String>) {
        val unique = paths.distinct()
        if (unique.isEmpty()) return
        val remaining = AtomicInteger(unique.size)
        suspendCancellableCoroutine { cont ->
            MediaScannerConnection.scanFile(context, unique.toTypedArray(), null) { _, _ ->
                if (remaining.decrementAndGet() <= 0 && cont.isActive) {
                    cont.resume(Unit)
                }
            }
        }
    }
}
