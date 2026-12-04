package com.example.mediapreview.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomAlbumsRepositoryTest {

    @Test
    fun createAddRemoveDeleteAlbum_updatesAlbumState() {
        val repo = CustomAlbumsRepository(InMemorySharedPreferences())

        repo.createAlbum("Travel")
        repo.createAlbum("Family")
        repo.addToAlbum("Travel", setOf(10L, 20L, 30L))

        val albums = repo.getAllAlbums()
        assertEquals(listOf("Family", "Travel"), albums.map { it.name })
        assertEquals(setOf(10L, 20L, 30L), albums.first { it.name == "Travel" }.itemIds.toSet())

        repo.removeFromAlbum("Travel", 20L)
        val afterRemove = repo.getAllAlbums().first { it.name == "Travel" }.itemIds.toSet()
        assertEquals(setOf(10L, 30L), afterRemove)

        repo.setAlbumCover("Travel", 30L)
        assertEquals(30L, repo.getAlbumCover("Travel"))

        assertTrue(repo.renameAlbum("Travel", "Trips"))
        assertEquals(30L, repo.getAlbumCover("Trips"))
        assertEquals(setOf(10L, 30L), repo.getAllAlbums().first { it.name == "Trips" }.itemIds.toSet())

        repo.removeItemsFromAlbum("Trips", setOf(30L))
        assertEquals(null, repo.getAlbumCover("Trips"))

        repo.deleteAlbum("Trips")
        assertEquals(listOf("Family"), repo.getAllAlbums().map { it.name })
        assertTrue(repo.getAllAlbums().first().itemIds.isEmpty())
    }
}
