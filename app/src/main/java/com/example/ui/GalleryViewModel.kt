package com.example.ui
import coil.imageLoader

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.data.ApiAlbum
import com.example.data.ApiAlbumCache
import com.example.data.ApiCoverPhoto
import com.example.data.ApiCoverPhotoDirectory
import com.example.data.ApiDirectory
import com.example.data.ApiMedia
import com.example.data.ApiSubFolder
import com.example.data.ApiSubFolderCache
import com.example.data.PiGalleryApi
import com.example.data.PreferencesManager
import com.example.util.TvFeatureCapabilities
import com.example.util.TvModeHelper
import com.example.util.VersionComparator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.io.IOException

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

sealed interface LoginUiState {
    object Idle : LoginUiState
    object Loading : LoginUiState
    data class Success(val message: String) : LoginUiState
    data class Error(val message: String) : LoginUiState
}

sealed interface GalleryUiState {
    object Loading : GalleryUiState
    data class Success(val directory: ApiDirectory, val contextKey: String = "") : GalleryUiState
    data class Error(val message: String) : GalleryUiState
}

enum class GalleryViewMode {
    FOLDER, DATE
}


sealed interface PersonsUiState {
    object Loading : PersonsUiState
    data class Success(val persons: List<com.example.data.ApiPerson>) : PersonsUiState
    data class Error(val message: String) : PersonsUiState
}

sealed interface AlbumsUiState {
    object Loading : AlbumsUiState
    data class Success(val albums: List<ApiAlbum>) : AlbumsUiState
    data class Error(val message: String) : AlbumsUiState
}

sealed interface RediscoverUiState {
    object Loading : RediscoverUiState
    data class Success(val groupedMedia: Map<Int, List<ApiMedia>>) : RediscoverUiState
    data class Error(val message: String) : RediscoverUiState
}

sealed interface SaveAlbumUiState {
    object Idle : SaveAlbumUiState
    object Saving : SaveAlbumUiState
    data class Success(val albumName: String) : SaveAlbumUiState
    data class Error(val message: String) : SaveAlbumUiState
}

sealed interface DeleteAlbumUiState {
    object Idle : DeleteAlbumUiState
    object Deleting : DeleteAlbumUiState
    data class Success(val albumName: String) : DeleteAlbumUiState
    data class Error(val message: String) : DeleteAlbumUiState
}

sealed interface AlbumRestoreUiState {
    object Idle : AlbumRestoreUiState
    data class Restoring(val completed: Int, val total: Int) : AlbumRestoreUiState
    data class Success(val restoredCount: Int) : AlbumRestoreUiState
    data class Error(val message: String, val restoredCount: Int = 0) : AlbumRestoreUiState
}

data class SharingConfigState(
    val isConfigLoaded: Boolean = false,
    val isSupportedByServer: Boolean = false,
    val isEnabled: Boolean = false,
    val isAuthenticationRequired: Boolean = true,
    val passwordProtected: Boolean = true,
    val minRole: Int = com.example.data.UserRoles.USER
) {
    fun isAvailableForRole(userRole: Int): Boolean {
        if (!isConfigLoaded || !isSupportedByServer || !isEnabled || !isAuthenticationRequired) {
            return false
        }
        return com.example.data.UserRoles.canCreateShareLinks(
            role = userRole,
            sharingMinRole = minRole,
            sharingFeatureEnabled = true
        )
    }
}

sealed interface ShareLinkUiState {
    object Idle : ShareLinkUiState
    object Creating : ShareLinkUiState
    data class Success(val shareUrl: String, val share: com.example.data.ApiShareLink) : ShareLinkUiState
    data class Error(val message: String) : ShareLinkUiState
}

sealed interface ShareLinkToastEvent {
    data class Created(val shareUrl: String) : ShareLinkToastEvent
    data class Failed(val message: String) : ShareLinkToastEvent
}

enum class ActiveTab {
    GALLERY,
    ALBUMS,
    PERSONS,
    FACE_REVIEW,
    REDISCOVER,
    SETTINGS
}

class GalleryViewModel(application: Application) : AndroidViewModel(application) {
    val prefs = PreferencesManager(application)
    val api = PiGalleryApi(application)
    val database = com.example.data.database.DatabaseProvider.getDatabase(application)
    val repo = com.example.data.GalleryRepository(database)
    val searchHistoryManager = com.example.data.SearchHistoryManager(application)
    val albumBackupManager = com.example.data.AlbumBackupManager(application)

    private fun str(@StringRes resId: Int, vararg args: Any): String =
        getApplication<Application>().getString(resId, *args)

    val localSearchHistory = searchHistoryManager.searchHistory


    // Active Navigation Tab
    private val _activeTab = MutableStateFlow(ActiveTab.GALLERY)
    val activeTab: StateFlow<ActiveTab> = _activeTab.asStateFlow()

    private val _previousNonSettingsTab = MutableStateFlow(ActiveTab.GALLERY)
    val previousNonSettingsTab: StateFlow<ActiveTab> = _previousNonSettingsTab.asStateFlow()

    // Login/Connection State
    private val _loginState = MutableStateFlow<LoginUiState>(LoginUiState.Idle)
    val loginState: StateFlow<LoginUiState> = _loginState.asStateFlow()

    // Gallery State (Folders and Photos)
    private val _galleryState = MutableStateFlow<GalleryUiState>(GalleryUiState.Loading)
    val galleryState: StateFlow<GalleryUiState> = _galleryState.asStateFlow()

    private fun readPersistedGalleryViewMode(): GalleryViewMode =
        try { GalleryViewMode.valueOf(prefs.galleryViewMode) } catch (_: Exception) { GalleryViewMode.FOLDER }

    private fun initialPathStackForMode(mode: GalleryViewMode, defaultRoot: String = prefs.defaultRootPath): List<String> =
        if (mode == GalleryViewMode.DATE) listOf("") else buildInitialPathStack(defaultRoot)

    // Navigation Stack (list of relative path strings)
    private val _pathHistory = MutableStateFlow<List<String>>(
        initialPathStackForMode(readPersistedGalleryViewMode(), prefs.defaultRootPath)
    )
    val pathHistory: StateFlow<List<String>> = _pathHistory.asStateFlow()

    val currentPath: String
        get() = _pathHistory.value.lastOrNull() ?: ""

    // Fullscreen View Mode selection
    private val _selectedMedia = MutableStateFlow<ApiMedia?>(null)
    val selectedMedia: StateFlow<ApiMedia?> = _selectedMedia.asStateFlow()

    private val _activeMediaList = MutableStateFlow<List<ApiMedia>>(emptyList())
    val activeMediaList: StateFlow<List<ApiMedia>> = _activeMediaList.asStateFlow()

    private val _showWithoutTagsOrPerson = MutableStateFlow(false)
    val showWithoutTagsOrPerson: StateFlow<Boolean> = _showWithoutTagsOrPerson.asStateFlow()

    // Per-media monotonic reload version (keyed by normalized relativePath) to force
    // Coil + OkHttp to re-fetch updated image bytes & thumbnails after XMP edits.
    private val _mediaReloadVersions = MutableStateFlow<Map<String, Long>>(emptyMap())
    val mediaReloadVersions: StateFlow<Map<String, Long>> = _mediaReloadVersions.asStateFlow()
    
    val videoFinished = MutableSharedFlow<Unit>(replay = 0)

    fun emitVideoFinished() {
        viewModelScope.launch { videoFinished.emit(Unit) }
    }

    // Albums List State
    private val _albumsState = MutableStateFlow<AlbumsUiState>(AlbumsUiState.Loading)
    val albumsState: StateFlow<AlbumsUiState> = _albumsState.asStateFlow()

    private val _personsState = MutableStateFlow<PersonsUiState>(PersonsUiState.Loading)
    val personsState: StateFlow<PersonsUiState> = _personsState.asStateFlow()

    private val _selectedPerson = MutableStateFlow<com.example.data.ApiPerson?>(null)
    val selectedPerson: StateFlow<com.example.data.ApiPerson?> = _selectedPerson.asStateFlow()

    private val _personContentState = MutableStateFlow<GalleryUiState?>(null)
    val personContentState: StateFlow<GalleryUiState?> = _personContentState.asStateFlow()


    // Selected Album for detail view (null means viewing albums list)
    private val _selectedAlbum = MutableStateFlow<ApiAlbum?>(null)
    val selectedAlbum: StateFlow<ApiAlbum?> = _selectedAlbum.asStateFlow()

    // Loaded Media content for the selected album
    private val _albumContentState = MutableStateFlow<GalleryUiState?>(null)
    val albumContentState: StateFlow<GalleryUiState?> = _albumContentState.asStateFlow()

    // Rediscover State (Grouped photos by Year)
    private val _rediscoverState = MutableStateFlow<RediscoverUiState>(RediscoverUiState.Loading)
    val rediscoverState: StateFlow<RediscoverUiState> = _rediscoverState.asStateFlow()

    // Preserved per-tab UI filter & expansion states across tab switches and detail navigation
    data class SavedScrollPosition(val index: Int = 0, val offset: Int = 0)
    private val scrollPositions = android.util.LruCache<String, SavedScrollPosition>(128)
    private val scrollKeyOwnerSeq = java.util.concurrent.atomic.AtomicLong(0L)
    private val activeScrollKeyOwners = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun claimScrollKeyOwner(key: String): Long {
        val token = scrollKeyOwnerSeq.incrementAndGet()
        activeScrollKeyOwners[key] = token
        return token
    }

    fun getScrollPosition(key: String): SavedScrollPosition =
        scrollPositions.get(key) ?: SavedScrollPosition()

    fun saveScrollPosition(key: String, index: Int, offset: Int, ownerToken: Long? = null) {
        if (ownerToken != null && activeScrollKeyOwners[key] != ownerToken) {
            return
        }
        scrollPositions.put(key, SavedScrollPosition(index.coerceAtLeast(0), offset.coerceAtLeast(0)))
    }

    private val _albumsFilterQuery = MutableStateFlow("")
    val albumsFilterQuery: StateFlow<String> = _albumsFilterQuery.asStateFlow()

    private val _isAlbumsSearchActive = MutableStateFlow(false)
    val isAlbumsSearchActive: StateFlow<Boolean> = _isAlbumsSearchActive.asStateFlow()

    fun setAlbumsFilterQuery(query: String) {
        _albumsFilterQuery.value = query
    }

    fun setAlbumsSearchActive(active: Boolean, clearQueryOnClose: Boolean = false) {
        _isAlbumsSearchActive.value = active
        if (!active && clearQueryOnClose) {
            _albumsFilterQuery.value = ""
        }
    }

    fun toggleAlbumsSearchActive() {
        val next = !_isAlbumsSearchActive.value
        _isAlbumsSearchActive.value = next
        if (!next) {
            _albumsFilterQuery.value = ""
        }
    }

    private val _personsFilterQuery = MutableStateFlow("")
    val personsFilterQuery: StateFlow<String> = _personsFilterQuery.asStateFlow()

    private val _isPersonsSearchActive = MutableStateFlow(false)
    val isPersonsSearchActive: StateFlow<Boolean> = _isPersonsSearchActive.asStateFlow()

    private val _faceReviewTabState = MutableStateFlow(FaceReviewTabState())
    val faceReviewTabState: StateFlow<FaceReviewTabState> = _faceReviewTabState.asStateFlow()
    private var faceReviewTabLoadJob: kotlinx.coroutines.Job? = null
    private val faceReviewTabLoadSeq = java.util.concurrent.atomic.AtomicInteger(0)

    fun updateFaceReviewTabState(transform: (FaceReviewTabState) -> FaceReviewTabState) {
        _faceReviewTabState.update(transform)
    }

    fun resetFaceReviewTabState() {
        faceReviewTabLoadJob?.cancel()
        faceReviewTabLoadJob = null
        faceReviewTabLoadSeq.incrementAndGet()
        _faceReviewTabState.value = FaceReviewTabState()
    }

    fun isFaceReviewTabLoadingInFlight(): Boolean = faceReviewTabLoadJob?.isActive == true

    fun loadFaceReviewTabOverview(
        limit: Int = _faceReviewTabState.value.unknownLimit,
        isRefresh: Boolean = false,
        fresh: Boolean = isRefresh
    ) {
        val requestSeq = faceReviewTabLoadSeq.incrementAndGet()
        _faceReviewTabState.update { current ->
            val showPullRefresh = isRefresh && current.overview != null
            current.copy(
                unknownLimit = limit,
                isLoading = !showPullRefresh,
                isRefreshing = showPullRefresh,
                errorMessage = null
            )
        }
        faceReviewTabLoadJob?.cancel()
        faceReviewTabLoadJob = viewModelScope.launch(faceReviewBackgroundDispatcher) {
            val result = loadFaceReviewOverview(limit = limit, fresh = fresh)
            if (requestSeq != faceReviewTabLoadSeq.get()) return@launch
            result
                .onSuccess { data ->
                    if (data.enabled) {
                        updateFaceReviewPendingCount(data.totalPending)
                    }
                    val validIds = buildSet {
                        data.people.forEach { p -> p.items.forEach { add(it.id) } }
                        data.unknownClusters.forEach { c -> c.items.forEach { add(it.id) } }
                        data.unknownSingles.forEach { add(it.id) }
                    }
                    updateFaceReviewTabState { cur ->
                        val prunedSelected = cur.selectedIds.intersect(validIds)
                        val prunedFull = cur.fullPhotoItemIds.intersect(validIds)
                        val routeStillValid = when (val r = cur.route) {
                            FaceReviewRoute.Overview -> true
                            is FaceReviewRoute.Person -> data.people.any { it.name == r.name && it.items.isNotEmpty() }
                            is FaceReviewRoute.Cluster -> data.unknownClusters.any { it.clusterId == r.clusterId && it.items.isNotEmpty() }
                            FaceReviewRoute.Singles -> data.unknownSingles.isNotEmpty()
                            FaceReviewRoute.AllUnknown -> data.unknownClusters.any { it.items.isNotEmpty() } || data.unknownSingles.isNotEmpty()
                        }
                        if (!routeStillValid) {
                            cur.copy(
                                overview = data,
                                route = FaceReviewRoute.Overview,
                                selectedIds = emptySet(),
                                fullPhotoItemIds = emptySet(),
                                assignPersonInput = "",
                                showOtherPersonBar = false,
                                isLoading = false,
                                isRefreshing = false,
                                errorMessage = null
                            )
                        } else {
                            cur.copy(
                                overview = data,
                                selectedIds = prunedSelected,
                                fullPhotoItemIds = prunedFull,
                                isLoading = false,
                                isRefreshing = false,
                                errorMessage = null
                            )
                        }
                    }
                }
                .onFailure { err ->
                    updateFaceReviewTabState {
                        it.copy(
                            errorMessage = err.localizedMessage ?: err.message ?: "Failed to load face review",
                            isLoading = false,
                            isRefreshing = false
                        )
                    }
                }
        }
    }

    fun setPersonsFilterQuery(query: String) {
        _personsFilterQuery.value = query
    }

    fun setPersonsSearchActive(active: Boolean, clearQueryOnClose: Boolean = false) {
        _isPersonsSearchActive.value = active
        if (!active && clearQueryOnClose) {
            _personsFilterQuery.value = ""
        }
    }

    fun togglePersonsSearchActive() {
        val next = !_isPersonsSearchActive.value
        _isPersonsSearchActive.value = next
        if (!next) {
            _personsFilterQuery.value = ""
        }
    }

    private val _rediscoverExpandedYears = MutableStateFlow<Set<Int>>(emptySet())
    val rediscoverExpandedYears: StateFlow<Set<Int>> = _rediscoverExpandedYears.asStateFlow()

    fun toggleRediscoverYear(year: Int) {
        val current = _rediscoverExpandedYears.value
        _rediscoverExpandedYears.value = if (year in current) current - year else current + year
    }

    private val _selectedSettingsTab = MutableStateFlow(0)
    val selectedSettingsTab: StateFlow<Int> = _selectedSettingsTab.asStateFlow()

    fun setSelectedSettingsTab(tabIndex: Int) {
        _selectedSettingsTab.value = tabIndex
    }

    val rediscoverDays = MutableStateFlow(prefs.rediscoverDays)
    val slideshowDuration = MutableStateFlow(prefs.slideshowDuration)
    val peopleFallbackToKeywords = MutableStateFlow(prefs.peopleFallbackToKeywords)
    val autoCheckUpdates = MutableStateFlow(prefs.autoCheckUpdates)

    sealed interface UpdateState {
        object Idle : UpdateState
        object Checking : UpdateState
        data class UpToDate(val currentVersion: String) : UpdateState
        data class NewRelease(val tagName: String, val releaseUrl: String, val releaseNotes: String) : UpdateState
        data class Error(val message: String) : UpdateState
    }

    private val _updateState = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val updateState: StateFlow<UpdateState> = _updateState.asStateFlow()

    // Multi-Selection State (for sharing several images)
    private val _isSelectMode = MutableStateFlow(false)
    val isSelectMode: StateFlow<Boolean> = _isSelectMode.asStateFlow()

    private val _selectedMediaForShare = MutableStateFlow<Set<ApiMedia>>(emptySet())
    val selectedMediaForShare: StateFlow<Set<ApiMedia>> = _selectedMediaForShare.asStateFlow()

    // Fields initialized with saved preferences
    val savedServerUrl = MutableStateFlow(prefs.serverUrl)
    val savedUsername = MutableStateFlow(prefs.username)
    val savedPassword = MutableStateFlow(prefs.password)
    val isLoggedIn = MutableStateFlow(prefs.isLoggedIn)

    // User role & Saved Search Album permissions
    private var lastPermissionsSyncMs: Long = 0L
    private val _userRole = MutableStateFlow(prefs.userRole)
    val userRole: StateFlow<Int> = _userRole.asStateFlow()

    private val _canManageAlbums = MutableStateFlow(computeCanManageAlbums())
    val canManageAlbums: StateFlow<Boolean> = _canManageAlbums.asStateFlow()

    private val _saveAlbumState = MutableStateFlow<SaveAlbumUiState>(SaveAlbumUiState.Idle)
    val saveAlbumState: StateFlow<SaveAlbumUiState> = _saveAlbumState.asStateFlow()

    private val _deleteAlbumState = MutableStateFlow<DeleteAlbumUiState>(DeleteAlbumUiState.Idle)
    val deleteAlbumState: StateFlow<DeleteAlbumUiState> = _deleteAlbumState.asStateFlow()

    private val _recoverableAlbums = MutableStateFlow<List<com.example.data.BackedUpAlbum>>(emptyList())
    val recoverableAlbums: StateFlow<List<com.example.data.BackedUpAlbum>> = _recoverableAlbums.asStateFlow()

    private val _albumRestoreState = MutableStateFlow<AlbumRestoreUiState>(AlbumRestoreUiState.Idle)
    val albumRestoreState: StateFlow<AlbumRestoreUiState> = _albumRestoreState.asStateFlow()

    private val _sharingConfig = MutableStateFlow(buildSharingConfigState())
    val sharingConfig: StateFlow<SharingConfigState> = _sharingConfig.asStateFlow()

    private val _canCreateShareLink = MutableStateFlow(computeCanCreateShareLink())
    val canCreateShareLink: StateFlow<Boolean> = _canCreateShareLink.asStateFlow()

    private val _sharingPasswordProtected = MutableStateFlow(prefs.sharingPasswordProtected)
    val sharingPasswordProtected: StateFlow<Boolean> = _sharingPasswordProtected.asStateFlow()

    private val _shareLinkState = MutableStateFlow<ShareLinkUiState>(ShareLinkUiState.Idle)
    val shareLinkState: StateFlow<ShareLinkUiState> = _shareLinkState.asStateFlow()

    private val _shareLinkToastEvents = MutableSharedFlow<ShareLinkToastEvent>(extraBufferCapacity = 4)
    val shareLinkToastEvents: SharedFlow<ShareLinkToastEvent> = _shareLinkToastEvents.asSharedFlow()

    private fun buildSharingConfigState(): SharingConfigState {
        return SharingConfigState(
            isConfigLoaded = prefs.sharingConfigLoaded,
            isSupportedByServer = prefs.sharingSupportedByServer,
            isEnabled = prefs.sharingFeatureEnabled,
            isAuthenticationRequired = prefs.sharingAuthenticationRequired,
            passwordProtected = prefs.sharingPasswordProtected,
            minRole = prefs.sharingMinRole
        )
    }

    private fun computeCanManageAlbums(): Boolean {
        return com.example.data.UserRoles.canManageAlbums(
            role = prefs.userRole,
            albumWriteMinRole = prefs.albumWriteMinRole,
            albumFeatureEnabled = prefs.albumFeatureEnabled,
            userCanCreateAlbumsOverride = prefs.userCanCreateAlbumsOverride
        )
    }

    private fun computeCanCreateShareLink(): Boolean {
        return buildSharingConfigState().isAvailableForRole(prefs.userRole)
    }

    internal fun syncPermissionStateFlows() {
        val currentSharingConfig = buildSharingConfigState()
        val canShare = currentSharingConfig.isAvailableForRole(prefs.userRole)
        _userRole.value = prefs.userRole
        _sharingConfig.value = currentSharingConfig
        _canManageAlbums.value = computeCanManageAlbums()
        _canCreateShareLink.value = canShare
        _sharingPasswordProtected.value = currentSharingConfig.passwordProtected

        isXmpEditorExtensionInstalled.value = prefs.xmpEditorExtensionInstalled
        isXmpEditorExtensionChecked.value = prefs.xmpEditorExtensionChecked
        isXmpEditorCanEdit.value = prefs.xmpEditorCanEdit
        xmpEditorMinEditRole.value = prefs.xmpEditorMinEditRole
        isXmpEditorFaceRecognitionEnabled.value = prefs.xmpEditorFaceRecognitionEnabled
        isXmpEditorEnabled.value = prefs.isXmpEditorEffectivelyEnabled
        xmpEditorLastFiveTags.value = prefs.xmpEditorLastFiveTags
        if (!tvCapabilities().allowXmpMetadataEditor || !prefs.isXmpEditorEffectivelyEnabled || !prefs.xmpEditorFaceRecognitionEnabled) {
            _faceReviewPendingCount.value = 0
            if (_activeTab.value == ActiveTab.FACE_REVIEW) {
                _activeTab.value = ActiveTab.PERSONS
            }
        }
    }

    // Reactive Visual Settings StateFlows
    val showDirectoryItemCount = MutableStateFlow(prefs.showDirectoryItemCount)
    val showTagBadge = MutableStateFlow(prefs.showTagBadge)
    val itemsPerRow = MutableStateFlow(prefs.itemsPerRow)
    val itemsPerRowPortrait = MutableStateFlow(prefs.itemsPerRowPortrait)
    val itemsPerRowLandscape = MutableStateFlow(prefs.itemsPerRowLandscape)
    val cornerRadius = MutableStateFlow(prefs.cornerRadius)
    val spacing = MutableStateFlow(prefs.spacing)
    val aspectRatio = MutableStateFlow(prefs.aspectRatio)
    val themeColorOption = MutableStateFlow(prefs.themeColor)
    val themeMode = MutableStateFlow(prefs.themeMode)
    val appLanguage = MutableStateFlow(com.example.util.LocaleHelper.normalizeLanguageTag(prefs.appLanguage))
    val maxBrightnessEnabled = MutableStateFlow(prefs.maxBrightnessEnabled)
    val defaultRootPath = MutableStateFlow(prefs.defaultRootPath)
    val dismissGestureEnabled = MutableStateFlow(prefs.dismissGestureEnabled)
    val showMetadataGestureEnabled = MutableStateFlow(prefs.showMetadataGestureEnabled)
    private fun tvCapabilities(): TvFeatureCapabilities =
        TvModeHelper.capabilitiesFor(getApplication())

    val isBiometricLockEnabled = MutableStateFlow(prefs.biometricLockEnabled)
    val isAppLocked = MutableStateFlow(if (tvCapabilities().allowItemLocking) prefs.biometricLockEnabled else false)
    val protectedFolders = MutableStateFlow(prefs.getProtectedFolders())
    val hideProtectedItems = MutableStateFlow(prefs.hideProtectedItems)

    // Search and directory flattening states
    val isSearchActive = MutableStateFlow(false)
    val searchQuery = MutableStateFlow("")
    val isXmpEditorExtensionInstalled = MutableStateFlow(prefs.xmpEditorExtensionInstalled)
    val isXmpEditorExtensionChecked = MutableStateFlow(prefs.xmpEditorExtensionChecked)
    val isXmpEditorCanEdit = MutableStateFlow(prefs.xmpEditorCanEdit)
    val xmpEditorMinEditRole = MutableStateFlow(prefs.xmpEditorMinEditRole)
    val isXmpEditorFaceRecognitionEnabled = MutableStateFlow(prefs.xmpEditorFaceRecognitionEnabled)
    val isXmpEditorChecking = MutableStateFlow(false)
    val isXmpEditorEnabled = MutableStateFlow(prefs.isXmpEditorEffectivelyEnabled)
    val xmpEditorLastFiveTags = MutableStateFlow(prefs.xmpEditorLastFiveTags)
    private val _faceReviewPendingCount = MutableStateFlow(0)
    val faceReviewPendingCount: StateFlow<Int> = _faceReviewPendingCount.asStateFlow()
    @Volatile
    private var lastFaceReviewCountCheckMs: Long = 0L
    private val isRefreshingFaceReviewCount = java.util.concurrent.atomic.AtomicBoolean(false)
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val faceReviewBackgroundDispatcher = Dispatchers.IO.limitedParallelism(1)
    private var faceReviewBackgroundJob: kotlinx.coroutines.Job? = null
    private var xmpCapabilityBackgroundJob: kotlinx.coroutines.Job? = null
    @Volatile
    private var cachedXmpTaxonomy: com.example.data.XmpTaxonomy? = null
    @Volatile
    private var cachedXmpTaxonomyFetchedAtMs: Long = 0L
    @Volatile
    private var cachedXmpPeople: List<com.example.data.XmpKnownPerson>? = null
    private var xmpSyncDebounceJob: kotlinx.coroutines.Job? = null
    private val xmpPendingSyncDirs = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val xmpPendingIncludePersons = java.util.concurrent.atomic.AtomicBoolean(false)
    val isFlattened = MutableStateFlow(false)
    val galleryViewMode = MutableStateFlow(readPersistedGalleryViewMode())
    val networkConnectionInfo = MutableStateFlow(NetworkConnectionInfo())

    private val cachedFolderDirectories = android.util.LruCache<String, ApiDirectory>(32)
    private val cachedAlbumDirectories = android.util.LruCache<String, ApiDirectory>(24)
    private val cachedPersonDirectories = android.util.LruCache<String, ApiDirectory>(24)
    private val cachedFlattenedMedia = android.util.LruCache<String, List<ApiMedia>>(4)
    private val cachedYearMedia = android.util.LruCache<String, List<ApiMedia>>(24)
    private val cachedMonthMedia = android.util.LruCache<String, List<ApiMedia>>(60)
    private val cachedYearMonthFolders = android.util.LruCache<String, List<ApiSubFolder>>(24)
    private val cachedDateRootFolders = android.util.LruCache<String, List<ApiSubFolder>>(8)
    private val lastBackgroundSyncTime = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val lastDateRootSyncTime = java.util.concurrent.ConcurrentHashMap<String, Long>()

    internal fun folderCacheKey(path: String): String =
        path.trim('/').replace("\\", "/").ifEmpty { "ROOT" }

    internal fun cacheFolderDirectory(path: String, directory: ApiDirectory) {
        cachedFolderDirectories.put(folderCacheKey(path), directory)
    }

    private fun cacheCurrentDisplayedFolderIfApplicable() {
        if (galleryViewMode.value == GalleryViewMode.FOLDER && !isFlattened.value && searchQuery.value.isEmpty()) {
            val currentSuccess = _galleryState.value as? GalleryUiState.Success ?: return
            val key = folderCacheKey(currentPath)
            if (cachedFolderDirectories.get(key) == null &&
                currentSuccess.contextKey == buildGalleryContextKey(path = currentPath)
            ) {
                cachedFolderDirectories.put(key, currentSuccess.directory)
            }
        }
    }

    private fun emitGallerySuccessIfChanged(sortedDirectory: ApiDirectory, requestContextKey: String) {
        val current = _galleryState.value as? GalleryUiState.Success
        if (current != null && current.contextKey == requestContextKey && current.directory == sortedDirectory) {
            return
        }
        _galleryState.value = GalleryUiState.Success(sortedDirectory, requestContextKey)
    }
    private val fetchSemaphore = Semaphore(6)
    private val dateSyncSemaphore = Semaphore(4)
    private val reauthMutex = Mutex()
    private var backgroundSyncJob: kotlinx.coroutines.Job? = null
    private var directoryLoadJob: kotlinx.coroutines.Job? = null
    private val directoryLoadSeq = java.util.concurrent.atomic.AtomicInteger(0)
    private val galleryRefreshTimeoutSeq = java.util.concurrent.atomic.AtomicInteger(0)
    private var dateIndexJob: kotlinx.coroutines.Job? = null
    private var networkCallback: android.net.ConnectivityManager.NetworkCallback? = null
    private var urlProbeJob: kotlinx.coroutines.Job? = null
    private var personsLoadJob: kotlinx.coroutines.Job? = null
    private val personsLoadSeq = java.util.concurrent.atomic.AtomicInteger(0)
    private var personContentJob: kotlinx.coroutines.Job? = null
    private val personContentSeq = java.util.concurrent.atomic.AtomicInteger(0)
    private var albumsLoadJob: kotlinx.coroutines.Job? = null
    private val albumsLoadSeq = java.util.concurrent.atomic.AtomicInteger(0)
    private var albumContentJob: kotlinx.coroutines.Job? = null
    private val albumContentSeq = java.util.concurrent.atomic.AtomicInteger(0)
    private var rediscoverLoadJob: kotlinx.coroutines.Job? = null
    private val rediscoverLoadSeq = java.util.concurrent.atomic.AtomicInteger(0)

    private val _availableDateYears = MutableStateFlow<List<Int>>(emptyList())
    val availableDateYears: StateFlow<List<Int>> = _availableDateYears.asStateFlow()

    private val _isDateIndexLoading = MutableStateFlow(false)
    val isDateIndexLoading: StateFlow<Boolean> = _isDateIndexLoading.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _isAlbumsRefreshing = MutableStateFlow(false)
    val isAlbumsRefreshing: StateFlow<Boolean> = _isAlbumsRefreshing.asStateFlow()

    private val _isAlbumContentRefreshing = MutableStateFlow(false)
    val isAlbumContentRefreshing: StateFlow<Boolean> = _isAlbumContentRefreshing.asStateFlow()

    private val _isPersonsRefreshing = MutableStateFlow(false)
    val isPersonsRefreshing: StateFlow<Boolean> = _isPersonsRefreshing.asStateFlow()

    private val _isPersonContentRefreshing = MutableStateFlow(false)
    val isPersonContentRefreshing: StateFlow<Boolean> = _isPersonContentRefreshing.asStateFlow()

    private val _isRediscoverRefreshing = MutableStateFlow(false)
    val isRediscoverRefreshing: StateFlow<Boolean> = _isRediscoverRefreshing.asStateFlow()

    fun setGalleryViewMode(mode: GalleryViewMode) {
        if (mode != GalleryViewMode.DATE) {
            dateIndexJob?.cancel()
            _isDateIndexLoading.value = false
        }
        galleryViewMode.value = mode
        prefs.galleryViewMode = mode.name
        _pathHistory.value = initialPathStackForMode(mode)
        loadCurrentDirectory()
    }

    /**
     * Jumps directly to Date Root (year == null), a specific Year, or a specific Year + Month
     * in "View by Date", immediately issuing a targeted Search API DATE query.
     */
    fun jumpToDate(year: Int?, month: Int? = null) {
        if (galleryViewMode.value != GalleryViewMode.DATE) {
            galleryViewMode.value = GalleryViewMode.DATE
            prefs.galleryViewMode = GalleryViewMode.DATE.name
        }
        if (isSearchActive.value || searchQuery.value.isNotEmpty()) {
            isSearchActive.value = false
            showSearchSuggestions.value = false
            searchQuery.value = ""
        }
        _pathHistory.value = when {
            year == null || year <= 0 -> listOf("")
            month == null || month !in 1..12 -> listOf("", com.example.data.search.DateSearchQueryHelper.buildDatePath(year))
            else -> listOf(
                "",
                com.example.data.search.DateSearchQueryHelper.buildDatePath(year),
                com.example.data.search.DateSearchQueryHelper.buildDatePath(year, month)
            )
        }
        loadCurrentDirectory()
    }

