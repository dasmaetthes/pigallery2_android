package com.example.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.R
import com.example.data.*
import com.example.ui.theme.ActionAcceptGreen
import com.example.ui.theme.ActionOnAcceptGreen
import com.example.ui.theme.actionRejectBorderColor
import com.example.ui.theme.actionRejectColor
import com.example.ui.theme.actionRejectContainerColor
import com.example.util.DeviceUtils
import com.example.util.rememberTvCapabilities
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

sealed class FaceReviewRoute {
    data object Overview : FaceReviewRoute()
    data class Person(val name: String) : FaceReviewRoute()
    data class Cluster(val clusterId: String) : FaceReviewRoute()
    data object Singles : FaceReviewRoute()
    data object AllUnknown : FaceReviewRoute()

    val scrollKeySuffix: String
        get() = when (this) {
            Overview -> "overview"
            is Person -> "person_$name"
            is Cluster -> "cluster_$clusterId"
            Singles -> "singles"
            AllUnknown -> "all_unknown"
        }
}

data class FaceReviewTabState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
    val overview: XmpFaceReviewOverview? = null,
    val route: FaceReviewRoute = FaceReviewRoute.Overview,
    val selectedIds: Set<String> = emptySet(),
    val fullPhotoItemIds: Set<String> = emptySet(),
    val assignPersonInput: String = "",
    val showOtherPersonBar: Boolean = false,
    val unknownLimit: Int = 500,
    val isPersonSearchActive: Boolean = false,
    val personSearchQuery: String = "",
    val needsOverviewRefresh: Boolean = false
)

/**
 * Face Check / Face Review tab screen matching PiGallery2XMPEditor (`face-review-page.js`).
 * Displayed as a dedicated tab next to Persons whenever there are pending faces to check.
 */
@Composable
fun FaceReviewTabContent(
    viewModel: GalleryViewModel,
    onChangesMade: () -> Unit = {},
    onOpenSettings: () -> Unit = { viewModel.setActiveTab(ActiveTab.SETTINGS) },
    onOpenAbout: () -> Unit = {}
) {
    FaceReviewContent(
        viewModel = viewModel,
        isEmbeddedTab = true,
        onChangesMade = onChangesMade,
        onOpenSettings = onOpenSettings,
        onOpenAbout = onOpenAbout,
        onDismiss = {}
    )
}

/**
 * Full-screen dialog wrapper around [FaceReviewContent] (kept for standalone invocation and tests).
 */
