package com.example.mediapreview.ui.music

import android.app.Application
import android.content.ComponentName
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.example.mediapreview.data.MusicItem
import com.example.mediapreview.data.MusicPreferences
import com.example.mediapreview.data.MusicRepository
import com.example.mediapreview.data.MusicSortOrder
import com.example.mediapreview.data.PlaylistInfo
import com.example.mediapreview.data.PlaylistRepository
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class MusicBrowseMode { SONGS, PLAYLISTS, ARTISTS, ALBUMS, FOLDERS }

data class MusicState(
    val songs: List<MusicItem> = emptyList(),
    val isLoading: Boolean = false,
    val currentSong: MusicItem? = null,
    val isPlaying: Boolean = false,
    val searchQuery: String = "",
    val error: String? = null,
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    // Shuffle & Repeat
    val shuffleEnabled: Boolean = false,
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    // Queue
    val queue: List<MusicItem> = emptyList(),
    val currentQueueIndex: Int = -1,
    // Sleep timer
    val sleepTimerRemainingMs: Long? = null,
    val sleepAtEndOfTrack: Boolean = false,
    // Browse & Sort
    val sortOrder: MusicSortOrder = MusicSortOrder.RECENT,
    val browseMode: MusicBrowseMode = MusicBrowseMode.SONGS,
    val selectedGroup: String? = null,
    // Playlist
    val playlists: List<PlaylistInfo> = emptyList(),
    val selectedPlaylist: PlaylistInfo? = null,
    val songContextMenu: MusicItem? = null,
) {
    val showPlaylists: Boolean get() = browseMode == MusicBrowseMode.PLAYLISTS
}

class MusicViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = MusicRepository(application)
    private val playlistRepo = PlaylistRepository(application)
    private val musicPrefs = MusicPreferences(application)

    private val _state = MutableStateFlow(
        MusicState(
            playlists = loadPlaylists(),
            sortOrder = musicPrefs.getSortOrder(),
        )
    )
    val state: StateFlow<MusicState> = _state

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var activeQueue: MutableList<MusicItem> = mutableListOf()

    private var progressJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var audioDebounceJob: Job? = null

    private val audioObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            audioDebounceJob?.cancel()
            audioDebounceJob = viewModelScope.launch {
                delay(800)
                reload()
            }
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            _state.update { it.copy(isPlaying = isPlaying) }
            if (isPlaying) {
                startProgressTracking()
            } else {
                progressJob?.cancel()
                persistCurrentPosition()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val player = controller ?: return
            if (_state.value.sleepAtEndOfTrack && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                player.pause()
                _state.update { it.copy(sleepAtEndOfTrack = false, isPlaying = false) }
            }
            val index = player.currentMediaItemIndex
            val queue = activeQueue.ifEmpty { _state.value.songs }
            if (index in queue.indices) {
                val nextSong = queue[index]
                _state.update {
                    it.copy(
                        currentSong = nextSong,
                        currentQueueIndex = index,
                        durationMs = nextSong.duration.coerceAtLeast(0L),
                    )
                }
                musicPrefs.savePlaybackState(nextSong.id, player.currentPosition)
            }
            startProgressTracking()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                _state.update { it.copy(isPlaying = false, sleepAtEndOfTrack = false) }
                progressJob?.cancel()
            }
        }
    }

    init {
        application.contentResolver.registerContentObserver(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            true,
            audioObserver,
        )
        val token = SessionToken(
            application,
            ComponentName(application, MusicPlaybackService::class.java),
        )
        val future = MediaController.Builder(application, token).buildAsync()
        controllerFuture = future
        future.addListener({
            try {
                val mc = future.get()
                controller = mc
                mc.addListener(playerListener)
                _state.update {
                    it.copy(
                        isPlaying = mc.isPlaying,
                        shuffleEnabled = mc.shuffleModeEnabled,
                        repeatMode = mc.repeatMode,
                    )
                }
                if (mc.isPlaying) startProgressTracking()
            } catch (e: Exception) {
                _state.update { it.copy(error = e.message) }
            }
        }, ContextCompat.getMainExecutor(application))
    }

    private fun startProgressTracking() {
        progressJob?.cancel()
        progressJob = viewModelScope.launch {
            var tickCount = 0
            while (true) {
                delay(250)
                val player = controller ?: break
                val dur = player.duration.coerceAtLeast(0)
                val pos = player.currentPosition.coerceAtLeast(0)
                _state.update {
                    it.copy(currentPositionMs = pos, durationMs = dur)
                }
                tickCount++
                if (tickCount % 8 == 0) {
                    _state.value.currentSong?.let { song ->
                        musicPrefs.savePlaybackState(song.id, pos)
                    }
                }
            }
        }
    }

    private fun persistCurrentPosition() {
        val song = _state.value.currentSong ?: return
        val pos = controller?.currentPosition ?: _state.value.currentPositionMs
        musicPrefs.savePlaybackState(song.id, pos)
    }

    fun seekTo(positionMs: Long) {
        val player = controller
        if (player != null && player.mediaItemCount == 0) {
            prepareRestoredQueueAndSeek(positionMs, autoPlay = false)
            return
        }
        player?.seekTo(positionMs)
        _state.update { it.copy(currentPositionMs = positionMs) }
    }

    fun loadMusic() {
        if (_state.value.songs.isNotEmpty()) return
        _state.update { it.copy(isLoading = true, error = null) }
        viewModelScope.launch {
            try {
                val songs = repository.loadAllMusic()
                restorePlaybackIfIdle(songs)
                _state.update { it.copy(songs = songs, isLoading = false) }
            } catch (e: Exception) {
                _state.update { it.copy(isLoading = false, error = e.message) }
            }
        }
    }

    fun reload() {
        _state.update { it.copy(isLoading = true, error = null) }
        viewModelScope.launch {
            try {
                val songs = repository.loadAllMusic()
                restorePlaybackIfIdle(songs)
                _state.update { it.copy(songs = songs, isLoading = false) }
            } catch (e: Exception) {
                _state.update { it.copy(isLoading = false, error = e.message) }
            }
        }
    }

    private fun restorePlaybackIfIdle(songs: List<MusicItem>) {
        if (_state.value.currentSong != null) return
        val savedId = musicPrefs.getLastSongId()
        if (savedId <= 0L) return
        val savedSong = songs.find { it.id == savedId } ?: return
        val savedPos = musicPrefs.getLastPositionMs().coerceIn(0L, savedSong.duration.coerceAtLeast(0L))
        activeQueue = songs.toMutableList()
        val idx = activeQueue.indexOfFirst { it.id == savedId }
        _state.update {
            it.copy(
                currentSong = savedSong,
                currentPositionMs = savedPos,
                durationMs = savedSong.duration.coerceAtLeast(0L),
                queue = activeQueue.toList(),
                currentQueueIndex = idx,
            )
        }
    }

    private fun prepareRestoredQueueAndSeek(positionMs: Long, autoPlay: Boolean) {
        val player = controller ?: return
        val current = _state.value.currentSong ?: return
        val queue = activeQueue.ifEmpty { _state.value.songs }.toMutableList()
        val idx = queue.indexOfFirst { it.id == current.id }.coerceAtLeast(0)
        if (queue.isEmpty()) return
        activeQueue = queue
        player.setMediaItems(queue.map { it.toMediaItem() }, idx, positionMs)
        player.prepare()
        if (autoPlay) player.play()
        _state.update {
            it.copy(
                queue = queue.toList(),
                currentQueueIndex = idx,
                currentPositionMs = positionMs,
                isPlaying = autoPlay,
            )
        }
    }

    fun playSong(song: MusicItem, queue: List<MusicItem> = _state.value.songs) {
        val player = controller ?: return
        val effectiveQueue = queue.ifEmpty { _state.value.songs }
        val index = effectiveQueue.indexOfFirst { it.id == song.id }
        if (index < 0) return

        if (_state.value.currentSong?.id == song.id &&
            player.mediaItemCount > 0 &&
            activeQueue.map { it.id } == effectiveQueue.map { it.id }
        ) {
            if (player.isPlaying) player.pause() else player.play()
            return
        }

        activeQueue = effectiveQueue.toMutableList()
        player.setMediaItems(effectiveQueue.map { it.toMediaItem() }, index, 0L)
        player.prepare()
        player.play()
        musicPrefs.savePlaybackState(song.id, 0L)
        _state.update {
            it.copy(
                currentSong = song,
                isPlaying = true,
                queue = activeQueue.toList(),
                currentQueueIndex = index,
                currentPositionMs = 0L,
                durationMs = song.duration.coerceAtLeast(0L),
            )
        }
    }

    fun togglePlayPause() {
        val player = controller ?: return
        if (player.mediaItemCount == 0 && _state.value.currentSong != null) {
            prepareRestoredQueueAndSeek(_state.value.currentPositionMs, autoPlay = true)
            return
        }
        if (player.isPlaying) player.pause() else player.play()
    }

    fun skipToNext() {
        val player = controller ?: return
        if (player.mediaItemCount == 0 && _state.value.currentSong != null) {
            prepareRestoredQueueAndSeek(0L, autoPlay = true)
        }
        if (player.hasNextMediaItem()) {
            player.seekToNextMediaItem()
        }
    }

    fun skipToPrevious() {
        val player = controller ?: return
        if (player.mediaItemCount == 0 && _state.value.currentSong != null) {
            prepareRestoredQueueAndSeek(0L, autoPlay = true)
        }
        player.seekToPreviousMediaItem()
    }

    fun setSearchQuery(query: String) {
        _state.update { it.copy(searchQuery = query) }
    }

    // ── Queue Management ───────────────────────────────────────────────────

    fun playNext(song: MusicItem) {
        val player = controller
        if (activeQueue.isEmpty() || _state.value.currentSong == null) {
            playSong(song)
            return
        }
        val currentIdx = (player?.currentMediaItemIndex ?: _state.value.currentQueueIndex)
            .coerceIn(0, activeQueue.lastIndex)
        val insertIdx = (currentIdx + 1).coerceAtMost(activeQueue.size)
        activeQueue.add(insertIdx, song)
        if (player != null && player.mediaItemCount > 0) {
            player.addMediaItem(insertIdx, song.toMediaItem())
        }
        _state.update { it.copy(queue = activeQueue.toList()) }
    }

    fun addToQueue(song: MusicItem) {
        val player = controller
        if (activeQueue.isEmpty() || _state.value.currentSong == null) {
            playSong(song)
            return
        }
        activeQueue.add(song)
        if (player != null && player.mediaItemCount > 0) {
            player.addMediaItem(song.toMediaItem())
        }
        _state.update { it.copy(queue = activeQueue.toList()) }
    }

    fun removeFromQueue(index: Int) {
        if (index !in activeQueue.indices) return
        val player = controller
        val currentIdx = player?.currentMediaItemIndex ?: _state.value.currentQueueIndex
        if (activeQueue.size == 1) return
        activeQueue.removeAt(index)
        if (player != null && index < player.mediaItemCount) {
            player.removeMediaItem(index)
        }
        val newCurrentIdx = when {
            index < currentIdx -> currentIdx - 1
            index == currentIdx -> currentIdx.coerceAtMost(activeQueue.lastIndex)
            else -> currentIdx
        }
        _state.update {
            it.copy(
                queue = activeQueue.toList(),
                currentQueueIndex = newCurrentIdx,
                currentSong = activeQueue.getOrNull(newCurrentIdx),
            )
        }
    }

    fun moveQueueItem(from: Int, to: Int) {
        if (from !in activeQueue.indices || to !in activeQueue.indices || from == to) return
        val player = controller
        val item = activeQueue.removeAt(from)
        activeQueue.add(to, item)
        if (player != null && from < player.mediaItemCount && to < player.mediaItemCount) {
            player.moveMediaItem(from, to)
        }
        val currentIdx = player?.currentMediaItemIndex ?: _state.value.currentQueueIndex
        _state.update {
            it.copy(
                queue = activeQueue.toList(),
                currentQueueIndex = currentIdx,
            )
        }
    }

    fun playQueueIndex(index: Int) {
        if (index !in activeQueue.indices) return
        val player = controller ?: return
        if (player.mediaItemCount == 0) {
            player.setMediaItems(activeQueue.map { it.toMediaItem() }, index, 0L)
            player.prepare()
        } else {
            player.seekTo(index, 0L)
        }
        player.play()
        val song = activeQueue[index]
        _state.update {
            it.copy(
                currentSong = song,
                currentQueueIndex = index,
                isPlaying = true,
                currentPositionMs = 0L,
            )
        }
    }

    // ── Sleep Timer ────────────────────────────────────────────────────────

    fun setSleepTimerMinutes(minutes: Int?) {
        sleepTimerJob?.cancel()
        if (minutes == null || minutes <= 0) {
            _state.update { it.copy(sleepTimerRemainingMs = null) }
            return
        }
        var remaining = minutes * 60_000L
        _state.update { it.copy(sleepTimerRemainingMs = remaining, sleepAtEndOfTrack = false) }
        sleepTimerJob = viewModelScope.launch {
            while (remaining > 0L) {
                delay(1000L)
                remaining -= 1000L
                _state.update { it.copy(sleepTimerRemainingMs = remaining.coerceAtLeast(0L)) }
            }
            controller?.pause()
            _state.update { it.copy(sleepTimerRemainingMs = null, isPlaying = false) }
        }
    }

    fun setSleepAtEndOfTrack(enabled: Boolean) {
        if (enabled) {
            sleepTimerJob?.cancel()
            _state.update { it.copy(sleepTimerRemainingMs = null, sleepAtEndOfTrack = true) }
        } else {
            _state.update { it.copy(sleepAtEndOfTrack = false) }
        }
    }

    // ── Browse & Sort ──────────────────────────────────────────────────────

    fun setSortOrder(order: MusicSortOrder) {
        musicPrefs.setSortOrder(order)
        _state.update { it.copy(sortOrder = order) }
    }

    fun setBrowseMode(mode: MusicBrowseMode) {
        _state.update {
            it.copy(
                browseMode = mode,
                selectedPlaylist = null,
                selectedGroup = null,
            )
        }
    }

    fun selectGroup(name: String?) {
        _state.update { it.copy(selectedGroup = name) }
    }

    // ── Shuffle & Repeat ───────────────────────────────────────────────────

    fun toggleShuffle() {
        val newShuffle = !_state.value.shuffleEnabled
        controller?.shuffleModeEnabled = newShuffle
        _state.update { it.copy(shuffleEnabled = newShuffle) }
    }

    fun cycleRepeatMode() {
        val next = when (_state.value.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        controller?.repeatMode = next
        _state.update { it.copy(repeatMode = next) }
    }

    // ── Playlist ───────────────────────────────────────────────────────────

    private fun loadPlaylists() = playlistRepo.getAllPlaylists()

    fun setShowPlaylists(show: Boolean) {
        setBrowseMode(if (show) MusicBrowseMode.PLAYLISTS else MusicBrowseMode.SONGS)
    }

    fun selectPlaylist(playlist: PlaylistInfo?) {
        _state.update { it.copy(selectedPlaylist = playlist) }
    }

    fun createPlaylist(name: String) {
        playlistRepo.createPlaylist(name)
        _state.update { it.copy(playlists = loadPlaylists()) }
    }

    fun renamePlaylist(oldName: String, newName: String): Boolean {
        val ok = playlistRepo.renamePlaylist(oldName, newName)
        if (!ok) return false
        val updated = loadPlaylists()
        _state.update { prev ->
            prev.copy(
                playlists = updated,
                selectedPlaylist = if (prev.selectedPlaylist?.name == oldName) {
                    updated.find { it.name == newName.trim() }
                } else prev.selectedPlaylist,
            )
        }
        return true
    }

    fun deletePlaylist(name: String) {
        playlistRepo.deletePlaylist(name)
        _state.update {
            it.copy(
                playlists = loadPlaylists(),
                selectedPlaylist = if (it.selectedPlaylist?.name == name) null else it.selectedPlaylist,
            )
        }
    }

    fun addSongToPlaylist(playlistName: String, songId: Long) {
        playlistRepo.addToPlaylist(playlistName, setOf(songId))
        val updated = loadPlaylists()
        _state.update { prev ->
            prev.copy(
                playlists = updated,
                selectedPlaylist = prev.selectedPlaylist?.let { sp -> updated.find { it.name == sp.name } },
            )
        }
    }

    fun removeSongFromPlaylist(playlistName: String, songId: Long) {
        playlistRepo.removeFromPlaylist(playlistName, songId)
        val updated = loadPlaylists()
        _state.update { prev ->
            prev.copy(
                playlists = updated,
                selectedPlaylist = prev.selectedPlaylist?.let { sp -> updated.find { it.name == sp.name } },
            )
        }
    }

    fun playPlaylist(playlist: PlaylistInfo) {
        val player = controller ?: return
        val ids = playlist.songIds.toSet()
        val songsInPlaylist = _state.value.songs.filter { it.id in ids }
        if (songsInPlaylist.isEmpty()) return
        activeQueue = songsInPlaylist.toMutableList()
        player.setMediaItems(songsInPlaylist.map { it.toMediaItem() }, 0, 0L)
        player.prepare()
        player.play()
        val first = songsInPlaylist.first()
        musicPrefs.savePlaybackState(first.id, 0L)
        _state.update {
            it.copy(
                currentSong = first,
                isPlaying = true,
                selectedPlaylist = playlist,
                queue = activeQueue.toList(),
                currentQueueIndex = 0,
                currentPositionMs = 0L,
            )
        }
    }

    fun setSongContextMenu(song: MusicItem?) {
        _state.update { it.copy(songContextMenu = song) }
    }

    private fun MusicItem.toMediaItem(): MediaItem =
        MediaItem.Builder()
            .setUri(uri)
            .setMediaId(id.toString())
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(artist)
                    .setAlbumTitle(album)
                    .setArtworkUri(albumArtUri)
                    .build()
            )
            .build()

    override fun onCleared() {
        super.onCleared()
        persistCurrentPosition()
        getApplication<Application>().contentResolver.unregisterContentObserver(audioObserver)
        progressJob?.cancel()
        sleepTimerJob?.cancel()
        audioDebounceJob?.cancel()
        controller?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controller = null
    }
}