    val searchSuggestions = MutableStateFlow<List<String>>(emptyList())
    val showSearchSuggestions = MutableStateFlow(false)

    fun setXmpEditorEnabled(enabled: Boolean) {
        if (!prefs.xmpEditorExtensionInstalled || !prefs.xmpEditorCanEdit) {
            // Fail-closed: cannot enable XMP Editor if missing or user lacks server minEditRole
            isXmpEditorEnabled.value = false
            _faceReviewPendingCount.value = 0
            if (_activeTab.value == ActiveTab.FACE_REVIEW) {
                _activeTab.value = ActiveTab.PERSONS
            }
            return
        }
        prefs.xmpEditorUserPref = if (enabled) 1 else 0
        isXmpEditorEnabled.value = enabled
        if (enabled) {
            refreshFaceReviewPendingCount(force = true)
        } else {
            faceReviewBackgroundJob?.cancel()
            _faceReviewPendingCount.value = 0
            if (_activeTab.value == ActiveTab.FACE_REVIEW) {
                _activeTab.value = ActiveTab.PERSONS
            }
        }
    }

    fun updateFaceReviewPendingCount(count: Int) {
        val sanitized = count.coerceAtLeast(0)
        _faceReviewPendingCount.value = sanitized
        if (sanitized == 0 && _activeTab.value == ActiveTab.FACE_REVIEW) {
            _activeTab.value = ActiveTab.PERSONS
        }
    }

    fun scheduleFaceReviewPendingCountRefresh(
        waitForPrimaryContent: Boolean = true,
        delayMs: Long = 1_500L,
        force: Boolean = false
    ) {
        if (!tvCapabilities().allowXmpMetadataEditor ||
            !prefs.isXmpEditorEffectivelyEnabled ||
            !prefs.xmpEditorFaceRecognitionEnabled
        ) {
            faceReviewBackgroundJob?.cancel()
            _faceReviewPendingCount.value = 0
            if (_activeTab.value == ActiveTab.FACE_REVIEW) {
                _activeTab.value = ActiveTab.PERSONS
            }
            return
        }
        val server = getActiveServerUrl().ifBlank { prefs.serverUrl }
        if (!prefs.isLoggedIn || server.isEmpty()) return

        val now = System.currentTimeMillis()
        if (!force && lastFaceReviewCountCheckMs > 0L && now - lastFaceReviewCountCheckMs < 300_000L) return
        if (!force && faceReviewBackgroundJob?.isActive == true) return

        faceReviewBackgroundJob?.cancel()
        faceReviewBackgroundJob = viewModelScope.launch(faceReviewBackgroundDispatcher) {
            if (waitForPrimaryContent) {
                if (_galleryState.value is GalleryUiState.Loading) {
                    kotlinx.coroutines.withTimeoutOrNull(4_000L) {
                        _galleryState.first { it !is GalleryUiState.Loading }
                    }
                }
                if (_albumsState.value is AlbumsUiState.Loading) {
                    kotlinx.coroutines.withTimeoutOrNull(2_000L) {
                        _albumsState.first { it !is AlbumsUiState.Loading }
                    }
                }
            }
            if (delayMs > 0L) {
                kotlinx.coroutines.delay(delayMs)
            }
            fetchFaceReviewPendingCountNow(server = server, force = force)
        }
    }

    private fun scheduleBackgroundXmpCapabilityCheck(delayMs: Long = 2_000L) {
        val server = getActiveServerUrl().ifBlank { prefs.serverUrl }
        if (!prefs.isLoggedIn || server.isEmpty()) return
        if (xmpCapabilityBackgroundJob?.isActive == true) return

        xmpCapabilityBackgroundJob = viewModelScope.launch(faceReviewBackgroundDispatcher) {
            if (_galleryState.value is GalleryUiState.Loading) {
                kotlinx.coroutines.withTimeoutOrNull(if (prefs.xmpEditorExtensionChecked) 4_000L else 3_000L) {
                    _galleryState.first { it !is GalleryUiState.Loading }
                }
            }
            val effectiveDelayMs = if (prefs.xmpEditorExtensionChecked) delayMs else delayMs.coerceAtMost(300L)
            if (effectiveDelayMs > 0L) {
                kotlinx.coroutines.delay(effectiveDelayMs)
            }
            try {
                executeAuthenticated { activeCookies, activePrefix ->
                    api.xmpEditorApi.detectCapabilities(server, activeCookies, activePrefix)
                }
                syncPermissionStateFlows()
                if (prefs.isXmpEditorEffectivelyEnabled && prefs.xmpEditorFaceRecognitionEnabled) {
                    scheduleFaceReviewPendingCountRefresh(
                        waitForPrimaryContent = true,
                        delayMs = 800L,
                        force = false
                    )
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Keep previously detected XMP editor availability on transient failure
            }
        }
    }

    fun refreshFaceReviewPendingCount(force: Boolean = false) {
        if (!tvCapabilities().allowXmpMetadataEditor ||
            !prefs.isXmpEditorEffectivelyEnabled ||
            !prefs.xmpEditorFaceRecognitionEnabled
        ) {
            _faceReviewPendingCount.value = 0
            if (_activeTab.value == ActiveTab.FACE_REVIEW) {
                _activeTab.value = ActiveTab.PERSONS
            }
            return
        }
        val server = getActiveServerUrl().ifBlank { prefs.serverUrl }
        if (!prefs.isLoggedIn || server.isEmpty()) return

        val now = System.currentTimeMillis()
        if (!force && lastFaceReviewCountCheckMs > 0L && now - lastFaceReviewCountCheckMs < 300_000L) return
        viewModelScope.launch(faceReviewBackgroundDispatcher) {
            fetchFaceReviewPendingCountNow(server = server, force = force)
        }
    }

    private suspend fun fetchFaceReviewPendingCountNow(server: String, force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && lastFaceReviewCountCheckMs > 0L && now - lastFaceReviewCountCheckMs < 300_000L) return
        if (!isRefreshingFaceReviewCount.compareAndSet(false, true)) return
        try {
            val overview = executeAuthenticated { activeCookies, activePrefix ->
                api.xmpEditorApi.getFaceReviewOverview(server, activeCookies, activePrefix, limit = 1, fresh = force)
            }
            lastFaceReviewCountCheckMs = System.currentTimeMillis()
            val pending = if (overview.enabled) overview.totalPending.coerceAtLeast(0) else 0
            updateFaceReviewPendingCount(pending)
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (_: Exception) {
            // Keep existing count on transient network failure
        } finally {
            isRefreshingFaceReviewCount.set(false)
        }
    }

    fun checkXmpEditorExtension(force: Boolean = false) {
        if (isXmpEditorChecking.value) return
        if (!force && prefs.xmpEditorExtensionChecked) {
            syncPermissionStateFlows()
            scheduleFaceReviewPendingCountRefresh(waitForPrimaryContent = true, delayMs = 800L, force = false)
            return
        }
        val server = getActiveServerUrl().ifBlank { prefs.serverUrl }
        if (server.isEmpty()) {
            syncPermissionStateFlows()
            return
        }
        isXmpEditorChecking.value = true
        viewModelScope.launch(faceReviewBackgroundDispatcher) {
            try {
                executeAuthenticated { activeCookies, activePrefix ->
                    api.xmpEditorApi.detectCapabilities(server, activeCookies, activePrefix)
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Keep known status fail-closed on transient network error
            } finally {
                syncPermissionStateFlows()
                isXmpEditorChecking.value = false
                if (prefs.isXmpEditorEffectivelyEnabled && prefs.xmpEditorFaceRecognitionEnabled) {
                    scheduleFaceReviewPendingCountRefresh(waitForPrimaryContent = false, delayMs = 400L, force = true)
                }
            }
        }
    }

    fun getXmpRelativePath(media: ApiMedia): String {
        return com.example.data.XmpEditorHelper.buildRelativeMediaPath(media, currentPath)
    }

    fun getXmpPreviewUrl(relativePath: String, minSize: Int? = null): String {
        val server = getActiveServerUrl().ifBlank { prefs.serverUrl }
        return api.xmpEditorApi.buildPreviewUrl(server, relativePath, prefs.apiPrefix, minSize)
    }

    fun getXmpDelimiter(): String = prefs.xmpEditorDelimiter.ifEmpty { "|" }

    fun getXmpMaxBatchSize(): Int = prefs.xmpEditorMaxBatchSize.coerceIn(1, 500)

    fun isXmpAutoTagEnabled(): Boolean = prefs.xmpEditorAutoTagEnabled

    fun isXmpReverseGeocodingEnabled(): Boolean = prefs.xmpEditorReverseGeocodingEnabled

    private suspend inline fun <T> runXmpSuspendCatching(crossinline block: suspend () -> T): Result<T> {
        return try {
            Result.success(block())
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun loadXmpPhotoMetadata(relativePath: String): Result<com.example.data.XmpPhotoMetadata> =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runXmpSuspendCatching {
                val server = getActiveServerUrl().ifBlank { prefs.serverUrl }
                executeAuthenticated { activeCookies, activePrefix ->
                    api.xmpEditorApi.getPhotoMetadata(server, relativePath, activeCookies, activePrefix)
                }
            }
        }

    suspend fun loadXmpTaxonomy(
        query: String = "",
        forceRefresh: Boolean = false
    ): Result<com.example.data.XmpTaxonomy> =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            if (query.isBlank() && !forceRefresh) {
                cachedXmpTaxonomy?.let { cached ->
                    val ageMs = System.currentTimeMillis() - cachedXmpTaxonomyFetchedAtMs
                    if (cached.complete || ageMs < 10_000L) {
                        return@withContext Result.success(cached)
                    }
                }
            }
            runXmpSuspendCatching {
                val server = getActiveServerUrl().ifBlank { prefs.serverUrl }
                val taxonomy = executeAuthenticated { activeCookies, activePrefix ->
                    api.xmpEditorApi.getTaxonomy(server, activeCookies, activePrefix, query = query)
                }
                if (query.isBlank()) {
                    cachedXmpTaxonomy = taxonomy
                    cachedXmpTaxonomyFetchedAtMs = System.currentTimeMillis()
                    val mergedLastFive = com.example.data.XmpEditorHelper.mergeLastFive(
                        prefs.xmpEditorLastFiveTags,
                        taxonomy.lastFive
                    )
                    prefs.xmpEditorLastFiveTags = mergedLastFive
                    xmpEditorLastFiveTags.value = mergedLastFive
                }
                taxonomy
            }
        }

    suspend fun loadXmpKnownPeople(
        query: String = "",
        forceRefresh: Boolean = false
    ): Result<List<com.example.data.XmpKnownPerson>> =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            if (query.isBlank() && !forceRefresh) {
                cachedXmpPeople?.let { return@withContext Result.success(it) }
            }
            runXmpSuspendCatching {
                val server = getActiveServerUrl().ifBlank { prefs.serverUrl }
                val people = executeAuthenticated { activeCookies, activePrefix ->
                    api.xmpEditorApi.getPeople(server, activeCookies, activePrefix, query = query)
                }
                if (query.isBlank()) {
                    cachedXmpPeople = people
                }
                people
            }
        }

    suspend fun loadXmpLocationTags(
        relativePath: String,
        locale: String = "en"
    ): Result<com.example.data.XmpLocationTagsResponse> =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runXmpSuspendCatching {
                val server = getActiveServerUrl().ifBlank { prefs.serverUrl }
                executeAuthenticated { activeCookies, activePrefix ->
                    api.xmpEditorApi.getLocationTags(
                        serverUrl = server,
                        relativePath = relativePath,
                        cookies = activeCookies,
                        apiPrefix = activePrefix,
                        locale = locale
                    )
                }
            }
        }

