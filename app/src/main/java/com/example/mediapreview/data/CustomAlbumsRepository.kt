package com.example.mediapreview.data

import android.content.Context
import android.content.SharedPreferences

data class CustomAlbumInfo(
    val name: String,
    val itemIds: List<Long>,
    val coverItemId: Long? = null,
)

class CustomAlbumsRepository internal constructor(
    private val prefs: SharedPreferences,
) {
    constructor(context: Context) : this(
        context.getSharedPreferences("custom_albums", Context.MODE_PRIVATE)
    )

    private val NAMES_KEY = "album_names"

    fun getAllAlbums(): List<CustomAlbumInfo> {
        val names = prefs.getStringSet(NAMES_KEY, emptySet()) ?: emptySet()
        return names.sorted().map { name ->
            CustomAlbumInfo(
                name = name,
                itemIds = getItemIds(name).toList(),
                coverItemId = getAlbumCover(name),
            )
        }
    }

    private fun getItemIds(name: String): Set<Long> =
        prefs.getStringSet("ca_$name", emptySet())
            ?.mapNotNull { it.toLongOrNull() }?.toSet() ?: emptySet()

    fun getAlbumCover(albumName: String): Long? {
        val key = "cover_$albumName"
        return if (prefs.contains(key)) prefs.getLong(key, 0L) else null
    }

    fun setAlbumCover(albumName: String, itemId: Long?) {
        val ed = prefs.edit()
        if (itemId == null) ed.remove("cover_$albumName")
        else ed.putLong("cover_$albumName", itemId)
        ed.apply()
    }

    fun createAlbum(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val names = (prefs.getStringSet(NAMES_KEY, emptySet()) ?: emptySet()).toMutableSet()
        if (names.add(trimmed)) prefs.edit().putStringSet(NAMES_KEY, names).apply()
    }

    fun renameAlbum(oldName: String, newName: String): Boolean {
        val trimmed = newName.trim()
        if (trimmed.isEmpty() || trimmed == oldName) return false
        val names = (prefs.getStringSet(NAMES_KEY, emptySet()) ?: emptySet()).toMutableSet()
        if (oldName !in names || trimmed in names) return false
        val ids = getItemIds(oldName)
        val cover = getAlbumCover(oldName)
        names.remove(oldName)
        names.add(trimmed)
        prefs.edit()
            .putStringSet(NAMES_KEY, names)
            .putStringSet("ca_$trimmed", ids.map { it.toString() }.toSet())
            .remove("ca_$oldName")
            .also { ed ->
                if (cover != null) ed.putLong("cover_$trimmed", cover)
                ed.remove("cover_$oldName")
            }
            .apply()
        return true
    }

    fun deleteAlbum(name: String) {
        val names = (prefs.getStringSet(NAMES_KEY, emptySet()) ?: emptySet()).toMutableSet()
        names.remove(name)
        prefs.edit()
            .putStringSet(NAMES_KEY, names)
            .remove("ca_$name")
            .remove("cover_$name")
            .apply()
    }

    fun addToAlbum(name: String, ids: Set<Long>) {
        val current = getItemIds(name).toMutableSet()
        current.addAll(ids)
        prefs.edit().putStringSet("ca_$name", current.map { it.toString() }.toSet()).apply()
    }

    fun removeFromAlbum(name: String, id: Long) {
        removeItemsFromAlbum(name, setOf(id))
    }

    fun removeItemsFromAlbum(name: String, ids: Set<Long>) {
        val current = getItemIds(name).toMutableSet()
        current.removeAll(ids)
        val ed = prefs.edit().putStringSet("ca_$name", current.map { it.toString() }.toSet())
        val cover = getAlbumCover(name)
        if (cover != null && cover in ids) ed.remove("cover_$name")
        ed.apply()
    }
}
