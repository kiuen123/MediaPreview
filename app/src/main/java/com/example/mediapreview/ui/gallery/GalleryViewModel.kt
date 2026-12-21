package com.example.mediapreview.ui.gallery

import android.app.Application
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.mediapreview.data.AlbumSortOrder
import com.example.mediapreview.data.AppFolderPermissionRepository
import com.example.mediapreview.data.CustomAlbumInfo
import com.example.mediapreview.data.CustomAlbumsRepository
import com.example.mediapreview.data.FavoritesRepository
import com.example.mediapreview.data.FileOperationsManager
import com.example.mediapreview.data.GalleryItem
import com.example.mediapreview.data.GalleryPreferences
import com.example.mediapreview.data.LockedFoldersRepository
import com.example.mediapreview.data.MediaRepository
import com.example.mediapreview.data.NomediaManager
import com.example.mediapreview.data.PinnedFoldersRepository
import com.example.mediapreview.data.VaultStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// ── Enums ──────────────────────────────────────────────────────────────────

enum class MediaTypeFilter { ALL, IMAGES, VIDEOS }
enum class DisplayMode { FLAT, DATE, MONTH, YEAR, FOLDER }
enum class NavigationTab { PHOTOS, ALBUMS, FAVORITES, MUSIC, TRASH }

// ── List item model ────────────────────────────────────────────────────────

sealed class GalleryListItem {
    data class Header(
        val label: String,
        val count: Int,
        val itemIds: List<Long> = emptyList(),
    ) : GalleryListItem()
    data class Media(val item: GalleryItem) : GalleryListItem()
    data class FolderCard(
        val folderName: String,
        val count: Int,
        val previewItems: List<GalleryItem>,
        val isLocked: Boolean = false,
        val isPinned: Boolean = false,
        val bucketId: Long? = null,
        val disambiguationPath: String? = null,
    ) : GalleryListItem()
    data class CustomAlbumCard(
        val albumName: String,
        val count: Int,
        val previewItems: List<GalleryItem>,
    ) : GalleryListItem()
}

// ── Events ─────────────────────────────────────────────────────────────────

sealed class GalleryEvent {
    data class RequestDelete(val items: List<GalleryItem>) : GalleryEvent()
    data class RequestShare(val items: List<GalleryItem>) : GalleryEvent()
    data class RequestTrash(val items: List<GalleryItem>) : GalleryEvent()
    data class RequestRestore(val items: List<GalleryItem>) : GalleryEvent()
}

// ── State ──────────────────────────────────────────────────────────────────

data class GalleryState(
    val rawAllMedia: List<GalleryItem> = emptyList(),
    val displayItems: List<GalleryListItem> = emptyList(),
    val isLoading: Boolean = false,
    val mediaFilter: MediaTypeFilter = MediaTypeFilter.ALL,
    val displayMode: DisplayMode = DisplayMode.FLAT,
    val selectedFolder: String? = null,
    val selectedBucketId: Long? = null,
    val error: String? = null,
    val navigationTab: NavigationTab = NavigationTab.PHOTOS,
    val selectionMode: Boolean = false,
    val selectedIds: Set<Long> = emptySet(),
    val favoriteIds: Set<Long> = emptySet(),
    val searchQuery: String = "",
    val viewerItems: List<GalleryItem> = emptyList(),
    val lockedFolderNames: Set<String> = emptySet(),
    val pinnedFolderNames: Set<String> = emptySet(),
    val pendingPasswordFolder: String? = null,
    val lockedFolderFileItems: List<GalleryItem> = emptyList(),
    // Trash
    val trashedMedia: List<GalleryItem> = emptyList(),
    val isLoadingTrash: Boolean = false,
    // Custom Albums
    val customAlbums: List<CustomAlbumInfo> = emptyList(),
    val selectedCustomAlbum: String? = null,
    // Preferences
    val gridColumns: Int = GalleryPreferences.DEFAULT_GRID_COLUMNS,
    val albumSortOrder: AlbumSortOrder = AlbumSortOrder.NAME,
)

// ── ViewModel ──────────────────────────────────────────────────────────────

class GalleryViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = MediaRepository(application)
    private val favoritesRepo = FavoritesRepository(application)
    private val lockedFoldersRepo = LockedFoldersRepository(application)
    private val nomediaManager = NomediaManager(application)
    private val pinnedFoldersRepo = PinnedFoldersRepository(application)
    private val customAlbumsRepo = CustomAlbumsRepository(application)
    private val appPermissionRepo = AppFolderPermissionRepository(application)
    private val galleryPrefs = GalleryPreferences(application)
    private val fileOps = FileOperationsManager(application)

    private val _state = MutableStateFlow(
        GalleryState(
            mediaFilter = galleryPrefs.getMediaFilter(),
            displayMode = galleryPrefs.getDisplayMode().let {
                if (it == DisplayMode.FOLDER) DisplayMode.FLAT else it
            },
            favoriteIds = favoritesRepo.getFavoriteIds(),
            lockedFolderNames = lockedFoldersRepo.getLockedFolders(),
            pinnedFolderNames = pinnedFoldersRepo.getPinnedFolders(),
            customAlbums = customAlbumsRepo.getAllAlbums(),
            gridColumns = galleryPrefs.getGridColumns(),
            albumSortOrder = galleryPrefs.getAlbumSortOrder(),
        )
    )
    val state: StateFlow<GalleryState> = _state

    private val _events = MutableSharedFlow<GalleryEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<GalleryEvent> = _events

    private var debounceJob: Job? = null
    private var rebuildJob: Job? = null
    @Volatile
    private var ignoreObserverUntilMs: Long = 0L
    @Volatile
    private var didEnforceHiddenFolders: Boolean = false

    private fun suppressObserverTemporarily(durationMs: Long = 2500L) {
        ignoreObserverUntilMs = System.currentTimeMillis() + durationMs
    }

    private val mediaObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            if (System.currentTimeMillis() < ignoreObserverUntilMs) return
            debounceJob?.cancel()
            debounceJob = viewModelScope.launch {
                delay(800)
                if (System.currentTimeMillis() < ignoreObserverUntilMs) return@launch
                loadMedia(forceLoading = false)
            }
        }
    }

    init {
        val cr = application.contentResolver
        cr.registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, mediaObserver)
        cr.registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, mediaObserver)
        // Migrate legacy Android/data vault files to /Pictures/.MediaPreviewVault/ and restore grants
        viewModelScope.launch(Dispatchers.IO) {
            VaultStorage.migrateLegacyVaultIfNeeded(application, lockedFoldersRepo)
            appPermissionRepo.reGrantAllPermissions()
        }
    }

    override fun onCleared() {
        super.onCleared()
        rebuildJob?.cancel()
        debounceJob?.cancel()
        getApplication<Application>().contentResolver.unregisterContentObserver(mediaObserver)
    }

    // ── Public API ─────────────────────────────────────────────────────────

    fun loadMedia(forceLoading: Boolean = false, preserveError: Boolean = false) {
        val shouldShowSpinner = forceLoading || _state.value.rawAllMedia.isEmpty()
        if (shouldShowSpinner) {
            _state.update { it.copy(isLoading = true, error = if (preserveError) it.error else null) }
        }
        viewModelScope.launch {
            try {
                val locked = lockedFoldersRepo.getLockedFolders()
                if ((forceLoading || !didEnforceHiddenFolders) && locked.isNotEmpty() && nomediaManager.hasPermission()) {
                    didEnforceHiddenFolders = true
                    suppressObserverTemporarily(3000L)
                    withContext(Dispatchers.IO) {
                        locked.forEach { folderName ->
                            val path = lockedFoldersRepo.getFolderPath(folderName)
                            if (path != null) {
                                nomediaManager.createNomedia(path)
                                nomediaManager.hideFromMediaStore(path)
                                nomediaManager.scanFolderAfterNomedia(path)
                            }
                        }
                    }
                }
                val raw = repository.loadAllMedia()
                val cur = _state.value
                rebuild(
                    raw = raw,
                    filter = cur.mediaFilter,
                    mode = cur.displayMode,
                    selectedFolder = cur.selectedFolder,
                    selectedBucketId = cur.selectedBucketId,
                    tab = cur.navigationTab,
                    searchQuery = cur.searchQuery,
                    favoriteIds = cur.favoriteIds,
                    lockedFolderNames = locked,
                    preserveSelection = true,
                    preserveError = preserveError,
                )
            } catch (e: Exception) {
                _state.update { it.copy(isLoading = false, error = e.message) }
            }
        }
    }

    fun setGridColumns(columns: Int) {
        val clamped = columns.coerceIn(GalleryPreferences.MIN_GRID_COLUMNS, GalleryPreferences.MAX_GRID_COLUMNS)
        galleryPrefs.setGridColumns(clamped)
        _state.update { it.copy(gridColumns = clamped) }
    }

    fun setAlbumSortOrder(order: AlbumSortOrder) {
        galleryPrefs.setAlbumSortOrder(order)
        _state.update { it.copy(albumSortOrder = order) }
        val cur = _state.value
        rebuild(
            raw = cur.rawAllMedia,
            filter = cur.mediaFilter,
            mode = cur.displayMode,
            selectedFolder = cur.selectedFolder,
            selectedBucketId = cur.selectedBucketId,
            tab = cur.navigationTab,
            searchQuery = cur.searchQuery,
            favoriteIds = cur.favoriteIds,
            lockedFolderNames = cur.lockedFolderNames,
            preserveSelection = true,
        )
    }

    // ── Trash ──────────────────────────────────────────────────────────────

    fun loadTrashedMedia() {
        _state.update { it.copy(isLoadingTrash = true) }
        viewModelScope.launch {
            try {
                val trashed = repository.loadTrashedMedia()
                _state.update { prev ->
                    val q = prev.searchQuery.trim().lowercase()
                    val filtered = if (q.isBlank()) trashed
                    else trashed.filter { it.name.lowercase().contains(q) }
                    prev.copy(
                        trashedMedia = trashed,
                        displayItems = if (prev.navigationTab == NavigationTab.TRASH)
                            filtered.map { GalleryListItem.Media(it) }
                        else prev.displayItems,
                        isLoadingTrash = false,
                    )
                }
            } catch (_: Exception) {
                _state.update { it.copy(isLoadingTrash = false) }
            }
        }
    }

    fun requestTrashSelected() {
        val items = getSelectedItems()
        if (items.isEmpty()) return
        viewModelScope.launch { _events.emit(GalleryEvent.RequestTrash(items)) }
    }

    fun requestTrashItem(item: GalleryItem) {
        viewModelScope.launch { _events.emit(GalleryEvent.RequestTrash(listOf(item))) }
    }

    fun requestRestoreSelected() {
        val items = getSelectedFromTrash()
        if (items.isEmpty()) return
        viewModelScope.launch { _events.emit(GalleryEvent.RequestRestore(items)) }
    }

    fun requestRestoreItems(items: List<GalleryItem>) {
        if (items.isEmpty()) return
        viewModelScope.launch { _events.emit(GalleryEvent.RequestRestore(items)) }
    }

    fun requestRestoreAllTrash() {
        val items = _state.value.trashedMedia
        if (items.isEmpty()) return
        viewModelScope.launch { _events.emit(GalleryEvent.RequestRestore(items)) }
    }

    fun requestEmptyTrash() {
        val items = _state.value.trashedMedia
        if (items.isEmpty()) return
        viewModelScope.launch { _events.emit(GalleryEvent.RequestDelete(items)) }
    }

    fun onTrashCompleted(ids: Set<Long>) {
        val cur = _state.value
        val newRaw = cur.rawAllMedia.filter { it.id !in ids }
        val newViewerItems = cur.viewerItems.filter { it.id !in ids }
        rebuild(
            raw = newRaw,
            filter = cur.mediaFilter,
            mode = cur.displayMode,
            selectedFolder = cur.selectedFolder,
            selectedBucketId = cur.selectedBucketId,
            tab = cur.navigationTab,
            searchQuery = cur.searchQuery,
            favoriteIds = cur.favoriteIds,
            lockedFolderNames = cur.lockedFolderNames,
        )
        _state.update { it.copy(viewerItems = newViewerItems, selectionMode = false, selectedIds = emptySet()) }
    }

    fun onRestoreCompleted(ids: Set<Long>) {
        val trashed = _state.value.trashedMedia.filter { it.id !in ids }
        val newViewerItems = _state.value.viewerItems.filter { it.id !in ids }
        _state.update {
            it.copy(
                trashedMedia = trashed,
                displayItems = if (it.navigationTab == NavigationTab.TRASH) {
                    val q = it.searchQuery.trim().lowercase()
                    val filtered = if (q.isBlank()) trashed else trashed.filter { m -> m.name.lowercase().contains(q) }
                    filtered.map { m -> GalleryListItem.Media(m) }
                } else it.displayItems,
                viewerItems = newViewerItems,
                selectionMode = false,
                selectedIds = emptySet(),
            )
        }
        loadMedia(forceLoading = false)
    }

    // ── Custom Albums ──────────────────────────────────────────────────────

    fun selectCustomAlbum(name: String?) {
        if (name == null) {
            val cur = _state.value
            _state.update { it.copy(selectedCustomAlbum = null) }
            rebuild(
                raw = cur.rawAllMedia,
                filter = cur.mediaFilter,
                mode = cur.displayMode,
                selectedFolder = null,
                selectedBucketId = null,
                tab = cur.navigationTab,
                searchQuery = cur.searchQuery,
                favoriteIds = cur.favoriteIds,
                lockedFolderNames = cur.lockedFolderNames,
            )
            return
        }
        val album = customAlbumsRepo.getAllAlbums().find { it.name == name } ?: return
        val ids = album.itemIds.toSet()
        val items = _state.value.rawAllMedia.filter { it.id in ids }
        _state.update {
            it.copy(
                selectedCustomAlbum = name,
                selectedFolder = null,
                selectedBucketId = null,
                displayItems = items.sortedByDescending { i -> i.effectiveTimeMs }.map { GalleryListItem.Media(it) },
            )
        }
    }

    fun createCustomAlbum(name: String) {
        customAlbumsRepo.createAlbum(name)
        val cur = _state.value
        val updatedAlbums = customAlbumsRepo.getAllAlbums()
        _state.update { it.copy(customAlbums = updatedAlbums) }
        rebuild(
            raw = cur.rawAllMedia,
            filter = cur.mediaFilter,
            mode = cur.displayMode,
            selectedFolder = cur.selectedFolder,
            selectedBucketId = cur.selectedBucketId,
            tab = cur.navigationTab,
            searchQuery = cur.searchQuery,
            favoriteIds = cur.favoriteIds,
            lockedFolderNames = cur.lockedFolderNames,
        )
    }

    fun deleteCustomAlbum(name: String) {
        customAlbumsRepo.deleteAlbum(name)
        val cur = _state.value
        val updatedAlbums = customAlbumsRepo.getAllAlbums()
        _state.update {
            it.copy(
                customAlbums = updatedAlbums,
                selectedCustomAlbum = if (cur.selectedCustomAlbum == name) null else cur.selectedCustomAlbum,
            )
        }
        rebuild(
            raw = cur.rawAllMedia,
            filter = cur.mediaFilter,
            mode = cur.displayMode,
            selectedFolder = null,
            selectedBucketId = null,
            tab = cur.navigationTab,
            searchQuery = cur.searchQuery,
            favoriteIds = cur.favoriteIds,
            lockedFolderNames = cur.lockedFolderNames,
        )
    }

    fun addSelectedToCustomAlbum(albumName: String) {
        val ids = _state.value.selectedIds
        customAlbumsRepo.addToAlbum(albumName, ids)
        val updatedAlbums = customAlbumsRepo.getAllAlbums()
        _state.update { it.copy(customAlbums = updatedAlbums) }
        clearSelection()
    }

    fun renameCustomAlbum(oldName: String, newName: String): Boolean {
        val ok = customAlbumsRepo.renameAlbum(oldName, newName)
        if (!ok) return false
        val cur = _state.value
        val updatedAlbums = customAlbumsRepo.getAllAlbums()
        _state.update {
            it.copy(
                customAlbums = updatedAlbums,
                selectedCustomAlbum = if (cur.selectedCustomAlbum == oldName) newName.trim() else cur.selectedCustomAlbum,
            )
        }
        rebuild(
            raw = cur.rawAllMedia,
            filter = cur.mediaFilter,
            mode = cur.displayMode,
            selectedFolder = cur.selectedFolder,
            selectedBucketId = cur.selectedBucketId,
            tab = cur.navigationTab,
            searchQuery = cur.searchQuery,
            favoriteIds = cur.favoriteIds,
            lockedFolderNames = cur.lockedFolderNames,
        )
        return true
    }

    fun setAlbumCover(albumName: String, itemId: Long?) {
        customAlbumsRepo.setAlbumCover(albumName, itemId)
        val cur = _state.value
        val updatedAlbums = customAlbumsRepo.getAllAlbums()
        _state.update { it.copy(customAlbums = updatedAlbums) }
        rebuild(
            raw = cur.rawAllMedia,
            filter = cur.mediaFilter,
            mode = cur.displayMode,
            selectedFolder = cur.selectedFolder,
            selectedBucketId = cur.selectedBucketId,
            tab = cur.navigationTab,
            searchQuery = cur.searchQuery,
            favoriteIds = cur.favoriteIds,
            lockedFolderNames = cur.lockedFolderNames,
        )
    }

    fun removeSelectedFromCurrentCustomAlbum() {
        val albumName = _state.value.selectedCustomAlbum ?: return
        val ids = _state.value.selectedIds
        if (ids.isEmpty()) return
        customAlbumsRepo.removeItemsFromAlbum(albumName, ids)
        val updatedAlbums = customAlbumsRepo.getAllAlbums()
        _state.update { it.copy(customAlbums = updatedAlbums, selectionMode = false, selectedIds = emptySet()) }
        selectCustomAlbum(albumName)
    }

    // ── File operations (Rename / Move / Copy) ─────────────────────────────

    fun getAvailableFolderPaths(): List<Pair<String, String>> =
        fileOps.getAvailableFolders(_state.value.rawAllMedia)

    fun renameSingleItem(item: GalleryItem, newBaseName: String, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val ok = fileOps.renameFile(item, newBaseName)
            if (ok) {
                if (_state.value.selectedFolder in _state.value.lockedFolderNames) {
                    _state.value.selectedFolder?.let { openLockedFolder(it) }
                } else {
                    loadMedia(forceLoading = false)
                }
            }
            onResult(ok)
        }
    }

    fun batchRenameSelected(prefix: String, onResult: (Int) -> Unit = {}) {
        val items = getSelectedItems()
        if (items.isEmpty()) { onResult(0); return }
        viewModelScope.launch {
            val count = fileOps.batchRenameFiles(items, prefix)
            clearSelection()
            if (count > 0) loadMedia(forceLoading = false)
            onResult(count)
        }
    }

    fun moveOrCopySelected(destFolderPath: String, copy: Boolean, onResult: (Int) -> Unit = {}) {
        val items = getSelectedItems()
        moveOrCopyItems(items, destFolderPath, copy) { count ->
            clearSelection()
            onResult(count)
        }
    }

    fun moveOrCopyItems(
        items: List<GalleryItem>,
        destFolderPath: String,
        copy: Boolean,
        onResult: (Int) -> Unit = {},
    ) {
        if (items.isEmpty()) { onResult(0); return }
        viewModelScope.launch {
            val count = fileOps.moveOrCopyFiles(items, destFolderPath, copy)
            if (count > 0) loadMedia(forceLoading = false)
            onResult(count)
        }
    }

    fun trashItemsDirectly(items: List<GalleryItem>) {
        if (items.isEmpty()) return
        viewModelScope.launch { _events.emit(GalleryEvent.RequestTrash(items)) }
    }

    // ── Navigation ─────────────────────────────────────────────────────────

    fun setNavigationTab(tab: NavigationTab) {
        val cur = _state.value
        if (tab == cur.navigationTab) return
        val newMode = when (tab) {
            NavigationTab.ALBUMS -> DisplayMode.FOLDER
            NavigationTab.TRASH  -> DisplayMode.FLAT
            else -> if (cur.displayMode == DisplayMode.FOLDER) galleryPrefs.getDisplayMode().let {
                if (it == DisplayMode.FOLDER) DisplayMode.FLAT else it
            } else cur.displayMode
        }
        _state.update { it.copy(selectedCustomAlbum = null) }
        rebuild(
            raw = cur.rawAllMedia,
            filter = cur.mediaFilter,
            mode = newMode,
            selectedFolder = null,
            selectedBucketId = null,
            tab = tab,
            searchQuery = cur.searchQuery,
            favoriteIds = cur.favoriteIds,
            lockedFolderNames = cur.lockedFolderNames,
        )
        if (tab == NavigationTab.TRASH) loadTrashedMedia()
    }

    fun setMediaFilter(filter: MediaTypeFilter) {
        val cur = _state.value
        if (filter == cur.mediaFilter) return
        galleryPrefs.setMediaFilter(filter)
        rebuild(
            raw = cur.rawAllMedia,
            filter = filter,
            mode = cur.displayMode,
            selectedFolder = null,
            selectedBucketId = null,
            tab = cur.navigationTab,
            searchQuery = cur.searchQuery,
            favoriteIds = cur.favoriteIds,
            lockedFolderNames = cur.lockedFolderNames,
        )
    }

    fun setMediaFilterFromTab(filter: MediaTypeFilter) {
        val cur = _state.value
        val mode = if (cur.displayMode == DisplayMode.FOLDER) DisplayMode.FLAT else cur.displayMode
        if (filter == cur.mediaFilter && cur.displayMode == mode) return
        galleryPrefs.setMediaFilter(filter)
        rebuild(
            raw = cur.rawAllMedia,
            filter = filter,
            mode = mode,
            selectedFolder = null,
            selectedBucketId = null,
            tab = cur.navigationTab,
            searchQuery = cur.searchQuery,
            favoriteIds = cur.favoriteIds,
            lockedFolderNames = cur.lockedFolderNames,
        )
    }

    fun setDisplayMode(mode: DisplayMode) {
        val cur = _state.value
        if (mode == cur.displayMode) return
        if (mode != DisplayMode.FOLDER) galleryPrefs.setDisplayMode(mode)
        val newFilter = if (mode == DisplayMode.FOLDER) MediaTypeFilter.ALL else cur.mediaFilter
        rebuild(
            raw = cur.rawAllMedia,
            filter = newFilter,
            mode = mode,
            selectedFolder = null,
            selectedBucketId = null,
            tab = cur.navigationTab,
            searchQuery = cur.searchQuery,
            favoriteIds = cur.favoriteIds,
            lockedFolderNames = cur.lockedFolderNames,
        )
    }

    fun selectFolder(folderName: String?, bucketId: Long? = null) {
        val cur = _state.value
        if (folderName != null && folderName in cur.lockedFolderNames) {
            _state.update { it.copy(pendingPasswordFolder = folderName) }
            return
        }
        rebuild(
            raw = cur.rawAllMedia,
            filter = cur.mediaFilter,
            mode = cur.displayMode,
            selectedFolder = folderName,
            selectedBucketId = bucketId,
            tab = cur.navigationTab,
            searchQuery = cur.searchQuery,
            favoriteIds = cur.favoriteIds,
            lockedFolderNames = cur.lockedFolderNames,
        )
    }

    fun setSearchQuery(query: String) {
        val cur = _state.value
        if (query == cur.searchQuery) return
        if (cur.navigationTab == NavigationTab.TRASH) {
            val q = query.trim().lowercase()
            val filtered = if (q.isBlank()) cur.trashedMedia
            else cur.trashedMedia.filter { it.name.lowercase().contains(q) }
            _state.update {
                it.copy(
                    searchQuery = query,
                    displayItems = filtered.map { m -> GalleryListItem.Media(m) },
                )
            }
            return
        }
        rebuild(
            raw = cur.rawAllMedia,
            filter = cur.mediaFilter,
            mode = cur.displayMode,
            selectedFolder = cur.selectedFolder,
            selectedBucketId = cur.selectedBucketId,
            tab = cur.navigationTab,
            searchQuery = query,
            favoriteIds = cur.favoriteIds,
            lockedFolderNames = cur.lockedFolderNames,
        )
    }

    // ── Folder lock ────────────────────────────────────────────────────────

    fun lockFolder(folderName: String, password: String) {
        performLockFolder(folderName) { folderPath, itemCount ->
            lockedFoldersRepo.lockFolder(folderName, password, folderPath, itemCount)
        }
    }

    fun lockFolderWithBiometric(folderName: String) {
        performLockFolder(folderName) { folderPath, itemCount ->
            lockedFoldersRepo.lockFolderBiometric(folderName, folderPath, itemCount)
        }
    }

    private fun performLockFolder(
        folderName: String,
        persistLock: (folderPath: String?, itemCount: Int) -> Unit,
    ) {
        viewModelScope.launch {
            val folderPath = withContext(Dispatchers.IO) { nomediaManager.getFolderPath(folderName) }
            val itemCount = _state.value.rawAllMedia.count { it.folderName.ifBlank { "Khác" } == folderName }
            var securePath: String? = null
            if (folderPath != null && nomediaManager.hasPermission()) {
                suppressObserverTemporarily(4000L)
                securePath = withContext(Dispatchers.IO) {
                    val movedPath = nomediaManager.moveToSecureStorage(folderPath, folderName)
                    nomediaManager.createNomedia(folderPath)
                    nomediaManager.hideFromMediaStore(folderPath)
                    nomediaManager.scanFolderAfterNomedia(folderPath)
                    movedPath
                }
            }
            persistLock(folderPath, itemCount)
            if (securePath != null) lockedFoldersRepo.saveSecurePath(folderName, securePath)
            val locked = lockedFoldersRepo.getLockedFolders()
            val cur = _state.value
            rebuild(
                raw = cur.rawAllMedia,
                filter = cur.mediaFilter,
                mode = cur.displayMode,
                selectedFolder = cur.selectedFolder,
                selectedBucketId = cur.selectedBucketId,
                tab = cur.navigationTab,
                searchQuery = cur.searchQuery,
                favoriteIds = cur.favoriteIds,
                lockedFolderNames = locked,
            )
            if (folderPath != null && nomediaManager.hasPermission()) {
                loadMedia(forceLoading = false)
            }
        }
    }

    fun isBiometricOnly(folderName: String): Boolean =
        lockedFoldersRepo.isBiometricOnly(folderName)

    fun verifyFolderPassword(folderName: String, password: String): Boolean =
        lockedFoldersRepo.verifyPassword(folderName, password)

    fun permanentlyUnlockFolder(folderName: String, password: String): Boolean {
        if (!lockedFoldersRepo.verifyPassword(folderName, password)) return false
        performPermanentUnlock(folderName)
        return true
    }

    fun permanentlyUnlockFolderWithoutPassword(folderName: String) {
        performPermanentUnlock(folderName)
    }

    private fun performPermanentUnlock(folderName: String) {
        val folderPath = lockedFoldersRepo.getFolderPath(folderName)
        val securePath = lockedFoldersRepo.getSecurePath(folderName)
            ?: VaultStorage.getSecureDir(getApplication(), folderName).absolutePath
        viewModelScope.launch {
            var restoredOk = true
            if (nomediaManager.hasPermission()) {
                suppressObserverTemporarily(4000L)
                restoredOk = withContext(Dispatchers.IO) {
                    var moved = true
                    if (folderPath != null && File(securePath).exists()) {
                        moved = nomediaManager.moveFromSecureStorage(securePath, folderPath)
                    }
                    if (folderPath != null) {
                        nomediaManager.deleteNomedia(folderPath)
                        nomediaManager.unhideFromMediaStore(folderPath)
                    }
                    moved
                }
            }
            // Only remove lock record & permissions if files were successfully restored (avoids losing vault path on failure)
            if (restoredOk) {
                lockedFoldersRepo.unlockFolder(folderName)
                appPermissionRepo.revokeAllForFolder(folderName)
            } else {
                _state.update {
                    it.copy(error = "Chưa khôi phục hết tệp từ kho bảo mật \"$folderName\". Vui lòng thử lại.")
                }
            }
            val locked = lockedFoldersRepo.getLockedFolders()
            val cur = _state.value
            rebuild(
                raw = cur.rawAllMedia,
                filter = cur.mediaFilter,
                mode = cur.displayMode,
                selectedFolder = cur.selectedFolder,
                selectedBucketId = cur.selectedBucketId,
                tab = cur.navigationTab,
                searchQuery = cur.searchQuery,
                favoriteIds = cur.favoriteIds,
                lockedFolderNames = locked,
                preserveError = !restoredOk,
            )
            loadMedia(forceLoading = false, preserveError = !restoredOk)
        }
    }

    fun openLockedFolder(folderName: String) {
        _state.update { it.copy(pendingPasswordFolder = null) }
        val resolvedDir = VaultStorage.getSecureDir(getApplication(), folderName)
        val folderPath = when {
            resolvedDir.exists() && resolvedDir.listFiles()?.any { it.isFile && it.name != ".nomedia" } == true ->
                resolvedDir.absolutePath
            else -> lockedFoldersRepo.getSecurePath(folderName) ?: lockedFoldersRepo.getFolderPath(folderName)
        }
        if (folderPath != null) {
            viewModelScope.launch {
                val fsItems = withContext(Dispatchers.IO) { loadItemsFromFilesystem(folderName, folderPath) }
                _state.update { it.copy(lockedFolderFileItems = fsItems) }
                val cur = _state.value
                rebuild(
                    raw = cur.rawAllMedia,
                    filter = cur.mediaFilter,
                    mode = cur.displayMode,
                    selectedFolder = folderName,
                    selectedBucketId = null,
                    tab = cur.navigationTab,
                    searchQuery = cur.searchQuery,
                    favoriteIds = cur.favoriteIds,
                    lockedFolderNames = cur.lockedFolderNames,
                )
            }
        } else {
            val cur = _state.value
            rebuild(
                raw = cur.rawAllMedia,
                filter = cur.mediaFilter,
                mode = cur.displayMode,
                selectedFolder = folderName,
                selectedBucketId = null,
                tab = cur.navigationTab,
                searchQuery = cur.searchQuery,
                favoriteIds = cur.favoriteIds,
                lockedFolderNames = cur.lockedFolderNames,
            )
        }
    }

    fun clearPendingPasswordFolder() { _state.update { it.copy(pendingPasswordFolder = null) } }

    fun togglePinFolder(folderName: String): Boolean {
        val pinned = pinnedFoldersRepo.togglePin(folderName)
        val cur = _state.value
        rebuild(
            raw = cur.rawAllMedia,
            filter = cur.mediaFilter,
            mode = cur.displayMode,
            selectedFolder = cur.selectedFolder,
            selectedBucketId = cur.selectedBucketId,
            tab = cur.navigationTab,
            searchQuery = cur.searchQuery,
            favoriteIds = cur.favoriteIds,
            lockedFolderNames = cur.lockedFolderNames,
            pinnedFolderNames = pinned,
        )
        return folderName in pinned
    }

    fun changeFolderPassword(folderName: String, oldPassword: String, newPassword: String): Boolean {
        if (!lockedFoldersRepo.verifyPassword(folderName, oldPassword)) return false
        lockedFoldersRepo.changePassword(folderName, newPassword)
        return true
    }

    // ── App folder permissions ─────────────────────────────────────────────

    fun getGrantedAppsForFolder(folderName: String): Set<String> =
        appPermissionRepo.getGrantedApps(folderName)

    fun grantAppFolderPermission(folderName: String, packageName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            appPermissionRepo.grantPermission(folderName, packageName)
        }
    }

    fun revokeAppFolderPermission(folderName: String, packageName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            appPermissionRepo.revokePermission(folderName, packageName)
        }
    }

    // ── Selection ──────────────────────────────────────────────────────────

    fun enterSelectionMode(firstItemId: Long) {
        _state.update { it.copy(selectionMode = true, selectedIds = setOf(firstItemId)) }
    }

    fun toggleItemSelection(id: Long) {
        _state.update { cur ->
            val newIds = cur.selectedIds.toMutableSet()
            if (id in newIds) newIds.remove(id) else newIds.add(id)
            cur.copy(selectedIds = newIds.toSet(), selectionMode = newIds.isNotEmpty())
        }
    }

    fun selectAll() {
        val allIds = _state.value.displayItems
            .filterIsInstance<GalleryListItem.Media>().map { it.item.id }.toSet()
        _state.update { it.copy(selectedIds = allIds) }
    }

    fun toggleGroupSelection(itemIds: List<Long>) {
        if (itemIds.isEmpty()) return
        _state.update { cur ->
            val newIds = cur.selectedIds.toMutableSet()
            val allSelected = itemIds.all { it in newIds }
            if (allSelected) {
                newIds.removeAll(itemIds.toSet())
            } else {
                newIds.addAll(itemIds)
            }
            cur.copy(selectedIds = newIds.toSet(), selectionMode = newIds.isNotEmpty())
        }
    }

    fun clearSelection() {
        _state.update { it.copy(selectionMode = false, selectedIds = emptySet()) }
    }

    // ── Favorites ──────────────────────────────────────────────────────────

    fun toggleFavorite(id: Long) {
        val newFavs = favoritesRepo.toggleFavorite(id)
        val cur = _state.value
        if (cur.navigationTab == NavigationTab.FAVORITES) {
            rebuild(
                raw = cur.rawAllMedia,
                filter = cur.mediaFilter,
                mode = cur.displayMode,
                selectedFolder = cur.selectedFolder,
                selectedBucketId = cur.selectedBucketId,
                tab = cur.navigationTab,
                searchQuery = cur.searchQuery,
                favoriteIds = newFavs,
                lockedFolderNames = cur.lockedFolderNames,
            )
        }
        _state.update { it.copy(favoriteIds = newFavs) }
    }

    fun addSelectedToFavorites() {
        val ids = _state.value.selectedIds
        val updatedFavs = favoritesRepo.addFavorites(ids)
        _state.update { it.copy(favoriteIds = updatedFavs) }
        clearSelection()
    }

    // ── Share / Delete / Trash events ──────────────────────────────────────

    fun requestShareSelected() {
        val items = getSelectedItems()
        if (items.isEmpty()) return
        viewModelScope.launch { _events.emit(GalleryEvent.RequestShare(items)) }
        clearSelection()
    }

    fun requestDeleteSelected() {
        val items = if (_state.value.navigationTab == NavigationTab.TRASH) getSelectedFromTrash()
        else getSelectedItems()
        if (items.isEmpty()) return
        viewModelScope.launch { _events.emit(GalleryEvent.RequestDelete(items)) }
    }

    fun requestShareItem(item: GalleryItem) {
        viewModelScope.launch { _events.emit(GalleryEvent.RequestShare(listOf(item))) }
    }

    fun requestDeleteItem(item: GalleryItem) {
        viewModelScope.launch { _events.emit(GalleryEvent.RequestDelete(listOf(item))) }
    }

    fun onDeleteCompleted(deletedIds: Set<Long>) {
        val cur = _state.value
        if (cur.navigationTab == NavigationTab.TRASH) {
            onRestoreCompleted(deletedIds)
            return
        }
        val newRaw = cur.rawAllMedia.filter { it.id !in deletedIds }
        val newViewerItems = cur.viewerItems.filter { it.id !in deletedIds }
        val newFavs = favoritesRepo.removeFavorites(deletedIds)
        rebuild(
            raw = newRaw,
            filter = cur.mediaFilter,
            mode = cur.displayMode,
            selectedFolder = cur.selectedFolder,
            selectedBucketId = cur.selectedBucketId,
            tab = cur.navigationTab,
            searchQuery = cur.searchQuery,
            favoriteIds = newFavs,
            lockedFolderNames = cur.lockedFolderNames,
        )
        _state.update { it.copy(viewerItems = newViewerItems, selectionMode = false, selectedIds = emptySet()) }
    }

    // ── Viewer ─────────────────────────────────────────────────────────────

    fun setViewerItems(items: List<GalleryItem>) { _state.update { it.copy(viewerItems = items) } }

    fun getCurrentMediaItems(): List<GalleryItem> =
        _state.value.displayItems.filterIsInstance<GalleryListItem.Media>().map { it.item }

    // ── Internals ──────────────────────────────────────────────────────────

    private fun getSelectedItems(): List<GalleryItem> {
        val ids = _state.value.selectedIds
        val fromRaw = _state.value.rawAllMedia.filter { it.id in ids }
        if (fromRaw.isNotEmpty()) return fromRaw
        return _state.value.lockedFolderFileItems.filter { it.id in ids }
    }

    private fun getSelectedFromTrash(): List<GalleryItem> {
        val ids = _state.value.selectedIds
        return _state.value.trashedMedia.filter { it.id in ids }
    }

    private fun rebuild(
        raw: List<GalleryItem>,
        filter: MediaTypeFilter,
        mode: DisplayMode,
        selectedFolder: String?,
        selectedBucketId: Long?,
        tab: NavigationTab,
        searchQuery: String,
        favoriteIds: Set<Long>,
        lockedFolderNames: Set<String>,
        pinnedFolderNames: Set<String> = _state.value.pinnedFolderNames,
        preserveSelection: Boolean = false,
        preserveError: Boolean = false,
    ) {
        val snapshot = _state.value
        val lockedFsItems = snapshot.lockedFolderFileItems
        val selectedCustomAlbum = snapshot.selectedCustomAlbum
        val albumSortOrder = snapshot.albumSortOrder
        val trashedSnapshot = snapshot.trashedMedia
        val wasSelectionMode = snapshot.selectionMode
        val snapshotSelectedIds = snapshot.selectedIds

        // Update lightweight metadata synchronously so text inputs & top bars stay responsive
        _state.update { prev ->
            prev.copy(
                rawAllMedia           = raw,
                mediaFilter           = filter,
                displayMode           = mode,
                selectedFolder        = selectedFolder,
                selectedBucketId      = selectedBucketId,
                navigationTab         = tab,
                searchQuery           = searchQuery,
                favoriteIds           = favoriteIds,
                lockedFolderNames     = lockedFolderNames,
                pinnedFolderNames     = pinnedFolderNames,
                lockedFolderFileItems = if (selectedFolder == null) emptyList() else lockedFsItems,
            )
        }

        rebuildJob?.cancel()
        rebuildJob = viewModelScope.launch {
            val (customAlbums, displayItems, validIds) = withContext(Dispatchers.Default) {
                val albums = customAlbumsRepo.getAllAlbums()
                var filtered = when (tab) {
                    NavigationTab.ALBUMS -> raw
                    else -> when (filter) {
                        MediaTypeFilter.ALL    -> raw
                        MediaTypeFilter.IMAGES -> raw.filter { !it.isVideo }
                        MediaTypeFilter.VIDEOS -> raw.filter { it.isVideo }
                    }
                }
                if (searchQuery.isNotBlank()) {
                    val q = searchQuery.trim().lowercase()
                    filtered = filtered.filter { it.name.lowercase().contains(q) || it.folderName.lowercase().contains(q) }
                }

                var items: List<GalleryListItem> = when (tab) {
                    NavigationTab.FAVORITES -> {
                        val favs = filtered.filter { it.id in favoriteIds && it.folderName !in lockedFolderNames }
                            .sortedByDescending { it.effectiveTimeMs }
                        when (mode) {
                            DisplayMode.DATE  -> groupByDate(favs, DateGrouping.DAY)
                            DisplayMode.MONTH -> groupByDate(favs, DateGrouping.MONTH)
                            DisplayMode.YEAR  -> groupByDate(favs, DateGrouping.YEAR)
                            else -> favs.map { GalleryListItem.Media(it) }
                        }
                    }
                    NavigationTab.ALBUMS -> {
                        when {
                            selectedCustomAlbum != null -> {
                                val ids = albums.find { it.name == selectedCustomAlbum }?.itemIds?.toSet() ?: emptySet()
                                val q = searchQuery.trim().lowercase()
                                raw.filter { it.id in ids && (q.isBlank() || it.name.lowercase().contains(q)) }
                                    .sortedByDescending { it.effectiveTimeMs }.map { GalleryListItem.Media(it) }
                            }
                            else -> groupByFolder(
                                filtered, selectedFolder, selectedBucketId, lockedFolderNames,
                                pinnedFolderNames, albums, albumSortOrder,
                            )
                        }
                    }
                    NavigationTab.PHOTOS -> when (mode) {
                        DisplayMode.FLAT -> {
                            val list = if (selectedFolder == null) filtered.filter { it.folderName !in lockedFolderNames }
                            else filtered
                            list.sortedByDescending { it.effectiveTimeMs }.map { GalleryListItem.Media(it) }
                        }
                        DisplayMode.DATE  -> groupByDate(filtered.filter { it.folderName !in lockedFolderNames }, DateGrouping.DAY)
                        DisplayMode.MONTH -> groupByDate(filtered.filter { it.folderName !in lockedFolderNames }, DateGrouping.MONTH)
                        DisplayMode.YEAR  -> groupByDate(filtered.filter { it.folderName !in lockedFolderNames }, DateGrouping.YEAR)
                        DisplayMode.FOLDER -> groupByFolder(
                            filtered, selectedFolder, selectedBucketId, lockedFolderNames,
                            pinnedFolderNames, albums, albumSortOrder,
                        )
                    }
                    NavigationTab.MUSIC -> emptyList()
                    NavigationTab.TRASH -> {
                        val q = searchQuery.trim().lowercase()
                        val visible = if (q.isBlank()) trashedSnapshot
                        else trashedSnapshot.filter { it.name.lowercase().contains(q) }
                        visible.map { GalleryListItem.Media(it) }
                    }
                }

                if (selectedFolder != null && selectedFolder in lockedFolderNames
                    && items.none { it is GalleryListItem.Media } && lockedFsItems.isNotEmpty()
                ) {
                    val q = searchQuery.trim().lowercase()
                    val visible = if (searchQuery.isNotBlank()) lockedFsItems.filter { it.name.lowercase().contains(q) }
                    else lockedFsItems
                    items = visible.sortedByDescending { it.effectiveTimeMs }.map { GalleryListItem.Media(it) }
                }

                val keptSelection = if (preserveSelection && wasSelectionMode) {
                    val existingIds = items.filterIsInstance<GalleryListItem.Media>().map { it.item.id }.toSet()
                    snapshotSelectedIds.filter { it in existingIds }.toSet()
                } else emptySet()

                Triple(albums, items, keptSelection)
            }

            _state.update { prev ->
                prev.copy(
                    displayItems  = displayItems,
                    isLoading     = false,
                    selectionMode = preserveSelection && prev.selectionMode && validIds.isNotEmpty(),
                    selectedIds   = validIds,
                    error         = if (preserveError) prev.error else null,
                    customAlbums  = customAlbums,
                )
            }
        }
    }

    private enum class DateGrouping { DAY, MONTH, YEAR }

    private fun groupByDate(items: List<GalleryItem>, grouping: DateGrouping = DateGrouping.DAY): List<GalleryListItem> {
        if (items.isEmpty()) return emptyList()
        val sorted = items.sortedByDescending { it.effectiveTimeMs }
        val fmt = when (grouping) {
            DateGrouping.DAY   -> SimpleDateFormat("dd MMMM yyyy", Locale.getDefault())
            DateGrouping.MONTH -> SimpleDateFormat("MMMM yyyy", Locale.getDefault())
            DateGrouping.YEAR  -> SimpleDateFormat("yyyy", Locale.getDefault())
        }
        val todayStr: String
        val yesterdayStr: String
        if (grouping == DateGrouping.DAY) {
            val cal = Calendar.getInstance()
            todayStr = fmt.format(cal.time)
            cal.add(Calendar.DAY_OF_YEAR, -1)
            yesterdayStr = fmt.format(cal.time)
        } else {
            todayStr = ""
            yesterdayStr = ""
        }
        return buildList {
            sorted.groupBy { fmt.format(Date(it.effectiveTimeMs)) }
                .forEach { (rawLabel, group) ->
                    val label = when {
                        grouping == DateGrouping.DAY && rawLabel == todayStr -> "Hôm nay"
                        grouping == DateGrouping.DAY && rawLabel == yesterdayStr -> "Hôm qua"
                        else -> rawLabel
                    }
                    add(GalleryListItem.Header(label, group.size, group.map { it.id }))
                    group.forEach { add(GalleryListItem.Media(it)) }
                }
        }
    }

    private fun groupByFolder(
        items: List<GalleryItem>,
        selectedFolder: String?,
        selectedBucketId: Long?,
        lockedFolderNames: Set<String>,
        pinnedFolderNames: Set<String> = emptySet(),
        customAlbums: List<CustomAlbumInfo> = emptyList(),
        albumSortOrder: AlbumSortOrder = AlbumSortOrder.NAME,
    ): List<GalleryListItem> {
        if (selectedFolder != null) {
            val sorted = items.sortedByDescending { it.effectiveTimeMs }
            return if (selectedBucketId != null && selectedBucketId != 0L) {
                sorted.filter { it.bucketId == selectedBucketId }.map { GalleryListItem.Media(it) }
            } else {
                sorted.filter { it.folderName.ifBlank { "Khác" } == selectedFolder }.map { GalleryListItem.Media(it) }
            }
        }

        val sorted = items.sortedByDescending { it.effectiveTimeMs }
        // Group by bucketId when available so same-named folders on different storages stay separate.
        val groupedByKey = sorted.groupBy { it.folderKey }
        val nameCounts = groupedByKey.values.map { it.first().folderName.ifBlank { "Khác" } }.groupingBy { it }.eachCount()

        val activeFolderNames = groupedByKey.values.map { it.first().folderName.ifBlank { "Khác" } }.toSet()
        val lockedOnlyFolders = lockedFolderNames.filter { it !in activeFolderNames }

        val rawFolderCards = groupedByKey.values.map { group ->
            val first = group.first()
            val name = first.folderName.ifBlank { "Khác" }
            val locked = name in lockedFolderNames
            val disambig = if ((nameCounts[name] ?: 0) > 1) first.relativePath.trimEnd('/') else null
            GalleryListItem.FolderCard(
                folderName = name,
                count = if (locked) lockedFoldersRepo.getItemCount(name).coerceAtLeast(group.size) else group.size,
                previewItems = if (locked) emptyList() else group.take(4),
                isLocked = locked,
                isPinned = name in pinnedFolderNames,
                bucketId = first.bucketId.takeIf { it != 0L },
                disambiguationPath = disambig,
            )
        } + lockedOnlyFolders.map { name ->
            GalleryListItem.FolderCard(
                folderName = name,
                count = lockedFoldersRepo.getItemCount(name),
                previewItems = emptyList(),
                isLocked = true,
                isPinned = name in pinnedFolderNames,
            )
        }

        val folderCards = when (albumSortOrder) {
            AlbumSortOrder.NAME -> rawFolderCards.sortedWith(
                compareByDescending<GalleryListItem.FolderCard> { it.isPinned }.thenBy { it.folderName.lowercase() }
            )
            AlbumSortOrder.COUNT -> rawFolderCards.sortedWith(
                compareByDescending<GalleryListItem.FolderCard> { it.isPinned }.thenByDescending { it.count }
            )
            AlbumSortOrder.RECENT -> rawFolderCards.sortedWith(
                compareByDescending<GalleryListItem.FolderCard> { it.isPinned }
                    .thenByDescending { it.previewItems.firstOrNull()?.effectiveTimeMs ?: 0L }
            )
        }

        val customAlbumCards = customAlbums.map { album ->
            val ids = album.itemIds.toSet()
            val albumItems = items.filter { it.id in ids }
            val cover = album.coverItemId?.let { cid -> albumItems.find { it.id == cid } }
            val previewItems = if (cover != null) {
                (listOf(cover) + albumItems.filter { it.id != cover.id }).take(4)
            } else {
                albumItems.take(4)
            }
            GalleryListItem.CustomAlbumCard(albumName = album.name, count = album.itemIds.size, previewItems = previewItems)
        }
        return buildList {
            if (customAlbumCards.isNotEmpty()) {
                add(GalleryListItem.Header("Album của tôi", customAlbumCards.size))
                addAll(customAlbumCards)
                if (folderCards.isNotEmpty()) {
                    add(GalleryListItem.Header("Thư mục trên máy", folderCards.size))
                }
            }
            addAll(folderCards)
        }
    }

    private fun loadItemsFromFilesystem(folderName: String, folderPath: String): List<GalleryItem> {
        val extensions = setOf(
            "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif",
            "mp4", "3gp", "mkv", "avi", "mov", "wmv", "flv", "webm", "ts", "m4v",
        )
        val app = getApplication<Application>()
        return File(folderPath).listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in extensions }
            ?.map { file ->
                val uri = try {
                    FileProvider.getUriForFile(app, "${app.packageName}.provider", file)
                } catch (_: Exception) {
                    @Suppress("DEPRECATION")
                    Uri.fromFile(file)
                }
                GalleryItem(
                    id = VaultStorage.stableNegativeId(file.absolutePath),
                    uri = uri,
                    name = file.name,
                    dateAdded = file.lastModified() / 1000L,
                    mimeType = mimeTypeOf(file),
                    folderName = folderName,
                    dateTaken = file.lastModified(),
                    fileSize = file.length(),
                    filePath = file.absolutePath,
                )
            }?.sortedByDescending { it.effectiveTimeMs } ?: emptyList()
    }

    private fun mimeTypeOf(file: File): String = when (file.extension.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; "gif" -> "image/gif"
        "webp" -> "image/webp"; "bmp" -> "image/bmp"; "heic" -> "image/heic"
        "heif" -> "image/heif"; "avif" -> "image/avif"; "mp4" -> "video/mp4"
        "3gp" -> "video/3gpp"; "mkv" -> "video/x-matroska"; "avi" -> "video/avi"
        "mov" -> "video/quicktime"; "wmv" -> "video/x-ms-wmv"; "flv" -> "video/x-flv"
        "webm" -> "video/webm"; "ts" -> "video/mp2ts"; "m4v" -> "video/x-m4v"
        else -> "application/octet-stream"
    }
}
