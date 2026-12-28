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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private sealed class FaceReviewRoute {
    data object Overview : FaceReviewRoute()
    data class Person(val name: String) : FaceReviewRoute()
    data class Cluster(val clusterId: Int) : FaceReviewRoute()
    data object Singles : FaceReviewRoute()
    data object AllUnknown : FaceReviewRoute()
}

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
    var isLoading by remember { mutableStateOf(true) }
    var isBusy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var overview by remember { mutableStateOf<XmpFaceReviewOverview?>(null) }
    var route by remember { mutableStateOf<FaceReviewRoute>(FaceReviewRoute.Overview) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var fullPhotoItemIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var assignPersonInput by remember { mutableStateOf("") }
    var showOtherPersonBar by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var pendingRestoreMode by remember { mutableStateOf<String?>(null) }
    var singleAssignItem by remember { mutableStateOf<XmpFaceReviewItem?>(null) }
    var singleAssignInput by remember { mutableStateOf("") }
    var unknownLimit by remember { mutableStateOf(500) }
    var isPersonSearchActive by remember { mutableStateOf(false) }
    var personSearchQuery by remember { mutableStateOf("") }
    var madeChanges by remember { mutableStateOf(false) }
    var loadSeq by remember { mutableIntStateOf(0) }
    val searchFieldFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val cookies = remember(overview, isLoading) { viewModel.getCookiesHeader() }
    val mediaReloadVersions by viewModel.mediaReloadVersions.collectAsState()

    fun loadOverview(limit: Int = unknownLimit) {
        val requestSeq = ++loadSeq
        isLoading = true
        errorMessage = null
        scope.launch {
            viewModel.loadFaceReviewOverview(limit = limit)
                .onSuccess { data ->
                    if (requestSeq != loadSeq) return@onSuccess
                    overview = data
                    if (data.enabled) {
                        viewModel.updateFaceReviewPendingCount(data.totalPending)
                    }
                    // Prune stale selections and fall back to Overview if active route emptied after reload
                    val validIds = buildSet {
                        data.people.forEach { p -> p.items.forEach { add(it.id) } }
                        data.unknownClusters.forEach { c -> c.items.forEach { add(it.id) } }
                        data.unknownSingles.forEach { add(it.id) }
                    }
                    selectedIds = selectedIds.intersect(validIds)
                    fullPhotoItemIds = fullPhotoItemIds.intersect(validIds)
                    val routeStillValid = when (val r = route) {
                        FaceReviewRoute.Overview -> true
                        is FaceReviewRoute.Person -> data.people.any { it.name == r.name && it.items.isNotEmpty() }
                        is FaceReviewRoute.Cluster -> data.unknownClusters.any { it.clusterId == r.clusterId && it.items.isNotEmpty() }
                        FaceReviewRoute.Singles -> data.unknownSingles.isNotEmpty()
                        FaceReviewRoute.AllUnknown -> data.unknownClusters.any { it.items.isNotEmpty() } || data.unknownSingles.isNotEmpty()
                    }
                    if (!routeStillValid) {
                        route = FaceReviewRoute.Overview
                        selectedIds = emptySet()
                        fullPhotoItemIds = emptySet()
                        assignPersonInput = ""
                        showOtherPersonBar = false
                    }
                    isLoading = false
                }
                .onFailure { err ->
                    if (requestSeq != loadSeq) return@onFailure
                    errorMessage = err.localizedMessage ?: err.message ?: "Failed to load face review"
                    isLoading = false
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
                    loadOverview()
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
                    overview = overview?.copy(
                        scannedPhotos = res.scannedPhotos,
                        confirmedFaces = res.confirmedFaces,
                        pendingFaces = res.pendingFaces,
                        dismissedFaces = res.dismissedFaces
                    )
                    if (res.removedPaths > 0 || res.removedFaces > 0) {
                        showToast(
                            context.getString(
                                R.string.face_review_cleanup_done,
                                res.removedPaths.coerceAtLeast(1),
                                res.removedFaces
                            ),
                            Toast.LENGTH_SHORT
                        )
                        loadOverview()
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
                    loadOverview()
                }
                .onFailure { err ->
                    isBusy = false
                    showToast(err.localizedMessage ?: "Restart failed", Toast.LENGTH_LONG)
                }
        }
    }

    LaunchedEffect(Unit) {
        loadOverview()
    }

    fun openRoute(next: FaceReviewRoute) {
        route = next
        if (next != FaceReviewRoute.Overview) {
            isPersonSearchActive = false
        }
        assignPersonInput = ""
        showOtherPersonBar = false
        fullPhotoItemIds = emptySet()
        val data = overview
        selectedIds = when (next) {
            is FaceReviewRoute.Person -> data?.people
                ?.firstOrNull { it.name == next.name }
                ?.items?.map { it.id }?.toSet().orEmpty()
            is FaceReviewRoute.Cluster -> data?.unknownClusters
                ?.firstOrNull { it.clusterId == next.clusterId }
                ?.items?.map { it.id }?.toSet().orEmpty()
            FaceReviewRoute.Singles, FaceReviewRoute.AllUnknown, FaceReviewRoute.Overview -> emptySet()
        }
    }

    fun applyOptimisticRemoval(decidedItems: List<XmpFaceReviewItem>, confirmedPersonName: String? = null) {
        val current = overview ?: return
        val decidedIdSet = decidedItems.map { it.id }.toSet()
        fun shouldRemove(candidate: XmpFaceReviewItem): Boolean {
            if (decidedIdSet.contains(candidate.id)) return true
            return decidedItems.any { d ->
                d.relativePath.equals(candidate.relativePath, ignoreCase = true) &&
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
        overview = current.copy(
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
        selectedIds = selectedIds - decidedIdSet
        fullPhotoItemIds = fullPhotoItemIds - decidedIdSet
        val activeStillHasItems = when (val r = route) {
            FaceReviewRoute.Overview -> true
            is FaceReviewRoute.Person -> updatedPeople.any { it.name == r.name }
            is FaceReviewRoute.Cluster -> updatedClusters.any { it.clusterId == r.clusterId }
            FaceReviewRoute.Singles -> updatedSingles.isNotEmpty()
            FaceReviewRoute.AllUnknown -> nextLoadedUnknown > 0
        }
        if (!activeStillHasItems) {
            openRoute(FaceReviewRoute.Overview)
        }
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
                    madeChanges = true
                    onChangesMade()
                    if (res.failed > 0) {
                        val baseSummary = context.getString(R.string.face_review_decided_summary, res.confirmed, res.dismissed)
                        val failNote = res.error?.let { " (${res.failed} failed: $it)" } ?: " (${res.failed} failed)"
                        showToast(baseSummary + failNote, Toast.LENGTH_LONG)
                        loadOverview()
                    } else {
                        applyOptimisticRemoval(items, confirmedPersonName = resolvedTargetName)
                        showToast(
                            context.getString(R.string.face_review_decided_summary, res.confirmed, res.dismissed),
                            Toast.LENGTH_SHORT
                        )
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
        when {
            route != FaceReviewRoute.Overview -> openRoute(FaceReviewRoute.Overview)
            isPersonSearchActive -> {
                isPersonSearchActive = false
                personSearchQuery = ""
            }
            !isEmbeddedTab -> onDismiss(madeChanges)
        }
    }

    val bodyContent: @Composable () -> Unit = {
        BackHandler(enabled = !isEmbeddedTab || route != FaceReviewRoute.Overview || isPersonSearchActive) { handleBack() }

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
                val subtitle = when {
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
                                    onValueChange = { personSearchQuery = it },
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
                                        text = stringResource(R.string.face_review_title),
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
                                    if (isPersonSearchActive && personSearchQuery.isNotEmpty()) {
                                        personSearchQuery = ""
                                    } else {
                                        isPersonSearchActive = !isPersonSearchActive
                                        if (!isPersonSearchActive) {
                                            personSearchQuery = ""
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
                            (data.dismissedFaces > 0 || data.trackedPhotoCount > 0)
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
                                onDismissRequest = { showOverflowMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.refresh)) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = null
                                        )
                                    },
                                    enabled = !isLoading && !isBusy,
                                    onClick = {
                                        showOverflowMenu = false
                                        loadOverview()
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
                        containerColor = topBarContainerColor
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
                            if (data.status == "error" && data.workerRecoverable) {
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

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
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
                            Column(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(44.dp)
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = errorMessage ?: "",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                FilledTonalButton(onClick = { loadOverview() }) {
                                    Text(stringResource(R.string.retry))
                                }
                            }
                        }

                        data == null || !data.enabled -> {
                            Column(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FaceRetouchingOff,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(52.dp)
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = stringResource(R.string.face_review_disabled_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = data?.problem ?: stringResource(R.string.face_review_disabled_desc),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }

                        data.totalPending == 0 -> {
                            Column(
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircleOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(52.dp)
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                Text(
                                    text = stringResource(R.string.face_review_empty_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = stringResource(R.string.face_review_empty_desc),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }

                        route == FaceReviewRoute.Overview -> {
                            FaceReviewOverviewContent(
                                overview = data,
                                viewModel = viewModel,
                                cookies = cookies,
                                mediaReloadVersions = mediaReloadVersions,
                                personSearchQuery = personSearchQuery,
                                onPersonSearchQueryChange = { personSearchQuery = it },
                                unknownLimit = unknownLimit,
                                isBusy = isBusy || isLoading,
                                onLoadMoreUnknown = {
                                    val nextLimit = (unknownLimit + 500).coerceAtMost(5000)
                                    unknownLimit = nextLimit
                                    loadOverview(limit = nextLimit)
                                },
                                onOpenPerson = { openRoute(FaceReviewRoute.Person(it)) },
                                onOpenCluster = { openRoute(FaceReviewRoute.Cluster(it)) },
                                onOpenSingles = { openRoute(FaceReviewRoute.Singles) },
                                onOpenAllUnknown = { openRoute(FaceReviewRoute.AllUnknown) }
                            )
                        }

                        else -> {
                            val currentItems: List<XmpFaceReviewItem>
                            val detailTitle: String
                            val isPersonMode: Boolean
                            val activePersonName: String?
                            when (val r = route) {
                                is FaceReviewRoute.Person -> {
                                    currentItems = data.people.firstOrNull { it.name == r.name }?.items.orEmpty()
                                    detailTitle = r.name
                                    isPersonMode = true
                                    activePersonName = r.name
                                }
                                is FaceReviewRoute.Cluster -> {
                                    currentItems = data.unknownClusters.firstOrNull { it.clusterId == r.clusterId }?.items.orEmpty()
                                    detailTitle = stringResource(R.string.face_review_unknown_person_n, r.clusterId)
                                    isPersonMode = false
                                    activePersonName = null
                                }
                                FaceReviewRoute.Singles -> {
                                    currentItems = data.unknownSingles
                                    detailTitle = stringResource(R.string.face_review_singles_title)
                                    isPersonMode = false
                                    activePersonName = null
                                }
                                FaceReviewRoute.AllUnknown -> {
                                    currentItems = remember(data.unknownClusters, data.unknownSingles) {
                                        (data.unknownClusters.flatMap { it.items } + data.unknownSingles).distinctBy { it.id }
                                    }
                                    detailTitle = stringResource(R.string.face_review_all_unknown_title)
                                    isPersonMode = false
                                    activePersonName = null
                                }
                                FaceReviewRoute.Overview -> {
                                    currentItems = emptyList()
                                    detailTitle = ""
                                    isPersonMode = false
                                    activePersonName = null
                                }
                            }

                            FaceReviewDetailContent(
                                title = detailTitle,
                                isPersonMode = isPersonMode,
                                items = currentItems,
                                knownPeople = data.knownPeople,
                                selectedIds = selectedIds,
                                fullPhotoItemIds = fullPhotoItemIds,
                                assignPersonInput = assignPersonInput,
                                showOtherPersonBar = showOtherPersonBar,
                                isBusy = isBusy,
                                viewModel = viewModel,
                                cookies = cookies,
                                mediaReloadVersions = mediaReloadVersions,
                                onToggleItemSelection = { id ->
                                    selectedIds = if (selectedIds.contains(id)) selectedIds - id else selectedIds + id
                                },
                                onSelectAll = { selectedIds = currentItems.map { it.id }.toSet() },
                                onClearSelection = { selectedIds = emptySet() },
                                onToggleFullPhoto = { id ->
                                    fullPhotoItemIds = if (fullPhotoItemIds.contains(id)) fullPhotoItemIds - id else fullPhotoItemIds + id
                                },
                                onAssignPersonInputChange = { assignPersonInput = it },
                                onToggleOtherPersonBar = { showOtherPersonBar = !showOtherPersonBar },
                                onConfirmSelected = {
                                    val chosen = currentItems.filter { selectedIds.contains(it.id) }
                                    submitDecisions(chosen, "confirm", activePersonName)
                                },
                                onAssignSelectedToPerson = { personName ->
                                    val chosen = currentItems.filter { selectedIds.contains(it.id) }
                                    if (personName.isNotBlank() && chosen.isNotEmpty()) {
                                        submitDecisions(chosen, "confirm", personName)
                                    }
                                },
                                onDismissSelected = {
                                    val chosen = currentItems.filter { selectedIds.contains(it.id) }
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
                                    singleAssignItem = null
                                    singleAssignInput = ""
                                    submitDecisions(listOf(assignTarget), "confirm", opt.value)
                                },
                                placeholder = stringResource(R.string.xmp_face_person_placeholder),
                                inputTestTag = "face_review_single_assign_input",
                                enabled = !isBusy,
                                onSubmitRaw = {
                                    val trimmed = singleAssignInput.trim()
                                    if (trimmed.isNotEmpty()) {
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
                                if (trimmed.isNotEmpty()) {
                                    singleAssignItem = null
                                    singleAssignInput = ""
                                    submitDecisions(listOf(assignTarget), "confirm", trimmed)
                                }
                            },
                            enabled = !isBusy && singleAssignInput.isNotBlank(),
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
    personSearchQuery: String,
    onPersonSearchQueryChange: (String) -> Unit,
    unknownLimit: Int,
    isBusy: Boolean,
    onLoadMoreUnknown: () -> Unit,
    onOpenPerson: (String) -> Unit,
    onOpenCluster: (Int) -> Unit,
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

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 152.dp),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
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
                        shape = RoundedCornerShape(16.dp),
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

            items(uniqueClusters, key = { cluster -> "cluster_${cluster.clusterId}" }) { cluster ->
                Card(
                    onClick = { onOpenCluster(cluster.clusterId) },
                    shape = RoundedCornerShape(16.dp),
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
                            mediaReloadVersions = mediaReloadVersions
                        )
                        Text(
                            text = stringResource(R.string.face_review_unknown_person_n, cluster.clusterId),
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
                        shape = RoundedCornerShape(16.dp),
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
                                mediaReloadVersions = mediaReloadVersions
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
    mediaReloadVersions: Map<String, Long>
) {
    Box(
        modifier = Modifier
            .size(104.dp)
            .clip(RoundedCornerShape(14.dp))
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
    title: String,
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
    onQuickDismissSingle: (XmpFaceReviewItem) -> Unit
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
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stringResource(R.string.face_review_selected_counter, selectedCount, items.size),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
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
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("face_review_batch_actions_row"),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = onConfirmSelected,
                            enabled = !isBusy && selectedCount > 0,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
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
                            enabled = !isBusy && selectedCount > 0,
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
                            enabled = !isBusy && selectedCount > 0,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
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
                                    contentColor = MaterialTheme.colorScheme.error
                                ),
                                border = BorderStroke(
                                    1.dp,
                                    if (canDismiss) {
                                        MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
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
            columns = GridCells.Adaptive(minSize = 160.dp),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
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
                    shape = RoundedCornerShape(14.dp),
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
                                    .padding(horizontal = 6.dp)
                                    .testTag("face_review_card_top_bar_${item.id}"),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(24.dp)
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
                                            modifier = Modifier.size(15.dp)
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
                                            modifier = Modifier.padding(horizontal = 7.dp)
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
                                Box(
                                    modifier = Modifier.weight(1f),
                                    contentAlignment = Alignment.CenterEnd
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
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
                                                modifier = Modifier.padding(horizontal = 8.dp)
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
                                        .padding(horizontal = 4.dp)
                                        .testTag("face_review_card_actions_${item.id}"),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    FilledTonalIconButton(
                                        onClick = { onQuickConfirmSingle(item) },
                                        enabled = !isBusy,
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
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("face_review_card_dismiss_${item.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = stringResource(R.string.face_review_dismiss),
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            } else {
                                Spacer(modifier = Modifier.height(2.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp)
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
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("face_review_card_dismiss_${item.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = stringResource(R.string.face_review_dismiss),
                                            tint = MaterialTheme.colorScheme.error,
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
