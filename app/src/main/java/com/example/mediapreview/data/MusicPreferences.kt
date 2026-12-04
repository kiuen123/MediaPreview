package com.example.mediapreview.data

import android.content.Context
import android.content.SharedPreferences

enum class MusicSortOrder { RECENT, TITLE, DURATION }

class MusicPreferences internal constructor(
    private val prefs: SharedPreferences,
) {
    constructor(context: Context) : this(
        context.getSharedPreferences("music_prefs", Context.MODE_PRIVATE)
    )

    fun getLastSongId(): Long = prefs.getLong(KEY_LAST_SONG_ID, -1L)

    fun getLastPositionMs(): Long = prefs.getLong(KEY_LAST_POSITION_MS, 0L)

    fun savePlaybackState(songId: Long, positionMs: Long) {
        prefs.edit()
            .putLong(KEY_LAST_SONG_ID, songId)
            .putLong(KEY_LAST_POSITION_MS, positionMs.coerceAtLeast(0L))
            .apply()
    }

    fun getSortOrder(): MusicSortOrder {
        val raw = prefs.getString(KEY_SORT_ORDER, MusicSortOrder.RECENT.name) ?: MusicSortOrder.RECENT.name
        return runCatching { MusicSortOrder.valueOf(raw) }.getOrDefault(MusicSortOrder.RECENT)
    }

    fun setSortOrder(order: MusicSortOrder) {
        prefs.edit().putString(KEY_SORT_ORDER, order.name).apply()
    }

    companion object {
        private const val KEY_LAST_SONG_ID = "last_song_id"
        private const val KEY_LAST_POSITION_MS = "last_position_ms"
        private const val KEY_SORT_ORDER = "sort_order"
    }
}
