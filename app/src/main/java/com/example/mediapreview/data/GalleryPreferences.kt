package com.example.mediapreview.data

import android.content.Context
import android.content.SharedPreferences
import com.example.mediapreview.ui.gallery.DisplayMode
import com.example.mediapreview.ui.gallery.MediaTypeFilter

enum class AlbumSortOrder { NAME, COUNT, RECENT }

class GalleryPreferences internal constructor(
    private val prefs: SharedPreferences,
) {
    constructor(context: Context) : this(
        context.getSharedPreferences("gallery_prefs", Context.MODE_PRIVATE)
    )

    fun getDisplayMode(): DisplayMode {
        val raw = prefs.getString(KEY_DISPLAY_MODE, DisplayMode.FLAT.name) ?: DisplayMode.FLAT.name
        return runCatching { DisplayMode.valueOf(raw) }.getOrDefault(DisplayMode.FLAT)
    }

    fun setDisplayMode(mode: DisplayMode) {
        prefs.edit().putString(KEY_DISPLAY_MODE, mode.name).apply()
    }

    fun getMediaFilter(): MediaTypeFilter {
        val raw = prefs.getString(KEY_MEDIA_FILTER, MediaTypeFilter.ALL.name) ?: MediaTypeFilter.ALL.name
        return runCatching { MediaTypeFilter.valueOf(raw) }.getOrDefault(MediaTypeFilter.ALL)
    }

    fun setMediaFilter(filter: MediaTypeFilter) {
        prefs.edit().putString(KEY_MEDIA_FILTER, filter.name).apply()
    }

    fun getGridColumns(): Int =
        prefs.getInt(KEY_GRID_COLUMNS, DEFAULT_GRID_COLUMNS).coerceIn(MIN_GRID_COLUMNS, MAX_GRID_COLUMNS)

    fun setGridColumns(columns: Int) {
        prefs.edit().putInt(KEY_GRID_COLUMNS, columns.coerceIn(MIN_GRID_COLUMNS, MAX_GRID_COLUMNS)).apply()
    }

    fun getAlbumSortOrder(): AlbumSortOrder {
        val raw = prefs.getString(KEY_ALBUM_SORT, AlbumSortOrder.NAME.name) ?: AlbumSortOrder.NAME.name
        return runCatching { AlbumSortOrder.valueOf(raw) }.getOrDefault(AlbumSortOrder.NAME)
    }

    fun setAlbumSortOrder(order: AlbumSortOrder) {
        prefs.edit().putString(KEY_ALBUM_SORT, order.name).apply()
    }

    fun getAutoPlayVideo(): Boolean = prefs.getBoolean(KEY_AUTO_PLAY_VIDEO, true)

    fun setAutoPlayVideo(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_PLAY_VIDEO, enabled).apply()
    }

    fun getMuteVideoByDefault(): Boolean = prefs.getBoolean(KEY_MUTE_VIDEO_DEFAULT, false)

    fun setMuteVideoByDefault(muted: Boolean) {
        prefs.edit().putBoolean(KEY_MUTE_VIDEO_DEFAULT, muted).apply()
    }

    companion object {
        const val MIN_GRID_COLUMNS = 2
        const val MAX_GRID_COLUMNS = 6
        const val DEFAULT_GRID_COLUMNS = 4

        private const val KEY_DISPLAY_MODE = "display_mode"
        private const val KEY_MEDIA_FILTER = "media_filter"
        private const val KEY_GRID_COLUMNS = "grid_columns"
        private const val KEY_ALBUM_SORT = "album_sort"
        private const val KEY_AUTO_PLAY_VIDEO = "auto_play_video"
        private const val KEY_MUTE_VIDEO_DEFAULT = "mute_video_default"
    }
}
