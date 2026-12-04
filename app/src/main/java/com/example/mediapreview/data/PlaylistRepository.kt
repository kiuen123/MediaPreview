package com.example.mediapreview.data

import android.content.Context
import android.content.SharedPreferences

data class PlaylistInfo(val name: String, val songIds: List<Long>)

class PlaylistRepository internal constructor(
    private val prefs: SharedPreferences,
) {
    constructor(context: Context) : this(
        context.getSharedPreferences("playlists", Context.MODE_PRIVATE)
    )

    private val NAMES_KEY = "playlist_names"

    fun getAllPlaylists(): List<PlaylistInfo> {
        val names = prefs.getStringSet(NAMES_KEY, emptySet()) ?: emptySet()
        return names.sorted().map { name -> PlaylistInfo(name, getSongIds(name).toList()) }
    }

    fun getPlaylist(name: String): PlaylistInfo? {
        val names = prefs.getStringSet(NAMES_KEY, emptySet()) ?: emptySet()
        return if (name in names) PlaylistInfo(name, getSongIds(name).toList()) else null
    }

    private fun getSongIds(name: String): Set<Long> =
        prefs.getStringSet("pl_$name", emptySet())
            ?.mapNotNull { it.toLongOrNull() }?.toSet() ?: emptySet()

    fun createPlaylist(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val names = (prefs.getStringSet(NAMES_KEY, emptySet()) ?: emptySet()).toMutableSet()
        if (names.add(trimmed)) prefs.edit().putStringSet(NAMES_KEY, names).apply()
    }

    fun renamePlaylist(oldName: String, newName: String): Boolean {
        val trimmed = newName.trim()
        if (trimmed.isEmpty() || trimmed == oldName) return false
        val names = (prefs.getStringSet(NAMES_KEY, emptySet()) ?: emptySet()).toMutableSet()
        if (oldName !in names || trimmed in names) return false
        val ids = getSongIds(oldName)
        names.remove(oldName)
        names.add(trimmed)
        prefs.edit()
            .putStringSet(NAMES_KEY, names)
            .putStringSet("pl_$trimmed", ids.map { it.toString() }.toSet())
            .remove("pl_$oldName")
            .apply()
        return true
    }

    fun deletePlaylist(name: String) {
        val names = (prefs.getStringSet(NAMES_KEY, emptySet()) ?: emptySet()).toMutableSet()
        names.remove(name)
        prefs.edit().putStringSet(NAMES_KEY, names).remove("pl_$name").apply()
    }

    fun addToPlaylist(name: String, ids: Set<Long>) {
        val current = getSongIds(name).toMutableSet()
        current.addAll(ids)
        saveIds(name, current)
    }

    fun removeFromPlaylist(name: String, id: Long) {
        val current = getSongIds(name).toMutableSet()
        current.remove(id)
        saveIds(name, current)
    }

    private fun saveIds(name: String, ids: Set<Long>) {
        prefs.edit().putStringSet("pl_$name", ids.map { it.toString() }.toSet()).apply()
    }
}
