package com.example.mediapreview.data

import android.net.Uri

data class GalleryItem(
    val id: Long,
    val uri: Uri,
    val name: String,
    val dateAdded: Long,        // seconds since epoch
    val mimeType: String,
    val duration: Long = 0L,
    val folderName: String = "",
    val dateTaken: Long = 0L,   // milliseconds since epoch (0 = unknown)
    val fileSize: Long = 0L,    // bytes
    val width: Int = 0,
    val height: Int = 0,
    val bucketId: Long = 0L,
    val relativePath: String = "",
    val dateExpires: Long = 0L, // seconds since epoch (for trashed items)
    val filePath: String = "",
) {
    val isVideo: Boolean get() = mimeType.startsWith("video/")

    /** Best available timestamp in milliseconds for sorting/grouping. */
    val effectiveTimeMs: Long get() = if (dateTaken > 0) dateTaken else dateAdded * 1000L

    val hasResolution: Boolean get() = width > 0 && height > 0
    val resolution: String get() = "$width × $height"

    /** Disambiguated folder key using bucketId when available, falling back to folderName. */
    val folderKey: String
        get() = if (bucketId != 0L) "$bucketId:${folderName.ifBlank { "Khác" }}"
        else folderName.ifBlank { "Khác" }
}