@Composable
fun FaceReviewDialog(
    viewModel: GalleryViewModel,
    onDismiss: (madeChanges: Boolean) -> Unit
) {
    FaceReviewContent(
        viewModel = viewModel,
        isEmbeddedTab = false,
        onChangesMade = {},
        onOpenSettings = { viewModel.setActiveTab(ActiveTab.SETTINGS) },
        onOpenAbout = {},
        onDismiss = onDismiss
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FaceReviewContent(
    viewModel: GalleryViewModel,
    isEmbeddedTab: Boolean,
    onChangesMade: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAbout: () -> Unit,
    onDismiss: (madeChanges: Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    fun showToast(message: String, duration: Int = Toast.LENGTH_SHORT) {
        mainHandler.post { Toast.makeText(context, message, duration).show() }
    }
    val vmTabState by viewModel.faceReviewTabState.collectAsState()
    var localTabState by remember { mutableStateOf(FaceReviewTabState()) }
    val tabState = if (isEmbeddedTab) vmTabState else localTabState
    fun updateTabState(transform: (FaceReviewTabState) -> FaceReviewTabState) {
        if (isEmbeddedTab) {
            viewModel.updateFaceReviewTabState(transform)
        } else {
            localTabState = transform(localTabState)
        }
    }
    fun currentTabState(): FaceReviewTabState =
        if (isEmbeddedTab) viewModel.faceReviewTabState.value else localTabState

    val isLoading = tabState.isLoading
    val isRefreshing = tabState.isRefreshing
    val errorMessage = tabState.errorMessage
    val overview = tabState.overview
    val route = tabState.route
    val selectedIds = tabState.selectedIds
    val fullPhotoItemIds = tabState.fullPhotoItemIds
    val assignPersonInput = tabState.assignPersonInput
    val showOtherPersonBar = tabState.showOtherPersonBar
    val unknownLimit = tabState.unknownLimit
    val isPersonSearchActive = tabState.isPersonSearchActive
    val personSearchQuery = tabState.personSearchQuery

    var isBusy by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var pendingRestoreMode by remember { mutableStateOf<String?>(null) }
    var singleAssignItem by remember { mutableStateOf<XmpFaceReviewItem?>(null) }
    var fullscreenItem by remember { mutableStateOf<XmpFaceReviewItem?>(null) }
    var singleAssignInput by remember { mutableStateOf("") }
    var madeChanges by remember { mutableStateOf(false) }
    var loadSeq by remember { mutableIntStateOf(0) }
    val searchFieldFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val cookies = remember(overview, isLoading) { viewModel.getCookiesHeader() }
    val mediaReloadVersions by viewModel.mediaReloadVersions.collectAsState()
    val spacing by viewModel.spacing.collectAsState()
    val cornerRadius by viewModel.cornerRadius.collectAsState()
    val spacingDp = spacing.dp
    val cornerRadiusDp = cornerRadius.dp
    val userRole by viewModel.userRole.collectAsState()
    val isAdmin = userRole >= UserRoles.ADMIN

    LaunchedEffect(overview) {
        val target = singleAssignItem ?: return@LaunchedEffect
        val data = overview ?: return@LaunchedEffect
        val stillPresent = data.people.any { p -> p.items.any { it.id == target.id } } ||
            data.unknownClusters.any { c -> c.items.any { it.id == target.id } } ||
            data.unknownSingles.any { it.id == target.id }
        if (!stillPresent) {
            singleAssignItem = null
            singleAssignInput = ""
        }
    }

    fun loadOverview(
        limit: Int = currentTabState().unknownLimit,
        isRefresh: Boolean = false,
        fresh: Boolean = isRefresh
    ) {
        if (isEmbeddedTab) {
            viewModel.loadFaceReviewTabOverview(limit = limit, isRefresh = isRefresh, fresh = fresh)
            return
        }
        val requestSeq = ++loadSeq
        val showPullRefresh = isRefresh && currentTabState().overview != null
        updateTabState {
            it.copy(
                unknownLimit = limit,
                isLoading = !showPullRefresh,
                isRefreshing = showPullRefresh,
                errorMessage = null
            )
        }
        scope.launch {
            viewModel.loadFaceReviewOverview(limit = limit, fresh = fresh)
                .onSuccess { data ->
                    if (requestSeq != loadSeq) return@onSuccess
                    if (data.enabled) {
                        viewModel.updateFaceReviewPendingCount(data.totalPending)
                    }
                    // Prune stale selections and fall back to Overview if active route emptied after reload
                    val validIds = buildSet {
                        data.people.forEach { p -> p.items.forEach { add(it.id) } }
                        data.unknownClusters.forEach { c -> c.items.forEach { add(it.id) } }
                        data.unknownSingles.forEach { add(it.id) }
                    }
                    if (singleAssignItem != null && !validIds.contains(singleAssignItem!!.id)) {
                        singleAssignItem = null
                        singleAssignInput = ""
                    }
                    updateTabState { cur ->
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
                                errorMessage = null,
                                needsOverviewRefresh = false
                            )
                        } else {
                            cur.copy(
                                overview = data,
                                selectedIds = prunedSelected,
                                fullPhotoItemIds = prunedFull,
                                isLoading = false,
                                isRefreshing = false,
                                errorMessage = null,
                                needsOverviewRefresh = false
                            )
                        }
                    }
                }
                .onFailure { err ->
                    if (requestSeq != loadSeq) return@onFailure
                    updateTabState {
                        it.copy(
                            errorMessage = err.localizedMessage ?: err.message ?: "Failed to load face review",
                            isLoading = false,
                            isRefreshing = false
                        )
                    }
                }
        }
    }

    fun executeRestoreDismissed(mode: String) {
        isBusy = true
        scope.launch {
            viewModel.restoreDismissedFaceReviews(mode)
                .onSuccess { res ->
                    isBusy = false
                    val msg = if (res.restored > 0) {
                        context.getString(R.string.face_review_restored_summary, res.restored)
                    } else {
                        context.getString(R.string.face_review_restored_none)
                    }
                    showToast(msg, Toast.LENGTH_SHORT)
                    loadOverview(isRefresh = true)
                }
                .onFailure { err ->
                    isBusy = false
                    showToast(err.localizedMessage ?: "Restore failed", Toast.LENGTH_LONG)
                }
        }
    }

    fun executeCleanupDb() {
        isBusy = true
        scope.launch {
            viewModel.cleanupFaceReviewDb()
                .onSuccess { res ->
                    isBusy = false
                    updateTabState { cur ->
                        cur.copy(
                            overview = cur.overview?.copy(
                                scannedPhotos = res.scannedPhotos,
                                confirmedFaces = res.confirmedFaces,
                                pendingFaces = res.pendingFaces,
                                dismissedFaces = res.dismissedFaces
                            )
                        )
                    }
                    if (res.removedPaths > 0 || res.removedFaces > 0) {
                        showToast(
                            context.getString(
                                R.string.face_review_cleanup_done,
                                res.removedPaths.coerceAtLeast(1),
                                res.removedFaces
                            ),
                            Toast.LENGTH_SHORT
                        )
                        loadOverview(isRefresh = true)
                    } else {
                        showToast(
                            context.getString(R.string.face_review_cleanup_clean),
                            Toast.LENGTH_SHORT
                        )
                    }
                }
                .onFailure { err ->
                    isBusy = false
                    showToast(err.localizedMessage ?: "Cleanup failed", Toast.LENGTH_LONG)
                }
        }
    }

    fun executeResetWorker() {
        isBusy = true
        scope.launch {
            viewModel.resetFaceReviewWorker()
                .onSuccess {
                    isBusy = false
                    showToast(
                        context.getString(R.string.face_review_worker_restarted),
                        Toast.LENGTH_SHORT
                    )
                    loadOverview(isRefresh = true)
                }
                .onFailure { err ->
                    isBusy = false
                    showToast(err.localizedMessage ?: "Restart failed", Toast.LENGTH_LONG)
                }
        }
    }

    LaunchedEffect(isEmbeddedTab) {
        if (!isEmbeddedTab) {
            loadOverview()
        } else {
            val cur = viewModel.faceReviewTabState.value
            if (cur.overview == null && !viewModel.isFaceReviewTabLoadingInFlight()) {
                loadOverview()
            }
        }
    }

    fun openRoute(next: FaceReviewRoute) {
        val prev = currentTabState()
        val shouldRefreshOverview = next == FaceReviewRoute.Overview &&
            prev.route != FaceReviewRoute.Overview &&
            prev.needsOverviewRefresh
        updateTabState { cur ->
            val data = cur.overview
            val nextSelected = when (next) {
                is FaceReviewRoute.Person -> data?.people
                    ?.firstOrNull { it.name == next.name }
                    ?.items?.map { it.id }?.toSet().orEmpty()
                is FaceReviewRoute.Cluster -> data?.unknownClusters
                    ?.firstOrNull { it.clusterId == next.clusterId }
                    ?.items?.map { it.id }?.toSet().orEmpty()
                FaceReviewRoute.Singles, FaceReviewRoute.AllUnknown, FaceReviewRoute.Overview -> emptySet()
            }
            cur.copy(
                route = next,
                isPersonSearchActive = if (next != FaceReviewRoute.Overview) false else cur.isPersonSearchActive,
                assignPersonInput = "",
                showOtherPersonBar = false,
                fullPhotoItemIds = emptySet(),
                selectedIds = nextSelected,
                needsOverviewRefresh = if (shouldRefreshOverview) false else cur.needsOverviewRefresh
            )
        }
        if (shouldRefreshOverview) {
            loadOverview(isRefresh = true)
        }
    }

    fun applyOptimisticRemoval(
        decidedItems: List<XmpFaceReviewItem>,
        confirmedPersonName: String? = null
    ): Boolean {
        val snapshot = currentTabState()
        val current = snapshot.overview ?: return false
        val decidedIdSet = decidedItems.mapTo(HashSet(decidedItems.size * 2)) { it.id }
        val decidedByPath = decidedItems.groupBy { it.relativePath.lowercase() }
        fun shouldRemove(candidate: XmpFaceReviewItem): Boolean {
            if (decidedIdSet.contains(candidate.id)) return true
            val samePathDecided = decidedByPath[candidate.relativePath.lowercase()] ?: return false
            return samePathDecided.any { d ->
                XmpEditorHelper.isSameFaceBox(d.x, d.y, d.w, d.h, candidate.x, candidate.y, candidate.w, candidate.h)
            }
        }

        val updatedPeople = current.people.mapNotNull { group ->
            val rem = group.items.filterNot { shouldRemove(it) }
            if (rem.isEmpty()) null else group.copy(
                items = rem,
                pendingCount = rem.size,
                photoCount = rem.map { it.relativePath }.distinct().size
            )
        }
        val updatedClusters = current.unknownClusters.mapNotNull { cluster ->
            val rem = cluster.items.filterNot { shouldRemove(it) }
            if (rem.isEmpty()) null else cluster.copy(items = rem, count = rem.size)
        }
        val updatedSingles = current.unknownSingles.filterNot { shouldRemove(it) }
        val totalMatched = updatedPeople.sumOf { it.pendingCount }
        val prevLoadedUnknown = current.unknownClusters.sumOf { it.items.size } + current.unknownSingles.size
        val nextLoadedUnknown = updatedClusters.sumOf { it.items.size } + updatedSingles.size
        val removedUnknown = (prevLoadedUnknown - nextLoadedUnknown).coerceAtLeast(0)
        val nextTotalUnknown = maxOf(nextLoadedUnknown, current.totalUnknownPending - removedUnknown)

        val cleanConfirmed = confirmedPersonName?.trim()?.takeIf { it.isNotEmpty() }
        val updatedKnownPeople = if (cleanConfirmed != null &&
            current.knownPeople.none { it.name.equals(cleanConfirmed, ignoreCase = true) }
        ) {
            current.knownPeople + XmpKnownPerson(name = cleanConfirmed, count = decidedItems.size)
        } else {
            current.knownPeople
        }

        val nextTotalPending = totalMatched + nextTotalUnknown
        val updatedOverview = current.copy(
            people = updatedPeople,
            unknownClusters = updatedClusters,
            unknownSingles = updatedSingles,
            knownPeople = updatedKnownPeople,
            totalMatchedPending = totalMatched,
            totalUnknownPending = nextTotalUnknown,
            loadedUnknownPending = nextLoadedUnknown,
            totalPending = nextTotalPending
        )
        viewModel.updateFaceReviewPendingCount(nextTotalPending)
        var finishedActiveRoute = false
        updateTabState { cur ->
            val activeStillHasItems = when (val r = cur.route) {
                FaceReviewRoute.Overview -> true
                is FaceReviewRoute.Person -> updatedPeople.any { it.name == r.name }
                is FaceReviewRoute.Cluster -> updatedClusters.any { it.clusterId == r.clusterId }
                FaceReviewRoute.Singles -> updatedSingles.isNotEmpty()
                FaceReviewRoute.AllUnknown -> nextLoadedUnknown > 0
            }
            if (!activeStillHasItems) {
                finishedActiveRoute = true
                cur.copy(
                    overview = updatedOverview,
                    route = FaceReviewRoute.Overview,
                    selectedIds = emptySet(),
                    fullPhotoItemIds = emptySet(),
                    assignPersonInput = "",
                    showOtherPersonBar = false,
                    needsOverviewRefresh = false
                )
            } else {
                cur.copy(
                    overview = updatedOverview,
                    selectedIds = cur.selectedIds - decidedIdSet,
                    fullPhotoItemIds = cur.fullPhotoItemIds - decidedIdSet,
                    needsOverviewRefresh = true
                )
            }
        }
        return finishedActiveRoute
    }

    fun submitDecisions(items: List<XmpFaceReviewItem>, action: String, targetName: String? = null) {
        if (isBusy || items.isEmpty()) return
        val resolvedTargetName = if (action == "confirm") targetName?.trim()?.takeIf { it.isNotEmpty() } else null
        val decisions = items.map { item ->
            XmpFaceDecision(
                id = item.id,
                relativePath = item.relativePath,
                action = action,
                name = if (action == "confirm") resolvedTargetName ?: item.suggestedName else null
            )
        }
        isBusy = true
        scope.launch {
            viewModel.submitFaceReviewDecisions(decisions)
                .onSuccess { res ->
                    isBusy = false
                    if (res.confirmed > 0) {
                        madeChanges = true
                        onChangesMade()
                    }
                    if (res.failed > 0) {
                        val succeededSet = res.succeededIds.toSet()
                        val failedSet = res.failedIds.toSet()
                        val succeededItems = when {
                            succeededSet.isNotEmpty() -> items.filter { succeededSet.contains(it.id) }
                            failedSet.isNotEmpty() -> items.filterNot { failedSet.contains(it.id) }
                            else -> emptyList()
                        }
                        val finishedActive = if (succeededItems.isNotEmpty()) {
                            applyOptimisticRemoval(succeededItems, confirmedPersonName = resolvedTargetName)
                        } else {
                            false
                        }
                        val baseSummary = context.getString(R.string.face_review_decided_summary, res.confirmed, res.dismissed)
                        val failNote = res.error?.let { " (${res.failed} failed: $it)" } ?: " (${res.failed} failed)"
                        showToast(baseSummary + failNote, Toast.LENGTH_LONG)
                        if (finishedActive) {
                            loadOverview(isRefresh = true)
                        } else {
                            updateTabState { it.copy(needsOverviewRefresh = true) }
                        }
                    } else {
                        val finishedActive = applyOptimisticRemoval(items, confirmedPersonName = resolvedTargetName)
                        showToast(
                            context.getString(R.string.face_review_decided_summary, res.confirmed, res.dismissed),
                            Toast.LENGTH_SHORT
                        )
                        // Only refresh Face Check overview when the active person or unknown group finishes
                        if (finishedActive) {
                            loadOverview(isRefresh = true)
                        }
                    }
                }
                .onFailure { err ->
                    isBusy = false
                    showToast(
                        err.localizedMessage ?: err.message ?: "Action failed",
                        Toast.LENGTH_LONG
                    )
                }
        }
    }

    fun handleBack() {
        val cur = currentTabState()
        when {
            cur.route != FaceReviewRoute.Overview -> openRoute(FaceReviewRoute.Overview)
            cur.isPersonSearchActive || cur.personSearchQuery.isNotEmpty() -> {
                updateTabState { it.copy(isPersonSearchActive = false, personSearchQuery = "") }
            }
            !isEmbeddedTab -> onDismiss(madeChanges)
        }
    }

    val bodyContent: @Composable () -> Unit = {
        BackHandler(enabled = !isEmbeddedTab || route != FaceReviewRoute.Overview || isPersonSearchActive || personSearchQuery.isNotEmpty()) { handleBack() }

        Surface(
            modifier = Modifier
                .fillMaxSize()
                .testTag(if (isEmbeddedTab) "face_review_tab_content" else "face_review_dialog"),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (isEmbeddedTab) Modifier else Modifier.navigationBarsPadding().imePadding())
            ) {
                val data = overview
                val detailItems: List<XmpFaceReviewItem>
                val detailTitle: String
                val isPersonMode: Boolean
                val activePersonName: String?
                when (val r = route) {
                    is FaceReviewRoute.Person -> {
                        detailItems = data?.people?.firstOrNull { it.name == r.name }?.items.orEmpty()
                        detailTitle = r.name
                        isPersonMode = true
                        activePersonName = r.name
                    }
                    is FaceReviewRoute.Cluster -> {
                        val clusterIdx = data?.unknownClusters?.indexOfFirst { it.clusterId == r.clusterId } ?: -1
                        detailItems = if (clusterIdx >= 0) data?.unknownClusters?.getOrNull(clusterIdx)?.items.orEmpty() else emptyList()
                        detailTitle = stringResource(R.string.face_review_unknown_person_n, if (clusterIdx >= 0) clusterIdx + 1 else 1)
                        isPersonMode = false
                        activePersonName = null
                    }
                    FaceReviewRoute.Singles -> {
                        detailItems = data?.unknownSingles.orEmpty()
                        detailTitle = stringResource(R.string.face_review_singles_title)
                        isPersonMode = false
                        activePersonName = null
                    }
                    FaceReviewRoute.AllUnknown -> {
                        detailItems = remember(data?.unknownClusters, data?.unknownSingles) {
                            if (data == null) emptyList()
                            else (data.unknownClusters.flatMap { it.items } + data.unknownSingles).distinctBy { it.id }
                        }
                        detailTitle = stringResource(R.string.face_review_all_unknown_title)
                        isPersonMode = false
                        activePersonName = null
                    }
                    FaceReviewRoute.Overview -> {
                        detailItems = emptyList()
                        detailTitle = ""
                        isPersonMode = false
                        activePersonName = null
                    }
                }
                val topBarTitle = if (route == FaceReviewRoute.Overview) {
                    stringResource(R.string.face_review_title)
                } else {
                    detailTitle
                }
                val subtitle = when {
                    route != FaceReviewRoute.Overview -> {
                        val selectedInDetail = detailItems.count { selectedIds.contains(it.id) }
                        stringResource(R.string.face_review_selected_counter, selectedInDetail, detailItems.size)
                    }
                    data == null -> ""
                    data.totalPending == 0 -> stringResource(R.string.face_review_all_caught_up)
                    else -> stringResource(
                        R.string.face_review_subtitle_counts,
                        data.totalMatchedPending,
                        data.totalUnknownPending
                    )
                }
                val isSearchExpanded = route == FaceReviewRoute.Overview && isPersonSearchActive
                val topBarContainerColor by animateColorAsState(
                    targetValue = if (isSearchExpanded) {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    } else {
                        MaterialTheme.colorScheme.surface
                    },
                    animationSpec = tween(durationMillis = 180),
                    label = "faceReviewTopBarContainerColor"
                )

                LaunchedEffect(isSearchExpanded) {
                    if (isSearchExpanded) {
                        try {
                            delay(100)
                            searchFieldFocusRequester.requestFocus()
                        } catch (_: Exception) {}
                    }
                }

                TopAppBar(
                    modifier = if (isEmbeddedTab) Modifier.testTag("unified_top_app_bar") else Modifier,
                    windowInsets = if (isEmbeddedTab) WindowInsets(0, 0, 0, 0) else TopAppBarDefaults.windowInsets,
                    title = {
                        AnimatedContent(
                            targetState = isSearchExpanded,
                            transitionSpec = {
                                (fadeIn(animationSpec = tween(180)) +
                                    slideInVertically(animationSpec = tween(180)) { it / 6 })
                                    .togetherWith(fadeOut(animationSpec = tween(130)))
                            },
                            label = "faceReviewTopBarTitleTransition"
                        ) { expanded ->
                            if (expanded) {
                                TextField(
                                    value = personSearchQuery,
                                    onValueChange = { q -> updateTabState { it.copy(personSearchQuery = q) } },
                                    placeholder = {
                                        Text(
                                            text = stringResource(R.string.face_review_filter_people_placeholder),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                    keyboardActions = KeyboardActions(onSearch = {
                                        keyboardController?.hide()
                                        focusManager.clearFocus()
                                    }),
                                    colors = TextFieldDefaults.colors(
                                        focusedContainerColor = Color.Transparent,
                                        unfocusedContainerColor = Color.Transparent,
                                        focusedIndicatorColor = MaterialTheme.colorScheme.primary,
                                        unfocusedIndicatorColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .focusRequester(searchFieldFocusRequester)
                                        .testTag("topbar_search_field")
                                )
                            } else {
                                Column {
                                    Text(
                                        text = topBarTitle,
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (subtitle.isNotEmpty()) {
                                        Text(
                                            text = subtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.testTag("topbar_subtitle")
                                        )
                                    }
                                }
                            }
                        }
                    },
                    navigationIcon = {
                        if (!isEmbeddedTab || route != FaceReviewRoute.Overview) {
                            IconButton(
                                onClick = { handleBack() },
                                modifier = Modifier
                                    .tvFocus(shape = CircleShape)
                                    .testTag("face_review_nav_button")
                            ) {
                                Icon(
                                    imageVector = if (route == FaceReviewRoute.Overview) Icons.Default.Close
                                    else Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = stringResource(
                                        if (route == FaceReviewRoute.Overview) R.string.cancel
                                        else R.string.face_review_overview
                                    )
                                )
                            }
                        }
                    },
                    actions = {
                        if (route == FaceReviewRoute.Overview) {
                            IconButton(
                                onClick = {
                                    updateTabState { cur ->
                                        if (cur.isPersonSearchActive && cur.personSearchQuery.isNotEmpty()) {
                                            cur.copy(personSearchQuery = "")
                                        } else {
                                            val next = !cur.isPersonSearchActive
                                            cur.copy(
                                                isPersonSearchActive = next,
                                                personSearchQuery = if (!next) "" else cur.personSearchQuery
                                            )
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .tvFocus(shape = CircleShape)
                                    .testTag(if (isSearchExpanded) "topbar_search_close_button" else "topbar_search_button")
                            ) {
                                Icon(
                                    imageVector = if (isSearchExpanded) Icons.Default.Close else Icons.Default.Search,
                                    contentDescription = if (isSearchExpanded) {
                                        stringResource(R.string.close_search)
                                    } else {
                                        stringResource(R.string.face_review_filter_people_placeholder)
                                    }
                                )
                            }
                        }

                        val showMaintenanceItems = data != null &&
                            data.enabled &&
                            (data.dismissedFaces > 0 || (isAdmin && data.trackedPhotoCount > 0))
                        Box {
                            IconButton(
                                onClick = { showOverflowMenu = true },
                                modifier = Modifier
                                    .tvFocus(shape = CircleShape)
                                    .testTag("more_options_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = stringResource(R.string.more_options)
                                )
                            }
                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false },
                                shape = RoundedCornerShape(16.dp),
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.refresh)) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = null
                                        )
                                    },
                                    enabled = !isLoading && !isRefreshing && !isBusy,
                                    onClick = {
                                        showOverflowMenu = false
                                        loadOverview(isRefresh = true)
                                    },
                                    modifier = Modifier
                                        .tvFocus(shape = RoundedCornerShape(8.dp))
                                        .testTag("face_review_refresh_button")
                                )
                                if (showMaintenanceItems) {
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.face_review_recheck_matched)) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.Restore,
                                                contentDescription = null
                                            )
                                        },
                                        enabled = !isBusy && !isLoading && data!!.dismissedFaces > 0,
                                        onClick = {
                                            showOverflowMenu = false
                                            pendingRestoreMode = "matched"
                                        },
                                        modifier = Modifier
                                            .tvFocus(shape = RoundedCornerShape(8.dp))
                                            .testTag("face_review_restore_matched_item")
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.face_review_recheck_all, data.dismissedFaces)) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.Restore,
                                                contentDescription = null
                                            )
                                        },
                                        enabled = !isBusy && !isLoading && data.dismissedFaces > 0,
                                        onClick = {
                                            showOverflowMenu = false
                                            pendingRestoreMode = "all"
                                        },
                                        modifier = Modifier
                                            .tvFocus(shape = RoundedCornerShape(8.dp))
                                            .testTag("face_review_restore_all_item")
                                    )
                                    if (isAdmin) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.face_review_cleanup_menu_item)) },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Default.CleaningServices,
                                                    contentDescription = null
                                                )
                                            },
                                            enabled = !isBusy && !isLoading && data.trackedPhotoCount > 0,
                                            onClick = {
                                                showOverflowMenu = false
                                                pendingRestoreMode = "cleanup"
                                            },
                                            modifier = Modifier
                                                .tvFocus(shape = RoundedCornerShape(8.dp))
                                                .testTag("face_review_cleanup_db_item")
                                        )
                                    }
                                }
                                if (isEmbeddedTab) {
                                    HorizontalDivider(
                                        modifier = Modifier
                                            .padding(vertical = 4.dp)
                                            .testTag("menu_global_divider")
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.settings)) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.Settings,
                                                contentDescription = null
                                            )
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            onOpenSettings()
                                        },
                                        modifier = Modifier
                                            .tvFocus(shape = RoundedCornerShape(8.dp))
                                            .testTag("menu_settings")
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.about)) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.Info,
                                                contentDescription = null
                                            )
                                        },
                                        onClick = {
                                            showOverflowMenu = false
                                            onOpenAbout()
                                        },
                                        modifier = Modifier
                                            .tvFocus(shape = RoundedCornerShape(8.dp))
                                            .testTag("menu_about")
                                    )
                                }
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = topBarContainerColor,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                        navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                        actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                )

                if (isBusy) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                if (!isLoading && errorMessage == null && data != null && data.enabled && !data.problem.isNullOrBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .testTag("face_review_problem_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = data.problem,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f)
                            )
                            if (isAdmin && data.status == "error" && data.workerRecoverable) {
                                Button(
                                    onClick = { executeResetWorker() },
                                    enabled = !isBusy && !isLoading,
                                    modifier = Modifier.testTag("face_review_restart_worker_button")
                                ) {
                                    Text(
                                        text = stringResource(R.string.face_review_restart_worker),
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                AdaptivePullToRefreshBox(
                    isRefreshing = isRefreshing,
                    onRefresh = {
                        if (!isLoading && !isBusy) {
                            loadOverview(isRefresh = true)
                        }
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) {
                    when {
                        isLoading -> {
                            Column(
                                modifier = Modifier.align(Alignment.Center),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                CircularProgressIndicator()
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = stringResource(R.string.face_review_loading),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        errorMessage != null -> {
                            ErrorStateView(
                                message = errorMessage,
                                onRetry = { loadOverview() }
                            )
                        }

                        data == null || !data.enabled -> {
                            EmptyStateView(
                                title = stringResource(R.string.face_review_disabled_title),
                                subtitle = data?.problem ?: stringResource(R.string.face_review_disabled_desc),
                                icon = Icons.Default.FaceRetouchingOff
                            )
                        }

                        data.totalPending == 0 -> {
                            EmptyStateView(
                                title = stringResource(R.string.face_review_empty_title),
                                subtitle = stringResource(R.string.face_review_empty_desc),
                                icon = Icons.Default.CheckCircleOutline
                            )
                        }

                        route == FaceReviewRoute.Overview -> {
                            Column(modifier = Modifier.fillMaxSize()) {
                                if (!isPersonSearchActive && personSearchQuery.isNotBlank()) {
                                    ActiveFilterBar(
                                        query = personSearchQuery,
                                        onClear = { updateTabState { it.copy(personSearchQuery = "") } },
                                        onEdit = { updateTabState { it.copy(isPersonSearchActive = true) } }
                                    )
                                }
                                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                    FaceReviewOverviewContent(
                                        overview = data,
                                        viewModel = viewModel,
                                        cookies = cookies,
                                        mediaReloadVersions = mediaReloadVersions,
                                        spacingDp = spacingDp,
                                        cornerRadiusDp = cornerRadiusDp,
                                        personSearchQuery = personSearchQuery,
                                        onPersonSearchQueryChange = { q -> updateTabState { it.copy(personSearchQuery = q) } },
                                        unknownLimit = unknownLimit,
                                        isBusy = isBusy || isLoading || isRefreshing,
                                        onLoadMoreUnknown = {
                                            val nextLimit = (currentTabState().unknownLimit + 500).coerceAtMost(5000)
                                            updateTabState { it.copy(unknownLimit = nextLimit) }
                                            loadOverview(limit = nextLimit, isRefresh = true)
                                        },
                                        onOpenPerson = { openRoute(FaceReviewRoute.Person(it)) },
                                        onOpenCluster = { openRoute(FaceReviewRoute.Cluster(it)) },
                                        onOpenSingles = { openRoute(FaceReviewRoute.Singles) },
                                        onOpenAllUnknown = { openRoute(FaceReviewRoute.AllUnknown) }
                                    )
                                }
                            }
                        }

                        else -> {
                            FaceReviewDetailContent(
                                scrollKey = "face_review_${route.scrollKeySuffix}",
                                isPersonMode = isPersonMode,
                                items = detailItems,
                                knownPeople = data.knownPeople,
                                selectedIds = selectedIds,
                                fullPhotoItemIds = fullPhotoItemIds,
                                assignPersonInput = assignPersonInput,
                                showOtherPersonBar = showOtherPersonBar,
                                isBusy = isBusy,
                                viewModel = viewModel,
                                cookies = cookies,
                                mediaReloadVersions = mediaReloadVersions,
                                spacingDp = spacingDp,
                                cornerRadiusDp = cornerRadiusDp,
                                onToggleItemSelection = { id ->
                                    updateTabState { cur ->
                                        val next = if (cur.selectedIds.contains(id)) cur.selectedIds - id else cur.selectedIds + id
                                        cur.copy(selectedIds = next)
                                    }
                                },
                                onSelectAll = {
                                    val allIds = detailItems.map { it.id }.toSet()
                                    updateTabState { it.copy(selectedIds = allIds) }
                                },
                                onClearSelection = { updateTabState { it.copy(selectedIds = emptySet()) } },
                                onToggleFullPhoto = { id ->
                                    updateTabState { cur ->
                                        val next = if (cur.fullPhotoItemIds.contains(id)) cur.fullPhotoItemIds - id else cur.fullPhotoItemIds + id
                                        cur.copy(fullPhotoItemIds = next)
                                    }
                                },
                                onAssignPersonInputChange = { v -> updateTabState { it.copy(assignPersonInput = v) } },
                                onToggleOtherPersonBar = { updateTabState { it.copy(showOtherPersonBar = !it.showOtherPersonBar) } },
                                onConfirmSelected = {
                                    val sel = currentTabState().selectedIds
                                    val chosen = detailItems.filter { sel.contains(it.id) }
                                    submitDecisions(chosen, "confirm", activePersonName)
                                },
                                onAssignSelectedToPerson = { personName ->
                                    val sel = currentTabState().selectedIds
                                    val chosen = detailItems.filter { sel.contains(it.id) }
                                    if (personName.isNotBlank() && chosen.isNotEmpty()) {
                                        submitDecisions(chosen, "confirm", personName)
                                    }
                                },
                                onDismissSelected = {
                                    val sel = currentTabState().selectedIds
                                    val chosen = detailItems.filter { sel.contains(it.id) }
                                    submitDecisions(chosen, "dismiss", null)
                                },
                                onQuickConfirmSingle = { item ->
                                    submitDecisions(listOf(item), "confirm", activePersonName ?: item.suggestedName)
                                },
                                onQuickAssignOtherSingle = { item ->
                                    singleAssignItem = item
                                    singleAssignInput = ""
                                },
                                onQuickDismissSingle = { item ->
                                    submitDecisions(listOf(item), "dismiss", null)
                                },
                                onOpenFullscreen = { item ->
                                    fullscreenItem = item
                                }
                            )
                        }
                    }
                }
            }

            val restoreMode = pendingRestoreMode
            if (restoreMode != null) {
                val isCleanup = restoreMode == "cleanup"
                val isRestoreAll = restoreMode == "all"
                AlertDialog(
                    onDismissRequest = { pendingRestoreMode = null },
                    icon = {
                        Icon(
                            imageVector = if (isCleanup) Icons.Default.CleaningServices else Icons.Default.Restore,
                            contentDescription = null
                        )
                    },
                    title = {
                        Text(
                            when {
                                isCleanup -> stringResource(R.string.face_review_cleanup_confirm_title)
                                isRestoreAll -> stringResource(R.string.face_review_restore_all_confirm_title)
                                else -> stringResource(R.string.face_review_restore_confirm_title)
                            }
                        )
                    },
                    text = {
                        Text(
                            when {
                                isCleanup -> stringResource(
                                    R.string.face_review_cleanup_confirm_message,
                                    overview?.trackedPhotoCount ?: 0
                                )
                                isRestoreAll -> stringResource(
                                    R.string.face_review_restore_all_confirm_message,
                                    overview?.dismissedFaces ?: 0
                                )
                                else -> stringResource(R.string.face_review_restore_matched_confirm_message)
                            }
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                pendingRestoreMode = null
                                if (isCleanup) {
                                    executeCleanupDb()
                                } else {
                                    executeRestoreDismissed(restoreMode)
                                }
                            },
                            colors = if (isRestoreAll) {
                                ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                )
                            } else {
                                ButtonDefaults.buttonColors()
                            },
                            modifier = Modifier.testTag("face_review_restore_confirm_button")
                        ) {
                            Text(
                                when {
                                    isCleanup -> stringResource(R.string.face_review_cleanup_confirm_button)
                                    isRestoreAll -> stringResource(R.string.face_review_restore_all_confirm_button)
                                    else -> stringResource(R.string.face_review_restore_confirm_button)
                                }
                            )
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = { pendingRestoreMode = null },
                            modifier = Modifier.testTag("face_review_restore_cancel_button")
                        ) {
                            Text(stringResource(R.string.cancel))
                        }
                    },
                    modifier = Modifier.testTag("face_review_restore_confirm_dialog")
                )
            }

            val assignTarget = singleAssignItem
            if (assignTarget != null) {
                val newPersonTemplate = stringResource(R.string.xmp_face_new_person)
                val knownPeopleList = overview?.knownPeople.orEmpty()
                val singlePersonOptions = remember(singleAssignInput, knownPeopleList) {
                    buildPersonAutocompleteOptions(
                        query = singleAssignInput,
                        people = knownPeopleList,
                        createNewLabel = { String.format(newPersonTemplate, it) }
                    )
                }
                AlertDialog(
                    onDismissRequest = {
                        singleAssignItem = null
                        singleAssignInput = ""
                    },
                    icon = {
                        Icon(
                            imageVector = Icons.Default.PersonSearch,
                            contentDescription = null
                        )
                    },
                    title = {
                        Text(stringResource(R.string.face_review_other_person))
                    },
                    text = {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = assignTarget.fileName,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            XmpAutocompleteField(
                                query = singleAssignInput,
                                onQueryChange = { singleAssignInput = it },
                                options = singlePersonOptions,
                                onSelect = { opt ->
                                    if (!isBusy) {
                                        singleAssignItem = null
                                        singleAssignInput = ""
                                        submitDecisions(listOf(assignTarget), "confirm", opt.value)
                                    }
                                },
                                placeholder = stringResource(R.string.xmp_face_person_placeholder),
                                inputTestTag = "face_review_single_assign_input",
                                enabled = !isBusy,
                                onSubmitRaw = {
                                    val trimmed = singleAssignInput.trim()
                                    if (!isBusy && trimmed.isNotEmpty()) {
                                        singleAssignItem = null
                                        singleAssignInput = ""
                                        submitDecisions(listOf(assignTarget), "confirm", trimmed)
                                    }
                                }
                            )
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                val trimmed = singleAssignInput.trim()
                                if (!isBusy && trimmed.isNotEmpty()) {
                                    singleAssignItem = null
                                    singleAssignInput = ""
                                    submitDecisions(listOf(assignTarget), "confirm", trimmed)
                                }
                            },
                            enabled = !isBusy && singleAssignInput.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ActionAcceptGreen,
                                contentColor = ActionOnAcceptGreen
                            ),
                            modifier = Modifier.testTag("face_review_single_assign_confirm_button")
                        ) {
                            Text(stringResource(R.string.face_review_assign_confirm))
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = {
                                singleAssignItem = null
                                singleAssignInput = ""
                            },
                            modifier = Modifier.testTag("face_review_single_assign_cancel_button")
                        ) {
                            Text(stringResource(R.string.cancel))
                        }
                    },
                    properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .widthIn(max = 420.dp)
                        .testTag("face_review_single_assign_dialog")
                )
            }

            val previewItem = fullscreenItem
            if (previewItem != null) {
                FaceReviewFullscreenDialog(
                    item = previewItem,
                    viewModel = viewModel,
                    cookies = cookies,
                    reloadVersion = mediaReloadVersions[previewItem.relativePath] ?: 0L,
                    onDismiss = { fullscreenItem = null }
                )
            }
        }
    }

    if (isEmbeddedTab) {
        bodyContent()
    } else {
        FullScreenModalDialog(
            onDismissRequest = { handleBack() },
            dismissOnBackPress = false
        ) {
            bodyContent()
        }
    }
}