    suspend fun loadXmpContentTags(
        relativePath: String,
        locale: String = "en",
        clientId: String? = null,
        reqSeq: Int? = null
    ): Result<com.example.data.XmpContentTagsResponse> =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runXmpSuspendCatching {
                val server = getActiveServerUrl().ifBlank { prefs.serverUrl }
                executeAuthenticated { activeCookies, activePrefix ->
                    api.xmpEditorApi.getContentTags(
                        serverUrl = server,
                        relativePath = relativePath,
                        cookies = activeCookies,
                        apiPrefix = activePrefix,
                        locale = locale,
                        clientId = clientId,
                        reqSeq = reqSeq
                    )
                }
            }
        }

    suspend fun saveXmpPhotoMetadata(
        relativePath: String,
        tags: List<String>,
        newlyAdded: List<String>,
        rating: Int,
        faces: List<com.example.data.XmpFaceRegion>? = null,
        dismissFaceIds: List<String>? = null,
        title: String? = null,
        description: String? = null,
        label: String? = null
    ): Result<com.example.data.XmpSaveResult> =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runXmpSuspendCatching {
                val cleanPath = PiGalleryApi.cleanServerPath(relativePath)
                val server = getActiveServerUrl().ifBlank { prefs.serverUrl }
                val result = executeAuthenticated { activeCookies, activePrefix ->
                    api.xmpEditorApi.savePhotoMetadata(
                        serverUrl = server,
                        relativePath = cleanPath,
                        cookies = activeCookies,
                        apiPrefix = activePrefix,
                        tags = tags,
                        newlyAdded = newlyAdded,
                        rating = rating,
                        faces = faces,
                        dismissFaceIds = dismissFaceIds,
                        title = title,
                        description = description,
                        label = label
                    )
                }
                if (!result.saved) {
                    throw java.io.IOException(result.error ?: "Server reported metadata changes were not saved.")
                }
                val updatedLastFive = if (newlyAdded.isNotEmpty()) {
                    val nextFive = com.example.data.XmpEditorHelper.pushToLastFive(
                        prefs.xmpEditorLastFiveTags,
                        newlyAdded
                    )
                    prefs.xmpEditorLastFiveTags = nextFive
                    xmpEditorLastFiveTags.value = nextFive
                    nextFive
                } else {
                    xmpEditorLastFiveTags.value
                }
                mergeTagsIntoTaxonomyCache(newlyAdded, result.tags, updatedLastFive)
                val facesChanged = faces != null || !dismissFaceIds.isNullOrEmpty()
                val finalFaces = result.faces?.regions ?: faces
                if (facesChanged) {
                    mergePeopleIntoCache(finalFaces?.map { it.name }.orEmpty())
                }
                patchLocalMediaMetadata(
                    relativePath = cleanPath,
                    updatedTags = result.tags,
                    updatedFaces = finalFaces,
                    updatedRating = result.rating,
                    updatedTitle = result.title,
                    updatedCaption = result.description
                )
                // Preserve full image reload for single metadata saves
                invalidateAndReloadMedia(listOf(cleanPath), evictImageBitmaps = true)
                refreshDirectoryFromServerForMedia(
                    relativePath = cleanPath,
                    preserveLocalIfUnsynced = !result.dbSynced,
                    fallbackTags = result.tags,
                    fallbackRating = result.rating,
                    fallbackFaces = finalFaces,
                    fallbackTitle = result.title,
                    fallbackCaption = result.description
                )
                if (facesChanged) {
                    refreshFaceReviewPendingCount(force = true)
                }
                val parentDir = cleanPath.substringBeforeLast('/', "")
                viewModelScope.launch(Dispatchers.Main.immediate) {
                    refreshAfterXmpChanges(
                        includePersons = facesChanged,
                        affectedDirs = setOf(parentDir),
                        skipCurrentDirRefresh = (currentPath == parentDir)
                    )
                }
                result
            }
        }

    suspend fun rescanXmpPhotoFaces(
        relativePath: String,
        regions: List<com.example.data.XmpFaceRegion>
    ): Result<com.example.data.XmpPhotoFaces> =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runXmpSuspendCatching {
                val cleanPath = PiGalleryApi.cleanServerPath(relativePath)
                val server = getActiveServerUrl().ifBlank { prefs.serverUrl }
                executeAuthenticated { activeCookies, activePrefix ->
                    api.xmpEditorApi.rescanPhotoFaces(
                        serverUrl = server,
                        relativePath = cleanPath,
                        cookies = activeCookies,
                        apiPrefix = activePrefix,
                        regions = regions
                    )
                }
            }
        }

    suspend fun saveBatchXmpMetadata(
        items: List<String>,
        addTags: List<String>,
        removeTags: List<String>,
        newlyAdded: List<String>,
        rating: Int? = null,
        title: String? = null,
        description: String? = null,
        label: String? = null
    ): Result<com.example.data.XmpBatchResult> =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runXmpSuspendCatching {
                val server = getActiveServerUrl().ifBlank { prefs.serverUrl }
                val result = executeAuthenticated { activeCookies, activePrefix ->
                    api.xmpEditorApi.batchUpdateMetadata(
                        serverUrl = server,
                        cookies = activeCookies,
                        apiPrefix = activePrefix,
                        items = items,
                        addTags = addTags,
                        removeTags = removeTags,
                        newlyAdded = newlyAdded,
                        rating = rating,
                        title = title,
                        description = description,
                        label = label
                    )
                }
                if (result.saved == 0 && result.failed > 0) {
                    val firstErr = result.results.firstOrNull { !it.error.isNullOrBlank() }?.error
                    throw java.io.IOException(firstErr ?: "Batch metadata save failed (${result.failed} failed).")
                }
                val updatedLastFive = if (newlyAdded.isNotEmpty() && result.saved > 0) {
                    val nextFive = com.example.data.XmpEditorHelper.pushToLastFive(
                        prefs.xmpEditorLastFiveTags,
                        newlyAdded
                    )
                    prefs.xmpEditorLastFiveTags = nextFive
                    xmpEditorLastFiveTags.value = nextFive
                    nextFive
                } else {
                    xmpEditorLastFiveTags.value
                }
                if (result.saved > 0) {
                    mergeTagsIntoTaxonomyCache(newlyAdded, addTags, updatedLastFive)
                }
                val savedPaths = mutableListOf<String>()
                result.results.filter { it.saved }.forEach { itemRes ->
                    val cleanItem = PiGalleryApi.cleanServerPath(itemRes.item)
                    if (cleanItem.isNotEmpty()) {
                        savedPaths.add(cleanItem)
                        if (itemRes.tags != null || itemRes.rating != null ||
                            itemRes.title != null || itemRes.description != null
                        ) {
                            patchLocalMediaMetadata(
                                relativePath = cleanItem,
                                updatedTags = itemRes.tags,
                                updatedFaces = null,
                                updatedRating = itemRes.rating,
                                updatedTitle = itemRes.title,
                                updatedCaption = itemRes.description
                            )
                        }
                    }
                }
                val reloadTargets = if (savedPaths.isNotEmpty()) {
                    savedPaths
                } else if (result.saved > 0) {
                    items.map { PiGalleryApi.cleanServerPath(it) }.filter { it.isNotEmpty() }
                } else {
                    emptyList()
                }
                val affectedDirs = reloadTargets.map { it.substringBeforeLast('/', "") }.toSet()
                if (reloadTargets.isNotEmpty()) {
                    // Batch tagging only changes metadata/DB — keep unchanged full-res JPEGs cached
                    invalidateAndReloadMedia(reloadTargets, evictImageBitmaps = false)
                    affectedDirs.take(8).forEach { dirPath ->
                        refreshDirectoryFromServerForMedia(if (dirPath.isEmpty()) "dummy" else "$dirPath/dummy")
                    }
                }
                viewModelScope.launch(Dispatchers.Main.immediate) {
                    refreshAfterXmpChanges(
                        includePersons = false,
                        affectedDirs = affectedDirs,
                        skipCurrentDirRefresh = affectedDirs.contains(currentPath)
                    )
                }
                result
            }
        }

    suspend fun loadFaceReviewOverview(
        limit: Int = 500,
        fresh: Boolean = false
    ): Result<com.example.data.XmpFaceReviewOverview> =
        kotlinx.coroutines.withContext(faceReviewBackgroundDispatcher) {
            runXmpSuspendCatching {
                val server = getActiveServerUrl().ifBlank { prefs.serverUrl }
                val overview = executeAuthenticated { activeCookies, activePrefix ->
                    api.xmpEditorApi.getFaceReviewOverview(
                        server,
                        activeCookies,
                        activePrefix,
                        limit = limit,
                        fresh = fresh
                    )
                }
                lastFaceReviewCountCheckMs = System.currentTimeMillis()
                _faceReviewPendingCount.value = if (overview.enabled) overview.totalPending.coerceAtLeast(0) else 0
                overview
            }
        }

    suspend fun submitFaceReviewDecisions(
        decisions: List<com.example.data.XmpFaceDecision>
    ): Result<com.example.data.XmpFaceDecisionResult> =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runXmpSuspendCatching {
                val server = getActiveServerUrl().ifBlank { prefs.serverUrl }
                val result = executeAuthenticated { activeCookies, activePrefix ->
                    api.xmpEditorApi.decideFaceReviews(server, activeCookies, activePrefix, decisions)
                }
                if (result.confirmed == 0 && result.dismissed == 0 && result.failed > 0) {
                    throw java.io.IOException(
                        result.error ?: "Face review action failed (${result.failed} failed)."
                    )
                }
                if (result.confirmed > 0) {
                    val succeededSet = result.succeededIds.toSet()
                    val failedSet = result.failedIds.toSet()
                    val confirmedDecisions = decisions.filter { d ->
                        d.action.equals("confirm", ignoreCase = true) &&
                            when {
                                succeededSet.isNotEmpty() -> succeededSet.contains(d.id)
                                failedSet.isNotEmpty() -> !failedSet.contains(d.id)
                                else -> true
                            }
                    }
                    mergePeopleIntoCache(confirmedDecisions.mapNotNull { it.name })
                    val confirmedPaths = confirmedDecisions
                        .map { PiGalleryApi.cleanServerPath(it.relativePath) }
                        .filter { it.isNotEmpty() }
                        .distinct()
                    if (confirmedPaths.isNotEmpty()) {
                        // Bump reload versions and evict face crops/directory HTTP entries without
                        // forcing Coil to re-download hundreds of unchanged full-res gallery JPEGs.
                        invalidateAndReloadMedia(confirmedPaths, evictImageBitmaps = false)
                        val affectedDirs = confirmedPaths
                            .map { it.substringBeforeLast('/', "") }
                            .toSet()
                        scheduleDebouncedXmpSync(affectedDirs = affectedDirs, includePersons = true)
                    } else {
                        scheduleDebouncedXmpSync(affectedDirs = emptySet(), includePersons = true)
                    }
                }
                result
            }
        }

    suspend fun restoreDismissedFaceReviews(
        mode: String
    ): Result<com.example.data.XmpRestoreDismissedResult> =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runXmpSuspendCatching {
                val server = getActiveServerUrl().ifBlank { prefs.serverUrl }
                val res = executeAuthenticated { activeCookies, activePrefix ->
                    api.xmpEditorApi.restoreDismissedFaces(server, activeCookies, activePrefix, mode)
                }
                if (res.restored > 0) {
                    refreshFaceReviewPendingCount(force = true)
                }
                res
            }
        }

    suspend fun cleanupFaceReviewDb(): Result<com.example.data.XmpCleanupFaceDbResult> =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runXmpSuspendCatching {
                val server = getActiveServerUrl().ifBlank { prefs.serverUrl }
                val res = executeAuthenticated { activeCookies, activePrefix ->
                    api.xmpEditorApi.cleanupFaceReviewDb(server, activeCookies, activePrefix)
                }
                updateFaceReviewPendingCount(res.pendingFaces)
                res
            }
        }

    suspend fun resetFaceReviewWorker(): Result<Boolean> =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            runXmpSuspendCatching {
                val server = getActiveServerUrl().ifBlank { prefs.serverUrl }
                executeAuthenticated { activeCookies, activePrefix ->
                    api.xmpEditorApi.resetFaceReviewWorker(server, activeCookies, activePrefix)
                }
            }
        }

    private fun patchLocalMediaMetadata(
        relativePath: String,
        updatedTags: List<String>?,
        updatedFaces: List<com.example.data.XmpFaceRegion>?,
        updatedRating: Int? = null,
        updatedTitle: String? = null,
        updatedCaption: String? = null
    ) {
        val cleanTarget = PiGalleryApi.cleanServerPath(relativePath)
        fun patchMedia(media: ApiMedia): ApiMedia {
            val mediaRel = PiGalleryApi.cleanServerPath(getXmpRelativePath(media))
            if (!mediaRel.equals(cleanTarget, ignoreCase = true)) return media
            val prevMeta = media.metadata ?: com.example.data.ApiMediaMetadata()
            val mappedFaces = if (updatedFaces != null) {
                val imgW = prevMeta.size?.width ?: 0
                val imgH = prevMeta.size?.height ?: 0
                updatedFaces.map { f ->
                    val box = if (imgW > 0 && imgH > 0) {
                        val bw = (f.w * imgW).toInt().coerceIn(1, imgW)
                        val bh = (f.h * imgH).toInt().coerceIn(1, imgH)
                        val bl = ((f.x - f.w / 2f) * imgW).toInt().coerceIn(0, (imgW - bw).coerceAtLeast(0))
                        val bt = ((f.y - f.h / 2f) * imgH).toInt().coerceIn(0, (imgH - bh).coerceAtLeast(0))
                        com.example.data.ApiFaceBox(width = bw, height = bh, left = bl, top = bt)
                    } else null
                    com.example.data.ApiFace(name = f.name, box = box)
                }
            } else {
                prevMeta.faces
            }
            val nextTitle = if (updatedTitle != null) updatedTitle.takeIf { it.isNotEmpty() } else prevMeta.title
            val nextCaption = if (updatedCaption != null) updatedCaption.takeIf { it.isNotEmpty() } else prevMeta.caption
            return media.copy(
                metadata = prevMeta.copy(
                    keywords = updatedTags ?: prevMeta.keywords,
                    faces = mappedFaces,
                    rating = updatedRating ?: prevMeta.rating,
                    title = nextTitle,
                    caption = nextCaption
                )
            )
        }

        _selectedMedia.value?.let { current ->
            val patched = patchMedia(current)
            if (patched !== current) {
                _selectedMedia.value = patched
            }
        }
        val curActiveList = _activeMediaList.value
        if (curActiveList.isNotEmpty()) {
            val updatedActive = curActiveList.map { patchMedia(it) }
            if (updatedActive != curActiveList) {
                _activeMediaList.value = updatedActive
            }
        }
        val curUi = _galleryState.value
        if (curUi is GalleryUiState.Success) {
            val updatedList = curUi.directory.media?.map { patchMedia(it) }
            if (updatedList != null && updatedList != curUi.directory.media) {
                _galleryState.value = curUi.copy(directory = curUi.directory.copy(media = updatedList))
            }
        }
        val curAlbumUi = _albumContentState.value
        if (curAlbumUi is GalleryUiState.Success) {
            val updatedList = curAlbumUi.directory.media?.map { patchMedia(it) }
            if (updatedList != null && updatedList != curAlbumUi.directory.media) {
                _albumContentState.value = curAlbumUi.copy(directory = curAlbumUi.directory.copy(media = updatedList))
            }
        }
        val curPersonUi = _personContentState.value
        if (curPersonUi is GalleryUiState.Success) {
            val updatedList = curPersonUi.directory.media?.map { patchMedia(it) }
            if (updatedList != null && updatedList != curPersonUi.directory.media) {
                _personContentState.value = curPersonUi.copy(directory = curPersonUi.directory.copy(media = updatedList))
            }
        }
    }

    internal fun mergeTagsIntoTaxonomyCache(
        newlyAdded: List<String>,
        allUpdatedTags: List<String>,
        updatedLastFive: List<String>
    ) {
        val current = cachedXmpTaxonomy ?: return
        val existingLower = current.allTags.map { it.lowercase() }.toMutableSet()
        val mergedTags = current.allTags.toMutableList()
        val mergedCounts = current.counts.toMutableMap()
        (newlyAdded + allUpdatedTags).forEach { raw ->
            val tag = raw.trim()
            if (tag.isNotEmpty() && existingLower.add(tag.lowercase())) {
                mergedTags.add(tag)
            }
        }
        newlyAdded.forEach { raw ->
            val tag = raw.trim()
            if (tag.isNotEmpty()) {
                mergedCounts[tag] = (mergedCounts[tag] ?: 0) + 1
            }
        }
        cachedXmpTaxonomy = current.copy(
            allTags = mergedTags,
            counts = mergedCounts,
            lastFive = updatedLastFive
        )
    }

    internal fun mergePeopleIntoCache(confirmedNames: List<String>) {
        val cleanNames = confirmedNames.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleanNames.isEmpty()) return
        val current = cachedXmpPeople ?: return
        val updated = current.toMutableList()
        val indexByLower = updated.withIndex().associate { it.value.name.lowercase() to it.index }.toMutableMap()
        cleanNames.forEach { name ->
            val key = name.lowercase()
            val idx = indexByLower[key]
            if (idx != null) {
                val existing = updated[idx]
                updated[idx] = existing.copy(count = existing.count + 1)
            } else {
                indexByLower[key] = updated.size
                updated.add(com.example.data.XmpKnownPerson(name = name, count = 1))
            }
        }
        cachedXmpPeople = updated
    }

    private fun scheduleDebouncedXmpSync(
        affectedDirs: Set<String>,
        includePersons: Boolean,
        debounceMs: Long = 500L
    ) {
        xmpPendingSyncDirs.addAll(affectedDirs)
        if (includePersons) {
            xmpPendingIncludePersons.set(true)
        }
        xmpSyncDebounceJob?.cancel()
        xmpSyncDebounceJob = viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(debounceMs)
            val dirsToSync = xmpPendingSyncDirs.toSet()
            xmpPendingSyncDirs.clear()
            val syncPersons = xmpPendingIncludePersons.getAndSet(false)
            dirsToSync.take(6).forEach { dirPath ->
                refreshDirectoryFromServerForMedia(if (dirPath.isEmpty()) "dummy" else "$dirPath/dummy")
            }
            kotlinx.coroutines.withContext(Dispatchers.Main.immediate) {
                refreshAfterXmpChanges(
                    includePersons = syncPersons,
                    affectedDirs = dirsToSync,
                    skipCurrentDirRefresh = dirsToSync.contains(currentPath)
                )
            }
        }
    }

    /**
     * Evicts Coil memory/disk cache entries and OkHttp HTTP cache entries for the given media paths,
     * and bumps [mediaReloadVersions] so MediaViewerDialog and editors immediately reload fresh pixels.
     */
    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    fun invalidateAndReloadMedia(
        relativePaths: List<String>,
        evictImageBitmaps: Boolean = true
    ) {
        val cleanPaths = relativePaths
            .map { PiGalleryApi.cleanServerPath(it) }
            .filter { it.isNotEmpty() }
            .distinct()
        if (cleanPaths.isEmpty()) return

        val appContext = getApplication<Application>()
        val loader = runCatching { appContext.imageLoader }.getOrNull()
        val memCache = loader?.memoryCache
        val diskCache = loader?.diskCache

        // Pre-index known media once: O(M + P) instead of O(P * M) on large batches
        val mediaByRelPathLower: Map<String, List<ApiMedia>> = if (evictImageBitmaps) {
            buildList {
                _selectedMedia.value?.let { add(it) }
                addAll(_activeMediaList.value)
                (_galleryState.value as? GalleryUiState.Success)?.directory?.media?.let { addAll(it) }
                (_albumContentState.value as? GalleryUiState.Success)?.directory?.media?.let { addAll(it) }
                (_personContentState.value as? GalleryUiState.Success)?.directory?.media?.let { addAll(it) }
            }.groupBy { PiGalleryApi.cleanServerPath(getXmpRelativePath(it)).lowercase() }
        } else {
            emptyMap()
        }

        val httpEvictTargets = LinkedHashSet<String>()
        val updatedVersions = _mediaReloadVersions.value.toMutableMap()
        val nowStamp = System.currentTimeMillis()

        cleanPaths.forEach { rel ->
            val prevVer = updatedVersions[rel] ?: 0L
            updatedVersions[rel] = maxOf(prevVer + 1L, nowStamp)

            val parentDir = rel.substringBeforeLast('/', "")
            val encodedParent = com.example.data.XmpEditorHelper.encodeMediaPathSegments(parentDir)
            httpEvictTargets.add("/gallery/content/$encodedParent")

            val keysToEvict = mutableSetOf(
                "face_crop_${rel}_s320",
                "face_crop_${rel}_s640"
            )
            if (prevVer > 0L) {
                keysToEvict.add("face_crop_${rel}_v${prevVer}_s320")
                keysToEvict.add("face_crop_${rel}_v${prevVer}_s640")
            }

            if (evictImageBitmaps) {
                val encodedRel = com.example.data.XmpEditorHelper.encodeMediaPathSegments(rel)
                if (encodedRel.isNotEmpty()) {
                    httpEvictTargets.add(encodedRel)
                }
                keysToEvict.add("xmp_preview_${rel}_thumb")
                keysToEvict.add("xmp_preview_${rel}_1280")
                if (prevVer > 0L) {
                    keysToEvict.add("xmp_preview_${rel}_thumb_v$prevVer")
                    keysToEvict.add("xmp_preview_${rel}_1280_v$prevVer")
                }
                val previewThumbUrl = getXmpPreviewUrl(rel)
                val previewHdUrl = getXmpPreviewUrl(rel, minSize = 1280)
                if (previewThumbUrl.isNotBlank()) keysToEvict.add(previewThumbUrl)
                if (previewHdUrl.isNotBlank()) keysToEvict.add(previewHdUrl)

                mediaByRelPathLower[rel.lowercase()].orEmpty().forEach { media ->
                    keysToEvict.add("thumb_${media.id}_${media.name}")
                    val thumbUrl = getThumbnailUrl(media)
                    val preloadUrl = getPreloadMediaUrl(media)
                    val originalUrl = getOriginalMediaUrl(media)
                    if (thumbUrl.isNotBlank()) keysToEvict.add(thumbUrl)
                    if (!preloadUrl.isNullOrBlank()) keysToEvict.add(preloadUrl)
                    if (originalUrl.isNotBlank()) keysToEvict.add(originalUrl)
                    if (prevVer > 0L) {
                        if (thumbUrl.isNotBlank()) keysToEvict.add("${thumbUrl}_v$prevVer")
                        if (!preloadUrl.isNullOrBlank()) keysToEvict.add("${preloadUrl}_v$prevVer")
                        if (originalUrl.isNotBlank()) keysToEvict.add("${originalUrl}_v$prevVer")
                    }
                }
            }

            keysToEvict.forEach { key ->
                runCatching { memCache?.remove(coil.memory.MemoryCache.Key(key)) }
                runCatching { diskCache?.remove(key) }
            }
        }

        if (httpEvictTargets.isNotEmpty()) {
            api.evictUrlsFromHttpCache(*httpEvictTargets.toTypedArray())
        }
        _mediaReloadVersions.value = updatedVersions
    }

    /**
     * Fetches the saved media's parent directory directly from PiGallery2 (bypassing HTTP & delta
     * caches) so PiGallery2's DB re-indexes/serves updated metadata and reconciles viewer state.
     */
    private fun refreshDirectoryFromServerForMedia(
        relativePath: String,
        preserveLocalIfUnsynced: Boolean = false,
        fallbackTags: List<String>? = null,
        fallbackRating: Int? = null,
        fallbackFaces: List<com.example.data.XmpFaceRegion>? = null,
        fallbackTitle: String? = null,
        fallbackCaption: String? = null
    ) {
        val cleanTarget = PiGalleryApi.cleanServerPath(relativePath)
        val cleanTargetLower = cleanTarget.lowercase()
        val parentDir = cleanTarget.substringBeforeLast('/', "")
        val server = getActiveServerUrl().ifBlank { prefs.serverUrl }
        if (server.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val freshDir = executeAuthenticated { activeCookies, activePrefix ->
                    api.getGalleryContent(
                        serverUrl = server,
                        relativePath = parentDir,
                        cookies = activeCookies,
                        apiPrefix = activePrefix,
                        knownLastModified = null,
                        knownLastScanned = null,
                        forceNetwork = true
                    )
                }
                if (!freshDir.notModified) {
                    cachedFolderDirectories.put(folderCacheKey(parentDir), freshDir)
                    val freshMediaList = freshDir.media.orEmpty().map { m ->
                        val withParent = if (m.parentPath.isNullOrEmpty() && parentDir.isNotEmpty()) {
                            m.copy(parentPath = parentDir)
                        } else {
                            m
                        }
                        if (preserveLocalIfUnsynced &&
                            PiGalleryApi.cleanServerPath(getXmpRelativePath(withParent)).equals(cleanTargetLower, ignoreCase = true)
                        ) {
                            val prevMeta = withParent.metadata ?: com.example.data.ApiMediaMetadata()
                            val mappedFaces = if (fallbackFaces != null) {
                                val imgW = prevMeta.size?.width ?: 0
                                val imgH = prevMeta.size?.height ?: 0
                                fallbackFaces.map { f ->
                                    val box = if (imgW > 0 && imgH > 0) {
                                        val bw = (f.w * imgW).toInt().coerceIn(1, imgW)
                                        val bh = (f.h * imgH).toInt().coerceIn(1, imgH)
                                        val bl = ((f.x - f.w / 2f) * imgW).toInt().coerceIn(0, (imgW - bw).coerceAtLeast(0))
                                        val bt = ((f.y - f.h / 2f) * imgH).toInt().coerceIn(0, (imgH - bh).coerceAtLeast(0))
                                        com.example.data.ApiFaceBox(width = bw, height = bh, left = bl, top = bt)
                                    } else null
                                    com.example.data.ApiFace(name = f.name, box = box)
                                }
                            } else {
                                prevMeta.faces
                            }
                            val nextTitle = if (fallbackTitle != null) fallbackTitle.takeIf { it.isNotEmpty() } else prevMeta.title
                            val nextCaption = if (fallbackCaption != null) fallbackCaption.takeIf { it.isNotEmpty() } else prevMeta.caption
                            withParent.copy(
                                metadata = prevMeta.copy(
                                    keywords = fallbackTags ?: prevMeta.keywords,
                                    rating = fallbackRating ?: prevMeta.rating,
                                    faces = mappedFaces,
                                    title = nextTitle,
                                    caption = nextCaption
                                )
                            )
                        } else {
                            withParent
                        }
                    }
                    if (freshMediaList.isNotEmpty()) {
                        repo.saveDirectory(parentDir, freshMediaList)
                        val freshByRel = freshMediaList.associateBy {
                            PiGalleryApi.cleanServerPath(getXmpRelativePath(it)).lowercase()
                        }
                        _selectedMedia.value?.let { cur ->
                            val curKey = PiGalleryApi.cleanServerPath(getXmpRelativePath(cur)).lowercase()
                            freshByRel[curKey]?.let { fresh -> _selectedMedia.value = fresh }
                        }
                        val curActive = _activeMediaList.value
                        if (curActive.isNotEmpty()) {
                            var changed = false
                            val reconciled = curActive.map { item ->
                                val key = PiGalleryApi.cleanServerPath(getXmpRelativePath(item)).lowercase()
                                val match = freshByRel[key]
                                if (match != null && match != item) {
                                    changed = true
                                    match
                                } else {
                                    item
                                }
                            }
                            if (changed) {
                                _activeMediaList.value = reconciled
                            }
                        }
                        // If user is currently viewing this exact folder in Gallery, apply fresh server data
                        // directly instead of issuing a second duplicate directory fetch.
                        if (_activeTab.value == ActiveTab.GALLERY &&
                            galleryViewMode.value == GalleryViewMode.FOLDER &&
                            !isFlattened.value &&
                            searchQuery.value.isEmpty() &&
                            currentPath == parentDir
                        ) {
                            val updatedDir = freshDir.copy(media = freshMediaList)
                            emitGallerySuccessIfChanged(
                                sortDirectory(updatedDir),
                                buildGalleryContextKey(path = parentDir)
                            )
                        }
                    }
                }
            } catch (_: Exception) {
                // Non-fatal: local optimistic patch already applied
            }
        }
    }

    fun refreshAfterXmpChanges(
        includePersons: Boolean = false,
        affectedDirs: Set<String> = emptySet(),
        skipCurrentDirRefresh: Boolean = false
    ) {
        if (affectedDirs.isEmpty()) {
            cachedFolderDirectories.evictAll()
        } else {
            affectedDirs.forEach { dir ->
                cachedFolderDirectories.remove(folderCacheKey(dir))
            }
        }
        cachedAlbumDirectories.evictAll()
        if (includePersons) {
            cachedPersonDirectories.evictAll()
        }
        when (_activeTab.value) {
            ActiveTab.GALLERY -> {
                if (!skipCurrentDirRefresh) {
                    refreshCurrentDirectory()
                }
            }
            ActiveTab.ALBUMS -> {
                _selectedAlbum.value?.let { refreshAlbumContent(it) } ?: refreshAlbums()
            }
            ActiveTab.PERSONS -> {
                if (includePersons) {
                    _selectedPerson.value?.let { refreshPersonContent(it) }
                    refreshPersons()
                }
            }
            ActiveTab.FACE_REVIEW -> Unit
            ActiveTab.REDISCOVER -> refreshRediscover()
            ActiveTab.SETTINGS -> Unit
        }
        if (includePersons && _activeTab.value != ActiveTab.PERSONS) {
            refreshPersons()
        }
    }

    fun toggleSearchActive() {
        val next = !isSearchActive.value
        isSearchActive.value = next
        showSearchSuggestions.value = next
        if (!next) {
            setSearchQuery("")
            searchSuggestions.value = emptyList()
        }
    }

    fun openGlobalSearch() {
        val switchingFromOtherTab = _activeTab.value != ActiveTab.GALLERY
        if (switchingFromOtherTab) {
            setActiveTab(ActiveTab.GALLERY)
        }
        if (!isSearchActive.value || switchingFromOtherTab) {
            isSearchActive.value = true
        }
        showSearchSuggestions.value = true
    }

    fun updateSearchQueryText(query: String) {
        searchQuery.value = query
    }

    fun executeSearch() {
        showSearchSuggestions.value = false
        val currentQuery = searchQuery.value.trim()
        if (currentQuery.isNotEmpty()) {
            viewModelScope.launch {
                searchHistoryManager.addSearchQuery(currentQuery)
            }
        }
        loadCurrentDirectory()
    }

    fun setSearchQuery(query: String) {
        searchQuery.value = query
        loadCurrentDirectory()
    }

    fun removeSearchHistoryItem(query: String) {
        viewModelScope.launch {
            searchHistoryManager.removeSearchQuery(query)
        }
    }

    fun clearSearchHistory() {
        viewModelScope.launch {
            searchHistoryManager.clearHistory()
        }
    }

    fun setSearchQueryFromSuggestion(suggestion: String) {
        val current = searchQuery.value
        
        var formattedSuggestion = suggestion
        val colonIndex = suggestion.indexOf(':')
        if (colonIndex > 0 && suggestion.contains(" ")) {
            val prefix = suggestion.substring(0, colonIndex + 1)
            val value = suggestion.substring(colonIndex + 1)
            formattedSuggestion = if (!value.startsWith("\"")) {
                "$prefix\"$value\""
            } else {
                suggestion
            }
        } else if (suggestion.contains(" ") && !suggestion.startsWith("\"")) {
            formattedSuggestion = "\"$suggestion\""
        }

        // Find the boundary of the last token to replace it
        val tokens = com.example.data.search.SearchQueryParser.tokenize(current)
        val lastToken = tokens.lastOrNull() ?: ""
        
        val newQuery = if (lastToken.isNotEmpty()) {
            val lastTokenIndex = current.lastIndexOf(lastToken)
            if (lastTokenIndex != -1) {
                current.substring(0, lastTokenIndex) + formattedSuggestion
            } else {
                formattedSuggestion
            }
        } else {
            current + formattedSuggestion
        }
        
        searchQuery.value = newQuery + " "
        searchSuggestions.value = emptyList()
    }

    fun appendPrefixToSearch(prefix: String) {
        val current = searchQuery.value
        val lastSpaceIndex = current.lastIndexOf(' ')
        val newQuery = if (lastSpaceIndex != -1) {
            current.substring(0, lastSpaceIndex + 1) + prefix
        } else {
            prefix
        }
        searchQuery.value = newQuery
        fetchSearchSuggestions(newQuery)
    }

    fun removeTokenFromSearch(tokenToRemove: String) {
        val current = searchQuery.value
        val tokens = com.example.data.search.SearchQueryParser.tokenize(current).toMutableList()
        val index = tokens.lastIndexOf(tokenToRemove)
        if (index != -1) {
            tokens.removeAt(index)
        }
        val newQuery = tokens.joinToString(" ") + if (tokens.isNotEmpty()) " " else ""
        searchQuery.value = newQuery
        fetchSearchSuggestions(newQuery)
    }

    fun toggleFlattened() {
        isFlattened.value = !isFlattened.value
        loadCurrentDirectory()
    }

    fun toggleShowWithoutTagsOrPerson() {
        _showWithoutTagsOrPerson.value = !_showWithoutTagsOrPerson.value
    }

    fun setShowWithoutTagsOrPerson(enabled: Boolean) {
        _showWithoutTagsOrPerson.value = enabled
    }

    fun getFolderCoverUrl(folder: ApiSubFolder): String? {
        val cover = folder.cache?.cover ?: return null
        val coverName = cover.name
        val coverDir = cover.directory
        val cleanDirPath = coverDir.path.replace('\\', '/').trim().trim('/').let {
            if (it == "." || it == "./") "" else it.removePrefix("./").trim('/')
        }
        val cleanDirName = coverDir.name.replace('\\', '/').trim().trim('/').let {
            if (it == "." || it == "./") "" else it.removePrefix("./").trim('/')
        }
        val dirPath = when {
            cleanDirPath.isEmpty() -> cleanDirName
            cleanDirName.isEmpty() -> cleanDirPath
            else -> "$cleanDirPath/$cleanDirName"
        }
        val fullPath = if (dirPath.isEmpty()) coverName else "$dirPath/$coverName"
        val sanitizedBase = getActiveServerUrl()
        val apiPrefix = prefs.apiPrefix
        val relativePath = encodePath(fullPath)
        val suffix = resolveThumbnailSuffix(prefs.thumbnailPathSuffix)
        return if (suffix.isNotEmpty()) {
            "$sanitizedBase$apiPrefix/gallery/content/$relativePath/$suffix"
        } else {
            "$sanitizedBase$apiPrefix/gallery/content/$relativePath"
        }
    }

    private var suggestionsJob: kotlinx.coroutines.Job? = null

    fun fetchSearchSuggestions(text: String) {
        val lastToken = com.example.data.search.SearchQueryParser.tokenize(text).lastOrNull() ?: ""
        if (lastToken.isBlank() || lastToken.equals("and", ignoreCase = true) || lastToken.equals("or", ignoreCase = true)) {
            searchSuggestions.value = emptyList()
            return
        }
        
        var searchType = 100 // ANY_TEXT
        var searchValue = lastToken
        val colonIndex = lastToken.indexOf(':')

        if (colonIndex > 0) {
            val prefix = lastToken.substring(0, colonIndex).lowercase()
            searchValue = lastToken.substring(colonIndex + 1)
            
            searchType = when (prefix) {
                "tag", "keyword" -> 104
                "person" -> 105
                "position", "place" -> 106
                "caption" -> 101
                "filename", "file-name" -> 103
                "directory", "folder" -> 102
                else -> 100
            }
        }
        
        var cleanValue = searchValue
        if (cleanValue.startsWith("\"")) cleanValue = cleanValue.substring(1)
        if (cleanValue.endsWith("\"")) cleanValue = cleanValue.substring(0, cleanValue.length - 1)
        if (cleanValue.startsWith("(")) cleanValue = cleanValue.substring(1)
        if (cleanValue.endsWith(")")) cleanValue = cleanValue.substring(0, cleanValue.length - 1)

        if (cleanValue.isBlank()) {
            searchSuggestions.value = emptyList()
            return
        }

        suggestionsJob?.cancel()
        suggestionsJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val suggestions = api.getAutocompleteSuggestions(prefs.serverUrl, cleanValue, prefs.cookies, prefs.apiPrefix, searchType)
                searchSuggestions.value = suggestions
            } catch (e: Exception) {
                // Ignore
            }
        }
    }

    fun normalizeSortPath(path: String): String {
        val clean = path.replace('\\', '/').trim().trim('/').let {
            if (it == "." || it == "./") "" else it.removePrefix("./").trim('/')
        }
        return clean.ifEmpty { "root" }
    }

    fun getSortPath(): String {
        return when (_activeTab.value) {
            ActiveTab.ALBUMS -> {
                val album = _selectedAlbum.value
                if (album != null) "album_${album.name}" else "albums_root"
            }
            ActiveTab.PERSONS -> {
                val person = _selectedPerson.value
                if (person != null) "person_${person.name}" else "persons_root"
            }
            else -> {
                if (galleryViewMode.value == GalleryViewMode.DATE) {
                    val path = normalizeSortPath(currentPath)
                    if (path == "root") "date_mode_root" else "date_mode_$path"
                } else {
                    normalizeSortPath(currentPath)
                }
            }
        }
    }

    fun hasSpecificSortForCurrentPath(): Boolean {
        val pathKey = getSortPath()
        return prefs.hasFolderSort(pathKey) || prefs.hasMediaSort(pathKey)
    }

    fun getCurrentMediaSortBy(): String {
        return when (_activeTab.value) {
            ActiveTab.ALBUMS -> {
                val album = _selectedAlbum.value
                if (album != null) {
                    val albumPath = "album_${album.name}"
                    val g_mSort = prefs.getMediaSortBy("global", "date")
                    if (prefs.hasMediaSort(albumPath)) prefs.getMediaSortBy(albumPath, g_mSort) else g_mSort
                } else "name"
            }
            ActiveTab.PERSONS -> {
                val person = _selectedPerson.value
                if (person != null) {
                    val personPath = "person_${person.name}"
                    val g_mSort = prefs.getMediaSortBy("global", "date")
                    if (prefs.hasMediaSort(personPath)) prefs.getMediaSortBy(personPath, g_mSort) else g_mSort
                } else "name"
            }
            else -> {
                val isDateMode = galleryViewMode.value == GalleryViewMode.DATE
                val globalPath = if (isDateMode) "date_mode_global" else "global"
                val g_mSort = prefs.getMediaSortBy(globalPath, "date")
                val currentContextPath = getSortPath()
                if (prefs.hasMediaSort(currentContextPath)) {
                    prefs.getMediaSortBy(currentContextPath, g_mSort)
                } else {
                    g_mSort
                }
            }
        }
    }

    fun updateAlbumSort(sortBy: String, sortDir: String) {
        prefs.setAlbumSortBy(sortBy)
        prefs.setAlbumSortDirection(sortDir)
        val currentContent = _albumsState.value
        if (currentContent is AlbumsUiState.Success) {
            _albumsState.value = AlbumsUiState.Success(sortAlbums(currentContent.albums))
        } else {
            loadAlbums()
        }
    }

    fun updatePersonSort(sortBy: String, sortDir: String) {
        prefs.setPersonSortBy(sortBy)
        prefs.setPersonSortDirection(sortDir)
        val currentContent = _personsState.value
        if (currentContent is PersonsUiState.Success) {
            _personsState.value = PersonsUiState.Success(sortPersons(currentContent.persons))
        } else {
            loadPersons()
        }
    }

    fun updateSort(
        folderSortBy: String, 
        folderSortDirection: String,
        mediaSortBy: String,
        mediaSortDirection: String,
        currentFolderOnly: Boolean
    ) {
        val targetPath = if (currentFolderOnly) {
            getSortPath()
        } else if (galleryViewMode.value == GalleryViewMode.DATE) {
            "date_mode_global"
        } else {
            "global"
        }
        
        prefs.setFolderSortBy(targetPath, folderSortBy)
        prefs.setFolderSortDirection(targetPath, folderSortDirection)
        prefs.setMediaSortBy(targetPath, mediaSortBy)
        prefs.setMediaSortDirection(targetPath, mediaSortDirection)

        if (!currentFolderOnly) {
            // Clear folder-specific overrides so this folder follows global
            val currentKey = getSortPath()
            if (currentKey != targetPath) {
                prefs.removeFolderSort(currentKey)
                prefs.removeMediaSort(currentKey)
            }
        }
        
        if (_activeTab.value == ActiveTab.ALBUMS) {
            val album = _selectedAlbum.value
            if (album != null) {
                val currentContent = _albumContentState.value
                if (currentContent is GalleryUiState.Success) {
                    _albumContentState.value = GalleryUiState.Success(sortDirectory(currentContent.directory))
                } else {
                    loadAlbumContent(album)
                }
            } else {
                val currentContent = _albumsState.value
                if (currentContent is AlbumsUiState.Success) {
                    _albumsState.value = AlbumsUiState.Success(sortAlbums(currentContent.albums))
                } else {
                    loadAlbums()
                }
            }
        } else if (_activeTab.value == ActiveTab.PERSONS) {
            val person = _selectedPerson.value
            if (person != null) {
                val currentContent = _personContentState.value
                if (currentContent is GalleryUiState.Success) {
                    _personContentState.value = GalleryUiState.Success(sortDirectory(currentContent.directory))
                } else {
                    loadPersonContent(person)
                }
            } else {
                val currentContent = _personsState.value
                if (currentContent is PersonsUiState.Success) {
                    _personsState.value = PersonsUiState.Success(sortPersons(currentContent.persons))
                } else {
                    loadPersons()
                }
            }
        } else {
            val currentContent = _galleryState.value
            if (currentContent is GalleryUiState.Success) {
                _galleryState.value = GalleryUiState.Success(
                    sortDirectory(currentContent.directory),
                    currentContent.contextKey
                )
            } else {
                loadCurrentDirectory()
            }
        }
    }


    fun sortAlbums(albums: List<com.example.data.ApiAlbum>): List<com.example.data.ApiAlbum> {
        return try {
            val aSort = prefs.getAlbumSortBy("name")
            val aDir = prefs.getAlbumSortDirection("asc")
            val aAsc = aDir.lowercase() == "asc"
            
            when (aSort.lowercase()) {
                "name" -> {
                    if (aAsc) albums.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
                    else albums.sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.name })
                }
                "date" -> {
                    if (aAsc) albums.sortedBy { 
                        val t = it.cache?.youngestMedia ?: it.cache?.oldestMedia ?: 0L
                        if (t <= 0L) Long.MAX_VALUE else t
                    }
                    else albums.sortedByDescending { 
                        it.cache?.youngestMedia ?: it.cache?.oldestMedia ?: 0L 
                    }
                }
                "count" -> {
                    if (aAsc) albums.sortedBy { it.cache?.itemCount ?: 0 }
                    else albums.sortedByDescending { it.cache?.itemCount ?: 0 }
                }
                "random" -> albums.shuffled()
                else -> albums
            }
        } catch (e: Exception) {
            albums
        }
    }

    fun sortPersons(persons: List<com.example.data.ApiPerson>): List<com.example.data.ApiPerson> {
        return try {
            val pSort = prefs.getPersonSortBy("name")
            val pDir = prefs.getPersonSortDirection("asc")
            val pAsc = pDir.lowercase() == "asc"
            
            val sorted = when (pSort.lowercase()) {
                "name" -> {
                    if (pAsc) persons.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
                    else persons.sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.name })
                }
                "count" -> {
                    if (pAsc) persons.sortedBy { it.cache?.count ?: 0 }
                    else persons.sortedByDescending { it.cache?.count ?: 0 }
                }
                "random" -> persons.shuffled()
                else -> persons
            }

            // Always show favorites first (stable sort)
            val localFavs = prefs.getFavoritePersons()
            sorted.sortedByDescending { localFavs.contains(it.name) || it.isFavourite == true }
        } catch (e: Exception) {
            persons
        }
    }
    private fun getMonthNumber(dir: ApiSubFolder): Int? {
        if (dir.path.contains("month:")) {
            return dir.path.substringAfter("month:").toIntOrNull()
        }
        val name = dir.name.lowercase().trim()
        return when {
            name.contains("jan") -> 1
            name.contains("feb") -> 2
            name.contains("mär") || name.contains("mar") -> 3
            name.contains("apr") -> 4
            name.contains("mai") || name.contains("may") -> 5
            name.contains("jun") -> 6
            name.contains("jul") -> 7
            name.contains("aug") -> 8
            name.contains("sep") -> 9
            name.contains("okt") || name.contains("oct") -> 10
            name.contains("nov") -> 11
            name.contains("dez") || name.contains("dec") -> 12
            else -> null
        }
    }

    fun sortDirectory(directory: ApiDirectory): ApiDirectory {
        return try {
            val isDateMode = galleryViewMode.value == GalleryViewMode.DATE

            val defaultFSort = if (isDateMode) "date" else "name"
            val defaultFDir = if (isDateMode) "desc" else "asc"
            val defaultMSort = "date"
            val defaultMDir = if (isDateMode) "desc" else "asc"

            val globalPath = if (isDateMode) "date_mode_global" else "global"
            val g_fSort = prefs.getFolderSortBy(globalPath, defaultFSort)
            val g_fDir = prefs.getFolderSortDirection(globalPath, defaultFDir)
            val g_mSort = prefs.getMediaSortBy(globalPath, defaultMSort)
            val g_mDir = prefs.getMediaSortDirection(globalPath, defaultMDir)

            // Resolve context path specifically for this directory:
            // When in gallery, directory.path is used (normalized), never defaulting to "global"
            val contextPath = when (_activeTab.value) {
                ActiveTab.ALBUMS -> {
                    val album = _selectedAlbum.value
                    if (album != null) "album_${album.name}" else "albums_root"
                }
                ActiveTab.PERSONS -> {
                    val person = _selectedPerson.value
                    if (person != null) "person_${person.name}" else "persons_root"
                }
                else -> {
                    if (isDateMode) {
                        getSortPath()
                    } else {
                        val path = if (currentPath.isNotBlank()) currentPath else directory.path
                        normalizeSortPath(path)
                    }
                }
            }

            // Look up specific preference for this folder; if not set, fall back to global default!
            // This guarantees that "Only this folder" does NOT leak into subfolders or other folders!
            val fSort = if (prefs.hasFolderSort(contextPath)) prefs.getFolderSortBy(contextPath, g_fSort) else g_fSort
            val fDir = if (prefs.hasFolderSort(contextPath)) prefs.getFolderSortDirection(contextPath, g_fDir) else g_fDir
            val mSort = if (prefs.hasMediaSort(contextPath)) prefs.getMediaSortBy(contextPath, g_mSort) else g_mSort
            val mDir = if (prefs.hasMediaSort(contextPath)) prefs.getMediaSortDirection(contextPath, g_mDir) else g_mDir
            
            val fAsc = fDir.lowercase() == "asc"
            val mAsc = mDir.lowercase() == "asc"

            val rawDirs = directory.directories.orEmpty()
            val dirs = if (hideProtectedItems.value) rawDirs.filter { !isFolderProtected(it.path) } else rawDirs
            val isMonthFolders = dirs.isNotEmpty() && dirs.all { getMonthNumber(it) != null }
            val isYearFolders = dirs.isNotEmpty() && dirs.all { it.name.toIntOrNull() != null }

            val sortedDirs = when (fSort.lowercase()) {
                "name", "date" -> {
                    if (isMonthFolders) {
                        if (fAsc) dirs.sortedBy { getMonthNumber(it) ?: 0 }
                        else dirs.sortedByDescending { getMonthNumber(it) ?: 0 }
                    } else if (isYearFolders) {
                        if (fAsc) dirs.sortedBy { it.name.toIntOrNull() ?: 0 }
                        else dirs.sortedByDescending { it.name.toIntOrNull() ?: 0 }
                    } else {
                        if (fAsc) dirs.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
                        else dirs.sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.name })
                    }
                }
                "count" -> {
                    if (fAsc) dirs.sortedBy { it.mediaCount ?: 0 }
                    else dirs.sortedByDescending { it.mediaCount ?: 0 }
                }
                "random" -> dirs.shuffled()
                else -> dirs
            }

            val media = com.example.data.LivePhotoHelper.pairLivePhotos(directory.media.orEmpty())
            val sortedMedia = when (mSort.lowercase()) {
                "name" -> {
                    if (mAsc) media.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
                    else media.sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.name })
                }
                "date" -> {
                    if (mAsc) {
                        media.sortedWith(
                            compareBy<ApiMedia> { 
                                val time = DateUtils.getLocalTimeMs(it.metadata?.creationDate, it.metadata?.creationDateOffset, isVideo = it.isVideo)
                                if (time <= 0L) Long.MAX_VALUE else time
                            }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                        )
                    } else {
                        media.sortedWith(
                            compareByDescending<ApiMedia> { 
                                DateUtils.getLocalTimeMs(it.metadata?.creationDate, it.metadata?.creationDateOffset, isVideo = it.isVideo)
                            }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                        )
                    }
                }
                "random" -> media.shuffled()
                else -> media
            }

            directory.copy(directories = sortedDirs, media = sortedMedia)
        } catch (e: Exception) {
            directory
        }
    }

    fun parseSearchStringToQuery(searchText: String): Map<String, Any?> {
        val trimmed = searchText.trim()
        if (trimmed.isEmpty()) return emptyMap()
        val queryDto = com.example.data.search.SearchQueryParser.parse(trimmed)
        return queryDto.toJson()
    }

    init {
        registerNetworkCallback()
        try {
            checkForUpdates()
        } catch (e: Exception) {
            // Safe fallback
        }
        if (prefs.isLoggedIn && prefs.serverUrl.isNotEmpty()) {
            try {
                loadCurrentDirectory()
                loadAlbums()
                loadRediscover()
                refreshUserPermissions(force = true)
            } catch (e: Exception) {
                // Safe fallback
            }
        }
    }

    private fun registerNetworkCallback() {
        try {
            val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                ?: return
            val callback = object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) {
                    invalidateActiveServerUrl(triggerProbe = true)
                }

                override fun onLost(network: android.net.Network) {
                    invalidateActiveServerUrl(triggerProbe = true)
                }

                override fun onCapabilitiesChanged(
                    network: android.net.Network,
                    networkCapabilities: android.net.NetworkCapabilities
                ) {
                    invalidateActiveServerUrl(triggerProbe = true)
                }
            }
            cm.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        } catch (_: Exception) {
            // Safely ignore on restricted/test environments
        }
    }

    override fun onCleared() {
        super.onCleared()
        directoryLoadJob?.cancel()
        backgroundSyncJob?.cancel()
        dateIndexJob?.cancel()
        urlProbeJob?.cancel()
        suggestionsJob?.cancel()
        shareJob?.cancel()
        personsLoadJob?.cancel()
        personContentJob?.cancel()
        albumsLoadJob?.cancel()
        albumContentJob?.cancel()
        rediscoverLoadJob?.cancel()
        faceReviewBackgroundJob?.cancel()
        faceReviewTabLoadJob?.cancel()
        xmpCapabilityBackgroundJob?.cancel()
        xmpSyncDebounceJob?.cancel()
        xmpPendingSyncDirs.clear()
        xmpPendingIncludePersons.set(false)
        networkCallback?.let { cb ->
            try {
                val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                cm?.unregisterNetworkCallback(cb)
            } catch (_: Exception) {
            }
            networkCallback = null
        }
    }

    fun refreshUserPermissions(force: Boolean = false) {
        syncPermissionStateFlows()

        val now = System.currentTimeMillis()
        if (!force && (now - lastPermissionsSyncMs) < 30_000L) return

        val server = prefs.serverUrl
        val cookies = prefs.cookies
        val apiPrefix = prefs.apiPrefix
        if (server.isEmpty()) return

        lastPermissionsSyncMs = now
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val requiresAuth = prefs.username.isNotBlank()
                executeAuthenticated { activeCookies, activePrefix ->
                    api.fetchCurrentUserSession(
                        serverUrl = server,
                        cookies = activeCookies,
                        apiPrefix = activePrefix,
                        throwOnUnauthorized = requiresAuth,
                        includeXmpCapabilities = false
                    )
                }
                syncPermissionStateFlows()
                scheduleBackgroundXmpCapabilityCheck()
            } catch (_: Exception) {
                // Keep previously known permissions if session/config check fails transiently
            }
        }
    }

    fun setActiveTab(tab: ActiveTab) {
        if (tab == ActiveTab.FACE_REVIEW && !tvCapabilities().allowXmpMetadataEditor) {
            return
        }
        val previousTab = _activeTab.value
        if (previousTab != ActiveTab.SETTINGS) {
            _previousNonSettingsTab.value = previousTab
        }
        if (tab != ActiveTab.SETTINGS) {
            _previousNonSettingsTab.value = tab
        }
        _activeTab.value = tab
        // Clear multi-select mode when switching tabs to avoid stray states
        exitSelectMode()

        // Collapse inline TopAppBar search inputs when switching tabs
        if (previousTab != tab) {
            if (previousTab == ActiveTab.ALBUMS) {
                _isAlbumsSearchActive.value = false
            }
            if (previousTab == ActiveTab.PERSONS) {
                _isPersonsSearchActive.value = false
            }
            if (previousTab == ActiveTab.FACE_REVIEW) {
                _faceReviewTabState.value = _faceReviewTabState.value.copy(isPersonSearchActive = false)
            }
        }

        // Tapping an already-active tab returns from detail view (or active search) to its overview list
        if (previousTab == tab) {
            when (tab) {
                ActiveTab.GALLERY -> {
                    if (isSearchActive.value) {
                        toggleSearchActive()
                    } else if (searchQuery.value.isNotEmpty()) {
                        setSearchQuery("")
                    } else if (_pathHistory.value.size > 1) {
                        cacheCurrentDisplayedFolderIfApplicable()
                        _pathHistory.value = initialPathStackForMode(galleryViewMode.value)
                        loadCurrentDirectory()
                    }
                }
                ActiveTab.ALBUMS -> {
                    if (_selectedAlbum.value != null) {
                        selectAlbum(null)
                    } else if (_isAlbumsSearchActive.value || _albumsFilterQuery.value.isNotEmpty()) {
                        setAlbumsSearchActive(active = false, clearQueryOnClose = true)
                    }
                }
                ActiveTab.PERSONS -> {
                    if (_selectedPerson.value != null) {
                        clearSelectedPerson()
                    } else if (_isPersonsSearchActive.value || _personsFilterQuery.value.isNotEmpty()) {
                        setPersonsSearchActive(active = false, clearQueryOnClose = true)
                    }
                }
                ActiveTab.FACE_REVIEW -> {
                    val cur = _faceReviewTabState.value
                    if (cur.route != FaceReviewRoute.Overview) {
                        _faceReviewTabState.value = cur.copy(
                            route = FaceReviewRoute.Overview,
                            selectedIds = emptySet(),
                            fullPhotoItemIds = emptySet(),
                            assignPersonInput = "",
                            showOtherPersonBar = false
                        )
                    } else if (cur.isPersonSearchActive || cur.personSearchQuery.isNotEmpty()) {
                        _faceReviewTabState.value = cur.copy(
                            isPersonSearchActive = false,
                            personSearchQuery = ""
                        )
                    }
                }
                else -> {}
            }
            return
        }

        // Preserve tab context (open album/person, scroll state, loaded data); only load if needed
        if (prefs.isLoggedIn && prefs.serverUrl.isNotEmpty()) {
            when (tab) {
                ActiveTab.GALLERY -> {
                    refreshUserPermissions(force = false)
                    if (_galleryState.value !is GalleryUiState.Success) {
                        loadCurrentDirectory()
                    }
                }
                ActiveTab.ALBUMS -> {
                    refreshUserPermissions(force = false)
                    if (_albumsState.value !is AlbumsUiState.Success) {
                        loadAlbums()
                    }
                }
                ActiveTab.PERSONS -> {
                    refreshUserPermissions(force = false)
                    if (_personsState.value !is PersonsUiState.Success) {
                        loadPersons()
                    }
                    scheduleFaceReviewPendingCountRefresh(
                        waitForPrimaryContent = false,
                        delayMs = 1_500L,
                        force = false
                    )
                }
                ActiveTab.FACE_REVIEW -> {
                    refreshUserPermissions(force = false)
                }
                ActiveTab.REDISCOVER -> {
                    if (_rediscoverState.value !is RediscoverUiState.Success) {
                        loadRediscover()
                    }
                }
                ActiveTab.SETTINGS -> {
                    refreshUserPermissions(force = false)
                }
            }
        }
    }

    fun navigateBackFromSettings() {
        val rawTarget = _previousNonSettingsTab.value.takeIf { it != ActiveTab.SETTINGS } ?: ActiveTab.GALLERY
        val target = if (rawTarget == ActiveTab.FACE_REVIEW &&
            (!isXmpEditorEnabled.value || _faceReviewPendingCount.value <= 0 || !tvCapabilities().allowXmpMetadataEditor)
        ) {
            ActiveTab.PERSONS
        } else {
            rawTarget
        }
        setActiveTab(target)
    }

    fun connectAndLogin(url: String, user: String, pass: String, allowInsecureSsl: Boolean = prefs.allowInsecureSsl) {
        viewModelScope.launch(Dispatchers.IO) {
            _loginState.value = LoginUiState.Loading
            try {
                // Ensure URL has schema and clean whitespace/trailing slash
                val formattedUrl = PiGalleryApi.ensureHttpUrl(url)
                val previousServerUrl = prefs.serverUrl
                val previousLocalServerUrl = prefs.localServerUrl

                prefs.allowInsecureSsl = allowInsecureSsl
                api.updateClientSsl(allowInsecureSsl)
                com.example.util.AppImageLoaderFactory.install(getApplication(), allowInsecureSsl)

                // Clear any previous server's permission/sharing config before authenticating to the new server
                lastPermissionsSyncMs = 0L
                prefs.userRole = -1
                prefs.albumWriteMinRole = com.example.data.UserRoles.USER
                prefs.albumFeatureEnabled = true
                prefs.userCanCreateAlbumsOverride = -1
                prefs.sharingConfigLoaded = false
                prefs.sharingSupportedByServer = false
                prefs.sharingFeatureEnabled = false
                prefs.sharingAuthenticationRequired = true
                syncPermissionStateFlows()

                val (cookies, apiPrefix) = api.login(formattedUrl, user, pass)
                
                // Save settings
                prefs.serverUrl = formattedUrl
                prefs.username = user
                prefs.password = pass
                prefs.cookies = cookies
                prefs.apiPrefix = apiPrefix
                prefs.isLoggedIn = true

                // If user reconnected via the previously configured local URL (or swapped primary/local),
                // carry over the local album backup snapshot seamlessly.
                val normalizedFormatted = com.example.data.AlbumBackupManager.normalizeServerKey(formattedUrl)
                val normalizedPrevPrimary = com.example.data.AlbumBackupManager.normalizeServerKey(previousServerUrl)
                val normalizedPrevLocal = com.example.data.AlbumBackupManager.normalizeServerKey(previousLocalServerUrl)
                val normalizedCurrLocal = com.example.data.AlbumBackupManager.normalizeServerKey(prefs.localServerUrl)
                val switchedBetweenLinkedUrls = normalizedPrevPrimary.isNotEmpty() &&
                    normalizedFormatted != normalizedPrevPrimary &&
                    (
                        (normalizedPrevLocal.isNotEmpty() &&
                            com.example.data.AlbumBackupManager.hostKey(formattedUrl) == com.example.data.AlbumBackupManager.hostKey(previousLocalServerUrl)) ||
                            (normalizedCurrLocal.isNotEmpty() &&
                                com.example.data.AlbumBackupManager.hostKey(prefs.localServerUrl) == com.example.data.AlbumBackupManager.hostKey(previousServerUrl))
                        )
                if (switchedBetweenLinkedUrls) {
                    albumBackupManager.migrateBackupsIfMissing(previousServerUrl, formattedUrl)
                }

                // Sync viewmodel fields and fetch server ClientConfig (e.g. PR #1400 user album rights & Sharing config)
                savedServerUrl.value = formattedUrl
                savedUsername.value = user
                savedPassword.value = pass
                isLoggedIn.value = true
                invalidateActiveServerUrl(triggerProbe = true)
                refreshUserPermissions(force = true)

                _loginState.value = LoginUiState.Success(str(R.string.connected_successfully))
                _pathHistory.value = initialPathStackForMode(galleryViewMode.value) // Reset path history
                _activeTab.value = ActiveTab.GALLERY

                loadCurrentDirectory()
                loadAlbums()
                loadRediscover()
            } catch (e: Exception) {
                _loginState.value = LoginUiState.Error(e.localizedMessage ?: str(R.string.connection_failed))
            }
        }
    }

    private fun deduplicateMedia(mediaList: List<ApiMedia>): List<ApiMedia> {
        return mediaList.distinctBy { media ->
            "${media.parentPath?.trim('/') ?: ""}/${media.name}"
        }
    }

    private fun dateScopeRoot(): String = PiGalleryApi.cleanServerPath(prefs.defaultRootPath)

    private fun dateBucketScopeKey(cleanRoot: String = dateScopeRoot()): String {
        val serverKey = com.example.data.AlbumBackupManager.normalizeServerKey(prefs.serverUrl).ifEmpty { "LOCAL" }
        return "$serverKey|${cleanRoot.ifEmpty { "ROOT" }}"
    }

    private fun yearCacheKey(year: Int, cleanRoot: String = dateScopeRoot()): String =
        "${dateBucketScopeKey(cleanRoot)}:$year"

    private fun monthCacheKey(year: Int, month: Int, cleanRoot: String = dateScopeRoot()): String =
        "${dateBucketScopeKey(cleanRoot)}:$year-$month"

    private fun currentLocalYearMonth(): Pair<Int, Int> {
        val cal = java.util.Calendar.getInstance()
        return cal.get(java.util.Calendar.YEAR) to (cal.get(java.util.Calendar.MONTH) + 1)
    }

    private fun filterExactYear(media: List<ApiMedia>, year: Int, cleanRoot: String): List<ApiMedia> {
        return deduplicateMedia(media).filter { item ->
            com.example.data.search.DateSearchQueryHelper.matchesRootPath(item, cleanRoot) &&
                getYearFromTimestamp(
                    DateUtils.getLocalTimeMs(item.metadata?.creationDate, item.metadata?.creationDateOffset, isVideo = item.isVideo)
                ) == year
        }
    }

    private fun filterExactMonth(media: List<ApiMedia>, year: Int, month: Int, cleanRoot: String): List<ApiMedia> {
        return deduplicateMedia(media).filter { item ->
            if (!com.example.data.search.DateSearchQueryHelper.matchesRootPath(item, cleanRoot)) return@filter false
            val localMs = DateUtils.getLocalTimeMs(item.metadata?.creationDate, item.metadata?.creationDateOffset, isVideo = item.isVideo)
            val packed = DateUtils.getUtcYearAndMonth(localMs)
            val y = (packed ushr 8).toInt()
            val m = (packed and 0xFFL).toInt()
            y == year && m == month
        }
    }

    private sealed interface DateFetchOutcome {
        data class Success(val media: List<ApiMedia>) : DateFetchOutcome
        data class Failure(val error: Throwable) : DateFetchOutcome
    }

    private fun isDateRootPath(path: String): Boolean =
        com.example.data.search.DateSearchQueryHelper.parseYearFromPath(path) == null &&
            com.example.data.search.DateSearchQueryHelper.parseMonthFromPath(path) == null

    private suspend fun executeDateSearchQuery(
        server: String,
        query: Map<String, Any?>,
        lowPriority: Boolean = false
    ): ApiDirectory {
        val activeServer = getActiveServerUrl().ifBlank { server }
        val queryJson = api.serializeQuery(query)
        val semaphore = if (lowPriority) dateSyncSemaphore else fetchSemaphore
        return semaphore.withPermit {
            executeAuthenticated { activeCookies, activePrefix ->
                api.search(activeServer, queryJson, activeCookies, activePrefix)
            }
        }
    }

    private fun prewarmMonthCachesForYear(year: Int, yearMedia: List<ApiMedia>, cleanRoot: String): Map<Int, List<ApiMedia>> {
        val byMonth = yearMedia.groupBy { media ->
            val localMs = DateUtils.getLocalTimeMs(media.metadata?.creationDate, media.metadata?.creationDateOffset, isVideo = media.isVideo)
            if (localMs > 0L) getMonthFromTimestamp(localMs) else 0
        }
        val monthFolders = ArrayList<ApiSubFolder>(12)
        for (m in 12 downTo 1) {
            val list = byMonth[m].orEmpty()
            cachedMonthMedia.put(monthCacheKey(year, m, cleanRoot), list)
            val visible = list.filter { !isMediaProtected(it) }
            if (visible.isNotEmpty()) {
                monthFolders.add(buildMonthSubFolder(year, m, visible))
            }
        }
        cachedYearMonthFolders.put(yearCacheKey(year, cleanRoot), monthFolders)
        return byMonth
    }

    private fun registerDiscoveredYears(years: Collection<Int>) {
        val positive = years.filter { it > 0 }
        if (positive.isEmpty()) return
        val merged = (_availableDateYears.value + positive).distinct().sortedDescending()
        _availableDateYears.value = merged
    }

    private fun buildMonthSubFolder(year: Int, month: Int, mediaList: List<ApiMedia>): ApiSubFolder {
        val firstMedia = mediaList.firstOrNull()
        val cover = firstMedia?.let {
            ApiCoverPhoto(
                name = it.name,
                directory = ApiCoverPhotoDirectory(name = "", path = it.parentPath ?: "")
            )
        }
        return ApiSubFolder(
            id = year * 100 + month,
            name = if (month > 0) getMonthName(month) else str(R.string.undated),
            path = "year:$year/month:$month",
            mediaCount = mediaList.size,
            cache = ApiSubFolderCache(cover = cover)
        )
    }

    private fun dateBucketToYearSubFolder(bucket: com.example.data.database.DateBucketEntity): ApiSubFolder {
        val cover = bucket.coverName?.let { name ->
            ApiCoverPhoto(
                name = name,
                directory = ApiCoverPhotoDirectory(name = "", path = bucket.coverParentPath ?: "")
            )
        }
        return ApiSubFolder(
            id = bucket.year,
            name = if (bucket.year > 0) "${bucket.year}" else str(R.string.undated),
            path = "year:${bucket.year}",
            mediaCount = bucket.mediaCount,
            cache = ApiSubFolderCache(cover = cover)
        )
    }

    private fun dateBucketToMonthSubFolder(bucket: com.example.data.database.DateBucketEntity): ApiSubFolder {
        val cover = bucket.coverName?.let { name ->
            ApiCoverPhoto(
                name = name,
                directory = ApiCoverPhotoDirectory(name = "", path = bucket.coverParentPath ?: "")
            )
        }
        return ApiSubFolder(
            id = bucket.year * 100 + bucket.month,
            name = if (bucket.month in 1..12) getMonthName(bucket.month) else str(R.string.undated),
            path = "year:${bucket.year}/month:${bucket.month}",
            mediaCount = bucket.mediaCount,
            cache = ApiSubFolderCache(cover = cover)
        )
    }

    private fun createDateBucketEntity(
        scopeKey: String,
        year: Int,
        month: Int,
        media: List<ApiMedia>,
        syncedAt: Long
    ): com.example.data.database.DateBucketEntity {
        val visible = media.filter { !isMediaProtected(it) }
        val cover = visible.firstOrNull() ?: media.firstOrNull()
        return com.example.data.database.DateBucketEntity(
            scopeRoot = scopeKey,
            year = year,
            month = month,
            mediaCount = visible.size,
            coverName = cover?.name,
            coverParentPath = cover?.parentPath ?: "",
            fingerprint = com.example.data.search.DateCacheSyncPlanner.computeBucketFingerprint(media),
            lastSyncedAt = syncedAt
        )
    }

    private suspend fun persistYearAndMonthBuckets(
        scopeKey: String,
        cleanRoot: String,
        year: Int,
        yearMedia: List<ApiMedia>,
        byMonth: Map<Int, List<ApiMedia>>,
        syncedAt: Long,
        skipMediaWriteIfUnchanged: Boolean = true
    ): Boolean {
        val existingYearBucket = repo.getDateBucket(scopeKey, year, 0)
        val newYearBucket = createDateBucketEntity(scopeKey, year, 0, yearMedia, syncedAt)
        val yearChanged = existingYearBucket == null ||
            existingYearBucket.fingerprint != newYearBucket.fingerprint ||
            existingYearBucket.mediaCount != newYearBucket.mediaCount

        val bucketsToSave = ArrayList<com.example.data.database.DateBucketEntity>(13)
        bucketsToSave.add(newYearBucket)
        for (m in 1..12) {
            bucketsToSave.add(
                createDateBucketEntity(scopeKey, year, m, byMonth[m].orEmpty(), syncedAt)
            )
        }

        if (yearChanged || !skipMediaWriteIfUnchanged) {
            val (minMs, maxMs) = com.example.data.search.DateSearchQueryHelper.paddedBounds(
                com.example.data.search.DateSearchQueryHelper.yearUtcBounds(year)
            )
            val previousDb = repo.getMediaInDateRange(minMs, maxMs)?.let {
                filterExactYear(it, year, cleanRoot)
            }.orEmpty()
            repo.reconcileDateMedia(previousDb, yearMedia)
        }

        repo.saveDateBuckets(bucketsToSave)
        return yearChanged
    }

    private suspend fun refreshYearSummaryFromMonthBuckets(
        scopeKey: String,
        cleanRoot: String,
        year: Int,
        previousMonthCount: Int? = null,
        newMonthCount: Int? = null
    ): com.example.data.database.DateBucketEntity? {
        val monthBuckets = repo.getAllDateMonthBuckets(scopeKey, year)
        if (monthBuckets.isEmpty()) return null
        val nonEmpty = monthBuckets.filter { it.mediaCount > 0 }.sortedByDescending { it.month }
        val monthSum = nonEmpty.sumOf { it.mediaCount }
        val newestCover = nonEmpty.firstOrNull()
        val existingYear = repo.getDateBucket(scopeKey, year, 0)
        val (nowYear, nowMonth) = currentLocalYearMonth()
        val expectedMonths = if (year == nowYear) nowMonth.coerceIn(1, 12) else 12
        val totalCount = when {
            monthBuckets.size >= expectedMonths -> monthSum
            existingYear != null && previousMonthCount != null && newMonthCount != null ->
                (existingYear.mediaCount - previousMonthCount + newMonthCount).coerceAtLeast(monthSum)
            existingYear != null -> maxOf(existingYear.mediaCount, monthSum)
            else -> monthSum
        }
        val aggregated = com.example.data.database.DateBucketEntity(
            scopeRoot = scopeKey,
            year = year,
            month = 0,
            mediaCount = totalCount,
            coverName = newestCover?.coverName ?: existingYear?.coverName,
            coverParentPath = newestCover?.coverParentPath ?: existingYear?.coverParentPath,
            fingerprint = existingYear?.fingerprint.orEmpty(),
            lastSyncedAt = existingYear?.lastSyncedAt ?: 0L
        )
        repo.saveDateBucket(aggregated)
        if (nonEmpty.isNotEmpty() || monthBuckets.size >= expectedMonths) {
            cachedYearMonthFolders.put(
                yearCacheKey(year, cleanRoot),
                nonEmpty.map { dateBucketToMonthSubFolder(it) }
            )
        }
        return aggregated
    }

    private suspend fun fetchMediaForMonthInternal(
        year: Int,
        month: Int,
        forceRefresh: Boolean = false,
        lowPriority: Boolean = false
    ): DateFetchOutcome {
        val cleanRoot = dateScopeRoot()
        val scopeKey = dateBucketScopeKey(cleanRoot)
        val key = monthCacheKey(year, month, cleanRoot)
        val (nowYear, nowMonth) = currentLocalYearMonth()
        val nowMs = System.currentTimeMillis()

        if (!forceRefresh) {
            val existingBucket = repo.getDateBucket(scopeKey, year, month)
            val isFresh = existingBucket != null &&
                com.example.data.search.DateCacheSyncPlanner.isBucketFresh(
                    lastSyncedAt = existingBucket.lastSyncedAt,
                    nowMs = nowMs,
                    year = year,
                    month = month,
                    nowYear = nowYear,
                    nowMonth = nowMonth
                )
            cachedMonthMedia.get(key)?.let { ramMedia ->
                if (isFresh || existingBucket == null) return DateFetchOutcome.Success(ramMedia)
            }
            if (isFresh) {
                if (existingBucket!!.mediaCount == 0) {
                    cachedMonthMedia.put(key, emptyList())
                    return DateFetchOutcome.Success(emptyList())
                }
                val (minMs, maxMs) = com.example.data.search.DateSearchQueryHelper.paddedBounds(
                    com.example.data.search.DateSearchQueryHelper.monthUtcBounds(year, month)
                )
                val dbMedia = repo.getMediaInDateRange(minMs, maxMs)?.let {
                    filterExactMonth(it, year, month, cleanRoot)
                }
                if (!dbMedia.isNullOrEmpty()) {
                    cachedMonthMedia.put(key, dbMedia)
                    return DateFetchOutcome.Success(dbMedia)
                }
            }
        }

        val server = prefs.serverUrl
        if (server.isEmpty() || year <= 0 || month !in 1..12) {
            return DateFetchOutcome.Failure(IllegalStateException("Missing server URL or invalid date"))
        }

        return try {
            val query = com.example.data.search.DateSearchQueryHelper.buildMonthQuery(year, month, cleanRoot)
            val result = executeDateSearchQuery(server, query, lowPriority = lowPriority)
            val monthMedia = filterExactMonth(result.media.orEmpty(), year, month, cleanRoot)
            val syncedAt = System.currentTimeMillis()
            val existingBucket = repo.getDateBucket(scopeKey, year, month)
            val newBucket = createDateBucketEntity(scopeKey, year, month, monthMedia, syncedAt)
            val changed = existingBucket == null ||
                existingBucket.fingerprint != newBucket.fingerprint ||
                existingBucket.mediaCount != newBucket.mediaCount

            cachedMonthMedia.put(key, monthMedia)
            if (changed) {
                val (minMs, maxMs) = com.example.data.search.DateSearchQueryHelper.paddedBounds(
                    com.example.data.search.DateSearchQueryHelper.monthUtcBounds(year, month)
                )
                val previousDb = repo.getMediaInDateRange(minMs, maxMs)?.let {
                    filterExactMonth(it, year, month, cleanRoot)
                }.orEmpty()
                repo.reconcileDateMedia(previousDb, monthMedia)
                // Keep cachedYearMedia consistent if loaded in RAM
                cachedYearMedia.get(yearCacheKey(year, cleanRoot))?.let { existingYearList ->
                    val otherMonths = existingYearList.filter { item ->
                        val localMs = DateUtils.getLocalTimeMs(item.metadata?.creationDate, item.metadata?.creationDateOffset, isVideo = item.isVideo)
                        getMonthFromTimestamp(localMs) != month
                    }
                    cachedYearMedia.put(yearCacheKey(year, cleanRoot), deduplicateMedia(monthMedia + otherMonths))
                }
            }
            repo.saveDateBucket(newBucket)
            if (monthMedia.isNotEmpty()) {
                registerDiscoveredYears(listOf(year))
            }
            if (changed) {
                refreshYearSummaryFromMonthBuckets(
                    scopeKey = scopeKey,
                    cleanRoot = cleanRoot,
                    year = year,
                    previousMonthCount = existingBucket?.mediaCount,
                    newMonthCount = newBucket.mediaCount
                )
            }
            DateFetchOutcome.Success(monthMedia)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: com.example.data.UnauthorizedSessionException) {
            throw e
        } catch (e: Exception) {
            DateFetchOutcome.Failure(e)
        }
    }

    /**
     * Fetches media for a single (year, month) directly via PiGallery2 Search API DATE range,
     * checks its fingerprint against the persistent Room cache, and reconciles SQLite only on changes.
     */
    suspend fun fetchMediaForMonth(
        year: Int,
        month: Int,
        forceRefresh: Boolean = false,
        rethrowErrors: Boolean = false
    ): List<ApiMedia> {
        val cleanRoot = dateScopeRoot()
        val key = monthCacheKey(year, month, cleanRoot)
        return when (val outcome = fetchMediaForMonthInternal(year, month, forceRefresh)) {
            is DateFetchOutcome.Success -> outcome.media
            is DateFetchOutcome.Failure -> {
                if (rethrowErrors) throw outcome.error
                cachedMonthMedia.get(key) ?: run {
                    val (minMs, maxMs) = com.example.data.search.DateSearchQueryHelper.paddedBounds(
                        com.example.data.search.DateSearchQueryHelper.monthUtcBounds(year, month)
                    )
                    repo.getMediaInDateRange(minMs, maxMs)?.let {
                        filterExactMonth(it, year, month, cleanRoot)
                    }.orEmpty()
                }
            }
        }
    }

    private suspend fun fetchMediaForYearInternal(
        year: Int,
        forceRefresh: Boolean = false,
        skipAlreadySyncedMonth: Int? = null,
        forceRefreshMonths: Boolean = forceRefresh,
        lowPriority: Boolean = false
    ): DateFetchOutcome {
        val cleanRoot = dateScopeRoot()
        val scopeKey = dateBucketScopeKey(cleanRoot)
        val key = yearCacheKey(year, cleanRoot)
        val (nowYear, nowMonth) = currentLocalYearMonth()
        val nowMs = System.currentTimeMillis()

        if (!forceRefresh) {
            val existingBucket = repo.getDateBucket(scopeKey, year, 0)
            val isFresh = existingBucket != null &&
                com.example.data.search.DateCacheSyncPlanner.isBucketFresh(
                    lastSyncedAt = existingBucket.lastSyncedAt,
                    nowMs = nowMs,
                    year = year,
                    month = null,
                    nowYear = nowYear,
                    nowMonth = nowMonth
                )
            cachedYearMedia.get(key)?.let { ramYear ->
                if (isFresh || existingBucket == null) return DateFetchOutcome.Success(ramYear)
            }
            if (isFresh) {
                if (existingBucket!!.mediaCount == 0) {
                    cachedYearMedia.put(key, emptyList())
                    return DateFetchOutcome.Success(emptyList())
                }
                val (minMs, maxMs) = com.example.data.search.DateSearchQueryHelper.paddedBounds(
                    com.example.data.search.DateSearchQueryHelper.yearUtcBounds(year)
                )
                val dbMedia = repo.getMediaInDateRange(minMs, maxMs)?.let {
                    filterExactYear(it, year, cleanRoot)
                }
                if (!dbMedia.isNullOrEmpty()) {
                    cachedYearMedia.put(key, dbMedia)
                    prewarmMonthCachesForYear(year, dbMedia, cleanRoot)
                    return DateFetchOutcome.Success(dbMedia)
                }
            }
        }

        val server = prefs.serverUrl
        if (server.isEmpty() || year <= 0) {
            return DateFetchOutcome.Failure(IllegalStateException("Missing server URL or invalid year"))
        }

        return try {
            val query = com.example.data.search.DateSearchQueryHelper.buildYearQuery(year, cleanRoot)
            val result = executeDateSearchQuery(server, query, lowPriority = lowPriority)
            val syncedAt = System.currentTimeMillis()
            val yearMedia: List<ApiMedia>
            val byMonth: Map<Int, List<ApiMedia>>

            if (result.resultOverflow) {
                // Only query valid months (never future months in the current year); prioritize newest first
                val maxMonth = if (year == nowYear) nowMonth.coerceIn(1, 12) else 12
                val monthOrder = (maxMonth downTo 1).toList()
                val fetchedOutcomes = kotlinx.coroutines.coroutineScope {
                    monthOrder.map { month ->
                        async(Dispatchers.IO) {
                            val outcome = if (month == skipAlreadySyncedMonth) {
                                val cached = cachedMonthMedia.get(monthCacheKey(year, month, cleanRoot))
                                if (cached != null) {
                                    DateFetchOutcome.Success(cached)
                                } else {
                                    fetchMediaForMonthInternal(year, month, forceRefresh = false, lowPriority = lowPriority)
                                }
                            } else {
                                fetchMediaForMonthInternal(year, month, forceRefresh = forceRefreshMonths, lowPriority = lowPriority)
                            }
                            month to outcome
                        }
                    }.awaitAll()
                }
                val firstFailure = fetchedOutcomes.firstOrNull { it.second is DateFetchOutcome.Failure }?.second as? DateFetchOutcome.Failure
                if (firstFailure != null) {
                    // Preserve any existing synced year bucket intact; if none exists yet, save provisional summary
                    // from succeeded months (lastSyncedAt = 0L) so the year is visible immediately on restart.
                    val existingYear = repo.getDateBucket(scopeKey, year, 0)
                    if (existingYear == null) {
                        val partialMedia = deduplicateMedia(
                            fetchedOutcomes.mapNotNull { (_, o) -> (o as? DateFetchOutcome.Success)?.media }.flatten()
                        )
                        if (partialMedia.isNotEmpty()) {
                            repo.saveDateBucket(createDateBucketEntity(scopeKey, year, 0, partialMedia, syncedAt = 0L))
                        }
                    }
                    return firstFailure
                }
                val fetchedByMonth = fetchedOutcomes.associate { (m, outcome) ->
                    m to (outcome as DateFetchOutcome.Success).media
                }
                yearMedia = deduplicateMedia(fetchedByMonth.values.flatten())
                byMonth = fetchedByMonth
                val monthFolders = (maxMonth downTo 1).mapNotNull { m ->
                    val visible = fetchedByMonth[m].orEmpty().filter { !isMediaProtected(it) }
                    if (visible.isNotEmpty()) buildMonthSubFolder(year, m, visible) else null
                }
                cachedYearMonthFolders.put(key, monthFolders)
                repo.saveDateBucket(createDateBucketEntity(scopeKey, year, 0, yearMedia, syncedAt))
            } else {
                yearMedia = filterExactYear(result.media.orEmpty(), year, cleanRoot)
                byMonth = prewarmMonthCachesForYear(year, yearMedia, cleanRoot)
                persistYearAndMonthBuckets(
                    scopeKey = scopeKey,
                    cleanRoot = cleanRoot,
                    year = year,
                    yearMedia = yearMedia,
                    byMonth = byMonth,
                    syncedAt = syncedAt
                )
            }

            cachedYearMedia.put(key, yearMedia)
            if (yearMedia.isNotEmpty()) {
                registerDiscoveredYears(listOf(year))
            }
            DateFetchOutcome.Success(yearMedia)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: com.example.data.UnauthorizedSessionException) {
            throw e
        } catch (e: Exception) {
            DateFetchOutcome.Failure(e)
        }
    }

    /**
     * Fetches media for an entire year via PiGallery2 Search API DATE range.
     * Uses persistent fingerprinting so unchanged years skip redundant DB writes.
     * If the server signals resultOverflow, splits into parallel month queries while reusing
     * [skipAlreadySyncedMonth] if that month was already checked in Phase 1.
     */
    suspend fun fetchMediaForYear(
        year: Int,
        forceRefresh: Boolean = false,
        rethrowErrors: Boolean = false,
        skipAlreadySyncedMonth: Int? = null
    ): List<ApiMedia> {
        val cleanRoot = dateScopeRoot()
        val key = yearCacheKey(year, cleanRoot)
        return when (val outcome = fetchMediaForYearInternal(year, forceRefresh, skipAlreadySyncedMonth)) {
            is DateFetchOutcome.Success -> outcome.media
            is DateFetchOutcome.Failure -> {
                if (rethrowErrors) throw outcome.error
                cachedYearMedia.get(key) ?: run {
                    val (minMs, maxMs) = com.example.data.search.DateSearchQueryHelper.paddedBounds(
                        com.example.data.search.DateSearchQueryHelper.yearUtcBounds(year)
                    )
                    repo.getMediaInDateRange(minMs, maxMs)?.let {
                        filterExactYear(it, year, cleanRoot)
                    }.orEmpty()
                }
            }
        }
    }

    private fun buildYearSubFolder(year: Int, mediaList: List<ApiMedia>): ApiSubFolder {
        val firstMedia = mediaList.firstOrNull()
        val cover = firstMedia?.let {
            ApiCoverPhoto(
                name = it.name,
                directory = ApiCoverPhotoDirectory(name = "", path = it.parentPath ?: "")
            )
        }
        return ApiSubFolder(
            id = year,
            name = if (year > 0) "$year" else str(R.string.undated),
            path = "year:$year",
            mediaCount = mediaList.size,
            cache = ApiSubFolderCache(cover = cover)
        )
    }

    private fun serializeDateRootSnapshot(subFolders: List<ApiSubFolder>): String {
        val arr = org.json.JSONArray()
        for (folder in subFolders) {
            val year = folder.id ?: continue
            val count = folder.mediaCount ?: 0
            if (year <= 0 || count <= 0) continue
            val obj = org.json.JSONObject()
            obj.put("y", year)
            obj.put("c", count)
            val cover = folder.cache?.cover
            if (cover != null) {
                obj.put("cn", cover.name)
                obj.put("cp", cover.directory?.path ?: "")
            }
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun deserializeDateRootSnapshot(json: String?): List<ApiSubFolder> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = org.json.JSONArray(json)
            val list = ArrayList<ApiSubFolder>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val year = obj.optInt("y", 0)
                val count = obj.optInt("c", 0)
                if (year <= 0 || count <= 0) continue
                val coverName = obj.optString("cn", "").takeIf { it.isNotEmpty() }
                val coverPath = obj.optString("cp", "")
                val cover = coverName?.let { name ->
                    ApiCoverPhoto(
                        name = name,
                        directory = ApiCoverPhotoDirectory(name = "", path = coverPath)
                    )
                }
                list.add(
                    ApiSubFolder(
                        id = year,
                        name = "$year",
                        path = "year:$year",
                        mediaCount = count,
                        cache = ApiSubFolderCache(cover = cover)
                    )
                )
            }
            list.sortedByDescending { it.id ?: 0 }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun loadPersistedDateRootSnapshot(scopeKey: String): List<ApiSubFolder> {
        return deserializeDateRootSnapshot(prefs.getDateRootSnapshot(scopeKey))
    }

    private fun publishDateRootSubFolders(
        subFolders: List<ApiSubFolder>,
        cacheKey: String,
        requestContextKey: String,
        persistSnapshot: Boolean = true
    ) {
        val sortedSubFolders = subFolders
            .filter { (it.mediaCount ?: 0) > 0 }
            .sortedByDescending { it.id ?: 0 }
        val previousCached = cachedDateRootFolders.get(cacheKey)
        cachedDateRootFolders.put(cacheKey, sortedSubFolders)
        if (persistSnapshot && sortedSubFolders.isNotEmpty() && sortedSubFolders != previousCached) {
            try {
                prefs.saveDateRootSnapshot(cacheKey, serializeDateRootSnapshot(sortedSubFolders))
            } catch (_: Exception) {
                // Safe ignore
            }
        }
        registerDiscoveredYears(sortedSubFolders.mapNotNull { it.id })

        if (searchQuery.value.isEmpty() &&
            galleryViewMode.value == GalleryViewMode.DATE &&
            !isFlattened.value &&
            isDateRootPath(currentPath)
        ) {
            val dir = ApiDirectory(
                id = -1,
                name = str(R.string.gallery),
                path = currentPath,
                directories = sortedSubFolders,
                media = emptyList()
            )
            emitGallerySuccessIfChanged(sortDirectory(dir), requestContextKey)
        }
    }

    /**
     * Prioritized, persistent-cache-backed sync for "View by Date" Root:
     * 1. Current Year + Current Month FIRST (instant delta check for new photos)
     * 2. Current Year SECOND (checks remaining months of current year)
     * 3. Past Years THIRD (newest to oldest, skipping fresh cached years unless forceRefresh)
     * 4. Older-year discovery FOURTH (resumes from saved cursor or runs only when incomplete/stale/forced)
     */
    private fun startDateRootSearchDiscovery(
        server: String,
        cleanRoot: String,
        requestContextKey: String,
        forceRefresh: Boolean
    ) {
        val scopeKey = dateBucketScopeKey(cleanRoot)
        if (!forceRefresh && dateIndexJob?.isActive == true) return

        dateIndexJob?.cancel()
        dateIndexJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val (nowYear, nowMonth) = currentLocalYearMonth()
                val nowMs = System.currentTimeMillis()
                val existingYearBuckets = repo.getAllDateYearBuckets(scopeKey)
                val currentMonthBucket = repo.getDateBucket(scopeKey, nowYear, nowMonth)
                val rootDiscoveryBucket = repo.getDateBucket(scopeKey, 0, 0)

                val plan = com.example.data.search.DateCacheSyncPlanner.buildPrioritizedSyncPlan(
                    nowYear = nowYear,
                    nowMonth = nowMonth,
                    nowMs = nowMs,
                    currentMonthBucket = currentMonthBucket,
                    yearBuckets = existingYearBuckets,
                    rootDiscoveryBucket = rootDiscoveryBucket,
                    forceRefresh = forceRefresh
                )

                // Seed the live map with all cached non-empty year folders so nothing flickers or disappears
                val yearFoldersMap = java.util.concurrent.ConcurrentHashMap<Int, ApiSubFolder>()
                existingYearBuckets.filter { it.mediaCount > 0 }.forEach { bucket ->
                    yearFoldersMap[bucket.year] = dateBucketToYearSubFolder(bucket)
                }
                cachedDateRootFolders.get(scopeKey)?.forEach { existing ->
                    val y = existing.id
                    if (y != null && y > 0 && !yearFoldersMap.containsKey(y)) {
                        yearFoldersMap[y] = existing
                    }
                }

                if (plan.isEmpty()) {
                    if (yearFoldersMap.isNotEmpty()) {
                        publishDateRootSubFolders(yearFoldersMap.values.toList(), scopeKey, requestContextKey)
                    }
                    _isRefreshing.value = false
                    return@launch
                }

                // Show the indexing progress bar ONLY for empty cache or explicit user refresh.
                // Quiet delta checks & incremental catch-up on already-restored caches stay unobtrusive.
                if (forceRefresh || yearFoldersMap.isEmpty()) {
                    _isDateIndexLoading.value = true
                }

                val lowPriority = !forceRefresh
                val syncedYearsInThisRun = mutableSetOf<Int>()

                // Execute sync steps in strict priority order:
                // Phase 1: Current Year + Current Month -> Phase 2: Current Year -> Phase 3: Past Years -> Phase 4: Discover Older
                for (step in plan) {
                    when (step) {
                        is com.example.data.search.DateCacheSyncPlanner.DateSyncStep.CheckCurrentMonth -> {
                            when (
                                val outcome = fetchMediaForMonthInternal(
                                    year = step.year,
                                    month = step.month,
                                    forceRefresh = true,
                                    lowPriority = lowPriority
                                )
                            ) {
                                is DateFetchOutcome.Success -> {
                                    val updatedYearBucket = repo.getDateBucket(scopeKey, step.year, 0)
                                    if (updatedYearBucket != null && updatedYearBucket.mediaCount > 0) {
                                        val nextFolder = dateBucketToYearSubFolder(updatedYearBucket)
                                        if (yearFoldersMap[step.year] != nextFolder) {
                                            yearFoldersMap[step.year] = nextFolder
                                            publishDateRootSubFolders(yearFoldersMap.values.toList(), scopeKey, requestContextKey)
                                        }
                                    } else {
                                        val visibleMonth = outcome.media.filter { !isMediaProtected(it) }
                                        if (visibleMonth.isNotEmpty() && !yearFoldersMap.containsKey(step.year)) {
                                            yearFoldersMap[step.year] = buildYearSubFolder(step.year, visibleMonth)
                                            publishDateRootSubFolders(yearFoldersMap.values.toList(), scopeKey, requestContextKey)
                                        }
                                    }
                                }
                                is DateFetchOutcome.Failure -> {
                                    // Keep cached years untouched on transient network/server errors
                                }
                            }
                        }

                        is com.example.data.search.DateCacheSyncPlanner.DateSyncStep.CheckCurrentYear -> {
                            when (
                                val outcome = fetchMediaForYearInternal(
                                    year = step.year,
                                    forceRefresh = true,
                                    skipAlreadySyncedMonth = step.alreadyCheckedMonth,
                                    forceRefreshMonths = forceRefresh,
                                    lowPriority = lowPriority
                                )
                            ) {
                                is DateFetchOutcome.Success -> {
                                    syncedYearsInThisRun.add(step.year)
                                    val visible = outcome.media.filter { !isMediaProtected(it) }
                                    val previousFolder = yearFoldersMap[step.year]
                                    val nextFolder = if (visible.isNotEmpty()) buildYearSubFolder(step.year, visible) else null
                                    if (nextFolder != previousFolder) {
                                        if (nextFolder != null) {
                                            yearFoldersMap[step.year] = nextFolder
                                        } else {
                                            yearFoldersMap.remove(step.year)
                                        }
                                        publishDateRootSubFolders(yearFoldersMap.values.toList(), scopeKey, requestContextKey)
                                    }
                                }
                                is DateFetchOutcome.Failure -> {
                                    // Keep cached current year intact on transient failure
                                }
                            }
                        }

                        is com.example.data.search.DateCacheSyncPlanner.DateSyncStep.CheckPastYear -> {
                            when (
                                val outcome = fetchMediaForYearInternal(
                                    year = step.year,
                                    forceRefresh = true,
                                    forceRefreshMonths = forceRefresh,
                                    lowPriority = lowPriority
                                )
                            ) {
                                is DateFetchOutcome.Success -> {
                                    syncedYearsInThisRun.add(step.year)
                                    val visible = outcome.media.filter { !isMediaProtected(it) }
                                    val previousFolder = yearFoldersMap[step.year]
                                    val nextFolder = if (visible.isNotEmpty()) buildYearSubFolder(step.year, visible) else null
                                    if (nextFolder != previousFolder) {
                                        if (nextFolder != null) {
                                            yearFoldersMap[step.year] = nextFolder
                                        } else {
                                            yearFoldersMap.remove(step.year)
                                        }
                                        publishDateRootSubFolders(yearFoldersMap.values.toList(), scopeKey, requestContextKey)
                                    }
                                }
                                is DateFetchOutcome.Failure -> {
                                    // Preserve cached past year on transient failure
                                }
                            }
                        }

                        is com.example.data.search.DateCacheSyncPlanner.DateSyncStep.DiscoverOlderYears -> {
                            discoverOlderYearsIncrementally(
                                server = server,
                                cleanRoot = cleanRoot,
                                scopeKey = scopeKey,
                                beforeYearExclusive = step.beforeYearExclusive,
                                yearFoldersMap = yearFoldersMap,
                                requestContextKey = requestContextKey,
                                forceRefresh = forceRefresh,
                                lowPriority = lowPriority,
                                alreadySyncedYears = syncedYearsInThisRun
                            )
                        }
                    }
                }

                lastDateRootSyncTime[scopeKey] = System.currentTimeMillis()
                if (yearFoldersMap.isNotEmpty() || _galleryState.value !is GalleryUiState.Success) {
                    publishDateRootSubFolders(yearFoldersMap.values.toList(), scopeKey, requestContextKey)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: com.example.data.UnauthorizedSessionException) {
                handleApiError(e)
            } catch (_: Exception) {
                // Fallback to directory crawl only if Search API is unavailable and no cached years exist
                if (cachedDateRootFolders.get(scopeKey).isNullOrEmpty() &&
                    repo.getDateYearSummaries(scopeKey).isEmpty()
                ) {
                    triggerSilentBackgroundSync(force = forceRefresh)
                }
            } finally {
                _isDateIndexLoading.value = false
                _isRefreshing.value = false
            }
        }
    }

    private suspend fun discoverOlderYearsIncrementally(
        server: String,
        cleanRoot: String,
        scopeKey: String,
        beforeYearExclusive: Int,
        yearFoldersMap: java.util.concurrent.ConcurrentHashMap<Int, ApiSubFolder>,
        requestContextKey: String,
        forceRefresh: Boolean,
        lowPriority: Boolean = !forceRefresh,
        alreadySyncedYears: MutableSet<Int> = mutableSetOf()
    ) {
        val minYear = com.example.data.search.DateSearchQueryHelper.MIN_DISCOVERY_YEAR
        var cursorExclusive = beforeYearExclusive

        while (cursorExclusive > minYear) {
            // Single probe for all photos strictly older than cursorExclusive
            val beforeQuery = com.example.data.search.DateSearchQueryHelper.buildBeforeYearQuery(cursorExclusive, cleanRoot)
            val beforeResult = try {
                executeDateSearchQuery(server, beforeQuery, lowPriority = lowPriority)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: com.example.data.UnauthorizedSessionException) {
                throw e
            } catch (_: Exception) {
                // Transient error: keep all progress saved so far and resume on next session
                return
            }

            val strictlyOlder = deduplicateMedia(beforeResult.media.orEmpty())
                .filter { com.example.data.search.DateSearchQueryHelper.matchesRootPath(it, cleanRoot) }
                .filter { media ->
                    val localMs = DateUtils.getLocalTimeMs(media.metadata?.creationDate, media.metadata?.creationDateOffset, isVideo = media.isVideo)
                    val y = if (localMs > 0L) getYearFromTimestamp(localMs) else 0
                    y in 1 until cursorExclusive
                }

            if (!beforeResult.resultOverflow) {
                // All remaining older media arrived in 1 HTTP call (or none exist) -> persist & finish!
                val syncedAt = System.currentTimeMillis()
                val groupedByYear = strictlyOlder.groupBy { media ->
                    val localMs = DateUtils.getLocalTimeMs(media.metadata?.creationDate, media.metadata?.creationDateOffset, isVideo = media.isVideo)
                    getYearFromTimestamp(localMs)
                }
                for ((year, items) in groupedByYear) {
                    if (year <= 0) continue
                    cachedYearMedia.put(yearCacheKey(year, cleanRoot), items)
                    val byMonth = prewarmMonthCachesForYear(year, items, cleanRoot)
                    persistYearAndMonthBuckets(
                        scopeKey = scopeKey,
                        cleanRoot = cleanRoot,
                        year = year,
                        yearMedia = items,
                        byMonth = byMonth,
                        syncedAt = syncedAt
                    )
                    val visible = items.filter { !isMediaProtected(it) }
                    if (visible.isNotEmpty()) {
                        yearFoldersMap[year] = buildYearSubFolder(year, visible)
                    }
                }
                repo.saveDateBucket(
                    com.example.data.database.DateBucketEntity(
                        scopeRoot = scopeKey,
                        year = 0,
                        month = 0,
                        mediaCount = yearFoldersMap.size,
                        fingerprint = com.example.data.search.DateCacheSyncPlanner.ROOT_DISCOVERY_FINGERPRINT,
                        lastSyncedAt = syncedAt
                    )
                )
                publishDateRootSubFolders(yearFoldersMap.values.toList(), scopeKey, requestContextKey)
                return
            }

            // Overflow: immediately persist provisional Room buckets (lastSyncedAt = 0L) for any newly seen years
            // so even if the user closes the app mid-discovery, those years restore instantly on the next launch.
            val provisionalBuckets = mutableListOf<com.example.data.database.DateBucketEntity>()
            strictlyOlder.groupBy { media ->
                val localMs = DateUtils.getLocalTimeMs(media.metadata?.creationDate, media.metadata?.creationDateOffset, isVideo = media.isVideo)
                getYearFromTimestamp(localMs)
            }.forEach { (year, items) ->
                val visible = items.filter { !isMediaProtected(it) }
                if (year > 0 && visible.isNotEmpty()) {
                    if (!yearFoldersMap.containsKey(year)) {
                        yearFoldersMap[year] = buildYearSubFolder(year, visible)
                    }
                    if (repo.getDateBucket(scopeKey, year, 0) == null) {
                        provisionalBuckets.add(createDateBucketEntity(scopeKey, year, 0, items, syncedAt = 0L))
                    }
                }
            }
            if (provisionalBuckets.isNotEmpty()) {
                repo.saveDateBuckets(provisionalBuckets)
            }
            if (yearFoldersMap.isNotEmpty()) {
                publishDateRootSubFolders(yearFoldersMap.values.toList(), scopeKey, requestContextKey)
            }

            // Process up to 3 years strictly descending, one year at a time, saving a checkpoint after EVERY year.
            // This avoids hammering home servers with 36 parallel month queries and guarantees partial progress survives app kills.
            val batchStart = cursorExclusive - 1
            val batchEnd = (batchStart - 2).coerceAtLeast(minYear)
            for (year in batchStart downTo batchEnd) {
                if (alreadySyncedYears.contains(year)) {
                    cursorExclusive = year
                    if (cursorExclusive > minYear) {
                        repo.saveDateBucket(
                            com.example.data.database.DateBucketEntity(
                                scopeRoot = scopeKey,
                                year = 0,
                                month = 0,
                                mediaCount = yearFoldersMap.size,
                                fingerprint = com.example.data.search.DateCacheSyncPlanner.formatDiscoveryInProgressFingerprint(cursorExclusive),
                                lastSyncedAt = System.currentTimeMillis()
                            )
                        )
                    }
                    continue
                }

                when (
                    val outcome = fetchMediaForYearInternal(
                        year = year,
                        forceRefresh = forceRefresh,
                        forceRefreshMonths = forceRefresh,
                        lowPriority = lowPriority
                    )
                ) {
                    is DateFetchOutcome.Success -> {
                        alreadySyncedYears.add(year)
                        val visible = outcome.media.filter { !isMediaProtected(it) }
                        val prev = yearFoldersMap[year]
                        val next = if (visible.isNotEmpty()) buildYearSubFolder(year, visible) else null
                        if (next != prev) {
                            if (next != null) {
                                yearFoldersMap[year] = next
                            } else {
                                yearFoldersMap.remove(year)
                            }
                            publishDateRootSubFolders(yearFoldersMap.values.toList(), scopeKey, requestContextKey)
                        }
                        cursorExclusive = year
                        if (cursorExclusive > minYear) {
                            repo.saveDateBucket(
                                com.example.data.database.DateBucketEntity(
                                    scopeRoot = scopeKey,
                                    year = 0,
                                    month = 0,
                                    mediaCount = yearFoldersMap.size,
                                    fingerprint = com.example.data.search.DateCacheSyncPlanner.formatDiscoveryInProgressFingerprint(cursorExclusive),
                                    lastSyncedAt = System.currentTimeMillis()
                                )
                            )
                        }
                    }
                    is DateFetchOutcome.Failure -> {
                        // Keep all previously checkpointed years intact and stop cleanly; next session resumes right here
                        return
                    }
                }
            }
        }

        // Reached MIN_DISCOVERY_YEAR -> mark discovery complete
        repo.saveDateBucket(
            com.example.data.database.DateBucketEntity(
                scopeRoot = scopeKey,
                year = 0,
                month = 0,
                mediaCount = yearFoldersMap.size,
                fingerprint = com.example.data.search.DateCacheSyncPlanner.ROOT_DISCOVERY_FINGERPRINT,
                lastSyncedAt = System.currentTimeMillis()
            )
        )
    }

    private fun buildDateViewDirectory(currentPathStr: String, rawMedia: List<ApiMedia>): ApiDirectory {
        val uniqueMedia = rawMedia.filter { !isMediaProtected(it) }
        return try {
            val rootPath = prefs.defaultRootPath
            val isRootDateView = currentPathStr.isEmpty() ||
                currentPathStr == rootPath ||
                currentPathStr.trim('/') == rootPath.trim('/') ||
                (!currentPathStr.startsWith("year:") && !currentPathStr.contains("month:"))

            if (isRootDateView) {
                val groupedByYear = uniqueMedia
                    .groupBy { media ->
                        val localMs = DateUtils.getLocalTimeMs(media.metadata?.creationDate, media.metadata?.creationDateOffset, isVideo = media.isVideo)
                        if (localMs > 0L) getYearFromTimestamp(localMs) else 0
                    }
                    .toSortedMap(compareByDescending { it })

                val yearSubFolders = groupedByYear.map { (year, mediaList) ->
                    val firstMedia = mediaList.firstOrNull()
                    val cover = firstMedia?.let {
                        ApiCoverPhoto(
                            name = it.name,
                            directory = ApiCoverPhotoDirectory(name = "", path = it.parentPath ?: "")
                        )
                    }
                    ApiSubFolder(
                        id = year,
                        name = if (year > 0) "$year" else str(R.string.undated),
                        path = "year:$year",
                        mediaCount = mediaList.size,
                        cache = ApiSubFolderCache(cover = cover)
                    )
                }
                ApiDirectory(
                    id = -1,
                    name = str(R.string.gallery),
                    path = currentPathStr,
                    directories = yearSubFolders,
                    media = emptyList()
                )
            } else if (currentPathStr.startsWith("year:") && !currentPathStr.contains("month:")) {
                val yearStr = currentPathStr.substringAfter("year:")
                val year = yearStr.toIntOrNull() ?: 0
                val yearMedia = uniqueMedia.filter { media ->
                    val localMs = DateUtils.getLocalTimeMs(media.metadata?.creationDate, media.metadata?.creationDateOffset, isVideo = media.isVideo)
                    val mYear = if (localMs > 0L) getYearFromTimestamp(localMs) else 0
                    mYear == year
                }

                val groupedByMonth = yearMedia
                    .groupBy { media ->
                        val localMs = DateUtils.getLocalTimeMs(media.metadata?.creationDate, media.metadata?.creationDateOffset, isVideo = media.isVideo)
                        if (localMs > 0L) getMonthFromTimestamp(localMs) else 0
                    }
                    .toSortedMap(compareByDescending { it })

                val monthSubFolders = groupedByMonth.map { (month, mediaList) ->
                    val firstMedia = mediaList.firstOrNull()
                    val cover = firstMedia?.let {
                        ApiCoverPhoto(
                            name = it.name,
                            directory = ApiCoverPhotoDirectory(name = "", path = it.parentPath ?: "")
                        )
                    }
                    ApiSubFolder(
                        id = year * 100 + month,
                        name = if (month > 0) getMonthName(month) else str(R.string.undated),
                        path = "year:$year/month:$month",
                        mediaCount = mediaList.size,
                        cache = ApiSubFolderCache(cover = cover)
                    )
                }
                ApiDirectory(
                    id = -1,
                    name = if (year > 0) "$year" else str(R.string.undated),
                    path = currentPathStr,
                    directories = monthSubFolders,
                    media = emptyList()
                )
            } else if (currentPathStr.contains("month:")) {
                val year = currentPathStr.substringAfter("year:").substringBefore("/").toIntOrNull() ?: 0
                val month = currentPathStr.substringAfter("month:").toIntOrNull() ?: 0
                val monthMedia = uniqueMedia.filter { media ->
                    val localMs = DateUtils.getLocalTimeMs(media.metadata?.creationDate, media.metadata?.creationDateOffset, isVideo = media.isVideo)
                    val mYear = if (localMs > 0L) getYearFromTimestamp(localMs) else 0
                    val mMonth = if (localMs > 0L) getMonthFromTimestamp(localMs) else 0
                    mYear == year && mMonth == month
                }
                ApiDirectory(
                    id = -1,
                    name = if (month > 0) "${getMonthName(month)} $year" else str(R.string.undated),
                    path = currentPathStr,
                    directories = emptyList(),
                    media = monthMedia
                )
            } else {
                ApiDirectory(
                    id = -1,
                    name = str(R.string.gallery),
                    path = currentPathStr,
                    directories = emptyList(),
                    media = uniqueMedia
                )
            }
        } catch (e: Exception) {
            ApiDirectory(
                id = -1,
                name = str(R.string.gallery),
                path = currentPathStr,
                directories = emptyList(),
                media = uniqueMedia
            )
        }
    }

    private fun filterFlattenedMedia(currentPathStr: String, rawMedia: List<ApiMedia>): List<ApiMedia> {
        val uniqueMedia = if (isFolderProtected(currentPathStr)) rawMedia else rawMedia.filter { !isMediaProtected(it) }
        return if (currentPathStr.startsWith("year:") && !currentPathStr.contains("month:")) {
            val year = currentPathStr.substringAfter("year:").substringBefore("/").toIntOrNull() ?: 0
            uniqueMedia.filter { media ->
                val localMs = DateUtils.getLocalTimeMs(media.metadata?.creationDate, media.metadata?.creationDateOffset, isVideo = media.isVideo)
                getYearFromTimestamp(localMs) == year
            }
        } else if (currentPathStr.contains("month:")) {
            val year = currentPathStr.substringAfter("year:").substringBefore("/").toIntOrNull() ?: 0
            val month = currentPathStr.substringAfter("month:").toIntOrNull() ?: 0
            uniqueMedia.filter { media ->
                val localMs = DateUtils.getLocalTimeMs(media.metadata?.creationDate, media.metadata?.creationDateOffset, isVideo = media.isVideo)
                getYearFromTimestamp(localMs) == year && getMonthFromTimestamp(localMs) == month
            }
        } else {
            uniqueMedia
        }
    }

    fun refreshCurrentDirectory() {
        val refreshSeq = galleryRefreshTimeoutSeq.incrementAndGet()
        _isRefreshing.value = true
        // Safety timeout so refresh indicator is guaranteed to dismiss within 12 seconds max
        viewModelScope.launch {
            kotlinx.coroutines.delay(12_000L)
            if (galleryRefreshTimeoutSeq.get() == refreshSeq && _isRefreshing.value) {
                _isRefreshing.value = false
            }
        }
        if (galleryViewMode.value == GalleryViewMode.DATE && searchQuery.value.isEmpty()) {
            // Keep cached Date View content visible on screen while running prioritized delta refresh
            loadCurrentDirectory(forceRefresh = true)
        } else if (isFlattened.value) {
            cachedYearMedia.evictAll()
            cachedMonthMedia.evictAll()
            cachedYearMonthFolders.evictAll()
            triggerSilentBackgroundSync(force = true)
        } else {
            loadCurrentDirectory(forceRefresh = true)
        }
    }

    private suspend fun fetchAllMediaSilently(
        serverUrl: String,
        rootPath: String
    ): List<ApiMedia> {
        val accumulatedMedia = java.util.concurrent.ConcurrentLinkedQueue<ApiMedia>()
        val visitedDirs = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

        suspend fun scanDirectory(path: String) {
            if (!visitedDirs.add(path)) return
            val cacheKey = folderCacheKey(path)
            val cachedDir = cachedFolderDirectories.get(cacheKey)
            val fetched = try {
                fetchSemaphore.withPermit {
                    executeAuthenticated { activeCookies, activePrefix ->
                        api.getGalleryContent(
                            serverUrl = serverUrl,
                            relativePath = path,
                            cookies = activeCookies,
                            apiPrefix = activePrefix,
                            knownLastModified = cachedDir?.lastModified,
                            knownLastScanned = cachedDir?.lastScanned
                        )
                    }
                }
            } catch (e: com.example.data.UnauthorizedSessionException) {
                throw e
            } catch (e: Exception) {
                null
            } ?: return
            val directory = if (fetched.notModified && cachedDir != null) {
                cachedDir
            } else {
                if (!fetched.notModified) {
                    cachedFolderDirectories.put(cacheKey, fetched)
                }
                fetched
            }

            val currentMedia = (directory.media ?: emptyList()).map { media ->
                if (media.parentPath.isNullOrEmpty()) {
                    media.copy(parentPath = path)
                } else media
            }
            if (currentMedia.isNotEmpty()) {
                accumulatedMedia.addAll(currentMedia)
            }

            val subDirs = directory.directories ?: emptyList()
            if (subDirs.isNotEmpty()) {
                kotlinx.coroutines.coroutineScope {
                    subDirs.map { subFolder ->
                        async(Dispatchers.IO) {
                            try {
                                scanDirectory(subFolder.path)
                            } catch (e: Exception) {
                                // Ignore failure on single folder
                            }
                        }
                    }.awaitAll()
                }
            }
        }

        try {
            scanDirectory(rootPath)
        } catch (e: Exception) {
            // Ignore top level scan error
        }

        return deduplicateMedia(accumulatedMedia.toList())
    }

    fun triggerSilentBackgroundSync(force: Boolean = false) {
        val server = prefs.serverUrl
        if (server.isEmpty()) return

        val rootPath = prefs.defaultRootPath
        val cleanRoot = rootPath.trim('/').replace("\\", "/")
        val cacheKey = cleanRoot.ifEmpty { "ROOT" }

        val lastSync = lastBackgroundSyncTime[cacheKey] ?: 0L
        val now = System.currentTimeMillis()
        if (!force && backgroundSyncJob?.isActive == true) return
        if (!force && (now - lastSync) < 120_000L) return

        backgroundSyncJob?.cancel()
        backgroundSyncJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                if (force) {
                    _isRefreshing.value = true
                }
                val freshMediaList = fetchAllMediaSilently(server, cleanRoot)
                if (freshMediaList.isNotEmpty()) {
                    cachedFlattenedMedia.put(cacheKey, freshMediaList)
                    try {
                        repo.saveAllMedia(freshMediaList)
                        val dateScope = dateBucketScopeKey(cleanRoot)
                        val syncedAt = System.currentTimeMillis()
                        val byYear = freshMediaList.groupBy { media ->
                            val localMs = DateUtils.getLocalTimeMs(media.metadata?.creationDate, media.metadata?.creationDateOffset, isVideo = media.isVideo)
                            if (localMs > 0L) getYearFromTimestamp(localMs) else 0
                        }
                        val buckets = mutableListOf<com.example.data.database.DateBucketEntity>()
                        val yearSubFolders = mutableListOf<ApiSubFolder>()
                        for ((year, yearItems) in byYear) {
                            if (year <= 0) continue
                            cachedYearMedia.put(yearCacheKey(year, cleanRoot), yearItems)
                            val byMonth = prewarmMonthCachesForYear(year, yearItems, cleanRoot)
                            buckets.add(createDateBucketEntity(dateScope, year, 0, yearItems, syncedAt))
                            for (m in 1..12) {
                                val mItems = byMonth[m].orEmpty()
                                if (mItems.isNotEmpty()) {
                                    buckets.add(createDateBucketEntity(dateScope, year, m, mItems, syncedAt))
                                }
                            }
                            val visible = yearItems.filter { !isMediaProtected(it) }
                            if (visible.isNotEmpty()) {
                                yearSubFolders.add(buildYearSubFolder(year, visible))
                            }
                        }
                        if (buckets.isNotEmpty()) {
                            buckets.add(
                                com.example.data.database.DateBucketEntity(
                                    scopeRoot = dateScope,
                                    year = 0,
                                    month = 0,
                                    mediaCount = yearSubFolders.size,
                                    fingerprint = com.example.data.search.DateCacheSyncPlanner.ROOT_DISCOVERY_FINGERPRINT,
                                    lastSyncedAt = syncedAt
                                )
                            )
                            repo.saveDateBuckets(buckets)
                            if (yearSubFolders.isNotEmpty()) {
                                val sorted = yearSubFolders.sortedByDescending { it.id ?: 0 }
                                cachedDateRootFolders.put(dateScope, sorted)
                                prefs.saveDateRootSnapshot(dateScope, serializeDateRootSnapshot(sorted))
                                registerDiscoveredYears(sorted.mapNotNull { it.id })
                            }
                        }
                    } catch (e: Exception) {
                        // Safe ignore
                    }
                    lastBackgroundSyncTime[cacheKey] = System.currentTimeMillis()

                    // Update frontend when finished ("wenn fertig")
                    if (searchQuery.value.isEmpty() && (isFlattened.value || galleryViewMode.value == GalleryViewMode.DATE)) {
                        val activePath = currentPath
                        val updatedDir = if (isFlattened.value) {
                            val filtered = filterFlattenedMedia(activePath, freshMediaList)
                            ApiDirectory(
                                id = -1,
                                name = if (activePath.isEmpty() || activePath == prefs.defaultRootPath) str(R.string.flattened_gallery) else activePath.substringAfterLast('/'),
                                path = activePath,
                                directories = emptyList(),
                                media = filtered
                            )
                        } else {
                            buildDateViewDirectory(activePath, freshMediaList)
                        }
                        emitGallerySuccessIfChanged(
                            sortDirectory(updatedDir),
                            buildGalleryContextKey(path = activePath)
                        )
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                // Cancelled
            } catch (e: Exception) {
                // Keep showing cached data
            } finally {
                _isRefreshing.value = false
            }
        }
    }

    fun buildGalleryContextKey(
        path: String = currentPath,
        viewMode: GalleryViewMode = galleryViewMode.value,
        flattened: Boolean = isFlattened.value,
        query: String = searchQuery.value
    ): String {
        return if (query.isNotEmpty()) {
            "gallery:search:$query"
        } else {
            "gallery:${viewMode.name}:$flattened:$path"
        }
    }

    fun loadCurrentDirectory(forceRefresh: Boolean = false) {
        val server = prefs.serverUrl
        val cookies = prefs.cookies
        val apiPrefix = prefs.apiPrefix
        val path = currentPath
        val requestContextKey = buildGalleryContextKey(path = path)

        if (server.isEmpty()) {
            _galleryState.value = GalleryUiState.Error(str(R.string.no_server_configured))
            return
        }

        val isDateOrFlattened = searchQuery.value.isEmpty() && (isFlattened.value || galleryViewMode.value == GalleryViewMode.DATE)
        val initialAlreadyShowingSameContext = (_galleryState.value as? GalleryUiState.Success)?.contextKey == requestContextKey

        // Synchronous RAM-cache restore BEFORE launching IO so returning to a parent folder
        // (via Back or Breadcrumb) restores the complete directory (including all subfolders)
        // on the very same frame — preventing folders from vanishing or scroll positions shifting.
        var restoredSynchronously = false
        if (!forceRefresh && !initialAlreadyShowingSameContext && searchQuery.value.isEmpty()) {
            if (!isFlattened.value && galleryViewMode.value == GalleryViewMode.FOLDER) {
                val cachedDir = cachedFolderDirectories.get(folderCacheKey(path))
                if (cachedDir != null) {
                    emitGallerySuccessIfChanged(sortDirectory(cachedDir), requestContextKey)
                    restoredSynchronously = true
                }
            } else if (galleryViewMode.value == GalleryViewMode.DATE) {
                val cleanRoot = dateScopeRoot()
                val scopeKey = dateBucketScopeKey(cleanRoot)
                val parsedYear = com.example.data.search.DateSearchQueryHelper.parseYearFromPath(path)
                val parsedMonth = com.example.data.search.DateSearchQueryHelper.parseMonthFromPath(path)
                when {
                    parsedYear != null && parsedMonth != null -> {
                        val cachedMonth = cachedMonthMedia.get(monthCacheKey(parsedYear, parsedMonth, cleanRoot))
                        if (cachedMonth != null) {
                            val dir = if (isFlattened.value) {
                                ApiDirectory(
                                    id = -1,
                                    name = "${getMonthName(parsedMonth)} $parsedYear",
                                    path = path,
                                    directories = emptyList(),
                                    media = filterFlattenedMedia(path, cachedMonth)
                                )
                            } else {
                                buildDateViewDirectory(path, cachedMonth)
                            }
                            emitGallerySuccessIfChanged(sortDirectory(dir), requestContextKey)
                            restoredSynchronously = true
                        }
                    }
                    parsedYear != null -> {
                        val yKey = yearCacheKey(parsedYear, cleanRoot)
                        val cachedMonthDirs = if (!isFlattened.value) cachedYearMonthFolders.get(yKey) else null
                        if (!cachedMonthDirs.isNullOrEmpty()) {
                            val dir = ApiDirectory(
                                id = -1,
                                name = "$parsedYear",
                                path = path,
                                directories = cachedMonthDirs,
                                media = emptyList()
                            )
                            emitGallerySuccessIfChanged(sortDirectory(dir), requestContextKey)
                            restoredSynchronously = true
                        } else {
                            val cachedYear = cachedYearMedia.get(yKey)
                            if (!cachedYear.isNullOrEmpty()) {
                                val dir = if (isFlattened.value) {
                                    ApiDirectory(
                                        id = -1,
                                        name = "$parsedYear",
                                        path = path,
                                        directories = emptyList(),
                                        media = filterFlattenedMedia(path, cachedYear)
                                    )
                                } else {
                                    buildDateViewDirectory(path, cachedYear)
                                }
                                emitGallerySuccessIfChanged(sortDirectory(dir), requestContextKey)
                                restoredSynchronously = true
                            }
                        }
                    }
                    !isFlattened.value -> {
                        val cachedFolders = cachedDateRootFolders.get(scopeKey)
                        if (!cachedFolders.isNullOrEmpty()) {
                            publishDateRootSubFolders(cachedFolders, scopeKey, requestContextKey, persistSnapshot = false)
                            restoredSynchronously = true
                        } else {
                            // Synchronous Frame-1 restore from lightweight SharedPreferences Date Root snapshot
                            // so cold restarts after force-close show all cached years immediately without a spinner flash.
                            val snapshotFolders = loadPersistedDateRootSnapshot(scopeKey)
                            if (snapshotFolders.isNotEmpty()) {
                                publishDateRootSubFolders(snapshotFolders, scopeKey, requestContextKey, persistSnapshot = false)
                                restoredSynchronously = true
                            }
                        }
                    }
                }
            } else if (isFlattened.value) {
                val rootPath = if (!path.startsWith("year:") && !path.startsWith("month:")) {
                    path
                } else {
                    prefs.defaultRootPath
                }
                val cleanFlatRoot = rootPath.trim('/').replace("\\", "/")
                val flatCacheKey = cleanFlatRoot.ifEmpty { "ROOT" }
                val cachedFlat = cachedFlattenedMedia.get(flatCacheKey)
                if (!cachedFlat.isNullOrEmpty()) {
                    val filteredMedia = filterFlattenedMedia(path, cachedFlat)
                    val cachedDir = ApiDirectory(
                        id = -1,
                        name = if (path.isEmpty() || path == prefs.defaultRootPath) str(R.string.flattened_gallery) else path.substringAfterLast('/'),
                        path = path,
                        directories = emptyList(),
                        media = filteredMedia
                    )
                    emitGallerySuccessIfChanged(sortDirectory(cachedDir), requestContextKey)
                    restoredSynchronously = true
                }
            }
        }

        // Transition synchronously to Loading when entering an uncached context so the previous
        // folder's LazyVerticalGrid disposes cleanly on the same frame that pathHistory changes.
        // For View by Date (non-flattened), skip the premature Loading flash so Room buckets
        // restore seamlessly on cold starts and only show Loading if Room is actually empty.
        val deferLoadingToRoomLookup = galleryViewMode.value == GalleryViewMode.DATE &&
            !isFlattened.value &&
            searchQuery.value.isEmpty()
        if (!restoredSynchronously && !initialAlreadyShowingSameContext && !forceRefresh && !deferLoadingToRoomLookup) {
            _galleryState.value = GalleryUiState.Loading
        }

        val currentLoadSeq = directoryLoadSeq.incrementAndGet()
        directoryLoadJob?.cancel()
        directoryLoadJob = viewModelScope.launch(Dispatchers.IO) {
            val alreadyShowingSameContext = initialAlreadyShowingSameContext || restoredSynchronously
            try {
                if (forceRefresh) {
                    _isRefreshing.value = true
                }

                if (isDateOrFlattened) {
                    val cleanRoot = dateScopeRoot()
                    val scopeKey = dateBucketScopeKey(cleanRoot)
                    val parsedYear = com.example.data.search.DateSearchQueryHelper.parseYearFromPath(path)
                    val parsedMonth = com.example.data.search.DateSearchQueryHelper.parseMonthFromPath(path)
                    val (nowYear, nowMonth) = currentLocalYearMonth()
                    val nowMs = System.currentTimeMillis()

                    // 1. Targeted MONTH view (year:YYYY/month:M) — instant RAM/Room restore + delta check only when stale/forced
                    if (galleryViewMode.value == GalleryViewMode.DATE && parsedYear != null && parsedMonth != null) {
                        val mKey = monthCacheKey(parsedYear, parsedMonth, cleanRoot)
                        val monthBucket = repo.getDateBucket(scopeKey, parsedYear, parsedMonth)
                        var initialMonthMedia = cachedMonthMedia.get(mKey)
                        if (initialMonthMedia == null) {
                            cachedYearMedia.get(yearCacheKey(parsedYear, cleanRoot))?.let { cachedYear ->
                                initialMonthMedia = filterExactMonth(cachedYear, parsedYear, parsedMonth, cleanRoot)
                            }
                        }
                        if (initialMonthMedia == null) {
                            val (minMs, maxMs) = com.example.data.search.DateSearchQueryHelper.paddedBounds(
                                com.example.data.search.DateSearchQueryHelper.monthUtcBounds(parsedYear, parsedMonth)
                            )
                            val dbRange = repo.getMediaInDateRange(minMs, maxMs)
                            if (!dbRange.isNullOrEmpty()) {
                                val filtered = filterExactMonth(dbRange, parsedYear, parsedMonth, cleanRoot)
                                if (filtered.isNotEmpty() || monthBucket?.mediaCount == 0) {
                                    initialMonthMedia = filtered
                                    cachedMonthMedia.put(mKey, filtered)
                                }
                            } else if (monthBucket != null && monthBucket.mediaCount == 0) {
                                initialMonthMedia = emptyList()
                                cachedMonthMedia.put(mKey, emptyList())
                            }
                        }

                        if (initialMonthMedia != null) {
                            val dir = if (isFlattened.value) {
                                ApiDirectory(
                                    id = -1,
                                    name = "${getMonthName(parsedMonth)} $parsedYear",
                                    path = path,
                                    directories = emptyList(),
                                    media = filterFlattenedMedia(path, initialMonthMedia!!)
                                )
                            } else {
                                buildDateViewDirectory(path, initialMonthMedia!!)
                            }
                            emitGallerySuccessIfChanged(sortDirectory(dir), requestContextKey)
                        } else if (!alreadyShowingSameContext) {
                            _galleryState.value = GalleryUiState.Loading
                        }

                        val bucketFresh = !forceRefresh && monthBucket != null &&
                            com.example.data.search.DateCacheSyncPlanner.isBucketFresh(
                                lastSyncedAt = monthBucket.lastSyncedAt,
                                nowMs = nowMs,
                                year = parsedYear,
                                month = parsedMonth,
                                nowYear = nowYear,
                                nowMonth = nowMonth
                            ) && (monthBucket.mediaCount == 0 || !initialMonthMedia.isNullOrEmpty())

                        if (!bucketFresh) {
                            when (
                                val outcome = fetchMediaForMonthInternal(
                                    year = parsedYear,
                                    month = parsedMonth,
                                    forceRefresh = true
                                )
                            ) {
                                is DateFetchOutcome.Success -> {
                                    if (buildGalleryContextKey() == requestContextKey) {
                                        val dir = if (isFlattened.value) {
                                            ApiDirectory(
                                                id = -1,
                                                name = "${getMonthName(parsedMonth)} $parsedYear",
                                                path = path,
                                                directories = emptyList(),
                                                media = filterFlattenedMedia(path, outcome.media)
                                            )
                                        } else {
                                            buildDateViewDirectory(path, outcome.media)
                                        }
                                        emitGallerySuccessIfChanged(sortDirectory(dir), requestContextKey)
                                    }
                                }
                                is DateFetchOutcome.Failure -> {
                                    if (initialMonthMedia == null && !alreadyShowingSameContext) {
                                        throw outcome.error
                                    }
                                    // Keep displaying cached Room photos on transient offline/network errors
                                }
                            }
                        }
                        _isRefreshing.value = false
                        return@launch
                    }

                    // 2. Targeted YEAR view (year:YYYY) — instant Room DateBucket month summaries + prioritized delta sync
                    if (galleryViewMode.value == GalleryViewMode.DATE && parsedYear != null) {
                        val yKey = yearCacheKey(parsedYear, cleanRoot)
                        val yearBucket = repo.getDateBucket(scopeKey, parsedYear, 0)
                        var hasDisplayedInitial = alreadyShowingSameContext

                        if (!isFlattened.value && !hasDisplayedInitial) {
                            val cachedMonthDirs = cachedYearMonthFolders.get(yKey)
                                ?: repo.getDateMonthSummaries(scopeKey, parsedYear)
                                    .map { dateBucketToMonthSubFolder(it) }
                                    .also { if (it.isNotEmpty()) cachedYearMonthFolders.put(yKey, it) }
                            if (cachedMonthDirs.isNotEmpty()) {
                                val dir = ApiDirectory(
                                    id = -1,
                                    name = "$parsedYear",
                                    path = path,
                                    directories = cachedMonthDirs,
                                    media = emptyList()
                                )
                                emitGallerySuccessIfChanged(sortDirectory(dir), requestContextKey)
                                hasDisplayedInitial = true
                            }
                        }

                        var initialYearMedia = cachedYearMedia.get(yKey)
                        if (initialYearMedia == null && (!hasDisplayedInitial || isFlattened.value)) {
                            val (minMs, maxMs) = com.example.data.search.DateSearchQueryHelper.paddedBounds(
                                com.example.data.search.DateSearchQueryHelper.yearUtcBounds(parsedYear)
                            )
                            val dbRange = repo.getMediaInDateRange(minMs, maxMs)
                            if (!dbRange.isNullOrEmpty()) {
                                initialYearMedia = filterExactYear(dbRange, parsedYear, cleanRoot)
                                if (initialYearMedia!!.isNotEmpty()) {
                                    cachedYearMedia.put(yKey, initialYearMedia!!)
                                    prewarmMonthCachesForYear(parsedYear, initialYearMedia!!, cleanRoot)
                                }
                            }
                        }

                        if (!hasDisplayedInitial && !initialYearMedia.isNullOrEmpty()) {
                            val dir = if (isFlattened.value) {
                                ApiDirectory(
                                    id = -1,
                                    name = "$parsedYear",
                                    path = path,
                                    directories = emptyList(),
                                    media = filterFlattenedMedia(path, initialYearMedia!!)
                                )
                            } else {
                                buildDateViewDirectory(path, initialYearMedia!!)
                            }
                            emitGallerySuccessIfChanged(sortDirectory(dir), requestContextKey)
                            hasDisplayedInitial = true
                        } else if (!hasDisplayedInitial) {
                            _galleryState.value = GalleryUiState.Loading
                        }

                        val yearFresh = !forceRefresh && yearBucket != null &&
                            com.example.data.search.DateCacheSyncPlanner.isBucketFresh(
                                lastSyncedAt = yearBucket.lastSyncedAt,
                                nowMs = nowMs,
                                year = parsedYear,
                                month = null,
                                nowYear = nowYear,
                                nowMonth = nowMonth
                            ) && hasDisplayedInitial

                        // For current year, always check current month FIRST if stale/forced, then current year
                        if (parsedYear == nowYear) {
                            val currentMonthBucket = repo.getDateBucket(scopeKey, nowYear, nowMonth)
                            val currentMonthFresh = !forceRefresh && currentMonthBucket != null &&
                                com.example.data.search.DateCacheSyncPlanner.isBucketFresh(
                                    lastSyncedAt = currentMonthBucket.lastSyncedAt,
                                    nowMs = nowMs,
                                    year = nowYear,
                                    month = nowMonth,
                                    nowYear = nowYear,
                                    nowMonth = nowMonth
                                )
                            if (!currentMonthFresh) {
                                fetchMediaForMonth(
                                    year = nowYear,
                                    month = nowMonth,
                                    forceRefresh = true,
                                    rethrowErrors = false
                                )
                                if (!isFlattened.value && buildGalleryContextKey() == requestContextKey) {
                                    val updatedMonthDirs = repo.getDateMonthSummaries(scopeKey, parsedYear)
                                        .map { dateBucketToMonthSubFolder(it) }
                                    if (updatedMonthDirs.isNotEmpty()) {
                                        cachedYearMonthFolders.put(yKey, updatedMonthDirs)
                                        emitGallerySuccessIfChanged(
                                            sortDirectory(
                                                ApiDirectory(
                                                    id = -1,
                                                    name = "$parsedYear",
                                                    path = path,
                                                    directories = updatedMonthDirs,
                                                    media = emptyList()
                                                )
                                            ),
                                            requestContextKey
                                        )
                                        hasDisplayedInitial = true
                                    }
                                }
                            }
                        }

                        if (!yearFresh) {
                            when (
                                val outcome = fetchMediaForYearInternal(
                                    year = parsedYear,
                                    forceRefresh = true,
                                    skipAlreadySyncedMonth = if (parsedYear == nowYear) nowMonth else null,
                                    forceRefreshMonths = forceRefresh
                                )
                            ) {
                                is DateFetchOutcome.Success -> {
                                    if (buildGalleryContextKey() == requestContextKey) {
                                        val dir = if (isFlattened.value) {
                                            ApiDirectory(
                                                id = -1,
                                                name = "$parsedYear",
                                                path = path,
                                                directories = emptyList(),
                                                media = filterFlattenedMedia(path, outcome.media)
                                            )
                                        } else {
                                            buildDateViewDirectory(path, outcome.media)
                                        }
                                        emitGallerySuccessIfChanged(sortDirectory(dir), requestContextKey)
                                    }
                                }
                                is DateFetchOutcome.Failure -> {
                                    if (!hasDisplayedInitial) {
                                        throw outcome.error
                                    }
                                    // Keep displaying cached Room month summaries on transient errors
                                }
                            }
                        }
                        _isRefreshing.value = false
                        return@launch
                    }

                    // 3. Date Root (Years overview) — instant Room DateBucket summary restore + prioritized delta check
                    if (galleryViewMode.value == GalleryViewMode.DATE && !isFlattened.value) {
                        val cachedFolders = cachedDateRootFolders.get(scopeKey)
                        if (!cachedFolders.isNullOrEmpty()) {
                            publishDateRootSubFolders(cachedFolders, scopeKey, requestContextKey)
                        } else if (!alreadyShowingSameContext) {
                            // Instant warm start from persistent Room DateBucket summaries (zero full-table scan)
                            val persistedYears = repo.getDateYearSummaries(scopeKey)
                            if (persistedYears.isNotEmpty()) {
                                val dirs = persistedYears.map { dateBucketToYearSubFolder(it) }
                                publishDateRootSubFolders(dirs, scopeKey, requestContextKey)
                            } else {
                                // Legacy fallback if Room already has media rows from folder browsing
                                val legacyFlatKey = cleanRoot.ifEmpty { "ROOT" }
                                var warmMedia = cachedFlattenedMedia.get(legacyFlatKey)
                                if (warmMedia.isNullOrEmpty()) {
                                    val dbMedia = repo.getAllMedia()
                                    if (!dbMedia.isNullOrEmpty()) {
                                        val filteredDb = dbMedia.filter {
                                            com.example.data.search.DateSearchQueryHelper.matchesRootPath(it, cleanRoot)
                                        }
                                        if (filteredDb.isNotEmpty()) {
                                            warmMedia = deduplicateMedia(filteredDb)
                                            cachedFlattenedMedia.put(legacyFlatKey, warmMedia)
                                        }
                                    }
                                }
                                if (!warmMedia.isNullOrEmpty()) {
                                    val warmDir = buildDateViewDirectory(path, warmMedia)
                                    val dirs = warmDir.directories.orEmpty()
                                    if (dirs.isNotEmpty()) {
                                        val provisionalBuckets = dirs.mapNotNull { folder ->
                                            val y = folder.id ?: return@mapNotNull null
                                            if (y <= 0) return@mapNotNull null
                                            com.example.data.database.DateBucketEntity(
                                                scopeRoot = scopeKey,
                                                year = y,
                                                month = 0,
                                                mediaCount = folder.mediaCount ?: 0,
                                                coverName = folder.cache?.cover?.name,
                                                coverParentPath = folder.cache?.cover?.directory?.path,
                                                fingerprint = "",
                                                lastSyncedAt = 0L
                                            )
                                        }
                                        if (provisionalBuckets.isNotEmpty()) {
                                            repo.saveDateBuckets(provisionalBuckets)
                                        }
                                        publishDateRootSubFolders(dirs, scopeKey, requestContextKey)
                                    } else {
                                        emitGallerySuccessIfChanged(sortDirectory(warmDir), requestContextKey)
                                    }
                                } else {
                                    _galleryState.value = GalleryUiState.Loading
                                }
                            }
                        }

                        startDateRootSearchDiscovery(
                            server = server,
                            cleanRoot = cleanRoot,
                            requestContextKey = requestContextKey,
                            forceRefresh = forceRefresh
                        )
                        return@launch
                    }

                    // 4. Flattened folder view (non-Date-Root)
                    val rootPath = if (isFlattened.value && !currentPath.startsWith("year:") && !currentPath.startsWith("month:")) {
                        path
                    } else {
                        prefs.defaultRootPath
                    }
                    val cleanFlatRoot = rootPath.trim('/').replace("\\", "/")
                    val cacheKey = cleanFlatRoot.ifEmpty { "ROOT" }

                    var mediaList = cachedFlattenedMedia.get(cacheKey)
                    if (mediaList == null || mediaList.isEmpty()) {
                        val dbMedia = repo.getAllMedia()
                        if (dbMedia != null && dbMedia.isNotEmpty()) {
                            val filteredDb = if (cleanFlatRoot.isEmpty()) {
                                dbMedia
                            } else {
                                dbMedia.filter {
                                    val p = (it.parentPath ?: "").trim('/').replace("\\", "/")
                                    p == cleanFlatRoot || p.startsWith("$cleanFlatRoot/")
                                }
                            }
                            if (filteredDb.isNotEmpty()) {
                                mediaList = deduplicateMedia(filteredDb)
                                cachedFlattenedMedia.put(cacheKey, mediaList)
                            }
                        }
                    }

                    if (mediaList != null && mediaList.isNotEmpty()) {
                        val filteredMedia = filterFlattenedMedia(currentPath, mediaList)
                        val cachedDirectory = ApiDirectory(
                            id = -1,
                            name = if (currentPath.isEmpty() || currentPath == prefs.defaultRootPath) str(R.string.flattened_gallery) else currentPath.substringAfterLast('/'),
                            path = currentPath,
                            directories = emptyList(),
                            media = filteredMedia
                        )
                        emitGallerySuccessIfChanged(sortDirectory(cachedDirectory), requestContextKey)
                    } else if (!alreadyShowingSameContext) {
                        _galleryState.value = GalleryUiState.Loading
                    }

                    triggerSilentBackgroundSync(force = forceRefresh)
                    return@launch
                }

                // 2. Folder view & search:
                // Never emit subfolder-less Room DB media ahead of the network call — doing so hides
                // top-row subfolders temporarily and causes LazyVerticalGrid to anchor on media items
                // and jump to the wrong scroll position once subfolders arrive.
                // Visited folders are restored synchronously from cachedFolderDirectories above;
                // uncached folders wait cleanly for the complete ApiDirectory (with Room as offline fallback).
                if (!alreadyShowingSameContext) {
                    _galleryState.value = GalleryUiState.Loading
                }

                if (searchQuery.value.isNotEmpty()) {
                    val rawQuery = searchQuery.value
                    val query = parseSearchStringToQuery(rawQuery)
                    val queryJson = api.serializeQuery(query)
                    val searchResult = executeAuthenticated { activeCookies, activePrefix ->
                        api.search(server, queryJson, activeCookies, activePrefix)
                    }
                    if (buildGalleryContextKey() == requestContextKey) {
                        val filteredMedia = searchResult.media.orEmpty().filter { !isMediaProtected(it) }
                        val sortedDirectory = sortDirectory(searchResult.copy(media = filteredMedia))
                        emitGallerySuccessIfChanged(sortedDirectory, requestContextKey)
                    }
                } else {
                    // Normal folder view: use conditional klm/kls delta validation when a cached
                    // directory is present (and not forcing a full refresh) so PiGallery2 4.0 can
                    // respond with a lightweight `notModified: true` payload.
                    val cacheKey = folderCacheKey(path)
                    val cachedForDelta = if (!forceRefresh) cachedFolderDirectories.get(cacheKey) else null
                    val freshDirectory = executeAuthenticated { activeCookies, activePrefix ->
                        api.getGalleryContent(
                            serverUrl = server,
                            relativePath = path,
                            cookies = activeCookies,
                            apiPrefix = activePrefix,
                            knownLastModified = cachedForDelta?.lastModified,
                            knownLastScanned = cachedForDelta?.lastScanned,
                            forceNetwork = forceRefresh
                        )
                    }
                    if (freshDirectory.notModified && cachedForDelta != null) {
                        if (buildGalleryContextKey() == requestContextKey) {
                            emitGallerySuccessIfChanged(sortDirectory(cachedForDelta), requestContextKey)
                        }
                    } else if (!freshDirectory.notModified) {
                        cachedFolderDirectories.put(cacheKey, freshDirectory)
                        if (freshDirectory.media != null && searchQuery.value.isEmpty() && !isFlattened.value && galleryViewMode.value == GalleryViewMode.FOLDER) {
                            repo.saveDirectory(path, freshDirectory.media)
                        }
                        if (buildGalleryContextKey() == requestContextKey) {
                            val sortedDirectory = sortDirectory(freshDirectory)
                            emitGallerySuccessIfChanged(sortedDirectory, requestContextKey)
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (currentLoadSeq != directoryLoadSeq.get()) return@launch
                // Offline fallback for uncached folder views: show Room-cached media if available
                val currentMatches = (_galleryState.value as? GalleryUiState.Success)?.contextKey == requestContextKey
                if (!currentMatches && searchQuery.value.isEmpty() && !isFlattened.value && galleryViewMode.value == GalleryViewMode.FOLDER) {
                    val offlineMedia = repo.getDirectory(path)
                    if (!offlineMedia.isNullOrEmpty() && buildGalleryContextKey() == requestContextKey) {
                        val offlineDir = ApiDirectory(
                            id = -1,
                            name = path.substringAfterLast('/'),
                            path = path,
                            directories = emptyList(),
                            media = offlineMedia
                        )
                        emitGallerySuccessIfChanged(sortDirectory(offlineDir), requestContextKey)
                        return@launch
                    }
                }
                handleApiError(e) { msg ->
                    if (currentLoadSeq == directoryLoadSeq.get() && !currentMatches && _galleryState.value !is GalleryUiState.Success) {
                        _galleryState.value = GalleryUiState.Error(msg.ifEmpty { str(R.string.failed_fetch_gallery) })
                    }
                }
            } finally {
                if (!isDateOrFlattened && currentLoadSeq == directoryLoadSeq.get()) {
                    _isRefreshing.value = false
                }
            }
        }
    }

    fun enterFolder(folderPath: String) {
        cacheCurrentDisplayedFolderIfApplicable()
        val clean = folderPath.replace('\\', '/').trim().trim('/').let {
            if (it == "." || it == "./") "" else it.removePrefix("./").trim('/')
        }
        val currentStack = _pathHistory.value.toMutableList()
        currentStack.add(clean)
        _pathHistory.value = currentStack
        loadCurrentDirectory()
    }

    fun navigateToBreadcrumb(index: Int) {
        cacheCurrentDisplayedFolderIfApplicable()
        val currentStack = _pathHistory.value
        if (index in currentStack.indices) {
            _pathHistory.value = currentStack.take(index + 1)
            loadCurrentDirectory()
        }
    }

    fun goBackFolder(): Boolean {
        // If in Select Mode, exit select mode first
        if (_isSelectMode.value) {
            exitSelectMode()
            return true
        }

        // If on Settings screen, return to previous tab
        if (_activeTab.value == ActiveTab.SETTINGS) {
            navigateBackFromSettings()
            return true
        }

        // If an album detail view is open in Albums Tab, go back to albums list
        if (_activeTab.value == ActiveTab.ALBUMS && _selectedAlbum.value != null) {
            selectAlbum(null)
            return true
        }
        // If Albums filter/search is active, clear and close it first
        if (_activeTab.value == ActiveTab.ALBUMS && (_isAlbumsSearchActive.value || _albumsFilterQuery.value.isNotEmpty())) {
            setAlbumsSearchActive(active = false, clearQueryOnClose = true)
            return true
        }
        // If a person detail view is open in Persons Tab, go back to persons list
        if (_activeTab.value == ActiveTab.PERSONS && _selectedPerson.value != null) {
            clearSelectedPerson()
            return true
        }
        // If Persons filter/search is active, clear and close it first
        if (_activeTab.value == ActiveTab.PERSONS && (_isPersonsSearchActive.value || _personsFilterQuery.value.isNotEmpty())) {
            setPersonsSearchActive(active = false, clearQueryOnClose = true)
            return true
        }
        // If Face Review detail view or search is active, return to overview / close search first
        if (_activeTab.value == ActiveTab.FACE_REVIEW) {
            val cur = _faceReviewTabState.value
            if (cur.route != FaceReviewRoute.Overview) {
                _faceReviewTabState.value = cur.copy(
                    route = FaceReviewRoute.Overview,
                    selectedIds = emptySet(),
                    fullPhotoItemIds = emptySet(),
                    assignPersonInput = "",
                    showOtherPersonBar = false
                )
                return true
            }
            if (cur.isPersonSearchActive || cur.personSearchQuery.isNotEmpty()) {
                _faceReviewTabState.value = cur.copy(
                    isPersonSearchActive = false,
                    personSearchQuery = ""
                )
                return true
            }
        }

        if (_activeTab.value == ActiveTab.GALLERY) {
            val currentStack = _pathHistory.value.toMutableList()
            if (currentStack.size > 1) {
                cacheCurrentDisplayedFolderIfApplicable()
                currentStack.removeAt(currentStack.size - 1)
                _pathHistory.value = currentStack
                loadCurrentDirectory()
                return true // handled back navigation
            }
        }
        return false // let OS handle back
    }

    fun selectMedia(media: ApiMedia?, list: List<ApiMedia> = emptyList()) {
        _selectedMedia.value = media
        if (media != null) {
            if (list.isNotEmpty()) {
                _activeMediaList.value = list
            } else {
                _activeMediaList.value = listOf(media)
            }
        } else {
            _activeMediaList.value = emptyList()
        }
    }

    // --- Albums Functionality ---
    
    // --- Persons Functionality ---
    fun loadPersons() {
        val server = prefs.serverUrl
        if (server.isEmpty()) {
            _personsState.value = PersonsUiState.Error(str(R.string.no_server_configured))
            return
        }
        val requestSeq = personsLoadSeq.incrementAndGet()
        personsLoadJob?.cancel()
        _personsState.value = PersonsUiState.Loading
        personsLoadJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val backendPersons = executeAuthenticated { activeCookies, activePrefix ->
                    api.getPersons(server, activeCookies, activePrefix)
                }
                if (requestSeq != personsLoadSeq.get()) return@launch
                val localFavs = prefs.getFavoritePersons()
                
                // Synchronize and construct the final person list
                val persons = backendPersons.map { person ->
                    val isLocalFav = localFavs.contains(person.name)
                    val isBackendFav = person.isFavourite == true
                    
                    // If backend has it as favorite but local doesn't, sync to local.
                    if (isBackendFav && !isLocalFav) {
                        prefs.setFavoritePerson(person.name, true)
                    }
                    
                    person.copy(isFavourite = isLocalFav || isBackendFav)
                }

                if (requestSeq == personsLoadSeq.get()) {
                    _personsState.value = PersonsUiState.Success(sortPersons(persons))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (requestSeq == personsLoadSeq.get()) {
                    handleApiError(e) { msg ->
                        if (requestSeq == personsLoadSeq.get()) {
                            _personsState.value = PersonsUiState.Error(msg.ifEmpty { str(R.string.failed_fetch_persons) })
                        }
                    }
                }
            }
        }
    }

    fun togglePersonFavourite(person: com.example.data.ApiPerson) {
        if (!tvCapabilities().allowFavoriteMarking) return
        val currentFavState = prefs.getFavoritePersons().contains(person.name) || person.isFavourite == true
        val newFavState = !currentFavState
        
        // 1. Instantly update local preferences for optimistic UI
        prefs.setFavoritePerson(person.name, newFavState)
        
        // 2. Instantly update UI states so there is zero delay for the user
        val currentState = _personsState.value
        if (currentState is PersonsUiState.Success) {
            val updatedList = currentState.persons.map {
                if (it.name == person.name) {
                    it.copy(isFavourite = newFavState)
                } else {
                    it
                }
            }
            _personsState.value = PersonsUiState.Success(sortPersons(updatedList))
        }
        
        // Update selectedPerson if it is currently active
        val currentSelected = _selectedPerson.value
        if (currentSelected != null && currentSelected.name == person.name) {
            _selectedPerson.value = currentSelected.copy(isFavourite = newFavState)
        }

        // 3. Sync with backend in the background
        viewModelScope.launch(Dispatchers.IO) {
            val server = prefs.serverUrl
            val cookies = prefs.cookies
            val apiPrefix = prefs.apiPrefix
            if (server.isNotEmpty()) {
                val success = api.updatePersonFavourite(server, person.name, newFavState, cookies, apiPrefix)
                if (success) {
                    android.util.Log.d("GalleryViewModel", "Successfully synced favorite state for ${person.name} with backend.")
                } else {
                    android.util.Log.e("GalleryViewModel", "Failed to sync favorite state with backend for ${person.name}, but kept local state.")
                }
            }
        }
    }
    
    fun selectPerson(person: com.example.data.ApiPerson) {
        _isPersonsSearchActive.value = false
        _selectedPerson.value = person
        loadPersonContent(person)
    }

    fun clearSelectedPerson() {
        personContentSeq.incrementAndGet()
        personContentJob?.cancel()
        _isPersonContentRefreshing.value = false
        _selectedPerson.value = null
        _personContentState.value = null
    }

    fun buildPersonSearchQuery(person: com.example.data.ApiPerson): Map<String, Any?> {
        return if (prefs.peopleFallbackToKeywords) {
            mapOf(
                "type" to 2, // SearchQueryTypes.OR
                "list" to listOf(
                    mapOf("type" to 105, "value" to person.name, "matchType" to 1),
                    mapOf("type" to 104, "value" to person.name, "matchType" to 2) // LIKE match for keyword
                )
            )
        } else {
            mapOf("type" to 105, "value" to person.name, "matchType" to 1)
        }
    }

    private fun loadPersonContent(person: com.example.data.ApiPerson) {
        val server = prefs.serverUrl
        if (server.isEmpty()) return
        val cacheKey = person.name
        val cached = cachedPersonDirectories.get(cacheKey)
        if (cached != null) {
            _personContentState.value = GalleryUiState.Success(sortDirectory(cached))
        } else {
            _personContentState.value = GalleryUiState.Loading
        }
        val requestSeq = personContentSeq.incrementAndGet()
        personContentJob?.cancel()
        personContentJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val searchQuery = buildPersonSearchQuery(person)
                val searchQueryJson = api.serializeQuery(searchQuery)
                val dummyDir = executeAuthenticated { activeCookies, activePrefix ->
                    api.search(server, searchQueryJson, activeCookies, activePrefix)
                }
                if (requestSeq != personContentSeq.get()) return@launch
                val filteredMedia = dummyDir.media.orEmpty().filter { !isMediaFromProtectedFolder(it) }
                val cleanDir = dummyDir.copy(media = filteredMedia)
                cachedPersonDirectories.put(cacheKey, cleanDir)
                if (requestSeq == personContentSeq.get() && _selectedPerson.value?.name == person.name) {
                    val sortedDirectory = sortDirectory(cleanDir)
                    val current = _personContentState.value as? GalleryUiState.Success
                    if (current == null || current.directory != sortedDirectory) {
                        _personContentState.value = GalleryUiState.Success(sortedDirectory)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (cached == null && requestSeq == personContentSeq.get() && _selectedPerson.value?.name == person.name) {
                    handleApiError(e) { msg ->
                        if (requestSeq == personContentSeq.get() && _selectedPerson.value?.name == person.name) {
                            _personContentState.value = GalleryUiState.Error(msg.ifEmpty { str(R.string.failed_fetch_person_content) })
                        }
                    }
                }
            }
        }
    }

    fun refreshPersons() {
        val server = prefs.serverUrl
        if (server.isEmpty()) {
            _isPersonsRefreshing.value = false
            return
        }
        val requestSeq = personsLoadSeq.incrementAndGet()
        personsLoadJob?.cancel()
        _isPersonsRefreshing.value = true
        viewModelScope.launch {
            kotlinx.coroutines.delay(12_000L)
            if (personsLoadSeq.get() == requestSeq && _isPersonsRefreshing.value) {
                _isPersonsRefreshing.value = false
            }
        }
        personsLoadJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val backendPersons = executeAuthenticated { activeCookies, activePrefix ->
                    api.getPersons(server, activeCookies, activePrefix)
                }
                if (requestSeq != personsLoadSeq.get()) return@launch
                val localFavs = prefs.getFavoritePersons()
                val persons = backendPersons.map { person ->
                    val isLocalFav = localFavs.contains(person.name)
                    val isBackendFav = person.isFavourite == true
                    if (isBackendFav && !isLocalFav) {
                        prefs.setFavoritePerson(person.name, true)
                    }
                    person.copy(isFavourite = isLocalFav || isBackendFav)
                }
                if (requestSeq == personsLoadSeq.get()) {
                    _personsState.value = PersonsUiState.Success(sortPersons(persons))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (requestSeq == personsLoadSeq.get()) {
                    handleApiError(e)
                }
            } finally {
                if (personsLoadSeq.get() == requestSeq) {
                    _isPersonsRefreshing.value = false
                }
            }
        }
    }

    fun refreshPersonContent(person: com.example.data.ApiPerson) {
        val server = prefs.serverUrl
        if (server.isEmpty()) {
            _isPersonContentRefreshing.value = false
            return
        }
        val requestSeq = personContentSeq.incrementAndGet()
        personContentJob?.cancel()
        _isPersonContentRefreshing.value = true
        viewModelScope.launch {
            kotlinx.coroutines.delay(12_000L)
            if (personContentSeq.get() == requestSeq && _isPersonContentRefreshing.value) {
                _isPersonContentRefreshing.value = false
            }
        }
        personContentJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val searchQuery = buildPersonSearchQuery(person)
                val searchQueryJson = api.serializeQuery(searchQuery)
                val dummyDir = executeAuthenticated { activeCookies, activePrefix ->
                    api.search(server, searchQueryJson, activeCookies, activePrefix)
                }
                if (requestSeq != personContentSeq.get()) return@launch
                val filteredMedia = dummyDir.media.orEmpty().filter { !isMediaFromProtectedFolder(it) }
                val cleanDir = dummyDir.copy(media = filteredMedia)
                cachedPersonDirectories.put(person.name, cleanDir)
                if (requestSeq == personContentSeq.get() && _selectedPerson.value?.name == person.name) {
                    val sortedDirectory = sortDirectory(cleanDir)
                    _personContentState.value = GalleryUiState.Success(sortedDirectory)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (requestSeq == personContentSeq.get()) {
                    handleApiError(e)
                }
            } finally {
                if (personContentSeq.get() == requestSeq) {
                    _isPersonContentRefreshing.value = false
                }
            }
        }
    }

    internal fun reconcileAlbumsWithBackup(server: String, fetchedAlbums: List<ApiAlbum>) {
        if (server.isBlank()) return
        val unlockedAlbums = fetchedAlbums.filter {
            !it.locked && !it.searchQuery.isNullOrEmpty() && it.name.isNotBlank()
        }
        if (unlockedAlbums.isNotEmpty()) {
            albumBackupManager.replaceUnlockedSnapshot(server, unlockedAlbums)
            _recoverableAlbums.value = emptyList()
        } else {
            _recoverableAlbums.value = albumBackupManager.getBackups(server)
        }
    }

    private fun isForbiddenPermissionMessage(message: String): Boolean {
        val lower = message.lowercase()
        return lower.contains("403") ||
            lower.contains("not authorized") ||
            lower.contains("not enough rights") ||
            lower.contains("forbidden") ||
            lower.contains("admin role")
    }

    fun loadAlbums() {
        val server = prefs.serverUrl

        if (server.isEmpty()) {
            _albumsState.value = AlbumsUiState.Error(str(R.string.no_server_configured))
            return
        }

        val requestSeq = albumsLoadSeq.incrementAndGet()
        albumsLoadJob?.cancel()
        _albumsState.value = AlbumsUiState.Loading
        albumsLoadJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val albums = executeAuthenticated { activeCookies, activePrefix ->
                    api.getAlbums(server, activeCookies, activePrefix)
                }
                if (requestSeq == albumsLoadSeq.get()) {
                    _albumsState.value = AlbumsUiState.Success(sortAlbums(albums))
                    reconcileAlbumsWithBackup(server, albums)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (requestSeq == albumsLoadSeq.get()) {
                    handleApiError(e) { msg ->
                        if (requestSeq == albumsLoadSeq.get()) {
                            _albumsState.value = AlbumsUiState.Error(msg.ifEmpty { str(R.string.failed_fetch_albums) })
                        }
                    }
                }
            }
        }
    }

    fun resetSaveAlbumState() {
        _saveAlbumState.value = SaveAlbumUiState.Idle
    }

    fun saveSearchAsAlbum(name: String, rawQuery: String = searchQuery.value) {
        if (!tvCapabilities().allowAlbumManagement) return
        if (!_canManageAlbums.value) {
            _saveAlbumState.value = SaveAlbumUiState.Error(str(R.string.not_authorized_save_album))
            return
        }
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) {
            _saveAlbumState.value = SaveAlbumUiState.Error(str(R.string.album_name_empty))
            return
        }
        val parsedQuery = parseSearchStringToQuery(rawQuery)
        if (parsedQuery.isEmpty()) {
            _saveAlbumState.value = SaveAlbumUiState.Error(str(R.string.search_query_empty))
            return
        }
        val server = prefs.serverUrl
        if (server.isEmpty()) {
            _saveAlbumState.value = SaveAlbumUiState.Error(str(R.string.no_server_configured))
            return
        }

        _saveAlbumState.value = SaveAlbumUiState.Saving
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val createdAlbum = executeAuthenticated { activeCookies, activePrefix ->
                    api.createSavedSearchAlbum(
                        serverUrl = server,
                        name = trimmedName,
                        searchQuery = parsedQuery,
                        cookies = activeCookies,
                        apiPrefix = activePrefix
                    )
                }
                albumBackupManager.upsertAlbum(server, trimmedName, parsedQuery, createdAlbum?.id)
                _saveAlbumState.value = SaveAlbumUiState.Success(trimmedName)
                loadAlbums()
            } catch (e: Exception) {
                handleApiError(e) { msg ->
                    if (isForbiddenPermissionMessage(msg) && prefs.userRole < com.example.data.UserRoles.ADMIN) {
                        prefs.albumWriteMinRole = com.example.data.UserRoles.ADMIN
                        syncPermissionStateFlows()
                    }
                    _saveAlbumState.value = SaveAlbumUiState.Error(
                        msg.ifEmpty { str(R.string.failed_save_album) }
                    )
                    refreshUserPermissions(force = true)
                }
            }
        }
    }

    fun resetDeleteAlbumState() {
        _deleteAlbumState.value = DeleteAlbumUiState.Idle
    }

    fun deleteAlbum(album: ApiAlbum) {
        if (!tvCapabilities().allowAlbumManagement) return
        if (!_canManageAlbums.value) {
            _deleteAlbumState.value = DeleteAlbumUiState.Error(str(R.string.not_authorized_delete_album))
            return
        }
        if (album.locked) {
            _deleteAlbumState.value = DeleteAlbumUiState.Error(str(R.string.locked_album_cannot_delete))
            return
        }
        val server = prefs.serverUrl
        if (server.isEmpty()) {
            _deleteAlbumState.value = DeleteAlbumUiState.Error(str(R.string.no_server_configured))
            return
        }

        _deleteAlbumState.value = DeleteAlbumUiState.Deleting
        viewModelScope.launch(Dispatchers.IO) {
            try {
                executeAuthenticated { activeCookies, activePrefix ->
                    api.deleteAlbum(
                        serverUrl = server,
                        albumId = album.id,
                        cookies = activeCookies,
                        apiPrefix = activePrefix
                    )
                }
                // Remove from local backup BEFORE reloading so deleting even the last album
                // inside the app never triggers a false restore prompt.
                albumBackupManager.removeAlbum(server, album)
                _recoverableAlbums.value = albumBackupManager.getBackups(server)

                if (_selectedAlbum.value?.id == album.id) {
                    _selectedAlbum.value = null
                    _albumContentState.value = null
                }
                val currentAlbumsState = _albumsState.value
                if (currentAlbumsState is AlbumsUiState.Success) {
                    _albumsState.value = AlbumsUiState.Success(
                        currentAlbumsState.albums.filterNot { it.id == album.id }
                    )
                }
                _deleteAlbumState.value = DeleteAlbumUiState.Success(album.name)
                loadAlbums()
            } catch (e: Exception) {
                handleApiError(e) { msg ->
                    if (isForbiddenPermissionMessage(msg) && prefs.userRole < com.example.data.UserRoles.ADMIN) {
                        prefs.albumWriteMinRole = com.example.data.UserRoles.ADMIN
                        syncPermissionStateFlows()
                    }
                    _deleteAlbumState.value = DeleteAlbumUiState.Error(
                        msg.ifEmpty { str(R.string.failed_delete_album) }
                    )
                    refreshUserPermissions(force = true)
                }
            }
        }
    }

    fun resetAlbumRestoreState() {
        _albumRestoreState.value = AlbumRestoreUiState.Idle
    }

    fun dismissAlbumBackup() {
        val server = prefs.serverUrl
        if (server.isNotEmpty()) {
            albumBackupManager.clearBackups(server)
        }
        _recoverableAlbums.value = emptyList()
        _albumRestoreState.value = AlbumRestoreUiState.Idle
    }

    fun restoreBackedUpAlbums(selectedAlbums: List<com.example.data.BackedUpAlbum>) {
        if (!tvCapabilities().allowAlbumManagement) return
        if (selectedAlbums.isEmpty()) return
        if (_albumRestoreState.value is AlbumRestoreUiState.Restoring) return
        if (!_canManageAlbums.value) {
            _albumRestoreState.value = AlbumRestoreUiState.Error(str(R.string.not_authorized_save_album))
            return
        }
        val server = prefs.serverUrl
        if (server.isEmpty()) {
            _albumRestoreState.value = AlbumRestoreUiState.Error(str(R.string.no_server_configured))
            return
        }

        _albumRestoreState.value = AlbumRestoreUiState.Restoring(0, selectedAlbums.size)
        viewModelScope.launch(Dispatchers.IO) {
            var restoredCount = 0
            try {
                val existingNames = try {
                    executeAuthenticated { activeCookies, activePrefix ->
                        api.getAlbums(server, activeCookies, activePrefix)
                    }.filter { !it.locked }.map { it.name.trim().lowercase() }.toMutableSet()
                } catch (_: Exception) {
                    mutableSetOf()
                }

                for (backup in selectedAlbums) {
                    val normalizedName = backup.name.trim().lowercase()
                    if (!existingNames.contains(normalizedName)) {
                        executeAuthenticated { activeCookies, activePrefix ->
                            api.createSavedSearchAlbum(
                                serverUrl = server,
                                name = backup.name,
                                searchQuery = backup.searchQuery,
                                cookies = activeCookies,
                                apiPrefix = activePrefix
                            )
                        }
                        existingNames.add(normalizedName)
                    }
                    restoredCount++
                    _albumRestoreState.value = AlbumRestoreUiState.Restoring(restoredCount, selectedAlbums.size)
                }

                val freshAlbums = executeAuthenticated { activeCookies, activePrefix ->
                    api.getAlbums(server, activeCookies, activePrefix)
                }
                _albumsState.value = AlbumsUiState.Success(sortAlbums(freshAlbums))
                reconcileAlbumsWithBackup(server, freshAlbums)
                _albumRestoreState.value = AlbumRestoreUiState.Success(restoredCount)
            } catch (e: Exception) {
                handleApiError(e) { msg ->
                    if (isForbiddenPermissionMessage(msg) && prefs.userRole < com.example.data.UserRoles.ADMIN) {
                        prefs.albumWriteMinRole = com.example.data.UserRoles.ADMIN
                        syncPermissionStateFlows()
                    }
                    _albumRestoreState.value = AlbumRestoreUiState.Error(
                        message = msg.ifEmpty { str(R.string.album_restore_failed) },
                        restoredCount = restoredCount
                    )
                    refreshUserPermissions(force = true)
                }
            }
        }
    }

    fun buildPublicShareUrl(sharingKey: String): String {
        val rawBase = prefs.serverUrl.ifBlank { getActiveServerUrl() }
        val base = PiGalleryApi.ensureHttpUrl(rawBase).trimEnd('/')
        val encodedKey = java.net.URLEncoder.encode(sharingKey, "UTF-8").replace("+", "%20")
        return "$base/share/$encodedKey"
    }

    fun resolveShareUrl(share: com.example.data.ApiShareLink): String {
        val serverProvided = share.shareUrl?.trim().orEmpty()
        if (serverProvided.startsWith("http://", ignoreCase = true) ||
            serverProvided.startsWith("https://", ignoreCase = true)
        ) {
            return serverProvided
        }
        if (serverProvided.startsWith("/")) {
            val rawBase = prefs.serverUrl.ifBlank { getActiveServerUrl() }
            val base = PiGalleryApi.ensureHttpUrl(rawBase).trimEnd('/')
            return "$base$serverProvided"
        }
        return buildPublicShareUrl(share.sharingKey)
    }

    fun resetShareLinkState() {
        _shareLinkState.value = ShareLinkUiState.Idle
    }

    internal fun setShareLinkStateForTesting(state: ShareLinkUiState) {
        _shareLinkState.value = state
    }

    fun openShareDialog(@Suppress("UNUSED_PARAMETER") target: com.example.data.ShareTarget) {
        if (!tvCapabilities().allowShareLinks) return
        if (_shareLinkState.value !is ShareLinkUiState.Creating) {
            _shareLinkState.value = ShareLinkUiState.Idle
        }
        refreshUserPermissions(force = false)
    }

    fun createShareLink(
        target: com.example.data.ShareTarget,
        includeSubfolders: Boolean,
        validity: com.example.data.ShareValidity,
        password: String?,
        preventDownload: Boolean = false
    ) {
        if (!tvCapabilities().allowShareLinks) return
        if (_shareLinkState.value is ShareLinkUiState.Creating) {
            return
        }
        if (!_canCreateShareLink.value) {
            val message = str(R.string.not_authorized_share)
            _shareLinkState.value = ShareLinkUiState.Error(message)
            _shareLinkToastEvents.tryEmit(ShareLinkToastEvent.Failed(message))
            return
        }
        val server = getActiveServerUrl().ifBlank { PiGalleryApi.ensureHttpUrl(prefs.serverUrl) }
        if (server.isEmpty()) {
            val message = str(R.string.no_server_configured)
            _shareLinkState.value = ShareLinkUiState.Error(message)
            _shareLinkToastEvents.tryEmit(ShareLinkToastEvent.Failed(message))
            return
        }
        if (target is com.example.data.ShareTarget.Search && target.searchQuery.isEmpty()) {
            val message = str(R.string.search_query_empty)
            _shareLinkState.value = ShareLinkUiState.Error(message)
            _shareLinkToastEvents.tryEmit(ShareLinkToastEvent.Failed(message))
            return
        }

        val effectivePassword = if (_sharingPasswordProtected.value && !password.isNullOrBlank()) {
            password.trim()
        } else {
            null
        }

        _shareLinkState.value = ShareLinkUiState.Creating
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val created = executeAuthenticated { activeCookies, activePrefix ->
                    when (target) {
                        is com.example.data.ShareTarget.Directory -> {
                            api.createShareLink(
                                serverUrl = server,
                                path = target.path,
                                includeSubfolders = includeSubfolders,
                                validity = validity,
                                password = effectivePassword,
                                cookies = activeCookies,
                                apiPrefix = activePrefix,
                                preventDownload = preventDownload
                            )
                        }
                        is com.example.data.ShareTarget.Search -> {
                            api.createSearchShareLink(
                                serverUrl = server,
                                searchQuery = target.searchQuery,
                                validity = validity,
                                password = effectivePassword,
                                cookies = activeCookies,
                                apiPrefix = activePrefix,
                                preventDownload = preventDownload
                            )
                        }
                    }
                }
                val shareUrl = resolveShareUrl(created)
                _shareLinkState.value = ShareLinkUiState.Success(shareUrl, created)
                viewModelScope.launch(Dispatchers.Main) {
                    _shareLinkToastEvents.emit(ShareLinkToastEvent.Created(shareUrl))
                }
            } catch (e: Exception) {
                handleApiError(e) { msg ->
                    val errorMsg = msg.ifEmpty { str(R.string.failed_create_share) }
                    _shareLinkState.value = ShareLinkUiState.Error(errorMsg)
                    viewModelScope.launch(Dispatchers.Main) {
                        _shareLinkToastEvents.emit(ShareLinkToastEvent.Failed(errorMsg))
                    }
                    refreshUserPermissions(force = true)
                }
            }
        }
    }

    fun selectAlbum(album: ApiAlbum?) {
        if (album != null) {
            _isAlbumsSearchActive.value = false
        }
        _selectedAlbum.value = album
        if (album != null) {
            loadAlbumContent(album)
        } else {
            albumContentSeq.incrementAndGet()
            albumContentJob?.cancel()
            _isAlbumContentRefreshing.value = false
            _albumContentState.value = null
        }
    }

    private fun loadAlbumContent(album: ApiAlbum) {
        val server = prefs.serverUrl
        if (server.isEmpty()) return
        val query = album.searchQuery ?: return
        val cacheKey = "${album.id}_${album.name}"
        val cached = cachedAlbumDirectories.get(cacheKey)
        if (cached != null) {
            _albumContentState.value = GalleryUiState.Success(sortDirectory(cached))
        } else {
            _albumContentState.value = GalleryUiState.Loading
        }
        val requestSeq = albumContentSeq.incrementAndGet()
        albumContentJob?.cancel()
        albumContentJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val queryJson = api.serializeQuery(query)
                val directory = executeAuthenticated { activeCookies, activePrefix ->
                    api.search(server, queryJson, activeCookies, activePrefix)
                }
                if (requestSeq != albumContentSeq.get()) return@launch
                val filteredMedia = directory.media.orEmpty().filter { !isMediaFromProtectedFolder(it) }
                val cleanDir = directory.copy(media = filteredMedia)
                cachedAlbumDirectories.put(cacheKey, cleanDir)
                if (requestSeq == albumContentSeq.get() && _selectedAlbum.value?.id == album.id && _selectedAlbum.value?.name == album.name) {
                    val sortedDirectory = sortDirectory(cleanDir)
                    val current = _albumContentState.value as? GalleryUiState.Success
                    if (current == null || current.directory != sortedDirectory) {
                        _albumContentState.value = GalleryUiState.Success(sortedDirectory)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (cached == null && requestSeq == albumContentSeq.get() && _selectedAlbum.value?.id == album.id && _selectedAlbum.value?.name == album.name) {
                    handleApiError(e) { msg ->
                        if (requestSeq == albumContentSeq.get() && _selectedAlbum.value?.id == album.id && _selectedAlbum.value?.name == album.name) {
                            _albumContentState.value = GalleryUiState.Error(msg.ifEmpty { str(R.string.failed_load_album_content) })
                        }
                    }
                }
            }
        }
    }

    fun refreshAlbums() {
        val server = prefs.serverUrl
        if (server.isEmpty()) {
            _isAlbumsRefreshing.value = false
            return
        }
        val requestSeq = albumsLoadSeq.incrementAndGet()
        albumsLoadJob?.cancel()
        _isAlbumsRefreshing.value = true
        viewModelScope.launch {
            kotlinx.coroutines.delay(12_000L)
            if (albumsLoadSeq.get() == requestSeq && _isAlbumsRefreshing.value) {
                _isAlbumsRefreshing.value = false
            }
        }
        albumsLoadJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val albums = executeAuthenticated { activeCookies, activePrefix ->
                    api.getAlbums(server, activeCookies, activePrefix)
                }
                if (requestSeq == albumsLoadSeq.get()) {
                    _albumsState.value = AlbumsUiState.Success(sortAlbums(albums))
                    reconcileAlbumsWithBackup(server, albums)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (requestSeq == albumsLoadSeq.get()) {
                    handleApiError(e) {}
                }
            } finally {
                if (albumsLoadSeq.get() == requestSeq) {
                    _isAlbumsRefreshing.value = false
                }
            }
        }
    }

    fun refreshAlbumContent(album: ApiAlbum) {
        val query = album.searchQuery ?: return
        val server = prefs.serverUrl
        if (server.isEmpty()) {
            _isAlbumContentRefreshing.value = false
            return
        }
        val cacheKey = "${album.id}_${album.name}"
        val requestSeq = albumContentSeq.incrementAndGet()
        albumContentJob?.cancel()
        _isAlbumContentRefreshing.value = true
        viewModelScope.launch {
            kotlinx.coroutines.delay(12_000L)
            if (albumContentSeq.get() == requestSeq && _isAlbumContentRefreshing.value) {
                _isAlbumContentRefreshing.value = false
            }
        }
        albumContentJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val queryJson = api.serializeQuery(query)
                val directory = executeAuthenticated { activeCookies, activePrefix ->
                    api.search(server, queryJson, activeCookies, activePrefix)
                }
                if (requestSeq != albumContentSeq.get()) return@launch
                val filteredMedia = directory.media.orEmpty().filter { !isMediaFromProtectedFolder(it) }
                val cleanDir = directory.copy(media = filteredMedia)
                cachedAlbumDirectories.put(cacheKey, cleanDir)
                if (requestSeq == albumContentSeq.get() && _selectedAlbum.value?.id == album.id && _selectedAlbum.value?.name == album.name) {
                    val sortedDirectory = sortDirectory(cleanDir)
                    _albumContentState.value = GalleryUiState.Success(sortedDirectory)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (requestSeq == albumContentSeq.get()) {
                    handleApiError(e)
                }
            } finally {
                if (albumContentSeq.get() == requestSeq) {
                    _isAlbumContentRefreshing.value = false
                }
            }
        }
    }

    // --- Rediscover (Top Picks) Functionality ---
    private suspend fun fetchRediscoverGrouped(server: String, days: Int): Map<Int, List<ApiMedia>> {
        // Query DatePatternSearch: every_year (frequency = 3)
        val queryEveryYear = mapOf(
            "type" to 60,
            "daysLength" to days,
            "frequency" to 3
        )
        val everyYearDir = executeAuthenticated { activeCookies, activePrefix ->
            api.search(server, api.serializeQuery(queryEveryYear), activeCookies, activePrefix)
        }

        // Combine results
        val allMedia = mutableListOf<ApiMedia>()
        everyYearDir.media?.let { allMedia.addAll(it) }

        // Deduplicate by name and parent path and filter out protected media
        val uniqueMedia = com.example.data.LivePhotoHelper.pairLivePhotos(
            allMedia.distinctBy { getMediaFullPath(it) }
        ).filter { !isMediaProtected(it) }

        // Group by year, excluding the current year and media with invalid creationDate
        val currentYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        return uniqueMedia
            .filter { it.metadata?.creationDate != null }
            .filter { media ->
                val localMs = DateUtils.getLocalTimeMs(media.metadata?.creationDate, media.metadata?.creationDateOffset, isVideo = media.isVideo)
                getYearFromTimestamp(localMs) < currentYear
            }
            .groupBy { media ->
                val localMs = DateUtils.getLocalTimeMs(media.metadata?.creationDate, media.metadata?.creationDateOffset, isVideo = media.isVideo)
                getYearFromTimestamp(localMs)
            }.toSortedMap(compareByDescending { it })
    }

    fun loadRediscover() {
        val server = prefs.serverUrl
        val days = rediscoverDays.value

        if (server.isEmpty()) {
            _rediscoverState.value = RediscoverUiState.Error(str(R.string.no_server_configured))
            return
        }

        val requestSeq = rediscoverLoadSeq.incrementAndGet()
        rediscoverLoadJob?.cancel()
        _rediscoverState.value = RediscoverUiState.Loading
        rediscoverLoadJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val grouped = fetchRediscoverGrouped(server, days)
                if (requestSeq == rediscoverLoadSeq.get()) {
                    _rediscoverState.value = RediscoverUiState.Success(grouped)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (requestSeq == rediscoverLoadSeq.get()) {
                    handleApiError(e) { msg ->
                        if (requestSeq == rediscoverLoadSeq.get()) {
                            _rediscoverState.value = RediscoverUiState.Error(msg.ifEmpty { str(R.string.failed_load_rediscover) })
                        }
                    }
                }
            }
        }
    }

    fun refreshRediscover() {
        val server = prefs.serverUrl
        val days = rediscoverDays.value
        if (server.isEmpty()) {
            _isRediscoverRefreshing.value = false
            return
        }
        val requestSeq = rediscoverLoadSeq.incrementAndGet()
        rediscoverLoadJob?.cancel()
        _isRediscoverRefreshing.value = true
        viewModelScope.launch {
            kotlinx.coroutines.delay(12_000L)
            if (rediscoverLoadSeq.get() == requestSeq && _isRediscoverRefreshing.value) {
                _isRediscoverRefreshing.value = false
            }
        }
        rediscoverLoadJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val grouped = fetchRediscoverGrouped(server, days)
                if (requestSeq == rediscoverLoadSeq.get()) {
                    _rediscoverState.value = RediscoverUiState.Success(grouped)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (requestSeq == rediscoverLoadSeq.get()) {
                    handleApiError(e)
                }
            } finally {
                if (rediscoverLoadSeq.get() == requestSeq) {
                    _isRediscoverRefreshing.value = false
                }
            }
        }
    }

    fun setRediscoverDays(days: Int) {
        prefs.rediscoverDays = days
        rediscoverDays.value = days
        loadRediscover()
    }

    fun setSlideshowDuration(duration: Int) {
        prefs.slideshowDuration = duration
        slideshowDuration.value = duration
    }

    fun setPeopleFallbackToKeywords(value: Boolean) {
        prefs.peopleFallbackToKeywords = value
        peopleFallbackToKeywords.value = value
        val currentPerson = _selectedPerson.value
        if (currentPerson != null) {
            loadPersonContent(currentPerson)
        }
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        prefs.autoCheckUpdates = enabled
        autoCheckUpdates.value = enabled
        if (enabled) {
            checkForUpdates(force = true)
        }
    }

    fun setShowDirectoryItemCount(value: Boolean) {
        prefs.showDirectoryItemCount = value
        showDirectoryItemCount.value = value
    }

    fun setShowTagBadge(value: Boolean) {
        prefs.showTagBadge = value
        showTagBadge.value = value
    }

    fun setItemsPerRow(value: Int) {
        prefs.itemsPerRow = value
        itemsPerRow.value = value
    }

    fun setItemsPerRowPortrait(value: Int) {
        prefs.itemsPerRowPortrait = value
        itemsPerRowPortrait.value = value
    }

    fun setItemsPerRowLandscape(value: Int) {
        prefs.itemsPerRowLandscape = value
        itemsPerRowLandscape.value = value
    }

    fun setCornerRadius(value: Int) {
        prefs.cornerRadius = value
        cornerRadius.value = value
    }

    fun setSpacing(value: Int) {
        prefs.spacing = value
        spacing.value = value
    }

    fun setAspectRatio(value: Float) {
        prefs.aspectRatio = value
        aspectRatio.value = value
    }

    fun setThemeColorOption(value: String) {
        prefs.themeColor = value
        themeColorOption.value = value
    }

    fun setThemeMode(value: String) {
        prefs.themeMode = value
        themeMode.value = value
    }

    fun setAppLanguage(value: String) {
        val normalized = com.example.util.LocaleHelper.normalizeLanguageTag(value)
        prefs.appLanguage = normalized
        appLanguage.value = normalized
    }

    fun setMaxBrightnessEnabled(enabled: Boolean) {
        prefs.maxBrightnessEnabled = enabled
        maxBrightnessEnabled.value = enabled
    }

    fun setDismissGestureEnabled(enabled: Boolean) {
        prefs.dismissGestureEnabled = enabled
        dismissGestureEnabled.value = enabled
    }

    fun setShowMetadataGestureEnabled(enabled: Boolean) {
        prefs.showMetadataGestureEnabled = enabled
        showMetadataGestureEnabled.value = enabled
    }

    fun setBiometricLockEnabled(enabled: Boolean) {
        if (!tvCapabilities().allowItemLocking) {
            isAppLocked.value = false
            return
        }
        prefs.biometricLockEnabled = enabled
        isBiometricLockEnabled.value = enabled
        if (!enabled) {
            isAppLocked.value = false
        }
    }

    fun lockApp() {
        if (!tvCapabilities().allowItemLocking) {
            isAppLocked.value = false
            return
        }
        if (isBiometricLockEnabled.value) {
            isAppLocked.value = true
        }
    }

    fun unlockApp() {
        isAppLocked.value = false
    }

    fun toggleProtectedFolder(path: String) {
        if (!tvCapabilities().allowItemLocking) return
        prefs.toggleProtectedFolder(path)
        protectedFolders.value = prefs.getProtectedFolders()
        loadRediscover()
        _selectedAlbum.value?.let { loadAlbumContent(it) }
        _selectedPerson.value?.let { loadPersonContent(it) }
    }

    fun setHideProtectedItems(hide: Boolean) {
        if (!tvCapabilities().allowItemLocking) return
        prefs.hideProtectedItems = hide
        hideProtectedItems.value = hide
    }

    fun isFolderDirectlyProtected(path: String): Boolean {
        if (!tvCapabilities().allowItemLocking) return false
        return prefs.isFolderDirectlyProtected(path)
    }

    fun isFolderProtected(path: String): Boolean {
        if (!tvCapabilities().allowItemLocking) return false
        val clean = path.replace('\\', '/').trim().trim('/').let {
            if (it == "." || it == "./") "" else it.removePrefix("./").trim('/')
        }
        if (clean.isEmpty()) return false

        // Check against protected folders configured in prefs
        if (prefs.isFolderProtected(clean)) return true

        // If currently browsing inside a protected folder, subfolders inherit protection
        if (currentPath.isNotEmpty() && prefs.isFolderProtected(currentPath)) {
            if (clean == currentPath || clean.startsWith("$currentPath/")) {
                return true
            }
        }

        return false
    }

    fun isMediaFromProtectedFolder(media: ApiMedia): Boolean {
        if (!tvCapabilities().allowItemLocking) return false
        val parent = media.parentPath.orEmpty().replace('\\', '/').trim().trim('/').let {
            if (it == "." || it == "./") "" else it.removePrefix("./").trim('/')
        }
        return parent.isNotEmpty() && isFolderProtected(parent)
    }

    fun isMediaProtected(media: ApiMedia): Boolean {
        if (!tvCapabilities().allowItemLocking) return false
        return isMediaFromProtectedFolder(media)
    }

    private fun buildInitialPathStack(defaultRoot: String): List<String> {
        if (defaultRoot.isBlank()) return listOf("")
        
        val parts = defaultRoot.split("/")
        val stack = mutableListOf("")
        var current = ""
        for (part in parts) {
            if (part.isNotBlank()) {
                current = if (current.isEmpty()) part else "$current/$part"
                stack.add(current)
            }
        }
        return stack
    }

    fun setDefaultRootPath(value: String) {
        prefs.defaultRootPath = value
        defaultRootPath.value = value
        cachedDateRootFolders.evictAll()
        cachedYearMedia.evictAll()
        cachedMonthMedia.evictAll()
        cachedYearMonthFolders.evictAll()
        lastDateRootSyncTime.clear()
        _availableDateYears.value = emptyList()
        _pathHistory.value = initialPathStackForMode(galleryViewMode.value, value)
        if (_activeTab.value == ActiveTab.GALLERY) {
            loadCurrentDirectory()
        }
    }

    private fun getYearFromTimestamp(timestamp: Long): Int = DateUtils.getUtcYear(timestamp)

    // --- Multi-Selection (Share several images) ---
    fun enterSelectMode() {
        if (!tvCapabilities().allowMultiSelect) return
        _isSelectMode.value = true
        _selectedMediaForShare.value = emptySet()
    }

    fun exitSelectMode() {
        _isSelectMode.value = false
        _selectedMediaForShare.value = emptySet()
    }

    fun toggleSelectMedia(media: ApiMedia) {
        if (!tvCapabilities().allowMultiSelect) return
        if (!_isSelectMode.value) {
            enterSelectMode()
        }
        val currentSet = _selectedMediaForShare.value.toMutableSet()
        if (currentSet.contains(media)) {
            currentSet.remove(media)
            if (currentSet.isEmpty()) {
                exitSelectMode()
            } else {
                _selectedMediaForShare.value = currentSet
            }
        } else {
            currentSet.add(media)
            _selectedMediaForShare.value = currentSet
        }
    }

    fun toggleSelectAllMedia(mediaList: List<ApiMedia>) {
        if (!tvCapabilities().allowMultiSelect) return
        if (mediaList.isEmpty()) return
        if (!_isSelectMode.value) {
            enterSelectMode()
        }
        val allSet = mediaList.toSet()
        if (_selectedMediaForShare.value.size == allSet.size && _selectedMediaForShare.value.containsAll(allSet)) {
            _selectedMediaForShare.value = emptySet()
        } else {
            _selectedMediaForShare.value = allSet
        }
    }

    private val _shareProgress = MutableStateFlow(-1f)
    val shareProgress: StateFlow<Float> = _shareProgress.asStateFlow()

    private var shareJob: kotlinx.coroutines.Job? = null

    fun shareSingleMedia(context: Context, media: ApiMedia) {
        if (!tvCapabilities().allowSharing) return
        shareJob?.cancel()
        shareJob = viewModelScope.launch(Dispatchers.IO) {
            _shareProgress.value = 0f
            try {
                val file = downloadMediaToCache(context, media) { progress ->
                    _shareProgress.value = progress
                }
                val uri = androidx.core.content.FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.provider",
                    file
                )

                _shareProgress.value = -1f
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = if (media.isVideo) "video/*" else "image/*"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val chooser = Intent.createChooser(intent, str(R.string.share_media_via)).apply {
                    if (context !is android.app.Activity) {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    context.startActivity(chooser)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                _shareProgress.value = -1f
                throw e
            } catch (e: Exception) {
                _shareProgress.value = -1f
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    android.widget.Toast.makeText(
                        context,
                        context.getString(R.string.download_failed_single, e.localizedMessage ?: ""),
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    fun downloadSelectedMedia(context: Context) {
        if (!tvCapabilities().allowDownloads) return
        val selected = _selectedMediaForShare.value
        if (selected.isEmpty()) return

        val downloadManager = context.getSystemService(Context.DOWNLOAD_SERVICE) as android.app.DownloadManager
        val cookies = getCookiesHeader()

        selected.forEach { media ->
            try {
                val url = getOriginalMediaUrl(media)
                val safeFileName = sanitizeMediaFileName(media.name, media.id)
                val request = android.app.DownloadManager.Request(url.toUri())
                    .setTitle(safeFileName)
                    .setDescription(context.getString(R.string.download_description))
                    .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, safeFileName)
                    .apply {
                        if (cookies.isNotEmpty()) {
                            addRequestHeader("Cookie", cookies)
                        }
                    }
                downloadManager.enqueue(request)
            } catch (_: Exception) {
                // Continue with remaining items
            }
        }
        android.widget.Toast.makeText(
            context,
            context.getString(R.string.download_started_multiple, selected.size),
            android.widget.Toast.LENGTH_SHORT
        ).show()
        exitSelectMode()
    }

    fun shareSelectedMedia(context: Context) {
        if (!tvCapabilities().allowSharing) return
        val selected = _selectedMediaForShare.value
        if (selected.isEmpty()) return

        shareJob?.cancel()
        shareJob = viewModelScope.launch(Dispatchers.IO) {
            _shareProgress.value = 0f
            val uris = mutableListOf<android.net.Uri>()
            val usedFileNames = mutableSetOf<String>()
            var lastError: Exception? = null

            selected.forEachIndexed { index, media ->
                try {
                    val uniqueFileName = resolveUniqueSafeCacheFileName(media.name, media.id, usedFileNames)
                    val file = downloadMediaToCache(context, media, targetFileName = uniqueFileName) { fileProgress ->
                        val overallProgress = (index.toFloat() + fileProgress) / selected.size
                        _shareProgress.value = overallProgress
                    }
                    val uri = androidx.core.content.FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.provider",
                        file
                    )
                    uris.add(uri)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    _shareProgress.value = -1f
                    throw e
                } catch (e: Exception) {
                    lastError = e
                }
            }

            _shareProgress.value = -1f

            kotlinx.coroutines.withContext(Dispatchers.Main) {
                if (uris.isEmpty()) {
                    android.widget.Toast.makeText(
                        context,
                        context.getString(R.string.download_failed_single, lastError?.localizedMessage ?: ""),
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                } else {
                    val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                        type = if (selected.all { it.isVideo }) "video/*" else if (selected.none { it.isVideo }) "image/*" else "*/*"
                        putParcelableArrayListExtra(Intent.EXTRA_STREAM, java.util.ArrayList(uris))
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    val chooser = Intent.createChooser(intent, str(R.string.share_photos_via)).apply {
                        if (context !is android.app.Activity) {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    }
                    context.startActivity(chooser)
                    exitSelectMode()
                }
            }
        }
    }

    internal fun sanitizeMediaFileName(rawName: String, fallbackId: Int? = null): String {
        val base = rawName.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = base
            .replace("..", "")
            .replace(Regex("[\\r\\n\\u0000]"), "")
            .trim()
        return cleaned.ifBlank { "media_${fallbackId ?: 0}" }
    }

    internal fun resolveUniqueSafeCacheFileName(
        rawName: String,
        fallbackId: Int?,
        usedNames: MutableSet<String>
    ): String {
        val baseSafe = sanitizeMediaFileName(rawName, fallbackId)
        if (usedNames.add(baseSafe.lowercase())) {
            return baseSafe
        }
        val dotIdx = baseSafe.lastIndexOf('.')
        val stem = if (dotIdx > 0) baseSafe.substring(0, dotIdx) else baseSafe
        val ext = if (dotIdx > 0) baseSafe.substring(dotIdx) else ""
        var suffix = 2
        while (true) {
            val candidate = "${stem}_${suffix}${ext}"
            if (usedNames.add(candidate.lowercase())) {
                return candidate
            }
            suffix++
        }
    }

    private suspend fun downloadMediaToCache(
        context: Context,
        media: ApiMedia,
        targetFileName: String? = null,
        onProgress: ((Float) -> Unit)? = null
    ): java.io.File {
        val url = getOriginalMediaUrl(media)
        val safeName = targetFileName ?: sanitizeMediaFileName(media.name, media.id)
        val file = java.io.File(context.cacheDir, safeName)

        val response = executeAuthenticated { activeCookies, _ ->
            api.download(url, activeCookies).also { resp ->
                if (resp.code == 401) {
                    resp.close()
                    throw com.example.data.UnauthorizedSessionException("Unauthorized. Session might have expired.")
                }
            }
        }
        response.use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("Server returned error code: ${resp.code}")
            }
            val body = resp.body ?: throw IOException("Empty download response")
            val totalBytes = body.contentLength()
            val coroutineJob = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
            try {
                body.byteStream().use { inputStream ->
                    java.io.FileOutputStream(file).use { outputStream ->
                        val buffer = ByteArray(8192)
                        var bytesRead: Int
                        var totalBytesRead = 0L

                        while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                            if (coroutineJob != null && !coroutineJob.isActive) {
                                throw kotlinx.coroutines.CancellationException("Media download cancelled")
                            }
                            outputStream.write(buffer, 0, bytesRead)
                            totalBytesRead += bytesRead
                            if (totalBytes > 0) {
                                onProgress?.invoke(totalBytesRead.toFloat() / totalBytes)
                            }
                        }
                        outputStream.flush()
                    }
                }
            } catch (e: Exception) {
                file.delete()
                throw e
            }
        }

        return file
    }

    @Volatile
    private var cachedActiveUrl: String? = null
    @Volatile
    private var lastUrlCheckTime: Long = 0L

    fun invalidateActiveServerUrl(triggerProbe: Boolean = false) {
        cachedActiveUrl = null
        lastUrlCheckTime = 0L
        if (triggerProbe) {
            val primary = PiGalleryApi.ensureHttpUrl(prefs.serverUrl)
            val local = PiGalleryApi.ensureHttpUrl(prefs.localServerUrl)
            if (local.isNotEmpty()) {
                triggerUrlProbeAsync(local, primary)
            }
        }
    }

    private fun triggerUrlProbeAsync(local: String, primary: String) {
        if (urlProbeJob?.isActive == true) return
        lastUrlCheckTime = System.currentTimeMillis()
        urlProbeJob = viewModelScope.launch(Dispatchers.IO) {
            val resolved = try {
                val uri = java.net.URI(local)
                val host = uri.host ?: ""
                val port = if (uri.port != -1) uri.port else 80
                java.net.Socket().use { socket ->
                    socket.connect(java.net.InetSocketAddress(host, port), 250)
                }
                local
            } catch (_: Exception) {
                primary
            }
            cachedActiveUrl = resolved
        }
    }

    // --- URL Construction and Media Resolution ---
    fun getActiveServerUrl(): String {
        val primary = PiGalleryApi.ensureHttpUrl(prefs.serverUrl)
        val local = PiGalleryApi.ensureHttpUrl(prefs.localServerUrl)
        if (local.isEmpty()) return primary

        val now = System.currentTimeMillis()
        val cached = cachedActiveUrl
        if (cached != null && (now - lastUrlCheckTime < 20_000L)) {
            return cached
        }

        // Trigger asynchronous background check so the UI thread is never blocked during scrolling
        if (now - lastUrlCheckTime >= 20_000L) {
            triggerUrlProbeAsync(local, primary)
        }

        return cached ?: primary
    }

    internal fun resolveThumbnailSuffix(configuredSuffix: String): String {
        return com.example.data.ThumbnailSizeResolver.resolveBestSuffix(
            configuredSuffix = configuredSuffix,
            serverThumbnailSizes = prefs.serverThumbnailSizes
        )
    }

    fun getThumbnailUrl(media: ApiMedia): String {
        val sanitizedBase = getActiveServerUrl()
        val apiPrefix = prefs.apiPrefix
        val relativePath = encodePath(getMediaFullPath(media))
        val suffix = resolveThumbnailSuffix(prefs.thumbnailPathSuffix)
        return if (suffix.isNotEmpty()) {
            "$sanitizedBase$apiPrefix/gallery/content/$relativePath/$suffix"
        } else {
            "$sanitizedBase$apiPrefix/gallery/content/$relativePath"
        }
    }

    fun getPreloadMediaUrl(media: ApiMedia): String? {
        if (media.isVideo) return null
        val suffix = resolveThumbnailSuffix(prefs.preloadPathSuffix)
        if (suffix.isBlank()) return null
        val sanitizedBase = getActiveServerUrl()
        val apiPrefix = prefs.apiPrefix
        val relativePath = encodePath(getMediaFullPath(media))
        return "$sanitizedBase$apiPrefix/gallery/content/$relativePath/$suffix"
    }

    fun getOriginalMediaUrl(media: ApiMedia): String {
        val sanitizedBase = getActiveServerUrl()
        val apiPrefix = prefs.apiPrefix
        val relativePath = encodePath(getMediaFullPath(media))
        return if (media.isVideo) {
            val suffix = prefs.videoPathSuffix.trim('/')
            if (suffix.isNotEmpty()) {
                "$sanitizedBase$apiPrefix/gallery/content/$relativePath/$suffix"
            } else {
                "$sanitizedBase$apiPrefix/gallery/content/$relativePath"
            }
        } else {
            "$sanitizedBase$apiPrefix/gallery/content/$relativePath"
        }
    }

    fun getLiveVideoUrl(media: ApiMedia): String? {
        val companionPath = com.example.data.LivePhotoHelper.resolveCompanionVideoPath(media, currentPath)
            ?: return null
        val sanitizedBase = getActiveServerUrl()
        val apiPrefix = prefs.apiPrefix
        val relativePath = encodePath(companionPath)
        return "$sanitizedBase$apiPrefix/gallery/content/$relativePath"
    }

    private fun isSessionUnauthorizedError(e: Exception): Boolean {
        if (e is com.example.data.UnauthorizedSessionException) return true
        val msg = e.localizedMessage ?: e.message ?: ""
        return msg.contains("Unauthorized", ignoreCase = true) ||
            msg.contains("Session might have expired", ignoreCase = true) ||
            msg.contains("error code: 401", ignoreCase = true)
    }

    /**
     * Executes an authenticated PiGallery2 API call.
     * On HTTP 401 (UnauthorizedSessionException), attempts one serialized silent re-login
     * using stored credentials before falling back to a clean logout (preserving settings).
     */
    internal suspend fun <T> executeAuthenticated(
        block: suspend (cookies: String, apiPrefix: String) -> T
    ): T {
        val initialCookies = prefs.cookies
        val initialPrefix = prefs.apiPrefix
        return try {
            block(initialCookies, initialPrefix)
        } catch (e: Exception) {
            if (!isSessionUnauthorizedError(e)) throw e

            val refreshed = trySilentReauth(failedCookies = initialCookies)
            if (refreshed) {
                try {
                    block(prefs.cookies, prefs.apiPrefix)
                } catch (retryErr: Exception) {
                    if (isSessionUnauthorizedError(retryErr)) {
                        handleSessionExpired()
                    }
                    throw retryErr
                }
            } else {
                handleSessionExpired()
                throw e
            }
        }
    }

    private suspend fun trySilentReauth(failedCookies: String): Boolean {
        return reauthMutex.withLock {
            if (!prefs.isLoggedIn) return@withLock false
            // Another coroutine may have already refreshed the session while we waited
            val currentCookies = prefs.cookies
            if (currentCookies.isNotBlank() && currentCookies != failedCookies) {
                return@withLock true
            }
            val server = prefs.serverUrl
            val user = prefs.username
            val pass = prefs.password
            if (server.isBlank() || user.isBlank() || pass.isBlank()) {
                return@withLock false
            }
            try {
                val (newCookies, newPrefix) = api.login(server, user, pass)
                if (newCookies.isNotBlank()) {
                    prefs.cookies = newCookies
                    prefs.apiPrefix = newPrefix
                    prefs.isLoggedIn = true
                    syncPermissionStateFlows()
                    true
                } else {
                    false
                }
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun handleSessionExpired() {
        if (isLoggedIn.value || prefs.isLoggedIn) {
            logout()
            _loginState.value = LoginUiState.Error(str(R.string.session_expired))
        }
    }

    private fun handleApiError(e: Exception, onNonAuthError: ((String) -> Unit)? = null) {
        val msg = e.localizedMessage ?: e.message ?: ""
        if (isSessionUnauthorizedError(e)) {
            handleSessionExpired()
        } else if (onNonAuthError != null) {
            onNonAuthError(msg)
        } else if (_galleryState.value !is GalleryUiState.Success) {
            _galleryState.value = GalleryUiState.Error(msg.ifEmpty { str(R.string.failed_fetch_content) })
        }
    }

    fun getAlbumCoverUrl(coverName: String, coverDirectory: String): String {
        val sanitizedBase = getActiveServerUrl()
        val apiPrefix = prefs.apiPrefix
        val fullPath = if (coverDirectory.isEmpty()) coverName else "$coverDirectory/$coverName"
        val relativePath = encodePath(fullPath)
        val suffix = resolveThumbnailSuffix(prefs.thumbnailPathSuffix)
        return if (suffix.isNotEmpty()) {
            "$sanitizedBase$apiPrefix/gallery/content/$relativePath/$suffix"
        } else {
            "$sanitizedBase$apiPrefix/gallery/content/$relativePath"
        }
    }

    fun getPersonThumbnailUrl(person: com.example.data.ApiPerson): String {
        val sanitizedBase = getActiveServerUrl()
        val apiPrefix = prefs.apiPrefix
        val encodedName = encodePath(person.name)
        return "$sanitizedBase$apiPrefix/person/$encodedName/thumbnail"
    }

    fun getMediaFullPath(media: ApiMedia): String {
        val parent = media.parentPath ?: currentPath
        return if (parent.isEmpty()) {
            media.name
        } else {
            "$parent/${media.name}"
        }
    }

    private fun encodePath(path: String): String {
        return try {
            val cleaned = com.example.data.PiGalleryApi.cleanServerPath(path)
            if (cleaned.isEmpty()) return ""
            cleaned.split('/')
                .filter { it.isNotEmpty() }
                .joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        } catch (e: Exception) {
            path
        }
    }

    fun getCookiesHeader(): String {
        return prefs.cookies
    }

    fun logout() {
        directoryLoadSeq.incrementAndGet()
        galleryRefreshTimeoutSeq.incrementAndGet()
        personsLoadSeq.incrementAndGet()
        personContentSeq.incrementAndGet()
        albumsLoadSeq.incrementAndGet()
        albumContentSeq.incrementAndGet()
        rediscoverLoadSeq.incrementAndGet()

        dateIndexJob?.cancel()
        directoryLoadJob?.cancel()
        backgroundSyncJob?.cancel()
        urlProbeJob?.cancel()
        suggestionsJob?.cancel()
        shareJob?.cancel()
        personsLoadJob?.cancel()
        personContentJob?.cancel()
        albumsLoadJob?.cancel()
        albumContentJob?.cancel()
        rediscoverLoadJob?.cancel()

        _isDateIndexLoading.value = false
        _isRefreshing.value = false
        _isAlbumsRefreshing.value = false
        _isAlbumContentRefreshing.value = false
        _isPersonsRefreshing.value = false
        _isPersonContentRefreshing.value = false
        _isRediscoverRefreshing.value = false
        _shareProgress.value = -1f
        _activeMediaList.value = emptyList()
        _mediaReloadVersions.value = emptyMap()

        cachedFolderDirectories.evictAll()
        cachedAlbumDirectories.evictAll()
        cachedPersonDirectories.evictAll()
        cachedFlattenedMedia.evictAll()
        cachedYearMedia.evictAll()
        cachedMonthMedia.evictAll()
        cachedYearMonthFolders.evictAll()
        cachedDateRootFolders.evictAll()
        prefs.clearDateRootSnapshots()
        lastDateRootSyncTime.clear()
        _availableDateYears.value = emptyList()
        scrollPositions.evictAll()
        activeScrollKeyOwners.clear()
        prefs.clearSession()
        isLoggedIn.value = false
        savedServerUrl.value = prefs.serverUrl
        savedUsername.value = prefs.username
        savedPassword.value = ""
        lastPermissionsSyncMs = 0L
        _userRole.value = -1
        _canManageAlbums.value = false
        _sharingConfig.value = SharingConfigState()
        _canCreateShareLink.value = false
        _sharingPasswordProtected.value = true
        _saveAlbumState.value = SaveAlbumUiState.Idle
        _deleteAlbumState.value = DeleteAlbumUiState.Idle
        _recoverableAlbums.value = emptyList()
        _albumRestoreState.value = AlbumRestoreUiState.Idle
        _galleryState.value = GalleryUiState.Loading
        _albumsState.value = AlbumsUiState.Loading
        _personsState.value = PersonsUiState.Loading
        _rediscoverState.value = RediscoverUiState.Loading
        _shareLinkState.value = ShareLinkUiState.Idle
        _pathHistory.value = initialPathStackForMode(galleryViewMode.value)
        _loginState.value = LoginUiState.Idle
        _activeTab.value = ActiveTab.GALLERY
        _previousNonSettingsTab.value = ActiveTab.GALLERY
        _selectedAlbum.value = null
        _albumContentState.value = null
        _selectedPerson.value = null
        _personContentState.value = null
        _selectedMedia.value = null
        _albumsFilterQuery.value = ""
        _isAlbumsSearchActive.value = false
        _personsFilterQuery.value = ""
        _isPersonsSearchActive.value = false
        _rediscoverExpandedYears.value = emptySet()
        _selectedSettingsTab.value = 0
        isSearchActive.value = false
        searchQuery.value = ""
        showSearchSuggestions.value = false
        isXmpEditorChecking.value = false
        faceReviewBackgroundJob?.cancel()
        xmpCapabilityBackgroundJob?.cancel()
        xmpSyncDebounceJob?.cancel()
        xmpPendingSyncDirs.clear()
        xmpPendingIncludePersons.set(false)
        _faceReviewPendingCount.value = 0
        resetFaceReviewTabState()
        lastFaceReviewCountCheckMs = 0L
        cachedXmpTaxonomy = null
        cachedXmpTaxonomyFetchedAtMs = 0L
        cachedXmpPeople = null
        syncPermissionStateFlows()
        isFlattened.value = false
        exitSelectMode()
    }

    private val _cacheSize = MutableStateFlow("0 B")
    val cacheSize: StateFlow<String> = _cacheSize.asStateFlow()

    fun updateCacheSize() {
        viewModelScope.launch(Dispatchers.IO) {
            val context = getApplication<Application>()
            var size: Long = 0
            val cacheDir = context.cacheDir
            if (cacheDir != null && cacheDir.exists()) {
                size += cacheDir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
            }
            val externalCache = context.externalCacheDir
            if (externalCache != null && externalCache.exists()) {
                size += externalCache.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
            }
            _cacheSize.value = formatSize(size)
        }
    }

    private fun formatSize(size: Long): String {
        if (size <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        val digitGroups = (kotlin.math.log10(size.toDouble()) / kotlin.math.log10(1024.0))
            .toInt()
            .coerceIn(0, units.lastIndex)
        return String.format(
            java.util.Locale.getDefault(),
            "%.2f %s",
            size / Math.pow(1024.0, digitGroups.toDouble()),
            units[digitGroups]
        )
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    fun clearCaches() {
        viewModelScope.launch(Dispatchers.IO) {
            val context = getApplication<Application>()
            
            try {
                context.imageLoader.memoryCache?.clear()
                context.imageLoader.diskCache?.clear()
            } catch (e: Exception) {
                e.printStackTrace()
            }

            try {
                api.clearCache()
            } catch (e: Exception) {
                e.printStackTrace()
            }

            try {
                context.cacheDir?.listFiles()?.forEach { child ->
                    child.deleteRecursively()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }

            try {
                context.externalCacheDir?.listFiles()?.forEach { child ->
                    child.deleteRecursively()
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }

            try {
                repo.clearAllCache()
            } catch (e: Exception) {
                e.printStackTrace()
            }

            dateIndexJob?.cancel()
            _isDateIndexLoading.value = false
            cachedFolderDirectories.evictAll()
            cachedFlattenedMedia.evictAll()
            cachedYearMedia.evictAll()
            cachedMonthMedia.evictAll()
            cachedYearMonthFolders.evictAll()
            cachedDateRootFolders.evictAll()
            prefs.clearDateRootSnapshots()
            lastBackgroundSyncTime.clear()
            lastDateRootSyncTime.clear()
            _availableDateYears.value = emptyList()

            updateCacheSize()
        }
    }

    private fun getMonthFromTimestamp(timestampMs: Long): Int = DateUtils.getUtcMonth(timestampMs)

    fun checkForUpdates(force: Boolean = false) {
        val lastCheck = prefs.lastUpdateCheck
        val now = System.currentTimeMillis()
        if (!force && !prefs.autoCheckUpdates) return
        if (!force && (now - lastCheck) < 24 * 60 * 60 * 1000) return

        viewModelScope.launch(Dispatchers.IO) {
            _updateState.value = UpdateState.Checking
            try {
                val client = api.client.newBuilder()
                    .cache(null)
                    .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
                    .build()
                val request = okhttp3.Request.Builder()
                    .url("https://api.github.com/repos/dasmaetthes/pigallery2_android/releases/latest")
                    .header("User-Agent", "PiGallery2-Android")
                    .build()
                
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        _updateState.value = UpdateState.Error(str(R.string.failed_check_updates, response.code))
                        return@launch
                    }
                    val bodyString = response.body?.string() ?: ""
                    val currentVersion = com.example.BuildConfig.VERSION_NAME.ifBlank { "27.01" }

                    prefs.lastUpdateCheck = now
                    _updateState.value = evaluateReleaseJson(bodyString, currentVersion)
                }
            } catch (e: Exception) {
                _updateState.value = UpdateState.Error(e.localizedMessage ?: str(R.string.network_error_updates))
            }
        }
    }

    internal fun evaluateReleaseJson(bodyString: String, currentVersion: String): UpdateState {
        val json = org.json.JSONObject(bodyString)
        val tagName = json.optString("tag_name", json.optString("tagName", "")).trim()
        val isDraft = json.optBoolean("draft", false)
        val isPrerelease = json.optBoolean("prerelease", false)
        val htmlUrl = json.optString("html_url", "https://github.com/dasmaetthes/pigallery2_android/releases")
        val releaseNotes = json.optString("body").ifBlank { str(R.string.no_release_notes) }

        return if (!isDraft && !isPrerelease && VersionComparator.isRemoteNewer(tagName, currentVersion)) {
            UpdateState.NewRelease(tagName, htmlUrl, releaseNotes)
        } else {
            UpdateState.UpToDate(currentVersion)
        }
    }

    fun getMonthName(month: Int): String {
        return when (month) {
            1 -> str(R.string.month_1)
            2 -> str(R.string.month_2)
            3 -> str(R.string.month_3)
            4 -> str(R.string.month_4)
            5 -> str(R.string.month_5)
            6 -> str(R.string.month_6)
            7 -> str(R.string.month_7)
            8 -> str(R.string.month_8)
            9 -> str(R.string.month_9)
            10 -> str(R.string.month_10)
            11 -> str(R.string.month_11)
            12 -> str(R.string.month_12)
            else -> "$month"
        }
    }

    fun testNetworkConnections() {
        viewModelScope.launch(Dispatchers.IO) {
            networkConnectionInfo.value = networkConnectionInfo.value.copy(isTesting = true)

            val primaryUrl = PiGalleryApi.ensureHttpUrl(prefs.serverUrl)
            val localUrl = PiGalleryApi.ensureHttpUrl(prefs.localServerUrl)

            var localStatus = ServerRouteState.NOT_CONFIGURED
            var localLatency: Long? = null

            if (localUrl.isNotEmpty()) {
                val start = System.currentTimeMillis()
                try {
                    val uri = java.net.URI(localUrl)
                    val host = uri.host ?: ""
                    val port = if (uri.port != -1) uri.port else 80
                    val socket = java.net.Socket()
                    socket.connect(java.net.InetSocketAddress(host, port), 250)
                    socket.close()
                    localLatency = (System.currentTimeMillis() - start).coerceAtLeast(1)
                    localStatus = ServerRouteState.CONNECTED
                } catch (e: Exception) {
                    localStatus = ServerRouteState.UNREACHABLE
                }
            }

            var remoteStatus = ServerRouteState.NOT_CONFIGURED
            var remoteLatency: Long? = null

            if (primaryUrl.isNotEmpty()) {
                val start = System.currentTimeMillis()
                try {
                    val uri = java.net.URI(primaryUrl)
                    val host = uri.host ?: ""
                    val port = if (uri.port != -1) uri.port else if (primaryUrl.startsWith("https")) 443 else 80
                    val socket = java.net.Socket()
                    socket.connect(java.net.InetSocketAddress(host, port), 800)
                    socket.close()
                    remoteLatency = (System.currentTimeMillis() - start).coerceAtLeast(1)
                    remoteStatus = ServerRouteState.CONNECTED
                } catch (e: Exception) {
                    remoteStatus = ServerRouteState.UNREACHABLE
                }
            }

            val activeRoute = when {
                localStatus == ServerRouteState.CONNECTED -> ActiveRouteType.LOCAL_WIFI
                remoteStatus == ServerRouteState.CONNECTED -> ActiveRouteType.REMOTE_PRIMARY
                else -> ActiveRouteType.NONE
            }

            networkConnectionInfo.value = NetworkConnectionInfo(
                activeRoute = activeRoute,
                localStatus = localStatus,
                localLatencyMs = localLatency,
                remoteStatus = remoteStatus,
                remoteLatencyMs = remoteLatency,
                isTesting = false
            )
        }
    }
}

enum class ServerRouteState {
    CONNECTED,
    UNREACHABLE,
    NOT_CONFIGURED
}

enum class ActiveRouteType {
    LOCAL_WIFI,
    REMOTE_PRIMARY,
    NONE
}

data class NetworkConnectionInfo(
    val activeRoute: ActiveRouteType = ActiveRouteType.NONE,
    val localStatus: ServerRouteState = ServerRouteState.NOT_CONFIGURED,
    val localLatencyMs: Long? = null,
    val remoteStatus: ServerRouteState = ServerRouteState.NOT_CONFIGURED,
    val remoteLatencyMs: Long? = null,
    val isTesting: Boolean = false
)
