package com.example.mediapreview.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistAndMusicPrefsTest {

    @Test
    fun playlistRepository_createRenameAddRemoveDelete_works() {
        val repo = PlaylistRepository(InMemorySharedPreferences())
        repo.createPlaylist("Chill")
        repo.addToPlaylist("Chill", setOf(1L, 2L))

        assertTrue(repo.renamePlaylist("Chill", "Lo-Fi"))
        assertFalse(repo.renamePlaylist("Lo-Fi", "Lo-Fi"))

        val pl = repo.getPlaylist("Lo-Fi")!!
        assertEquals(setOf(1L, 2L), pl.songIds.toSet())

        repo.removeFromPlaylist("Lo-Fi", 1L)
        assertEquals(listOf(2L), repo.getPlaylist("Lo-Fi")!!.songIds)

        repo.deletePlaylist("Lo-Fi")
        assertTrue(repo.getAllPlaylists().isEmpty())
    }

    @Test
    fun musicPreferences_persistsPlaybackStateAndSortOrder() {
        val prefs = MusicPreferences(InMemorySharedPreferences())
        assertEquals(-1L, prefs.getLastSongId())
        assertEquals(MusicSortOrder.RECENT, prefs.getSortOrder())

        prefs.savePlaybackState(42L, 95_000L)
        prefs.setSortOrder(MusicSortOrder.DURATION)

        assertEquals(42L, prefs.getLastSongId())
        assertEquals(95_000L, prefs.getLastPositionMs())
        assertEquals(MusicSortOrder.DURATION, prefs.getSortOrder())
    }
}