@Composable
private fun FaceReviewOverviewContent(
    overview: XmpFaceReviewOverview,
    viewModel: GalleryViewModel,
    cookies: String,
    mediaReloadVersions: Map<String, Long>,
    spacingDp: Dp,
    cornerRadiusDp: Dp,
    personSearchQuery: String,
    onPersonSearchQueryChange: (String) -> Unit,
    unknownLimit: Int,
    isBusy: Boolean,
    onLoadMoreUnknown: () -> Unit,
    onOpenPerson: (String) -> Unit,
    onOpenCluster: (String) -> Unit,
    onOpenSingles: () -> Unit,
    onOpenAllUnknown: () -> Unit
) {
    val trimmedQuery = personSearchQuery.trim()
    val filteredPeople = remember(overview.people, trimmedQuery) {
        val unique = overview.people.distinctBy { it.name }
        if (trimmedQuery.isEmpty()) unique
        else unique.filter { it.name.contains(trimmedQuery, ignoreCase = true) }
    }
    val uniqueClusters = remember(overview.unknownClusters) {
        overview.unknownClusters.distinctBy { it.clusterId }
    }
    val isUnknownCapped = overview.loadedUnknownPending > 0 && overview.loadedUnknownPending < overview.totalUnknownPending

    val overviewGridState = rememberPersistedLazyGridState(viewModel, "face_review_overview")

    LazyVerticalGrid(
        state = overviewGridState,
        columns = GridCells.Adaptive(minSize = 152.dp),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(spacingDp),
        verticalArrangement = Arrangement.spacedBy(spacingDp),
        modifier = Modifier
            .fillMaxSize()
            .testTag("face_review_overview_grid")
    ) {
        // Section 1: Known people waiting for confirmation
        if (overview.people.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "known_section_header") {
                Text(
                    text = stringResource(R.string.face_review_known_section, overview.totalMatchedPending),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            if (filteredPeople.isEmpty() && trimmedQuery.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "known_section_empty") {
                    Text(
                        text = stringResource(R.string.face_review_filter_people_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(vertical = 8.dp)
                            .testTag("face_review_filter_people_empty")
                    )
                }
            } else {
                items(filteredPeople, key = { person -> "person_${person.name}" }) { person ->
                    val sample = person.items.firstOrNull()
                    Card(
                        onClick = { onOpenPerson(person.name) },
                        shape = RoundedCornerShape(cornerRadiusDp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("face_review_person_card_${person.name}")
                    ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (sample != null) {
                            val sampleUrl = remember(sample.relativePath) {
                                viewModel.getXmpPreviewUrl(sample.relativePath)
                            }
                            FaceCropThumbnail(
                                imageUrl = sampleUrl,
                                cookies = cookies,
                                faceX = sample.x,
                                faceY = sample.y,
                                faceW = sample.w,
                                faceH = sample.h,
                                contentDescription = person.name,
                                cacheKey = "face_crop_${sample.relativePath}",
                                reloadVersion = mediaReloadVersions[sample.relativePath] ?: 0L,
                                maxSizePx = 320,
                                modifier = Modifier
                                    .size(88.dp)
                                    .clip(CircleShape)
                            )
                        }
                        Text(
                            text = person.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.face_review_waiting_count, person.pendingCount),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                        Text(
                            text = stringResource(R.string.face_review_confirmed_count, person.confirmedCount),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            }
        }

        // Section 2: New unknown faces
        val hasUnknown = overview.unknownClusters.isNotEmpty() || overview.unknownSingles.isNotEmpty()
        if (hasUnknown) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isUnknownCapped) {
                            stringResource(
                                R.string.face_review_unknown_section_capped,
                                overview.totalUnknownPending,
                                overview.loadedUnknownPending
                            )
                        } else {
                            stringResource(R.string.face_review_unknown_section, overview.totalUnknownPending)
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalButton(
                        onClick = onOpenAllUnknown,
                        modifier = Modifier.testTag("face_review_review_all_button")
                    ) {
                        Text(
                            if (isUnknownCapped) {
                                stringResource(R.string.face_review_review_loaded, overview.loadedUnknownPending)
                            } else {
                                stringResource(R.string.face_review_review_all, overview.loadedUnknownPending)
                            }
                        )
                    }
                }
            }

            itemsIndexed(uniqueClusters, key = { _, cluster -> "cluster_${cluster.clusterId}" }) { idx, cluster ->
                Card(
                    onClick = { onOpenCluster(cluster.clusterId) },
                    shape = RoundedCornerShape(cornerRadiusDp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("face_review_cluster_card_${cluster.clusterId}")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FaceReviewCollage(
                            items = cluster.items.take(4),
                            viewModel = viewModel,
                            cookies = cookies,
                            mediaReloadVersions = mediaReloadVersions,
                            cornerRadiusDp = cornerRadiusDp
                        )
                        Text(
                            text = stringResource(R.string.face_review_unknown_person_n, idx + 1),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stringResource(R.string.face_review_similar_photos, cluster.count),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (overview.unknownSingles.isNotEmpty()) {
                item(key = "unknown_singles") {
                    Card(
                        onClick = onOpenSingles,
                        shape = RoundedCornerShape(cornerRadiusDp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("face_review_singles_card")
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FaceReviewCollage(
                                items = overview.unknownSingles.take(4),
                                viewModel = viewModel,
                                cookies = cookies,
                                mediaReloadVersions = mediaReloadVersions,
                                cornerRadiusDp = cornerRadiusDp
                            )
                            Text(
                                text = stringResource(R.string.face_review_singles_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = stringResource(R.string.face_review_singles_count, overview.unknownSingles.size),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (isUnknownCapped && unknownLimit < 5000) {
                val step = minOf(
                    500,
                    maxOf(1, overview.totalUnknownPending - overview.loadedUnknownPending),
                    5000 - unknownLimit
                )
                item(span = { GridItemSpan(maxLineSpan) }, key = "load_more_unknown") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        OutlinedButton(
                            onClick = onLoadMoreUnknown,
                            enabled = !isBusy,
                            modifier = Modifier.testTag("face_review_load_more_unknown_button")
                        ) {
                            Text(stringResource(R.string.face_review_load_more_unknown, step))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FaceReviewCollage(
    items: List<XmpFaceReviewItem>,
    viewModel: GalleryViewModel,
    cookies: String,
    mediaReloadVersions: Map<String, Long>,
    cornerRadiusDp: Dp
) {
    Box(
        modifier = Modifier
            .size(104.dp)
            .clip(RoundedCornerShape(cornerRadiusDp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
    ) {
        if (items.size <= 1) {
            val single = items.firstOrNull()
            if (single != null) {
                val url = remember(single.relativePath) { viewModel.getXmpPreviewUrl(single.relativePath) }
                FaceCropThumbnail(
                    imageUrl = url,
                    cookies = cookies,
                    faceX = single.x,
                    faceY = single.y,
                    faceW = single.w,
                    faceH = single.h,
                    contentDescription = single.fileName,
                    cacheKey = "face_crop_${single.relativePath}",
                    reloadVersion = mediaReloadVersions[single.relativePath] ?: 0L,
                    maxSizePx = 320,
                    modifier = Modifier.fillMaxSize()
                )
            }
        } else {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items.getOrNull(0)?.let { item ->
                        val url = remember(item.relativePath) { viewModel.getXmpPreviewUrl(item.relativePath) }
                        FaceCropThumbnail(
                            imageUrl = url,
                            cookies = cookies,
                            faceX = item.x,
                            faceY = item.y,
                            faceW = item.w,
                            faceH = item.h,
                            contentDescription = item.fileName,
                            cacheKey = "face_crop_${item.relativePath}",
                            reloadVersion = mediaReloadVersions[item.relativePath] ?: 0L,
                            maxSizePx = 320,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                    }
                    items.getOrNull(1)?.let { item ->
                        val url = remember(item.relativePath) { viewModel.getXmpPreviewUrl(item.relativePath) }
                        FaceCropThumbnail(
                            imageUrl = url,
                            cookies = cookies,
                            faceX = item.x,
                            faceY = item.y,
                            faceW = item.w,
                            faceH = item.h,
                            contentDescription = item.fileName,
                            cacheKey = "face_crop_${item.relativePath}",
                            reloadVersion = mediaReloadVersions[item.relativePath] ?: 0L,
                            maxSizePx = 320,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                    }
                }
                if (items.size > 2) {
                    Row(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        items.getOrNull(2)?.let { item ->
                            val url = remember(item.relativePath) { viewModel.getXmpPreviewUrl(item.relativePath) }
                            FaceCropThumbnail(
                                imageUrl = url,
                                cookies = cookies,
                                faceX = item.x,
                                faceY = item.y,
                                faceW = item.w,
                                faceH = item.h,
                                contentDescription = item.fileName,
                                cacheKey = "face_crop_${item.relativePath}",
                                reloadVersion = mediaReloadVersions[item.relativePath] ?: 0L,
                                maxSizePx = 320,
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            )
                        }
                        items.getOrNull(3)?.let { item ->
                            val url = remember(item.relativePath) { viewModel.getXmpPreviewUrl(item.relativePath) }
                            FaceCropThumbnail(
                                imageUrl = url,
                                cookies = cookies,
                                faceX = item.x,
                                faceY = item.y,
                                faceW = item.w,
                                faceH = item.h,
                                contentDescription = item.fileName,
                                cacheKey = "face_crop_${item.relativePath}",
                                reloadVersion = mediaReloadVersions[item.relativePath] ?: 0L,
                                maxSizePx = 320,
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            )
                        } ?: Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FaceReviewDetailContent(
    scrollKey: String,
    isPersonMode: Boolean,
    items: List<XmpFaceReviewItem>,
    knownPeople: List<XmpKnownPerson>,
    selectedIds: Set<String>,
    fullPhotoItemIds: Set<String>,
    assignPersonInput: String,
    showOtherPersonBar: Boolean,
    isBusy: Boolean,
    viewModel: GalleryViewModel,
    cookies: String,
    mediaReloadVersions: Map<String, Long>,
    spacingDp: Dp,
    cornerRadiusDp: Dp,
    onToggleItemSelection: (String) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onToggleFullPhoto: (String) -> Unit,
    onAssignPersonInputChange: (String) -> Unit,
    onToggleOtherPersonBar: () -> Unit,
    onConfirmSelected: () -> Unit,
    onAssignSelectedToPerson: (String) -> Unit,
    onDismissSelected: () -> Unit,
    onQuickConfirmSingle: (XmpFaceReviewItem) -> Unit,
    onQuickAssignOtherSingle: (XmpFaceReviewItem) -> Unit,
    onQuickDismissSingle: (XmpFaceReviewItem) -> Unit,
    onOpenFullscreen: (XmpFaceReviewItem) -> Unit
) {
    val selectedCount = items.count { selectedIds.contains(it.id) }
    val newPersonTemplate = stringResource(R.string.xmp_face_new_person)
    val personOptions = remember(assignPersonInput, knownPeople) {
        buildPersonAutocompleteOptions(
            query = assignPersonInput,
            people = knownPeople,
            createNewLabel = { String.format(newPersonTemplate, it) }
        )
    }
    val detailGridState = rememberPersistedLazyGridState(viewModel, scrollKey)
    val rejectColor = actionRejectColor()
    val rejectBorder = actionRejectBorderColor()
    val rejectContainer = actionRejectContainerColor()

    Column(modifier = Modifier.fillMaxSize()) {
        // Sticky action bar
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.face_review_selected_counter, selectedCount, items.size),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = onSelectAll,
                            enabled = !isBusy,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.face_review_select_all),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        TextButton(
                            onClick = onClearSelection,
                            enabled = !isBusy && selectedCount > 0,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.face_review_clear_selection),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                if (isPersonMode) {
                    val canBatchAct = !isBusy && selectedCount > 0
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("face_review_batch_actions_row"),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = onConfirmSelected,
                            enabled = canBatchAct,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ActionAcceptGreen,
                                contentColor = ActionOnAcceptGreen
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("face_review_confirm_button")
                        ) {
                            Text(
                                text = stringResource(R.string.face_review_confirm),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        FilledTonalButton(
                            onClick = onToggleOtherPersonBar,
                            enabled = canBatchAct,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1.15f)
                                .testTag("face_review_other_person_toggle")
                        ) {
                            Text(
                                text = stringResource(R.string.face_review_other_person),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = onDismissSelected,
                            enabled = canBatchAct,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (canBatchAct) rejectContainer else Color.Transparent,
                                contentColor = rejectColor
                            ),
                            border = BorderStroke(
                                1.dp,
                                if (canBatchAct) rejectBorder else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("face_review_dismiss_button")
                        ) {
                            Text(
                                text = stringResource(R.string.face_review_dismiss),
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (showOtherPersonBar) {
                        XmpAutocompleteField(
                            query = assignPersonInput,
                            onQueryChange = onAssignPersonInputChange,
                            options = personOptions,
                            onSelect = { onAssignSelectedToPerson(it.value) },
                            placeholder = stringResource(R.string.xmp_face_person_placeholder),
                            inputTestTag = "face_review_other_person_input",
                            enabled = !isBusy,
                            onSubmitRaw = { onAssignSelectedToPerson(assignPersonInput) }
                        )
                        Button(
                            onClick = { onAssignSelectedToPerson(assignPersonInput) },
                            enabled = !isBusy && selectedCount > 0 && assignPersonInput.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ActionAcceptGreen,
                                contentColor = ActionOnAcceptGreen
                            ),
                            modifier = Modifier.testTag("face_review_assign_other_button")
                        ) {
                            Text(stringResource(R.string.face_review_assign_confirm))
                        }
                    }
                } else {
                    val canAssign = !isBusy && selectedCount > 0 && assignPersonInput.isNotBlank()
                    val canDismiss = !isBusy && selectedCount > 0
                    XmpAutocompleteField(
                        query = assignPersonInput,
                        onQueryChange = onAssignPersonInputChange,
                        options = personOptions,
                        onSelect = { opt ->
                            onAssignPersonInputChange(opt.value)
                            if (selectedCount > 0) {
                                onAssignSelectedToPerson(opt.value)
                            }
                        },
                        placeholder = stringResource(R.string.xmp_face_person_placeholder),
                        inputTestTag = "face_review_assign_person_input",
                        enabled = !isBusy,
                        onSubmitRaw = { onAssignSelectedToPerson(assignPersonInput) },
                        rowTestTag = "face_review_unknown_actions_row",
                        trailingRowContent = {
                            FilledIconButton(
                                onClick = { onAssignSelectedToPerson(assignPersonInput) },
                                enabled = canAssign,
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = ActionAcceptGreen,
                                    contentColor = ActionOnAcceptGreen
                                ),
                                modifier = Modifier.testTag("face_review_assign_confirm_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = stringResource(R.string.face_review_assign_confirm),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            OutlinedIconButton(
                                onClick = onDismissSelected,
                                enabled = canDismiss,
                                colors = IconButtonDefaults.outlinedIconButtonColors(
                                    containerColor = if (canDismiss) rejectContainer else Color.Transparent,
                                    contentColor = rejectColor
                                ),
                                border = BorderStroke(
                                    1.dp,
                                    if (canDismiss) {
                                        rejectBorder
                                    } else {
                                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                                    }
                                ),
                                modifier = Modifier.testTag("face_review_dismiss_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.face_review_dismiss),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    )
                }
            }
        }

        // Face cards grid
        LazyVerticalGrid(
            state = detailGridState,
            columns = GridCells.Adaptive(minSize = 160.dp),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(spacingDp),
            verticalArrangement = Arrangement.spacedBy(spacingDp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("face_review_detail_grid")
        ) {
            items(items, key = { item -> item.id }) { item ->
                val isSelected = selectedIds.contains(item.id)
                val showFull = fullPhotoItemIds.contains(item.id)
                val previewUrl = remember(item.relativePath) {
                    viewModel.getXmpPreviewUrl(item.relativePath)
                }

                Card(
                    onClick = { onToggleItemSelection(item.id) },
                    shape = RoundedCornerShape(cornerRadiusDp),
                    border = BorderStroke(
                        width = if (isSelected) 2.5.dp else 1.dp,
                        color = if (isSelected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                    ),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("face_review_item_${item.id}")
                ) {
                    Column {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                        ) {
                            FaceCropThumbnail(
                                imageUrl = previewUrl,
                                cookies = cookies,
                                faceX = item.x,
                                faceY = item.y,
                                faceW = item.w,
                                faceH = item.h,
                                showFullPhoto = showFull,
                                contentDescription = item.fileName,
                                cacheKey = "face_crop_${item.relativePath}",
                                reloadVersion = mediaReloadVersions[item.relativePath] ?: 0L,
                                maxSizePx = 640,
                                modifier = Modifier.fillMaxSize()
                            )

                            // Subtle top scrim so aligned overlay controls stay legible on bright photos
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(Color.Black.copy(alpha = 0.36f), Color.Transparent)
                                        )
                                    )
                            )

                            // Unified top bar: selected checkmark, confidence %, and full/face toggle share one horizontal axis
                            Row(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp)
                                    .testTag("face_review_card_top_bar_${item.id}"),
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (isSelected) MaterialTheme.colorScheme.primary
                                            else Color.Black.copy(alpha = 0.52f)
                                        )
                                        .then(
                                            if (!isSelected) {
                                                Modifier.border(1.dp, Color.White.copy(alpha = 0.65f), CircleShape)
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .testTag("face_review_selected_badge_${item.id}"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                                if (isPersonMode && item.confidence > 0f) {
                                    Surface(
                                        color = Color.Black.copy(alpha = 0.68f),
                                        shape = RoundedCornerShape(999.dp),
                                        modifier = Modifier
                                            .height(24.dp)
                                            .testTag("face_review_confidence_${item.id}")
                                    ) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier.padding(horizontal = 5.dp)
                                        ) {
                                            Text(
                                                text = "${(item.confidence * 100).roundToInt()}%",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color.White,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }
                                Row(
                                    modifier = Modifier.weight(1f),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.End),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f, fill = false)
                                            .heightIn(min = 48.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .clickable(
                                                role = Role.Button,
                                                onClick = { onToggleFullPhoto(item.id) }
                                            )
                                            .testTag("face_review_toggle_full_${item.id}"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Surface(
                                            color = Color.Black.copy(alpha = 0.68f),
                                            shape = RoundedCornerShape(999.dp),
                                            modifier = Modifier.height(24.dp)
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier.padding(horizontal = 6.dp)
                                            ) {
                                                Text(
                                                    text = stringResource(
                                                        if (showFull) R.string.face_review_face_crop else R.string.face_review_full_photo
                                                    ),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Color.White,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .widthIn(min = 26.dp)
                                            .heightIn(min = 48.dp)
                                            .clip(CircleShape)
                                            .clickable(
                                                role = Role.Button,
                                                onClick = { onOpenFullscreen(item) }
                                            )
                                            .testTag("face_review_fullscreen_${item.id}"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Surface(
                                            color = Color.Black.copy(alpha = 0.68f),
                                            shape = CircleShape,
                                            modifier = Modifier.size(24.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Default.OpenInFull,
                                                    contentDescription = stringResource(R.string.face_review_fullscreen_cd),
                                                    tint = Color.White,
                                                    modifier = Modifier.size(13.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (item.mediaType.equals("video", ignoreCase = true)) {
                                Surface(
                                    color = Color.Black.copy(alpha = 0.68f),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(6.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.face_review_video_badge),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }

                        Column(
                            modifier = Modifier.padding(top = 8.dp, bottom = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = item.fileName,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp)
                            )
                            if (item.folderName.isNotEmpty()) {
                                Text(
                                    text = item.folderName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 10.dp)
                                )
                            }
                            if (isPersonMode) {
                                Spacer(modifier = Modifier.height(2.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 6.dp)
                                        .testTag("face_review_card_actions_${item.id}"),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    FilledIconButton(
                                        onClick = { onQuickConfirmSingle(item) },
                                        enabled = !isBusy,
                                        colors = IconButtonDefaults.filledIconButtonColors(
                                            containerColor = ActionAcceptGreen,
                                            contentColor = ActionOnAcceptGreen
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("face_review_card_confirm_${item.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = stringResource(R.string.face_review_confirm),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    FilledTonalIconButton(
                                        onClick = { onQuickAssignOtherSingle(item) },
                                        enabled = !isBusy,
                                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("face_review_card_other_person_${item.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PersonSearch,
                                            contentDescription = stringResource(R.string.face_review_other_person),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    OutlinedIconButton(
                                        onClick = { onQuickDismissSingle(item) },
                                        enabled = !isBusy,
                                        colors = IconButtonDefaults.outlinedIconButtonColors(
                                            containerColor = if (!isBusy) rejectContainer else Color.Transparent,
                                            contentColor = rejectColor
                                        ),
                                        border = BorderStroke(
                                            1.dp,
                                            if (!isBusy) rejectBorder else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("face_review_card_dismiss_${item.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = stringResource(R.string.face_review_dismiss),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            } else {
                                Spacer(modifier = Modifier.height(2.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 6.dp)
                                        .testTag("face_review_card_actions_${item.id}"),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    FilledTonalIconButton(
                                        onClick = { onQuickAssignOtherSingle(item) },
                                        enabled = !isBusy,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("face_review_card_other_person_${item.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PersonSearch,
                                            contentDescription = stringResource(R.string.face_review_other_person),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    OutlinedIconButton(
                                        onClick = { onQuickDismissSingle(item) },
                                        enabled = !isBusy,
                                        colors = IconButtonDefaults.outlinedIconButtonColors(
                                            containerColor = if (!isBusy) rejectContainer else Color.Transparent,
                                            contentColor = rejectColor
                                        ),
                                        border = BorderStroke(
                                            1.dp,
                                            if (!isBusy) rejectBorder else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("face_review_card_dismiss_${item.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = stringResource(R.string.face_review_dismiss),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FaceReviewFullscreenDialog(
    item: XmpFaceReviewItem,
    viewModel: GalleryViewModel,
    cookies: String,
    reloadVersion: Long,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isLegacyOrLowRamTv = remember(context) { DeviceUtils.isLegacyOrLowRamTv(context) }
    val isTv = rememberTvCapabilities().isTvMode
    val maxScreenDim = remember(context) {
        val dm = context.resources.displayMetrics
        maxOf(dm.widthPixels, dm.heightPixels)
    }
    val safeMaxDimension = remember(isLegacyOrLowRamTv, isTv, maxScreenDim) {
        when {
            isLegacyOrLowRamTv -> minOf(maxScreenDim, 1920).coerceAtLeast(1280)
            isTv -> minOf(maxScreenDim, 2560).coerceAtLeast(1920)
            else -> minOf(maxScreenDim * 2, 3840).coerceAtLeast(1920)
        }
    }

    val mediaForUrl = remember(item.relativePath, item.fileName) {
        val clean = PiGalleryApi.cleanServerPath(item.relativePath)
        val slash = clean.lastIndexOf('/')
        val parent = if (slash >= 0) clean.substring(0, slash) else ""
        val name = if (slash >= 0) clean.substring(slash + 1) else clean.ifBlank { item.fileName }
        ApiMedia(id = null, name = name, metadata = null, parentPath = parent)
    }
    val isVideo = remember(item.mediaType, mediaForUrl.isVideo) {
        item.mediaType.equals("video", ignoreCase = true) || mediaForUrl.isVideo
    }

    // Step 1: Lower-resolution card preview (reuses exact FaceCropThumbnail cache key for instant display)
    val thumbnailUrl = remember(item.relativePath, mediaForUrl) {
        viewModel.getXmpPreviewUrl(item.relativePath).ifBlank { viewModel.getThumbnailUrl(mediaForUrl) }
    }
    val thumbnailCacheKey = remember(item.relativePath, reloadVersion) {
        val baseKey = "face_crop_${item.relativePath}"
        if (reloadVersion > 0L) "${baseKey}_v${reloadVersion}_s640" else "${baseKey}_s640"
    }
    val thumbnailRequest = remember(thumbnailUrl, cookies, thumbnailCacheKey, reloadVersion) {
        ImageRequest.Builder(context)
            .data(thumbnailUrl)
            .crossfade(false)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(if (reloadVersion > 0L) CachePolicy.WRITE_ONLY else CachePolicy.ENABLED)
            .networkCachePolicy(CachePolicy.ENABLED)
            .size(640, 640)
            .scale(Scale.FIT)
            .apply {
                memoryCacheKey(thumbnailCacheKey)
                diskCacheKey(thumbnailCacheKey)
                if (reloadVersion > 0L) {
                    setHeader("Cache-Control", "no-cache")
                }
                if (cookies.isNotEmpty()) {
                    addHeader("Cookie", cookies)
                }
            }
            .build()
    }

    // Step 2: Medium-resolution gallery preload image (same endpoint as normal fullscreen viewer)
    val preloadUrl = remember(mediaForUrl, isVideo, thumbnailUrl) {
        if (isVideo) null
        else viewModel.getPreloadMediaUrl(mediaForUrl)?.takeIf { it.isNotBlank() && it != thumbnailUrl }
    }
    val preloadRequest = remember(preloadUrl, cookies, reloadVersion) {
        if (!preloadUrl.isNullOrBlank()) {
            ImageRequest.Builder(context)
                .data(preloadUrl)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(if (reloadVersion > 0L) CachePolicy.WRITE_ONLY else CachePolicy.ENABLED)
                .networkCachePolicy(CachePolicy.ENABLED)
                .crossfade(150)
                .apply {
                    if (reloadVersion > 0L) {
                        memoryCacheKey("${preloadUrl}_v$reloadVersion")
                        diskCacheKey("${preloadUrl}_v$reloadVersion")
                        setHeader("Cache-Control", "no-cache")
                    }
                    if (cookies.isNotEmpty()) {
                        addHeader("Cookie", cookies)
                    }
                }
                .build()
        } else null
    }

    // Step 3: Full / HD image (capped safely like normal fullscreen; falls back to XMP 1280 preview if needed)
    val xmpHdUrl = remember(item.relativePath) {
        viewModel.getXmpPreviewUrl(item.relativePath, minSize = 1280)
    }
    val originalUrl = remember(mediaForUrl, isVideo, xmpHdUrl) {
        if (isVideo) xmpHdUrl else viewModel.getOriginalMediaUrl(mediaForUrl)
    }

    var isThumbnailLoaded by remember(item.relativePath, reloadVersion) { mutableStateOf(false) }
    var isPreloadLoaded by remember(item.relativePath, reloadVersion) { mutableStateOf(false) }
    var isFullImageLoaded by remember(item.relativePath, reloadVersion) { mutableStateOf(false) }
    var shouldLoadFullImage by remember(item.relativePath, reloadVersion) { mutableStateOf(reloadVersion > 0L) }
    var useXmpHdFallback by remember(item.relativePath, reloadVersion) { mutableStateOf(false) }

    val effectiveFullUrl = remember(originalUrl, xmpHdUrl, useXmpHdFallback, isVideo) {
        if (isVideo || useXmpHdFallback) xmpHdUrl else originalUrl
    }
    val fullImageRequest = remember(effectiveFullUrl, cookies, safeMaxDimension, reloadVersion, isVideo, useXmpHdFallback) {
        if (effectiveFullUrl.isNotBlank()) {
            val baseKey = if (isVideo || useXmpHdFallback) {
                "xmp_preview_${item.relativePath}_1280"
            } else {
                effectiveFullUrl
            }
            ImageRequest.Builder(context)
                .data(effectiveFullUrl)
                .size(safeMaxDimension, safeMaxDimension)
                .precision(Precision.INEXACT)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(if (reloadVersion > 0L) CachePolicy.WRITE_ONLY else CachePolicy.ENABLED)
                .networkCachePolicy(CachePolicy.ENABLED)
                .crossfade(150)
                .apply {
                    if (reloadVersion > 0L) {
                        memoryCacheKey("${baseKey}_v$reloadVersion")
                        diskCacheKey("${baseKey}_v$reloadVersion")
                        setHeader("Cache-Control", "no-cache")
                    } else if (isVideo || useXmpHdFallback) {
                        memoryCacheKey(baseKey)
                        diskCacheKey(baseKey)
                    }
                    if (cookies.isNotEmpty()) {
                        addHeader("Cookie", cookies)
                    }
                }
                .build()
        } else null
    }

    var showFaceBox by remember(item.id) { mutableStateOf(true) }
    var zoomScale by remember(item.id) { mutableFloatStateOf(1f) }
    var panOffset by remember(item.id) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var intrinsicSize by remember(item.relativePath) { mutableStateOf<Size?>(null) }

    // Same progressive trigger as MediaViewerDialog: give preload a short grace period before fetching full image
    LaunchedEffect(item.relativePath, isPreloadLoaded, zoomScale, reloadVersion, preloadRequest) {
        if (zoomScale > 1f || preloadRequest == null || reloadVersion > 0L || isPreloadLoaded) {
            shouldLoadFullImage = true
        } else {
            delay(800)
            shouldLoadFullImage = true
        }
    }

    val cw = containerSize.width.toFloat()
    val ch = containerSize.height.toFloat()
    val imgW = intrinsicSize?.width?.takeIf { it.isFinite() && it > 0f } ?: 0f
    val imgH = intrinsicSize?.height?.takeIf { it.isFinite() && it > 0f } ?: 0f
    val fitMetrics = remember(cw, ch, imgW, imgH) {
        if (cw > 0f && ch > 0f && imgW > 0f && imgH > 0f) {
            val s = min(cw / imgW, ch / imgH)
            val dw = imgW * s
            val dh = imgH * s
            floatArrayOf(dw, dh, (cw - dw) / 2f, (ch - dh) / 2f)
        } else null
    }
    val boxColor = MaterialTheme.colorScheme.primary

    FullScreenModalDialog(
        onDismissRequest = onDismiss,
        dismissOnBackPress = true
    ) {
        BackHandler { onDismiss() }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .testTag("face_review_fullscreen_dialog")
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .onSizeChanged { containerSize = it }
                    .pointerInput(item.id) {
                        detectTapGestures(
                            onDoubleTap = {
                                if (zoomScale > 1.05f) {
                                    zoomScale = 1f
                                    panOffset = Offset.Zero
                                } else {
                                    zoomScale = 2.5f
                                }
                            }
                        )
                    }
                    .pointerInput(item.id) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newZoom = (zoomScale * zoom).coerceIn(1f, 5f)
                            zoomScale = newZoom
                            if (newZoom <= 1.01f) {
                                panOffset = Offset.Zero
                            } else {
                                val dw = fitMetrics?.get(0) ?: cw
                                val dh = fitMetrics?.get(1) ?: ch
                                val maxX = max(0f, (dw * newZoom - cw) / 2f)
                                val maxY = max(0f, (dh * newZoom - ch) / 2f)
                                panOffset = Offset(
                                    x = (panOffset.x + pan.x).coerceIn(-maxX, maxX),
                                    y = (panOffset.y + pan.y).coerceIn(-maxY, maxY)
                                )
                            }
                        }
                    }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = zoomScale
                            scaleY = zoomScale
                            translationX = panOffset.x
                            translationY = panOffset.y
                        }
                ) {
                    // 1. Low-res baseline (instant from card cache)
                    AsyncImage(
                        model = thumbnailRequest,
                        contentDescription = item.fileName,
                        contentScale = ContentScale.Fit,
                        onSuccess = { state ->
                            isThumbnailLoaded = true
                            val sz = state.painter.intrinsicSize
                            if (intrinsicSize == null && sz.width > 0f && sz.height > 0f) {
                                intrinsicSize = sz
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    // 2. Medium-res preload image on top of thumbnail
                    if (preloadRequest != null) {
                        AsyncImage(
                            model = preloadRequest,
                            contentDescription = item.fileName,
                            contentScale = ContentScale.Fit,
                            onSuccess = { state ->
                                isPreloadLoaded = true
                                val sz = state.painter.intrinsicSize
                                if (sz.width > 0f && sz.height > 0f) {
                                    intrinsicSize = sz
                                }
                            },
                            onError = {
                                shouldLoadFullImage = true
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    // 3. Full / HD image on top once preload completes, grace period passes, or user zooms
                    if (shouldLoadFullImage && fullImageRequest != null) {
                        AsyncImage(
                            model = fullImageRequest,
                            contentDescription = item.fileName,
                            contentScale = ContentScale.Fit,
                            onSuccess = { state ->
                                isFullImageLoaded = true
                                val sz = state.painter.intrinsicSize
                                if (sz.width > 0f && sz.height > 0f) {
                                    intrinsicSize = sz
                                }
                            },
                            onError = {
                                if (!isVideo && !useXmpHdFallback && xmpHdUrl.isNotBlank() && xmpHdUrl != originalUrl) {
                                    useXmpHdFallback = true
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    if (showFaceBox && fitMetrics != null &&
                        item.x.isFinite() && item.y.isFinite() &&
                        item.w.isFinite() && item.h.isFinite() &&
                        item.w > 0f && item.h > 0f
                    ) {
                        val dw = fitMetrics[0]
                        val dh = fitMetrics[1]
                        val ox = fitMetrics[2]
                        val oy = fitMetrics[3]
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            drawRect(
                                color = boxColor,
                                topLeft = Offset(
                                    ox + (item.x - item.w / 2f) * dw,
                                    oy + (item.y - item.h / 2f) * dh
                                ),
                                size = Size(item.w * dw, item.h * dh),
                                style = Stroke(width = (3.dp.toPx() / zoomScale.coerceAtLeast(1f)))
                            )
                        }
                    }
                }
                if (!isThumbnailLoaded && !isPreloadLoaded && !isFullImageLoaded) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(36.dp),
                        color = Color.White.copy(alpha = 0.6f),
                        strokeWidth = 2.dp
                    )
                }
            }

            // Top overlay bar with close, file details, and face box toggle
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)
                        )
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("face_review_fullscreen_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.close),
                            tint = Color.White
                        )
                    }
                    Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                        Text(
                            text = item.fileName,
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subtitle = buildList {
                            if (item.folderName.isNotEmpty()) add(item.folderName)
                            if (item.confidence > 0f) add("${(item.confidence * 100).roundToInt()}%")
                        }.joinToString(" · ")
                        if (subtitle.isNotEmpty()) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.78f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(
                        onClick = { showFaceBox = !showFaceBox },
                        modifier = Modifier.testTag("face_review_fullscreen_toggle_box")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Face,
                            contentDescription = stringResource(
                                if (showFaceBox) R.string.xmp_faces_hide_boxes else R.string.xmp_faces_show_boxes
                            ),
                            tint = if (showFaceBox) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.72f)
                        )
                    }
                }
            }

            if (item.mediaType.equals("video", ignoreCase = true)) {
                Surface(
                    color = Color.Black.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 18.dp)
                ) {
                    Text(
                        text = stringResource(R.string.face_review_video_badge),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

