package com.example.ui

import android.util.Log
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.*
import com.example.ui.theme.ActionAcceptGreen
import com.example.ui.theme.ActionOnAcceptGreen
import com.example.ui.theme.actionRejectBorderColor
import com.example.ui.theme.actionRejectColor
import com.example.ui.theme.actionRejectContainerColor
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private sealed class SelectedFaceTarget {
    data class Region(val index: Int) : SelectedFaceTarget()
    data class Suggestion(val id: String) : SelectedFaceTarget()
    data class Draft(val x: Float, val y: Float, val w: Float, val h: Float) : SelectedFaceTarget()
}

private sealed class PendingEditorExitAction {
    object Close : PendingEditorExitAction()
    data class NavigateTo(val targetIndex: Int) : PendingEditorExitAction()
}

/**
 * Full-featured XMP Metadata Editor modal matching PiGallery2XMPEditor (`xmp-tag-editor.js`):
 * - Photo preview with zoom controls and interactive MWG-RS face boxes (confirmed / suggestion / add face / rescan)
 * - 0–5 star rating
 * - Assigned tags, hierarchical tag autocomplete, Last 5 quick-toggle tags
 * - Swipe left/right to previous/next photo with a simple unsaved-changes dialog
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun XmpMetadataEditorDialog(
    media: ApiMedia,
    viewModel: GalleryViewModel,
    onDismiss: () -> Unit,
    onSaved: () -> Unit = {},
    mediaList: List<ApiMedia> = emptyList(),
    currentIndex: Int = -1,
    onNavigateToIndex: ((Int) -> Unit)? = null
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val resolvedList = remember(mediaList, media) {
        if (mediaList.isNotEmpty()) mediaList else listOf(media)
    }
    val initialResolvedIndex = remember(resolvedList, currentIndex, media) {
        when {
            currentIndex in resolvedList.indices -> currentIndex
            else -> resolvedList.indexOfFirst { it.id == media.id && it.name == media.name }
                .takeIf { it >= 0 } ?: 0
        }
    }
    var localIndex by remember(resolvedList) { mutableIntStateOf(initialResolvedIndex) }
    val resolvedIndex = if (onNavigateToIndex != null) {
        initialResolvedIndex
    } else {
        localIndex.coerceIn(0, resolvedList.lastIndex.coerceAtLeast(0))
    }
    val activeMedia = resolvedList.getOrNull(resolvedIndex) ?: media
    val canNavigate = resolvedList.size > 1
    val hasPrevious = canNavigate && resolvedIndex > 0
    val hasNext = canNavigate && resolvedIndex < resolvedList.lastIndex

    val relativePath = remember(activeMedia) { viewModel.getXmpRelativePath(activeMedia) }
    val isVideo = activeMedia.isVideo
    val lastFivePref by viewModel.xmpEditorLastFiveTags.collectAsState()
    val faceRecCapEnabled by viewModel.isXmpEditorFaceRecognitionEnabled.collectAsState()
    val mediaReloadVersions by viewModel.mediaReloadVersions.collectAsState()
    val reloadVersion = mediaReloadVersions[relativePath] ?: 0L

    var loadAttempt by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(true) }
    val cookies = remember(loadAttempt, isLoading) { viewModel.getCookiesHeader() }
    var loadError by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var pendingExitAction by remember { mutableStateOf<PendingEditorExitAction?>(null) }
    var swipeDragOffsetPx by remember { mutableFloatStateOf(0f) }

    var delimiter by remember { mutableStateOf(viewModel.getXmpDelimiter()) }
    var folderTags by remember { mutableStateOf<List<String>>(emptyList()) }
    var taxonomy by remember { mutableStateOf(XmpTaxonomy()) }
    var knownPeople by remember { mutableStateOf<List<XmpKnownPerson>>(emptyList()) }

    // Initial snapshot for dirty tracking
    var initialTags by remember { mutableStateOf<List<String>>(emptyList()) }
    var initialRating by remember { mutableStateOf(0) }
    var initialTitle by remember { mutableStateOf("") }
    var initialDescription by remember { mutableStateOf("") }
    var initialColorLabel by remember { mutableStateOf("") }
    var initialRegions by remember { mutableStateOf<List<XmpFaceRegion>>(emptyList()) }

    // Editable state
    var currentTags by remember { mutableStateOf<List<String>>(emptyList()) }
    var newlyAddedTags by remember { mutableStateOf<Set<String>>(emptySet()) }
    var rating by remember { mutableStateOf(0) }
    var title by remember { mutableStateOf("") }
    var userEditedTitle by remember { mutableStateOf(false) }
    var description by remember { mutableStateOf("") }
    var userEditedDescription by remember { mutableStateOf(false) }
    var colorLabel by remember { mutableStateOf("") }
    var userEditedLabel by remember { mutableStateOf(false) }
    var tagInput by remember { mutableStateOf("") }

    // Location & AI image content tag suggestions state
    val localeTag = remember { Locale.getDefault().toLanguageTag().ifBlank { "en" } }
    val locale2 = remember(localeTag) { localeTag.lowercase().take(2).ifBlank { "en" } }
    val editorClientId = remember { "android-${UUID.randomUUID().toString().take(8)}" }
    val contentTagReqSeq = remember { intArrayOf(0) }
    val contentTagsCache = remember { mutableStateMapOf<String, List<XmpContentTagSuggestion>>() }
    var locationTags by remember { mutableStateOf<List<String>>(emptyList()) }
    var locationLoading by remember { mutableStateOf(false) }
    var locationNeedsGeocode by remember { mutableStateOf(false) }
    var autoTagEnabledForPhoto by remember { mutableStateOf(false) }
    var contentTagItems by remember { mutableStateOf<List<XmpContentTagSuggestion>>(emptyList()) }
    var contentTagsLoading by remember { mutableStateOf(false) }
    var contentTagsLoaded by remember { mutableStateOf(false) }
    var contentTagsError by remember { mutableStateOf<String?>(null) }
    var contentTagsRetryAttempt by remember { mutableIntStateOf(0) }
    val activeContentCacheKey = remember(relativePath, locale2) { "$relativePath::$locale2" }

    // Faces state
    var facesEnabled by remember { mutableStateOf(faceRecCapEnabled) }
    var faceProblem by remember { mutableStateOf<String?>(null) }
    var regions by remember { mutableStateOf<List<XmpFaceRegion>>(emptyList()) }
    var suggestions by remember { mutableStateOf<List<XmpFaceSuggestion>>(emptyList()) }
    var dismissedSuggestionIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showFaceBoxes by remember { mutableStateOf(true) }
    var isAddFaceMode by remember { mutableStateOf(false) }
    var isRescanningFaces by remember { mutableStateOf(false) }
    var selectedFace by remember { mutableStateOf<SelectedFaceTarget?>(null) }
    var facePersonInput by remember { mutableStateOf("") }

    // Zoom / pan state for preview
    var zoomScale by remember { mutableStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }

    val hasPendingFaceInput = remember(selectedFace, facePersonInput, regions) {
        val clean = facePersonInput.trim()
        if (clean.isEmpty()) {
            false
        } else {
            when (val target = selectedFace) {
                is SelectedFaceTarget.Draft -> true
                is SelectedFaceTarget.Suggestion -> true
                is SelectedFaceTarget.Region -> regions.getOrNull(target.index)?.name?.trim() != clean
                null -> false
            }
        }
    }
    val regionsModified = remember(regions, initialRegions, hasPendingFaceInput) {
        val normalizedCurrent = regions.map { it.copy(unsaved = false) }
        val normalizedInitial = initialRegions.map { it.copy(unsaved = false) }
        normalizedCurrent != normalizedInitial || hasPendingFaceInput
    }
    val hasFaceChanges = remember(regionsModified, dismissedSuggestionIds) {
        regionsModified || dismissedSuggestionIds.isNotEmpty()
    }
    val titleChanged = remember(title, initialTitle) {
        XmpEditorHelper.sanitizeTitle(title) != XmpEditorHelper.sanitizeTitle(initialTitle)
    }
    val descriptionChanged = remember(description, initialDescription) {
        XmpEditorHelper.sanitizeDescription(description) != XmpEditorHelper.sanitizeDescription(initialDescription)
    }
    val labelChanged = remember(colorLabel, initialColorLabel) {
        colorLabel != initialColorLabel
    }
    val hasChanges = remember(
        currentTags, initialTags, rating, initialRating,
        titleChanged, descriptionChanged, labelChanged,
        hasFaceChanges, tagInput
    ) {
        currentTags != initialTags || rating != initialRating ||
            titleChanged || descriptionChanged || labelChanged ||
            hasFaceChanges || tagInput.isNotBlank()
    }

    val lastFive = remember(lastFivePref, taxonomy.lastFive) {
        XmpEditorHelper.mergeLastFive(lastFivePref, taxonomy.lastFive)
    }

    val resolvedLocationSuggestions = remember(locationTags, taxonomy.allTags, delimiter) {
        val seen = HashSet<String>()
        buildList {
            locationTags.forEach { raw ->
                val resolved = XmpEditorHelper.resolveSuggestedTag(raw, taxonomy.allTags, delimiter)
                if (resolved.isNotEmpty() && seen.add(resolved.lowercase())) {
                    add(XmpSuggestedTagItem(tag = resolved, score = 0f))
                }
            }
        }
    }
    val resolvedContentSuggestions = remember(contentTagItems, taxonomy.allTags, delimiter) {
        val seen = HashSet<String>()
        buildList {
            contentTagItems.forEach { item ->
                val raw = item.tag.ifBlank { item.label }
                val resolved = XmpEditorHelper.resolveSuggestedTag(raw, taxonomy.allTags, delimiter)
                if (resolved.isNotEmpty() && seen.add(resolved.lowercase())) {
                    add(XmpSuggestedTagItem(tag = resolved, score = item.score))
                }
            }
        }
    }

    LaunchedEffect(relativePath, loadAttempt) {
        isLoading = true
        loadError = null
        saveError = null
        pendingExitAction = null
        swipeDragOffsetPx = 0f
        selectedFace = null
        facePersonInput = ""
        tagInput = ""
        isAddFaceMode = false
        zoomScale = 1f
        panOffset = Offset.Zero
        folderTags = emptyList()
        initialTags = emptyList()
        currentTags = emptyList()
        newlyAddedTags = emptySet()
        initialRating = 0
        rating = 0
        val seededTitle = activeMedia.metadata?.title?.let { XmpEditorHelper.sanitizeTitle(it) }.orEmpty()
        val seededDescription = activeMedia.metadata?.caption?.let { XmpEditorHelper.sanitizeDescription(it) }.orEmpty()
        initialTitle = seededTitle
        title = seededTitle
        userEditedTitle = false
        initialDescription = seededDescription
        description = seededDescription
        userEditedDescription = false
        initialColorLabel = ""
        colorLabel = ""
        userEditedLabel = false
        locationTags = emptyList()
        locationLoading = false
        locationNeedsGeocode = false
        autoTagEnabledForPhoto = false
        val cachedContent = contentTagsCache[activeContentCacheKey]
        if (!isVideo && cachedContent != null) {
            contentTagItems = cachedContent
            contentTagsLoaded = true
        } else {
            contentTagItems = emptyList()
            contentTagsLoaded = false
        }
        contentTagsLoading = false
        contentTagsError = null
        contentTagsRetryAttempt = 0
        initialRegions = emptyList()
        regions = emptyList()
        suggestions = emptyList()
        dismissedSuggestionIds = emptySet()
        faceProblem = null
        coroutineScope {
            val photoDeferred = async { viewModel.loadXmpPhotoMetadata(relativePath) }
            launch {
                viewModel.loadXmpTaxonomy().onSuccess { taxonomy = it }
            }
            launch {
                viewModel.loadXmpKnownPeople().onSuccess { knownPeople = it }
            }
            val photoResult = photoDeferred.await()
            photoResult.onSuccess { meta ->
                delimiter = meta.delimiter
                folderTags = meta.folderTags
                initialTags = meta.tags
                currentTags = meta.tags
                initialRating = meta.rating
                rating = meta.rating
                initialTitle = meta.title
                title = meta.title
                initialDescription = meta.description
                description = meta.description
                initialColorLabel = meta.label
                colorLabel = meta.label
                locationTags = meta.locationTags
                locationNeedsGeocode = meta.locationNeedsReverseGeocode &&
                    (meta.reverseGeocodingEnabled || viewModel.isXmpReverseGeocodingEnabled())
                autoTagEnabledForPhoto = !isVideo && (meta.autoTagEnabled || viewModel.isXmpAutoTagEnabled())
                facesEnabled = meta.faces.enabled || faceRecCapEnabled
                faceProblem = meta.faces.problem
                initialRegions = meta.faces.regions
                regions = meta.faces.regions
                suggestions = meta.faces.suggestions
                dismissedSuggestionIds = emptySet()
                newlyAddedTags = emptySet()
                isLoading = false
            }.onFailure { err ->
                loadError = err.localizedMessage ?: err.message ?: "Failed to load metadata"
                isLoading = false
            }
        }
    }

    // Async reverse-geocode location tag suggestions (non-blocking)
    LaunchedEffect(relativePath, loadAttempt, isLoading, locationNeedsGeocode, localeTag) {
        if (isLoading || loadError != null || !locationNeedsGeocode) return@LaunchedEffect
        locationLoading = true
        val res = viewModel.loadXmpLocationTags(relativePath, locale = localeTag)
        res.onSuccess { locRes ->
            if (locRes.tags.isNotEmpty()) {
                locationTags = locRes.tags
            }
        }
        locationLoading = false
    }

    // Async AI image content tag suggestions (non-blocking, cached per photo+locale, skipped for videos)
    val contentErrorFallback = stringResource(R.string.xmp_content_tags_error)
    val contentSkippedText = stringResource(R.string.xmp_content_tags_skipped)
    LaunchedEffect(relativePath, loadAttempt, isLoading, autoTagEnabledForPhoto, contentTagsRetryAttempt, localeTag) {
        if (isLoading || loadError != null || isVideo || !autoTagEnabledForPhoto) return@LaunchedEffect
        val isManualRetry = contentTagsRetryAttempt > 0
        if (!isManualRetry) {
            val cached = contentTagsCache[activeContentCacheKey]
            if (cached != null) {
                contentTagItems = cached
                contentTagsLoaded = true
                contentTagsLoading = false
                contentTagsError = null
                return@LaunchedEffect
            }
        }
        val reqSeq = ++contentTagReqSeq[0]
        contentTagsLoading = true
        contentTagsLoaded = false
        contentTagsError = null
        var res = viewModel.loadXmpContentTags(
            relativePath = relativePath,
            locale = localeTag,
            clientId = if (isManualRetry) null else editorClientId,
            reqSeq = if (isManualRetry) null else reqSeq
        )
        // If server superseded this request while it is still the latest for the active photo, retry once without clientId/reqSeq
        if (res.isSuccess && res.getOrNull()?.status == "superseded") {
            if (reqSeq == contentTagReqSeq[0]) {
                res = viewModel.loadXmpContentTags(
                    relativePath = relativePath,
                    locale = localeTag,
                    clientId = null,
                    reqSeq = null
                )
            } else {
                return@LaunchedEffect
            }
        }
        contentTagsLoading = false
        res.onSuccess { contentRes ->
            when {
                !contentRes.enabled || contentRes.status == "disabled" -> {
                    contentTagItems = emptyList()
                    contentTagsLoaded = false
                    contentTagsError = null
                }
                contentRes.status == "skipped" -> {
                    contentTagItems = emptyList()
                    contentTagsLoaded = false
                    contentTagsError = contentSkippedText
                }
                contentRes.status == "error" -> {
                    contentTagItems = emptyList()
                    contentTagsLoaded = false
                    contentTagsError = contentRes.problem ?: contentErrorFallback
                }
                else -> {
                    contentTagsCache[activeContentCacheKey] = contentRes.items
                    contentTagItems = contentRes.items
                    contentTagsLoaded = true
                    contentTagsError = null
                }
            }
        }.onFailure { err ->
            contentTagsLoaded = false
            contentTagsError = err.localizedMessage ?: err.message ?: contentErrorFallback
        }
    }

    fun executeExitAction(action: PendingEditorExitAction) {
        pendingExitAction = null
        when (action) {
            PendingEditorExitAction.Close -> onDismiss()
            is PendingEditorExitAction.NavigateTo -> {
                val target = action.targetIndex
                if (target in resolvedList.indices && target != resolvedIndex) {
                    if (onNavigateToIndex != null) {
                        onNavigateToIndex(target)
                    } else {
                        localIndex = target
                    }
                }
            }
        }
    }

    fun requestExitAction(action: PendingEditorExitAction) {
        if (isSaving) return
        if (!isLoading && loadError == null && hasChanges) {
            pendingExitAction = action
        } else {
            executeExitAction(action)
        }
    }

    fun requestClose() {
        requestExitAction(PendingEditorExitAction.Close)
    }

    fun requestNavigateTo(targetIndex: Int) {
        if (targetIndex !in resolvedList.indices || targetIndex == resolvedIndex) return
        requestExitAction(PendingEditorExitAction.NavigateTo(targetIndex))
    }

    fun addTag(rawTag: String) {
        val norm = XmpEditorHelper.normalizeTag(rawTag, delimiter)
        if (norm.isEmpty()) return
        if (!currentTags.any { it.equals(norm, ignoreCase = true) }) {
            currentTags = currentTags + norm
            if (!initialTags.any { it.equals(norm, ignoreCase = true) }) {
                newlyAddedTags = newlyAddedTags + norm
            }
        }
        tagInput = ""
    }

    fun removeTag(tag: String) {
        currentTags = currentTags.filterNot { it.equals(tag, ignoreCase = true) }
        newlyAddedTags = newlyAddedTags.filterNot { it.equals(tag, ignoreCase = true) }.toSet()
    }

    fun performSave() {
        if (isSaving) return
        // Commit any pending typed tag or face name so edits are never silently dropped on Save
        var effectiveTags = currentTags
        var effectiveNewlyAdded = newlyAddedTags
        val pendingTag = XmpEditorHelper.normalizeTag(tagInput, delimiter)
        if (pendingTag.isNotEmpty() && !effectiveTags.any { it.equals(pendingTag, ignoreCase = true) }) {
            effectiveTags = effectiveTags + pendingTag
            if (!initialTags.any { it.equals(pendingTag, ignoreCase = true) }) {
                effectiveNewlyAdded = effectiveNewlyAdded + pendingTag
            }
            currentTags = effectiveTags
            newlyAddedTags = effectiveNewlyAdded
            tagInput = ""
        }

        var effectiveRegions = regions
        var effectiveRegionsModified = regionsModified
        val pendingFaceName = facePersonInput.trim()
        if (pendingFaceName.isNotEmpty() && selectedFace != null) {
            when (val target = selectedFace) {
                is SelectedFaceTarget.Region -> {
                    val cur = effectiveRegions.getOrNull(target.index)
                    if (cur != null && cur.name.trim() != pendingFaceName) {
                        effectiveRegions = effectiveRegions.toMutableList().apply {
                            set(target.index, cur.copy(name = pendingFaceName, unsaved = true))
                        }
                        regions = effectiveRegions
                        effectiveRegionsModified = true
                    }
                }
                is SelectedFaceTarget.Suggestion -> {
                    val sug = suggestions.firstOrNull { it.id == target.id }
                    if (sug != null) {
                        val added = XmpFaceRegion(
                            name = pendingFaceName,
                            x = sug.x,
                            y = sug.y,
                            w = sug.w,
                            h = sug.h,
                            unsaved = true
                        )
                        effectiveRegions = effectiveRegions + added
                        regions = effectiveRegions
                        suggestions = suggestions.filterNot {
                            it.id == sug.id || XmpEditorHelper.isSameFaceBox(it.x, it.y, it.w, it.h, sug.x, sug.y, sug.w, sug.h)
                        }
                        selectedFace = SelectedFaceTarget.Region(effectiveRegions.lastIndex)
                        effectiveRegionsModified = true
                    }
                }
                is SelectedFaceTarget.Draft -> {
                    val added = XmpFaceRegion(
                        name = pendingFaceName,
                        x = target.x,
                        y = target.y,
                        w = target.w,
                        h = target.h,
                        unsaved = true
                    )
                    effectiveRegions = effectiveRegions + added
                    regions = effectiveRegions
                    suggestions = suggestions.filterNot {
                        XmpEditorHelper.isSameFaceBox(it.x, it.y, it.w, it.h, target.x, target.y, target.w, target.h)
                    }
                    selectedFace = SelectedFaceTarget.Region(effectiveRegions.lastIndex)
                    effectiveRegionsModified = true
                }
                null -> Unit
            }
        }

        val cleanTitle = XmpEditorHelper.sanitizeTitle(title)
        val cleanDescription = XmpEditorHelper.sanitizeDescription(description)
        val titleToSend = if (titleChanged || userEditedTitle) cleanTitle else null
        val descriptionToSend = if (descriptionChanged || userEditedDescription) cleanDescription else null
        val labelToSend = if (labelChanged || userEditedLabel) colorLabel else null

        pendingExitAction = null
        isSaving = true
        saveError = null
        scope.launch {
            val result = viewModel.saveXmpPhotoMetadata(
                relativePath = relativePath,
                tags = effectiveTags,
                newlyAdded = effectiveNewlyAdded.toList(),
                rating = rating,
                faces = if (effectiveRegionsModified) effectiveRegions.map { it.copy(unsaved = false) } else null,
                dismissFaceIds = dismissedSuggestionIds.toList().takeIf { it.isNotEmpty() },
                title = titleToSend,
                description = descriptionToSend,
                label = labelToSend
            )
            isSaving = false
            result.onSuccess { saveRes ->
                val savedRegions = if (effectiveRegionsModified) {
                    effectiveRegions.map { it.copy(unsaved = false) }
                } else {
                    regions.map { it.copy(unsaved = false) }
                }
                initialTags = effectiveTags
                currentTags = effectiveTags
                newlyAddedTags = emptySet()
                initialRating = rating
                val nextSavedTitle = saveRes.title ?: if (titleToSend != null) cleanTitle else initialTitle
                val nextSavedDescription = saveRes.description ?: if (descriptionToSend != null) cleanDescription else initialDescription
                val nextSavedLabel = saveRes.label ?: if (labelToSend != null) colorLabel else initialColorLabel
                initialTitle = nextSavedTitle
                title = nextSavedTitle
                userEditedTitle = false
                initialDescription = nextSavedDescription
                description = nextSavedDescription
                userEditedDescription = false
                initialColorLabel = nextSavedLabel
                colorLabel = nextSavedLabel
                userEditedLabel = false
                initialRegions = savedRegions
                regions = savedRegions
                dismissedSuggestionIds = emptySet()
                isAddFaceMode = false
                val successMsg = context.getString(R.string.xmp_saved_success)
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    Toast.makeText(context, successMsg, Toast.LENGTH_SHORT).show()
                }
                onSaved()
            }.onFailure { err ->
                saveError = err.localizedMessage ?: err.message ?: "Save failed"
            }
        }
    }

    fun applyFaceNameToSelected(rawName: String) {
        val cleanName = rawName.trim()
        if (cleanName.isEmpty()) return
        when (val target = selectedFace) {
            is SelectedFaceTarget.Region -> {
                if (target.index in regions.indices) {
                    val current = regions[target.index]
                    if (current.name != cleanName) {
                        val updated = regions.toMutableList()
                        updated[target.index] = current.copy(name = cleanName, unsaved = true)
                        regions = updated
                    }
                }
            }
            is SelectedFaceTarget.Suggestion -> {
                val sug = suggestions.firstOrNull { it.id == target.id }
                if (sug != null) {
                    val newRegion = XmpFaceRegion(
                        name = cleanName,
                        x = sug.x,
                        y = sug.y,
                        w = sug.w,
                        h = sug.h,
                        unsaved = true
                    )
                    regions = regions + newRegion
                    suggestions = suggestions.filterNot {
                        it.id == sug.id || XmpEditorHelper.isSameFaceBox(it.x, it.y, it.w, it.h, sug.x, sug.y, sug.w, sug.h)
                    }
                }
            }
            is SelectedFaceTarget.Draft -> {
                val newRegion = XmpFaceRegion(
                    name = cleanName,
                    x = target.x,
                    y = target.y,
                    w = target.w,
                    h = target.h,
                    unsaved = true
                )
                regions = regions + newRegion
                suggestions = suggestions.filterNot {
                    XmpEditorHelper.isSameFaceBox(it.x, it.y, it.w, it.h, target.x, target.y, target.w, target.h)
                }
            }
            null -> return
        }
        focusManager.clearFocus()
        keyboardController?.hide()
        selectedFace = null
        facePersonInput = ""
    }

    FullScreenModalDialog(
        onDismissRequest = { requestClose() },
        dismissOnBackPress = false
    ) {
        BackHandler { requestClose() }

        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .testTag("xmp_metadata_editor_dialog"),
            containerColor = MaterialTheme.colorScheme.surface,
            contentWindowInsets = WindowInsets(0),
            topBar = {
                Column {
                    TopAppBar(
                        title = {
                            Column {
                                Text(
                                    text = stringResource(R.string.edit_metadata),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (canNavigate) {
                                    Text(
                                        text = "${resolvedIndex + 1} / ${resolvedList.size}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        modifier = Modifier.testTag("xmp_editor_page_indicator")
                                    )
                                }
                            }
                        },
                        navigationIcon = {
                            IconButton(
                                onClick = { requestClose() },
                                modifier = Modifier.testTag("xmp_editor_close_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.cancel)
                                )
                            }
                        },
                        actions = {
                            if (canNavigate) {
                                IconButton(
                                    onClick = { requestNavigateTo(resolvedIndex - 1) },
                                    enabled = hasPrevious && !isSaving,
                                    modifier = Modifier.testTag("xmp_editor_prev_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ChevronLeft,
                                        contentDescription = stringResource(R.string.xmp_editor_prev_photo_cd)
                                    )
                                }
                                IconButton(
                                    onClick = { requestNavigateTo(resolvedIndex + 1) },
                                    enabled = hasNext && !isSaving,
                                    modifier = Modifier.testTag("xmp_editor_next_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ChevronRight,
                                        contentDescription = stringResource(R.string.xmp_editor_next_photo_cd)
                                    )
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                        ),
                        windowInsets = TopAppBarDefaults.windowInsets.union(
                            WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)
                        )
                    )
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                    )
                }
            },
            bottomBar = {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .imePadding()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        if (isSaving) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.xmp_saving_metadata),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                        if (!saveError.isNullOrBlank()) {
                            Text(
                                text = saveError ?: "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(bottom = 8.dp)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                onClick = { requestClose() },
                                enabled = !isSaving
                            ) {
                                Text(stringResource(R.string.cancel))
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = { performSave() },
                                enabled = !isLoading && loadError == null && !isSaving,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.testTag("xmp_editor_save_button")
                            ) {
                                Text(stringResource(R.string.xmp_save_button))
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            val animatedSwipeOffset by animateFloatAsState(
                targetValue = swipeDragOffsetPx,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "xmp_editor_swipe_offset"
            )
            val currentHasNext by rememberUpdatedState(hasNext)
            val currentHasPrevious by rememberUpdatedState(hasPrevious)
            val currentIsZoomed by rememberUpdatedState(zoomScale > 1.01f)
            val currentIsAddFaceMode by rememberUpdatedState(isAddFaceMode)
            val currentIsSaving by rememberUpdatedState(isSaving)
            val currentOnSwipeNext by rememberUpdatedState { requestNavigateTo(resolvedIndex + 1) }
            val currentOnSwipePrevious by rememberUpdatedState { requestNavigateTo(resolvedIndex - 1) }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                // Body with conflict-free horizontal swipe left/right to navigate next/previous photo
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("xmp_editor_swipe_container")
                        .pointerInput(canNavigate) {
                            if (!canNavigate) return@pointerInput
                            val touchSlop = viewConfiguration.touchSlop
                            val swipeThresholdPx = 72.dp.toPx()
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                if (currentIsZoomed || currentIsAddFaceMode || currentIsSaving) {
                                    return@awaitEachGesture
                                }
                                val pointerId = down.id
                                var totalDx = 0f
                                var totalDy = 0f
                                var lockedHorizontal = false

                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                    if (!change.pressed) {
                                        if (lockedHorizontal) {
                                            if (totalDx <= -swipeThresholdPx && currentHasNext) {
                                                currentOnSwipeNext()
                                            } else if (totalDx >= swipeThresholdPx && currentHasPrevious) {
                                                currentOnSwipePrevious()
                                            }
                                        }
                                        swipeDragOffsetPx = 0f
                                        break
                                    }
                                    if (change.isConsumed || event.changes.count { it.pressed } > 1) {
                                        swipeDragOffsetPx = 0f
                                        break
                                    }
                                    val delta = change.positionChange()
                                    totalDx += delta.x
                                    totalDy += delta.y

                                    if (!lockedHorizontal) {
                                        val absX = abs(totalDx)
                                        val absY = abs(totalDy)
                                        if (absY > touchSlop && absY >= absX) {
                                            break
                                        }
                                        if (absX > touchSlop && absX > absY * 1.35f) {
                                            lockedHorizontal = true
                                            change.consume()
                                            val canGoDir = (totalDx < 0f && currentHasNext) || (totalDx > 0f && currentHasPrevious)
                                            val damping = if (canGoDir) 0.35f else 0.12f
                                            swipeDragOffsetPx = (totalDx * damping).coerceIn(-120f, 120f)
                                        }
                                    } else {
                                        change.consume()
                                        val canGoDir = (totalDx < 0f && currentHasNext) || (totalDx > 0f && currentHasPrevious)
                                        val damping = if (canGoDir) 0.35f else 0.12f
                                        swipeDragOffsetPx = (totalDx * damping).coerceIn(-120f, 120f)
                                    }
                                }
                            }
                        }
                        .graphicsLayer {
                            translationX = animatedSwipeOffset
                        }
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
                                    text = stringResource(R.string.xmp_loading_metadata),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        loadError != null -> {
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
                                    text = loadError ?: "",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                    textAlign = TextAlign.Center
                                )
                                Spacer(modifier = Modifier.height(14.dp))
                                OutlinedButton(
                                    onClick = { loadAttempt++ },
                                    modifier = Modifier.testTag("xmp_editor_retry_button")
                                ) {
                                    Text(stringResource(R.string.retry))
                                }
                            }
                        }

                        else -> {
                            val compactScrollState = rememberScrollState()
                            val wideLeftScrollState = rememberScrollState()
                            val wideRightScrollState = rememberScrollState()
                            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                                val isWide = maxWidth >= 680.dp || (maxWidth > maxHeight && maxWidth >= 560.dp)
                                val isZoomedIn = zoomScale > 1.05f
                                val thumbUrl = remember(relativePath) {
                                    viewModel.getXmpPreviewUrl(relativePath).ifBlank { viewModel.getThumbnailUrl(activeMedia) }
                                }
                                val previewUrl = remember(relativePath, isZoomedIn, thumbUrl) {
                                    if (isZoomedIn) {
                                        viewModel.getXmpPreviewUrl(relativePath, minSize = 1280).ifBlank { thumbUrl }
                                    } else {
                                        thumbUrl
                                    }
                                }
                                val previewCacheKey = remember(relativePath, isZoomedIn) {
                                    if (isZoomedIn) "xmp_preview_${relativePath}_1280"
                                    else "xmp_preview_${relativePath}_thumb"
                                }
                                val placeholderCacheKey = remember(relativePath, isZoomedIn) {
                                    if (isZoomedIn) "xmp_preview_${relativePath}_thumb" else null
                                }
                                val videoUrl = remember(activeMedia.id, activeMedia.parentPath, activeMedia.name, isVideo) {
                                    if (isVideo) viewModel.getOriginalMediaUrl(activeMedia) else ""
                                }
                                val previewPane: @Composable (Modifier) -> Unit = { mod ->
                                    XmpPhotoPreviewPane(
                                        photoKey = relativePath,
                                        previewUrl = previewUrl,
                                        previewCacheKey = previewCacheKey,
                                        placeholderCacheKey = placeholderCacheKey,
                                        videoUrl = videoUrl,
                                        httpClient = viewModel.api.client,
                                        reloadVersion = reloadVersion,
                                        isCompactLayout = !isWide,
                                        cookies = cookies,
                                        mediaName = activeMedia.name,
                                        isVideo = isVideo,
                                        zoomScale = zoomScale,
                                        panOffset = panOffset,
                                        onZoomChange = { newZoom ->
                                            zoomScale = newZoom.coerceIn(1f, 4f)
                                            if (zoomScale <= 1.01f) panOffset = Offset.Zero
                                        },
                                        onPanOffsetChange = { nextOffset ->
                                            panOffset = nextOffset
                                        },
                                        facesEnabled = facesEnabled,
                                        faceProblem = faceProblem,
                                        regions = regions,
                                        suggestions = suggestions,
                                        selectedFace = selectedFace,
                                        showFaceBoxes = showFaceBoxes,
                                        isAddFaceMode = isAddFaceMode,
                                        isRescanning = isRescanningFaces,
                                        onToggleBoxes = { showFaceBoxes = !showFaceBoxes },
                                        onToggleAddFace = {
                                            isAddFaceMode = !isAddFaceMode
                                            if (isAddFaceMode) {
                                                showFaceBoxes = true
                                            }
                                        },
                                        onRescanFaces = {
                                            if (!isRescanningFaces && !isSaving) {
                                                isRescanningFaces = true
                                                saveError = null
                                                val snapshotRegions = regions
                                                scope.launch {
                                                    viewModel.rescanXmpPhotoFaces(relativePath, snapshotRegions)
                                                        .onSuccess { res ->
                                                            val filteredSuggestions = res.suggestions.filterNot { sug ->
                                                                dismissedSuggestionIds.contains(sug.id) ||
                                                                    regions.any { r ->
                                                                        XmpEditorHelper.isSameFaceBox(r.x, r.y, r.w, r.h, sug.x, sug.y, sug.w, sug.h)
                                                                    }
                                                            }
                                                            suggestions = filteredSuggestions
                                                            val curSelected = selectedFace
                                                            if (curSelected is SelectedFaceTarget.Suggestion &&
                                                                filteredSuggestions.none { it.id == curSelected.id }
                                                            ) {
                                                                selectedFace = null
                                                                facePersonInput = ""
                                                            }
                                                            faceProblem = res.problem
                                                            facesEnabled = res.enabled || facesEnabled
                                                        }
                                                        .onFailure { err ->
                                                            saveError = err.localizedMessage ?: err.message
                                                        }
                                                    isRescanningFaces = false
                                                }
                                            }
                                        },
                                        onSelectFace = { target ->
                                            isAddFaceMode = false
                                            selectedFace = target
                                            facePersonInput = when (target) {
                                                is SelectedFaceTarget.Region -> regions.getOrNull(target.index)?.name.orEmpty()
                                                is SelectedFaceTarget.Suggestion -> suggestions.firstOrNull { it.id == target.id }?.suggestedName.orEmpty()
                                                is SelectedFaceTarget.Draft -> ""
                                            }
                                        },
                                        onDrawDraftFace = { x, y, w, h ->
                                            isAddFaceMode = false
                                            selectedFace = SelectedFaceTarget.Draft(x, y, w, h)
                                            facePersonInput = ""
                                        },
                                        onAdjustSelectedFaceBox = { box ->
                                            when (val target = selectedFace) {
                                                is SelectedFaceTarget.Draft -> {
                                                    selectedFace = SelectedFaceTarget.Draft(box.x, box.y, box.w, box.h)
                                                }
                                                is SelectedFaceTarget.Region -> {
                                                    val cur = regions.getOrNull(target.index)
                                                    if (cur != null && cur.unsaved) {
                                                        val updated = regions.toMutableList()
                                                        updated[target.index] = cur.copy(
                                                            x = box.x,
                                                            y = box.y,
                                                            w = box.w,
                                                            h = box.h
                                                        )
                                                        regions = updated
                                                    }
                                                }
                                                else -> Unit
                                            }
                                        },
                                        knownPeople = knownPeople,
                                        facePersonInput = facePersonInput,
                                        onFacePersonInputChange = { facePersonInput = it },
                                        onApplyFaceName = { applyFaceNameToSelected(it) },
                                        onRemoveOrDismissSelectedFace = {
                                            when (val target = selectedFace) {
                                                is SelectedFaceTarget.Region -> {
                                                    if (target.index in regions.indices) {
                                                        regions = regions.toMutableList().also { it.removeAt(target.index) }
                                                    }
                                                }
                                                is SelectedFaceTarget.Suggestion -> {
                                                    dismissedSuggestionIds = dismissedSuggestionIds + target.id
                                                    suggestions = suggestions.filterNot { it.id == target.id }
                                                }
                                                is SelectedFaceTarget.Draft, null -> Unit
                                            }
                                            selectedFace = null
                                            facePersonInput = ""
                                        },
                                        onCloseFaceEditor = {
                                            focusManager.clearFocus()
                                            keyboardController?.hide()
                                            selectedFace = null
                                            facePersonInput = ""
                                        },
                                        modifier = mod
                                    )
                                }

                                val ratingSection: @Composable () -> Unit = {
                                    Column {
                                        Text(
                                            text = stringResource(R.string.xmp_rating_label),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                        XmpStarRatingRow(
                                            rating = rating,
                                            onRatingChange = { rating = it },
                                            isModified = rating != initialRating,
                                            enabled = !isSaving
                                        )
                                    }
                                }

                                val colorLabelSection: @Composable () -> Unit = {
                                    Column {
                                        Text(
                                            text = stringResource(R.string.xmp_color_label),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                        XmpColorLabelRow(
                                            selectedLabel = colorLabel,
                                            onLabelChange = { next ->
                                                saveError = null
                                                userEditedLabel = true
                                                colorLabel = next
                                            },
                                            isModified = labelChanged,
                                            enabled = !isSaving
                                        )
                                    }
                                }

                                val titleSection: @Composable () -> Unit = {
                                    Column {
                                        Text(
                                            text = stringResource(R.string.xmp_title_label),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                        OutlinedTextField(
                                            value = title,
                                            onValueChange = { next ->
                                                saveError = null
                                                userEditedTitle = true
                                                title = next.take(XmpEditorHelper.MAX_TITLE_LENGTH)
                                            },
                                            enabled = !isSaving,
                                            singleLine = true,
                                            placeholder = {
                                                Text(
                                                    text = stringResource(R.string.xmp_title_placeholder),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            trailingIcon = {
                                                if (title.isNotEmpty() && !isSaving) {
                                                    IconButton(onClick = {
                                                        saveError = null
                                                        userEditedTitle = true
                                                        title = ""
                                                    }) {
                                                        Icon(
                                                            imageVector = Icons.Default.Close,
                                                            contentDescription = stringResource(R.string.cancel),
                                                            modifier = Modifier.size(18.dp)
                                                        )
                                                    }
                                                }
                                            },
                                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                                            colors = if (titleChanged) {
                                                OutlinedTextFieldDefaults.colors(
                                                    focusedBorderColor = XmpUnsavedGreenColor,
                                                    unfocusedBorderColor = XmpUnsavedGreenColor
                                                )
                                            } else {
                                                OutlinedTextFieldDefaults.colors()
                                            },
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("xmp_title_input")
                                        )
                                    }
                                }

                                val descriptionSection: @Composable () -> Unit = {
                                    Column {
                                        Text(
                                            text = stringResource(R.string.xmp_description_label),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                        OutlinedTextField(
                                            value = description,
                                            onValueChange = { next ->
                                                saveError = null
                                                userEditedDescription = true
                                                description = next.take(XmpEditorHelper.MAX_DESCRIPTION_LENGTH)
                                            },
                                            enabled = !isSaving,
                                            singleLine = false,
                                            minLines = 2,
                                            maxLines = 5,
                                            placeholder = {
                                                Text(stringResource(R.string.xmp_description_placeholder))
                                            },
                                            colors = if (descriptionChanged) {
                                                OutlinedTextFieldDefaults.colors(
                                                    focusedBorderColor = XmpUnsavedGreenColor,
                                                    unfocusedBorderColor = XmpUnsavedGreenColor
                                                )
                                            } else {
                                                OutlinedTextFieldDefaults.colors()
                                            },
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("xmp_description_input")
                                        )
                                    }
                                }

                                val tagsSection: @Composable () -> Unit = {
                                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                        // Assigned tags
                                        Column {
                                            Text(
                                                text = stringResource(R.string.xmp_assigned_tags_count, currentTags.size),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Spacer(modifier = Modifier.height(8.dp))
                                            XmpTagPillsFlow(
                                                tags = currentTags,
                                                delimiter = delimiter,
                                                onRemove = { removeTag(it) },
                                                newlyAddedTags = newlyAddedTags,
                                                emptyText = stringResource(R.string.xmp_no_tags_yet)
                                            )
                                        }

                                        // Add tag autocomplete
                                        Column {
                                            Text(
                                                text = stringResource(R.string.xmp_add_tag_label),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Spacer(modifier = Modifier.height(6.dp))
                                            val createNewTemplate = stringResource(R.string.xmp_create_new_tag)
                                            val tagOptions = remember(tagInput, taxonomy.allTags, folderTags, currentTags, delimiter) {
                                                buildTagAutocompleteOptions(
                                                    query = tagInput,
                                                    allTags = taxonomy.allTags,
                                                    folderTags = folderTags,
                                                    excludeTags = currentTags,
                                                    counts = taxonomy.counts,
                                                    delimiter = delimiter,
                                                    createNewLabel = { String.format(createNewTemplate, it) }
                                                )
                                            }
                                            XmpAutocompleteField(
                                                query = tagInput,
                                                onQueryChange = { tagInput = it },
                                                options = tagOptions,
                                                onSelect = { addTag(it.value) },
                                                placeholder = stringResource(R.string.xmp_add_tag_placeholder),
                                                inputTestTag = "xmp_add_tag_input",
                                                enabled = !isSaving,
                                                onSubmitRaw = { addTag(tagInput) }
                                            )
                                        }

                                        // Suggested from location (geotags)
                                        XmpSuggestedTagsSection(
                                            title = stringResource(R.string.xmp_location_tags_label),
                                            items = resolvedLocationSuggestions,
                                            activeTags = currentTags,
                                            delimiter = delimiter,
                                            isLoading = locationLoading,
                                            loadingText = stringResource(R.string.xmp_location_tags_loading),
                                            enabled = !isSaving,
                                            onToggleTag = { tag ->
                                                if (currentTags.any { it.equals(tag, ignoreCase = true) }) {
                                                    removeTag(tag)
                                                } else {
                                                    addTag(tag)
                                                }
                                            },
                                            sectionTestTag = "xmp_location_tags_section",
                                            chipTagPrefix = "xmp_location_tag"
                                        )

                                        // Suggested from image (AI content tags, excluding people and videos)
                                        if (!isVideo && (autoTagEnabledForPhoto || resolvedContentSuggestions.isNotEmpty() || contentTagsLoading || !contentTagsError.isNullOrBlank())) {
                                            XmpSuggestedTagsSection(
                                                title = stringResource(R.string.xmp_content_tags_label),
                                                items = resolvedContentSuggestions,
                                                activeTags = currentTags,
                                                delimiter = delimiter,
                                                isLoading = contentTagsLoading,
                                                loadingText = stringResource(R.string.xmp_content_tags_loading),
                                                emptyText = if (contentTagsLoaded && autoTagEnabledForPhoto) {
                                                    stringResource(R.string.xmp_content_tags_empty)
                                                } else null,
                                                errorText = contentTagsError,
                                                onRetry = {
                                                    contentTagsCache.remove(activeContentCacheKey)
                                                    contentTagsRetryAttempt++
                                                },
                                                enabled = !isSaving,
                                                onToggleTag = { tag ->
                                                    if (currentTags.any { it.equals(tag, ignoreCase = true) }) {
                                                        removeTag(tag)
                                                    } else {
                                                        addTag(tag)
                                                    }
                                                },
                                                sectionTestTag = "xmp_content_tags_section",
                                                retryTestTag = "xmp_content_tags_retry",
                                                chipTagPrefix = "xmp_content_tag"
                                            )
                                        }

                                        // Last 5 quick-toggle tags
                                        XmpLastFiveSection(
                                            lastFiveTags = lastFive,
                                            activeTags = currentTags,
                                            delimiter = delimiter,
                                            onToggleTag = { tag ->
                                                if (currentTags.any { it.equals(tag, ignoreCase = true) }) {
                                                    removeTag(tag)
                                                } else {
                                                    addTag(tag)
                                                }
                                            }
                                        )
                                    }
                                }

                                if (isWide) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .weight(1.05f)
                                                .fillMaxHeight()
                                                .verticalScroll(wideLeftScrollState)
                                                .testTag("xmp_editor_left_column"),
                                            verticalArrangement = Arrangement.spacedBy(14.dp)
                                        ) {
                                            previewPane(Modifier.fillMaxWidth())
                                            titleSection()
                                            descriptionSection()
                                            ratingSection()
                                            colorLabelSection()
                                        }
                                        VerticalDivider(
                                            thickness = 0.5.dp,
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                            modifier = Modifier.fillMaxHeight()
                                        )
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                                .verticalScroll(wideRightScrollState)
                                                .testTag("xmp_editor_right_column"),
                                            verticalArrangement = Arrangement.spacedBy(14.dp)
                                        ) {
                                            tagsSection()
                                        }
                                    }
                                } else {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(compactScrollState)
                                            .testTag("xmp_editor_scroll_container")
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        previewPane(Modifier.fillMaxWidth())
                                        ratingSection()
                                        colorLabelSection()
                                        titleSection()
                                        descriptionSection()
                                        tagsSection()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        val activeExitAction = pendingExitAction
        if (activeExitAction != null) {
            AlertDialog(
                onDismissRequest = { pendingExitAction = null },
                modifier = Modifier.testTag("xmp_unsaved_dialog"),
                title = {
                    Text(
                        text = stringResource(R.string.xmp_unsaved_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                text = {
                    Text(
                        text = stringResource(R.string.xmp_unsaved_message),
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                dismissButton = {
                    TextButton(
                        onClick = { pendingExitAction = null },
                        modifier = Modifier.testTag("xmp_unsaved_cancel_button")
                    ) {
                        Text(stringResource(R.string.cancel))
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = { executeExitAction(activeExitAction) },
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        modifier = Modifier.testTag("xmp_unsaved_discard_button")
                    ) {
                        Text(stringResource(R.string.xmp_discard_button))
                    }
                }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun XmpPhotoPreviewPane(
    photoKey: String,
    previewUrl: String,
    previewCacheKey: String,
    placeholderCacheKey: String?,
    videoUrl: String = "",
    httpClient: OkHttpClient? = null,
    reloadVersion: Long,
    isCompactLayout: Boolean,
    cookies: String,
    mediaName: String,
    isVideo: Boolean,
    zoomScale: Float,
    panOffset: Offset,
    onZoomChange: (Float) -> Unit,
    onPanOffsetChange: (Offset) -> Unit,
    facesEnabled: Boolean,
    faceProblem: String?,
    regions: List<XmpFaceRegion>,
    suggestions: List<XmpFaceSuggestion>,
    selectedFace: SelectedFaceTarget?,
    showFaceBoxes: Boolean,
    isAddFaceMode: Boolean,
    isRescanning: Boolean,
    onToggleBoxes: () -> Unit,
    onToggleAddFace: () -> Unit,
    onRescanFaces: () -> Unit,
    onSelectFace: (SelectedFaceTarget) -> Unit,
    onDrawDraftFace: (Float, Float, Float, Float) -> Unit,
    onAdjustSelectedFaceBox: (XmpNormalizedFaceBox) -> Unit,
    knownPeople: List<XmpKnownPerson>,
    facePersonInput: String,
    onFacePersonInputChange: (String) -> Unit,
    onApplyFaceName: (String) -> Unit,
    onRemoveOrDismissSelectedFace: () -> Unit,
    onCloseFaceEditor: () -> Unit,
    modifier: Modifier = Modifier
) {
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var intrinsicSize by remember(photoKey) { mutableStateOf<Size?>(null) }
    var dragStartPx by remember { mutableStateOf<Offset?>(null) }
    var dragCurrentPx by remember { mutableStateOf<Offset?>(null) }
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f) }
    val request = rememberAuthenticatedImageRequest(
        url = previewUrl,
        cookies = cookies,
        cacheKey = previewCacheKey,
        placeholderMemoryCacheKey = placeholderCacheKey,
        reloadVersion = reloadVersion
    )
    val primaryColor = MaterialTheme.colorScheme.primary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val textMeasurer = rememberTextMeasurer()
    val faceBadgeTextStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold
    )
    val adjustableBox: XmpNormalizedFaceBox? = when (selectedFace) {
        is SelectedFaceTarget.Draft -> XmpNormalizedFaceBox(
            selectedFace.x,
            selectedFace.y,
            selectedFace.w,
            selectedFace.h
        )
        is SelectedFaceTarget.Region -> regions.getOrNull(selectedFace.index)
            ?.takeIf { it.unsaved }
            ?.let { XmpNormalizedFaceBox(it.x, it.y, it.w, it.h) }
        else -> null
    }
    val currentIsAddFaceMode by rememberUpdatedState(isAddFaceMode)
    val currentZoomScale by rememberUpdatedState(zoomScale)
    val currentPanOffset by rememberUpdatedState(panOffset)
    val currentShowFaceBoxes by rememberUpdatedState(showFaceBoxes)
    val currentAdjustableBox by rememberUpdatedState(adjustableBox)
    val currentRegions by rememberUpdatedState(regions)
    val currentSuggestions by rememberUpdatedState(suggestions)
    val currentOnSelectFace by rememberUpdatedState(onSelectFace)
    val currentOnPanOffsetChange by rememberUpdatedState(onPanOffsetChange)
    val currentOnDrawDraftFace by rememberUpdatedState(onDrawDraftFace)
    val currentOnAdjustSelectedFaceBox by rememberUpdatedState(onAdjustSelectedFaceBox)

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Unified card containing photo preview, filename bar, and faces toolbar/pills
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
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

                fun clampPan(raw: Offset, zoom: Float): Offset {
                    if (zoom <= 1.01f || cw <= 0f || ch <= 0f) return Offset.Zero
                    val dw = fitMetrics?.get(0) ?: cw
                    val dh = fitMetrics?.get(1) ?: ch
                    val maxX = max(0f, (dw * zoom - cw) / 2f)
                    val maxY = max(0f, (dh * zoom - ch) / 2f)
                    return Offset(
                        x = raw.x.takeIf { it.isFinite() }?.coerceIn(-maxX, maxX) ?: 0f,
                        y = raw.y.takeIf { it.isFinite() }?.coerceIn(-maxY, maxY) ?: 0f
                    )
                }

                LaunchedEffect(zoomScale, cw, ch, fitMetrics) {
                    val clamped = clampPan(panOffset, zoomScale)
                    if (clamped != panOffset) {
                        onPanOffsetChange(clamped)
                    }
                }

                val currentFitMetrics by rememberUpdatedState(fitMetrics)
                val currentCw by rememberUpdatedState(cw)
                val currentCh by rememberUpdatedState(ch)
                val density = androidx.compose.ui.platform.LocalDensity.current
                val maxBadgeTextWidth = remember(fitMetrics, density) {
                    val dw = fitMetrics?.get(0) ?: 0f
                    val padH = with(density) { 6.dp.toPx() }
                    ((dw - padH * 2f).roundToInt()).coerceAtLeast(1)
                }
                val measuredRegionLabels = remember(regions, maxBadgeTextWidth, faceBadgeTextStyle) {
                    regions.map { r ->
                        if (r.name.isBlank()) {
                            null
                        } else {
                            textMeasurer.measure(
                                text = r.name,
                                style = faceBadgeTextStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                constraints = Constraints(maxWidth = maxBadgeTextWidth)
                            )
                        }
                    }
                }
                val measuredSuggestionLabels = remember(suggestions, maxBadgeTextWidth, faceBadgeTextStyle) {
                    suggestions.associate { s ->
                        s.id to s.suggestedName?.takeIf { it.isNotBlank() }?.let { label ->
                            textMeasurer.measure(
                                text = label,
                                style = faceBadgeTextStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                constraints = Constraints(maxWidth = maxBadgeTextWidth)
                            )
                        }
                    }
                }

                // Photo viewport with zoom & interactive face boxes.
                // Gesture modifiers live on the image layer only (never ancestors of overlay buttons),
                // and yield immediately to the parent verticalScroll whenever no draw/adjust/zoom-pan is active.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = if (isCompactLayout) 248.dp else 300.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .clipToBounds()
                        .onSizeChanged { containerSize = it }
                ) {
                    if (isVideo && videoUrl.isNotBlank() && httpClient != null) {
                        XmpMutedVideoPreview(
                            videoUrl = videoUrl,
                            cookies = cookies,
                            httpClient = httpClient,
                            thumbnailRequest = request,
                            mediaName = mediaName,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(if (isCompactLayout) 248.dp else 300.dp)
                                .testTag("xmp_photo_preview_surface")
                        )
                    } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("xmp_photo_preview_surface")
                            .pointerInput(Unit) {
                                val cornerHitPx = 26.dp.toPx()
                                val boxPadPx = 6.dp.toPx()
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val start = down.position
                                    var activeAdjustMode: String? = null
                                    var originBox: XmpNormalizedFaceBox? = null
                                    val shouldDrawNew = currentIsAddFaceMode
                                    val initialFm = currentFitMetrics
                                    val initialBox = currentAdjustableBox
                                    if (!shouldDrawNew && currentShowFaceBoxes && initialBox != null && initialFm != null) {
                                        val fm = initialFm
                                        val box = initialBox
                                        val dw = fm[0]
                                        val dh = fm[1]
                                        val ox = fm[2]
                                        val oy = fm[3]
                                        val cx = currentCw / 2f
                                        val cy = currentCh / 2f
                                        val z = currentZoomScale.coerceAtLeast(1f)
                                        val ux = ((start.x - cx - currentPanOffset.x) / z) + cx
                                        val uy = ((start.y - cy - currentPanOffset.y) / z) + cy
                                        val leftPx = ox + (box.x - box.w / 2f) * dw
                                        val rightPx = ox + (box.x + box.w / 2f) * dw
                                        val topPx = oy + (box.y - box.h / 2f) * dh
                                        val bottomPx = oy + (box.y + box.h / 2f) * dh
                                        val hitR = cornerHitPx / z
                                        val corners = listOf(
                                            "nw" to Offset(leftPx, topPx),
                                            "ne" to Offset(rightPx, topPx),
                                            "sw" to Offset(leftPx, bottomPx),
                                            "se" to Offset(rightPx, bottomPx)
                                        )
                                        val hitCorner = corners.minByOrNull { (_, pt) ->
                                            kotlin.math.hypot((ux - pt.x).toDouble(), (uy - pt.y).toDouble())
                                        }?.takeIf { (_, pt) ->
                                            kotlin.math.hypot((ux - pt.x).toDouble(), (uy - pt.y).toDouble()) <= hitR
                                        }?.first
                                        if (hitCorner != null) {
                                            activeAdjustMode = hitCorner
                                            originBox = box
                                        } else {
                                            val pad = boxPadPx / z
                                            if (ux in (leftPx - pad)..(rightPx + pad) && uy in (topPx - pad)..(bottomPx + pad)) {
                                                activeAdjustMode = "move"
                                                originBox = box
                                            }
                                        }
                                    }
                                    val shouldPanZoom = !shouldDrawNew && activeAdjustMode == null && currentZoomScale > 1.01f
                                    if (!shouldDrawNew && activeAdjustMode == null && !shouldPanZoom) {
                                        // Do NOT consume touch events so parent verticalScroll works seamlessly!
                                        return@awaitEachGesture
                                    }

                                    var overSlop = Offset.Zero
                                    val dragStart = awaitTouchSlopOrCancellation(down.id) { change, over ->
                                        change.consume()
                                        overSlop = over
                                    } ?: return@awaitEachGesture

                                    var totalDeltaPx = overSlop
                                    if (shouldDrawNew) {
                                        dragStartPx = start
                                        dragCurrentPx = dragStart.position
                                    } else if (activeAdjustMode != null && originBox != null) {
                                        val fm = currentFitMetrics
                                        if (fm != null && fm[0] > 0f && fm[1] > 0f) {
                                            val z = currentZoomScale.coerceAtLeast(1f)
                                            val adjusted = XmpEditorHelper.adjustFaceBox(
                                                x = originBox.x,
                                                y = originBox.y,
                                                w = originBox.w,
                                                h = originBox.h,
                                                mode = activeAdjustMode,
                                                dxNorm = totalDeltaPx.x / (fm[0] * z),
                                                dyNorm = totalDeltaPx.y / (fm[1] * z)
                                            )
                                            currentOnAdjustSelectedFaceBox(adjusted)
                                        }
                                    } else if (shouldPanZoom) {
                                        val fm = currentFitMetrics
                                        val z = currentZoomScale.coerceAtLeast(1f)
                                        val dw = fm?.get(0) ?: currentCw
                                        val dh = fm?.get(1) ?: currentCh
                                        val maxX = max(0f, (dw * z - currentCw) / 2f)
                                        val maxY = max(0f, (dh * z - currentCh) / 2f)
                                        val cur = currentPanOffset
                                        currentOnPanOffsetChange(
                                            Offset(
                                                x = (cur.x + overSlop.x).coerceIn(-maxX, maxX),
                                                y = (cur.y + overSlop.y).coerceIn(-maxY, maxY)
                                            )
                                        )
                                    }

                                    val completed = drag(dragStart.id) { change ->
                                        val dragAmount = change.positionChange()
                                        if (dragAmount != Offset.Zero) {
                                            change.consume()
                                            if (shouldDrawNew) {
                                                dragCurrentPx = change.position
                                            } else if (activeAdjustMode != null && originBox != null) {
                                                val fm = currentFitMetrics
                                                if (fm != null && fm[0] > 0f && fm[1] > 0f) {
                                                    totalDeltaPx += dragAmount
                                                    val z = currentZoomScale.coerceAtLeast(1f)
                                                    val adjusted = XmpEditorHelper.adjustFaceBox(
                                                        x = originBox.x,
                                                        y = originBox.y,
                                                        w = originBox.w,
                                                        h = originBox.h,
                                                        mode = activeAdjustMode,
                                                        dxNorm = totalDeltaPx.x / (fm[0] * z),
                                                        dyNorm = totalDeltaPx.y / (fm[1] * z)
                                                    )
                                                    currentOnAdjustSelectedFaceBox(adjusted)
                                                }
                                            } else if (shouldPanZoom) {
                                                val fm = currentFitMetrics
                                                val z = currentZoomScale.coerceAtLeast(1f)
                                                val dw = fm?.get(0) ?: currentCw
                                                val dh = fm?.get(1) ?: currentCh
                                                val maxX = max(0f, (dw * z - currentCw) / 2f)
                                                val maxY = max(0f, (dh * z - currentCh) / 2f)
                                                val cur = currentPanOffset
                                                currentOnPanOffsetChange(
                                                    Offset(
                                                        x = (cur.x + dragAmount.x).coerceIn(-maxX, maxX),
                                                        y = (cur.y + dragAmount.y).coerceIn(-maxY, maxY)
                                                    )
                                                )
                                            }
                                        }
                                    }

                                    val completedFm = currentFitMetrics
                                    if (completed && shouldDrawNew && completedFm != null && completedFm[0] > 0f && completedFm[1] > 0f) {
                                        val fm = completedFm
                                        val s = dragStartPx
                                        val e = dragCurrentPx
                                        if (s != null && e != null) {
                                            val dw = fm[0]
                                            val dh = fm[1]
                                            val ox = fm[2]
                                            val oy = fm[3]
                                            val z = currentZoomScale.coerceAtLeast(1f)
                                            val cx = currentCw / 2f
                                            val cy = currentCh / 2f
                                            val sx = ((s.x - cx - currentPanOffset.x) / z) + cx
                                            val sy = ((s.y - cy - currentPanOffset.y) / z) + cy
                                            val ex = ((e.x - cx - currentPanOffset.x) / z) + cx
                                            val ey = ((e.y - cy - currentPanOffset.y) / z) + cy
                                            val nx1 = ((sx - ox) / dw).coerceIn(0f, 1f)
                                            val ny1 = ((sy - oy) / dh).coerceIn(0f, 1f)
                                            val nx2 = ((ex - ox) / dw).coerceIn(0f, 1f)
                                            val ny2 = ((ey - oy) / dh).coerceIn(0f, 1f)
                                            val w = abs(nx2 - nx1)
                                            val h = abs(ny2 - ny1)
                                            if (w >= 0.015f && h >= 0.015f) {
                                                currentOnDrawDraftFace((nx1 + nx2) / 2f, (ny1 + ny2) / 2f, w, h)
                                            }
                                        }
                                    }
                                    dragStartPx = null
                                    dragCurrentPx = null
                                }
                            }
                            .pointerInput(Unit) {
                                detectTapGestures { tap ->
                                    val fm = currentFitMetrics
                                    if (currentIsAddFaceMode || !currentShowFaceBoxes || fm == null) return@detectTapGestures
                                    val dw = fm[0]
                                    val dh = fm[1]
                                    val ox = fm[2]
                                    val oy = fm[3]
                                    val cx = currentCw / 2f
                                    val cy = currentCh / 2f
                                    val z = currentZoomScale.coerceAtLeast(1f)
                                    val unscaledX = ((tap.x - cx - currentPanOffset.x) / z) + cx
                                    val unscaledY = ((tap.y - cy - currentPanOffset.y) / z) + cy
                                    val nx = (unscaledX - ox) / dw
                                    val ny = (unscaledY - oy) / dh
                                    if (nx !in 0f..1f || ny !in 0f..1f) return@detectTapGestures

                                    // Prefer smallest containing face box so nested/overlapping faces are selectable,
                                    // with a 14.dp touch-padding fallback for small faces in group photos.
                                    var bestTarget: SelectedFaceTarget? = null
                                    var bestArea = Float.MAX_VALUE
                                    currentRegions.forEachIndexed { idx, r ->
                                        if (nx in (r.x - r.w / 2f)..(r.x + r.w / 2f) &&
                                            ny in (r.y - r.h / 2f)..(r.y + r.h / 2f)
                                        ) {
                                            val area = r.w * r.h
                                            if (area < bestArea) {
                                                bestArea = area
                                                bestTarget = SelectedFaceTarget.Region(idx)
                                            }
                                        }
                                    }
                                    currentSuggestions.forEach { s ->
                                        if (nx in (s.x - s.w / 2f)..(s.x + s.w / 2f) &&
                                            ny in (s.y - s.h / 2f)..(s.y + s.h / 2f)
                                        ) {
                                            val area = s.w * s.h
                                            if (area < bestArea) {
                                                bestArea = area
                                                bestTarget = SelectedFaceTarget.Suggestion(s.id)
                                            }
                                        }
                                    }
                                    if (bestTarget == null && dw > 0f && dh > 0f) {
                                        val padPx = 14.dp.toPx() / z
                                        val padX = padPx / dw
                                        val padY = padPx / dh
                                        var bestDistSq = Float.MAX_VALUE
                                        currentRegions.forEachIndexed { idx, r ->
                                            if (nx in (r.x - r.w / 2f - padX)..(r.x + r.w / 2f + padX) &&
                                                ny in (r.y - r.h / 2f - padY)..(r.y + r.h / 2f + padY)
                                            ) {
                                                val dx = nx - r.x
                                                val dy = ny - r.y
                                                val dSq = dx * dx + dy * dy
                                                if (dSq < bestDistSq) {
                                                    bestDistSq = dSq
                                                    bestTarget = SelectedFaceTarget.Region(idx)
                                                }
                                            }
                                        }
                                        currentSuggestions.forEach { s ->
                                            if (nx in (s.x - s.w / 2f - padX)..(s.x + s.w / 2f + padX) &&
                                                ny in (s.y - s.h / 2f - padY)..(s.y + s.h / 2f + padY)
                                            ) {
                                                val dx = nx - s.x
                                                val dy = ny - s.y
                                                val dSq = dx * dx + dy * dy
                                                if (dSq < bestDistSq) {
                                                    bestDistSq = dSq
                                                    bestTarget = SelectedFaceTarget.Suggestion(s.id)
                                                }
                                            }
                                        }
                                    }
                                    bestTarget?.let { currentOnSelectFace(it) }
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
                            AsyncImage(
                                model = request,
                                contentDescription = mediaName,
                                contentScale = ContentScale.Fit,
                                onSuccess = { state ->
                                    val sz = state.painter.intrinsicSize
                                    if (sz.width > 0f && sz.height > 0f) intrinsicSize = sz
                                },
                                modifier = Modifier.fillMaxSize()
                            )

                            if (showFaceBoxes && fitMetrics != null) {
                                val dw = fitMetrics[0]
                                val dh = fitMetrics[1]
                                val ox = fitMetrics[2]
                                val oy = fitMetrics[3]
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val dash = dashEffect
                                    val padH = 6.dp.toPx()
                                    val padV = 2.dp.toPx()
                                    val pillRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx())
                                    regions.forEachIndexed { idx, r ->
                                        if (!r.x.isFinite() || !r.y.isFinite() || !r.w.isFinite() || !r.h.isFinite()) {
                                            return@forEachIndexed
                                        }
                                        val selected = selectedFace is SelectedFaceTarget.Region && selectedFace.index == idx
                                        val color = if (r.unsaved) XmpUnsavedGreenColor else primaryColor
                                        val bw = r.w.coerceIn(0.001f, 1f) * dw
                                        val bh = r.h.coerceIn(0.001f, 1f) * dh
                                        drawRect(
                                            color = color,
                                            topLeft = Offset(ox + (r.x - r.w / 2f) * dw, oy + (r.y - r.h / 2f) * dh),
                                            size = Size(bw, bh),
                                            style = Stroke(width = (if (selected) 3.5.dp else 2.2.dp).toPx())
                                        )
                                        val measured = measuredRegionLabels.getOrNull(idx)
                                        if (measured != null) {
                                            val pillW = measured.size.width + padH * 2f
                                            val pillH = measured.size.height + padV * 2f
                                            val pillX = (ox + r.x * dw - pillW / 2f)
                                                .coerceIn(ox, (ox + dw - pillW).coerceAtLeast(ox))
                                            val pillY = (oy + (r.y + r.h / 2f) * dh + 3.dp.toPx())
                                                .coerceIn(oy, (oy + dh - pillH).coerceAtLeast(oy))
                                            val pillTextColor = if (r.unsaved) {
                                                Color.White
                                            } else {
                                                val bgLum = color.luminance()
                                                val fgLum = onPrimaryColor.luminance()
                                                if (abs(bgLum - fgLum) >= 0.25f) {
                                                    onPrimaryColor
                                                } else if (bgLum > 0.45f) {
                                                    Color.Black
                                                } else {
                                                    Color.White
                                                }
                                            }
                                            drawRoundRect(
                                                color = color,
                                                topLeft = Offset(pillX, pillY),
                                                size = Size(pillW, pillH),
                                                cornerRadius = pillRadius
                                            )
                                            drawText(
                                                textLayoutResult = measured,
                                                color = pillTextColor,
                                                topLeft = Offset(pillX + padH, pillY + padV)
                                            )
                                        }
                                    }
                                    suggestions.forEach { s ->
                                        if (!s.x.isFinite() || !s.y.isFinite() || !s.w.isFinite() || !s.h.isFinite()) {
                                            return@forEach
                                        }
                                        val selected = selectedFace is SelectedFaceTarget.Suggestion && selectedFace.id == s.id
                                        val color = if (!s.suggestedName.isNullOrBlank()) XmpSuggestionAmberColor else Color.White.copy(alpha = 0.85f)
                                        val bw = s.w.coerceIn(0.001f, 1f) * dw
                                        val bh = s.h.coerceIn(0.001f, 1f) * dh
                                        drawRect(
                                            color = color,
                                            topLeft = Offset(ox + (s.x - s.w / 2f) * dw, oy + (s.y - s.h / 2f) * dh),
                                            size = Size(bw, bh),
                                            style = Stroke(width = (if (selected) 3.5.dp else 2.2.dp).toPx(), pathEffect = dash)
                                        )
                                        val measured = measuredSuggestionLabels[s.id]
                                        if (measured != null) {
                                            val pillW = measured.size.width + padH * 2f
                                            val pillH = measured.size.height + padV * 2f
                                            val pillX = (ox + s.x * dw - pillW / 2f)
                                                .coerceIn(ox, (ox + dw - pillW).coerceAtLeast(ox))
                                            val pillY = (oy + (s.y + s.h / 2f) * dh + 3.dp.toPx())
                                                .coerceIn(oy, (oy + dh - pillH).coerceAtLeast(oy))
                                            drawRoundRect(
                                                color = XmpSuggestionAmberColor,
                                                topLeft = Offset(pillX, pillY),
                                                size = Size(pillW, pillH),
                                                cornerRadius = pillRadius
                                            )
                                            drawText(
                                                textLayoutResult = measured,
                                                color = Color.Black,
                                                topLeft = Offset(pillX + padH, pillY + padV)
                                            )
                                        }
                                    }
                                    if (selectedFace is SelectedFaceTarget.Draft) {
                                        drawRect(
                                            color = XmpUnsavedGreenColor,
                                            topLeft = Offset(
                                                ox + (selectedFace.x - selectedFace.w / 2f) * dw,
                                                oy + (selectedFace.y - selectedFace.h / 2f) * dh
                                            ),
                                            size = Size(selectedFace.w * dw, selectedFace.h * dh),
                                            style = Stroke(width = 3.dp.toPx(), pathEffect = dash)
                                        )
                                    }
                                    if (adjustableBox != null) {
                                        val leftPx = ox + (adjustableBox.x - adjustableBox.w / 2f) * dw
                                        val rightPx = ox + (adjustableBox.x + adjustableBox.w / 2f) * dw
                                        val topPx = oy + (adjustableBox.y - adjustableBox.h / 2f) * dh
                                        val bottomPx = oy + (adjustableBox.y + adjustableBox.h / 2f) * dh
                                        val handleRadius = (6.dp.toPx() / zoomScale.coerceAtLeast(1f))
                                        val ringWidth = (2.dp.toPx() / zoomScale.coerceAtLeast(1f))
                                        listOf(
                                            Offset(leftPx, topPx),
                                            Offset(rightPx, topPx),
                                            Offset(leftPx, bottomPx),
                                            Offset(rightPx, bottomPx)
                                        ).forEach { center ->
                                            drawCircle(color = Color.White, radius = handleRadius + ringWidth, center = center)
                                            drawCircle(color = XmpUnsavedGreenColor, radius = handleRadius, center = center)
                                        }
                                    }
                                }
                            }
                        }

                        // Live drag rectangle while drawing new face
                        val drawStart = dragStartPx
                        val drawCurrent = dragCurrentPx
                        if (isAddFaceMode && drawStart != null && drawCurrent != null) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val s = dragStartPx ?: drawStart
                                val e = dragCurrentPx ?: drawCurrent
                                val left = min(s.x, e.x)
                                val top = min(s.y, e.y)
                                val w = abs(e.x - s.x)
                                val h = abs(e.y - s.y)
                                drawRect(
                                    color = XmpUnsavedGreenColor.copy(alpha = 0.18f),
                                    topLeft = Offset(left, top),
                                    size = Size(w, h)
                                )
                                drawRect(
                                    color = XmpUnsavedGreenColor,
                                    topLeft = Offset(left, top),
                                    size = Size(w, h),
                                    style = Stroke(width = 2.5.dp.toPx())
                                )
                            }
                        }
                    }
                    }

                    // Zoom controls overlay (sibling above gesture surface so taps never contend with drag/tap detectors)
                    if (!isVideo) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.68f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(8.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { onZoomChange(zoomScale - 0.5f) },
                                    enabled = zoomScale > 1f,
                                    modifier = Modifier.testTag("xmp_zoom_out_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Remove,
                                        contentDescription = stringResource(R.string.xmp_zoom_out_cd),
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Text(
                                    text = "${(zoomScale * 100).roundToInt()}%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clickable { onZoomChange(1f) }
                                        .padding(horizontal = 4.dp)
                                        .testTag("xmp_zoom_reset_button")
                                )
                                IconButton(
                                    onClick = { onZoomChange(zoomScale + 0.5f) },
                                    enabled = zoomScale < 4f,
                                    modifier = Modifier.testTag("xmp_zoom_in_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = stringResource(R.string.xmp_zoom_in_cd),
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (isAddFaceMode) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f),
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.xmp_faces_add_hint),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))

                // Filename strip directly under photo
                Text(
                    text = mediaName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 9.dp)
                )

                // Faces toolbar + person pills (only for photos)
                if (!isVideo && (facesEnabled || regions.isNotEmpty() || suggestions.isNotEmpty())) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val summaryText = buildString {
                            if (regions.isEmpty() && suggestions.isEmpty()) {
                                append(stringResource(R.string.xmp_faces_none))
                            } else {
                                if (regions.isNotEmpty()) {
                                    append(stringResource(R.string.xmp_faces_summary_confirmed, regions.size))
                                }
                                if (suggestions.isNotEmpty()) {
                                    if (isNotEmpty()) append(" · ")
                                    append(stringResource(R.string.xmp_faces_summary_suggestions, suggestions.size))
                                }
                            }
                        }
                        Text(
                            text = summaryText,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("xmp_faces_toolbar_row"),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            XmpCompactToolbarButton(
                                text = stringResource(
                                    if (showFaceBoxes) R.string.xmp_faces_hide_boxes else R.string.xmp_faces_show_boxes
                                ),
                                selected = !showFaceBoxes,
                                onClick = onToggleBoxes,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("xmp_faces_toggle_boxes_button")
                            )
                            XmpCompactToolbarButton(
                                text = stringResource(
                                    if (isAddFaceMode) R.string.xmp_faces_add_active else R.string.xmp_faces_add
                                ),
                                selected = isAddFaceMode,
                                onClick = onToggleAddFace,
                                modifier = Modifier
                                    .weight(0.82f)
                                    .testTag("xmp_faces_add_button")
                            )
                            if (facesEnabled) {
                                XmpCompactToolbarButton(
                                    text = stringResource(
                                        if (isRescanning) R.string.xmp_faces_rescanning else R.string.xmp_faces_rescan
                                    ),
                                    selected = false,
                                    enabled = !isRescanning,
                                    onClick = onRescanFaces,
                                    modifier = Modifier
                                        .weight(1.25f)
                                        .testTag("xmp_faces_rescan_button")
                                )
                            }
                        }

                        if (!faceProblem.isNullOrBlank()) {
                            Text(
                                text = faceProblem,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }

                        if (regions.isNotEmpty() || suggestions.isNotEmpty()) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                regions.forEachIndexed { idx, r ->
                                    val isSelected = selectedFace is SelectedFaceTarget.Region && selectedFace.index == idx
                                    XmpFacePersonPill(
                                        label = r.name.ifBlank { "?" },
                                        selected = isSelected,
                                        isSuggestion = false,
                                        isUnsaved = r.unsaved,
                                        onClick = { onSelectFace(SelectedFaceTarget.Region(idx)) },
                                        modifier = Modifier.testTag("xmp_face_pill_region_$idx")
                                    )
                                }
                                suggestions.forEach { s ->
                                    val isSelected = selectedFace is SelectedFaceTarget.Suggestion && selectedFace.id == s.id
                                    val label = if (!s.suggestedName.isNullOrBlank()) {
                                        "${s.suggestedName} · ${(s.confidence * 100).roundToInt()}%"
                                    } else {
                                        "?"
                                    }
                                    XmpFacePersonPill(
                                        label = label,
                                        selected = isSelected,
                                        isSuggestion = true,
                                        onClick = { onSelectFace(SelectedFaceTarget.Suggestion(s.id)) },
                                        modifier = Modifier.testTag("xmp_face_pill_suggestion_${s.id}")
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Selected Face Editor Card (when a face box or pill is tapped)
            if (selectedFace != null) {
                val activeRegion = (selectedFace as? SelectedFaceTarget.Region)?.let { regions.getOrNull(it.index) }
                val activeSuggestion = (selectedFace as? SelectedFaceTarget.Suggestion)?.let { t ->
                    suggestions.firstOrNull { it.id == t.id }
                }
                val statusLabel = when (selectedFace) {
                    is SelectedFaceTarget.Region -> stringResource(
                        if (activeRegion?.unsaved == true) R.string.xmp_face_status_unsaved
                        else R.string.xmp_face_status_confirmed
                    )
                    is SelectedFaceTarget.Suggestion -> if (!activeSuggestion?.suggestedName.isNullOrBlank()) {
                        stringResource(
                            R.string.xmp_face_status_suggestion,
                            ((activeSuggestion?.confidence ?: 0f) * 100).roundToInt()
                        )
                    } else {
                        stringResource(R.string.xmp_face_status_unknown)
                    }
                    is SelectedFaceTarget.Draft -> stringResource(R.string.xmp_face_status_new)
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("xmp_face_editor_card")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = statusLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            TextButton(onClick = onCloseFaceEditor) {
                                Text(stringResource(R.string.xmp_face_done))
                            }
                        }

                        if (adjustableBox != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.testTag("xmp_face_adjust_hint")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.OpenWith,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = stringResource(R.string.xmp_face_adjust_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        // Quick confirm candidate buttons for suggestions
                        if (activeSuggestion != null) {
                            val quickNames = buildList {
                                activeSuggestion.suggestedName?.let { add(it) }
                                activeSuggestion.candidates.forEach { c ->
                                    if (none { it.equals(c.name, ignoreCase = true) }) add(c.name)
                                }
                            }.take(3)
                            if (quickNames.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    quickNames.forEach { name ->
                                        Button(
                                            onClick = { onApplyFaceName(name) },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = ActionAcceptGreen,
                                                contentColor = ActionOnAcceptGreen
                                            )
                                        ) {
                                            Text(stringResource(R.string.xmp_face_confirm_name, name), maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }

                        val newPersonTemplate = stringResource(R.string.xmp_face_new_person)
                        val personOptions = remember(facePersonInput, knownPeople) {
                            buildPersonAutocompleteOptions(
                                query = facePersonInput,
                                people = knownPeople,
                                createNewLabel = { String.format(newPersonTemplate, it) }
                            )
                        }
                        XmpAutocompleteField(
                            query = facePersonInput,
                            onQueryChange = onFacePersonInputChange,
                            options = personOptions,
                            onSelect = { onApplyFaceName(it.value) },
                            placeholder = stringResource(R.string.xmp_face_person_placeholder),
                            inputTestTag = "xmp_face_person_input",
                            onSubmitRaw = { onApplyFaceName(facePersonInput) }
                        )

                        val rejectColor = actionRejectColor()
                        val rejectBorder = actionRejectBorderColor()
                        val rejectContainer = actionRejectContainerColor()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onApplyFaceName(facePersonInput) },
                                enabled = facePersonInput.isNotBlank(),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ActionAcceptGreen,
                                    contentColor = ActionOnAcceptGreen
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("xmp_face_apply_button")
                            ) {
                                Text(stringResource(R.string.xmp_face_apply), maxLines = 1)
                            }
                            if (selectedFace !is SelectedFaceTarget.Draft) {
                                OutlinedButton(
                                    onClick = onRemoveOrDismissSelectedFace,
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = rejectContainer,
                                        contentColor = rejectColor
                                    ),
                                    border = BorderStroke(1.dp, rejectBorder),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(
                                        stringResource(
                                            if (selectedFace is SelectedFaceTarget.Suggestion) R.string.xmp_face_dismiss
                                            else R.string.xmp_face_remove
                                        ),
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
    }
}

@Composable
private fun XmpCompactToolbarButton(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = if (selected) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            },
            border = BorderStroke(
                width = 1.dp,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                }
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.padding(horizontal = 6.dp)
            ) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = when {
                        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                        selected -> MaterialTheme.colorScheme.onPrimaryContainer
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun XmpFacePersonPill(
    label: String,
    selected: Boolean,
    isSuggestion: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isUnsaved: Boolean = false
) {
    val containerColor = when {
        selected && isSuggestion -> XmpSuggestionAmberColor.copy(alpha = 0.25f)
        isUnsaved && selected -> XmpUnsavedGreenColor.copy(alpha = 0.26f)
        isUnsaved -> XmpUnsavedGreenColor.copy(alpha = 0.16f)
        selected -> MaterialTheme.colorScheme.primaryContainer
        isSuggestion -> XmpSuggestionAmberColor.copy(alpha = 0.14f)
        else -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
    }
    val borderColor = when {
        isSuggestion -> XmpSuggestionAmberColor
        isUnsaved -> XmpUnsavedGreenColor
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
    }
    val textColor = when {
        isSuggestion -> MaterialTheme.colorScheme.onSurface
        isUnsaved -> MaterialTheme.colorScheme.onSurface
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(999.dp))
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = containerColor,
            border = BorderStroke(1.dp, borderColor),
            modifier = Modifier.height(30.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.padding(horizontal = 12.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = textColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private val XmpVideoSpeedSteps = listOf(1f, 2f, 4f)

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun XmpMutedVideoPreview(
    videoUrl: String,
    cookies: String,
    httpClient: OkHttpClient,
    thumbnailRequest: ImageRequest,
    mediaName: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var speedIndex by remember(videoUrl) { mutableIntStateOf(0) }
    val playbackSpeed = XmpVideoSpeedSteps[speedIndex]
    val speedLabel = remember(playbackSpeed) {
        "${playbackSpeed.toInt()}x"
    }
    var hasFirstFrame by remember(videoUrl) { mutableStateOf(false) }
    var hasError by remember(videoUrl) { mutableStateOf(false) }

    val exoPlayer = remember(videoUrl, cookies, httpClient) {
        runCatching {
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    /* minBufferMs = */ 5_000,
                    /* maxBufferMs = */ 20_000,
                    /* bufferForPlaybackMs = */ 500,
                    /* bufferForPlaybackAfterRebufferMs = */ 1_500
                )
                .setPrioritizeTimeOverSizeThresholds(true)
                .setBackBuffer(5_000, true)
                .build()

            val videoCallFactory = httpClient.newBuilder()
                .cache(null)
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()

            val dataSourceFactory = OkHttpDataSource.Factory(videoCallFactory).apply {
                if (cookies.isNotEmpty()) {
                    setDefaultRequestProperties(mapOf("Cookie" to cookies))
                }
            }

            val mediaSource = ProgressiveMediaSource.Factory(dataSourceFactory)
                .setContinueLoadingCheckIntervalBytes(256 * 1024)
                .createMediaSource(MediaItem.fromUri(videoUrl))

            ExoPlayer.Builder(context)
                .setLoadControl(loadControl)
                .build()
                .apply {
                    volume = 0f
                    repeatMode = Player.REPEAT_MODE_ALL
                    // Disable audio decoding so muted 2x/4x preview stays smooth without audio focus contention
                    trackSelectionParameters = trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                        .build()
                    playbackParameters = PlaybackParameters(XmpVideoSpeedSteps[0])
                    setMediaSource(mediaSource)
                    prepare()
                    playWhenReady = true
                }
        }.onFailure { err ->
            Log.e("XmpVideoPreview", "Failed to initialize video preview for $mediaName", err)
        }.getOrNull()
    }
    val showErrorFallback = hasError || exoPlayer == null

    LaunchedEffect(exoPlayer, playbackSpeed) {
        exoPlayer?.playbackParameters = PlaybackParameters(playbackSpeed)
    }

    DisposableEffect(exoPlayer, lifecycleOwner) {
        val player = exoPlayer
        if (player == null) {
            return@DisposableEffect onDispose {}
        }
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                hasFirstFrame = true
                hasError = false
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying && !hasError) {
                    hasFirstFrame = true
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.e("XmpVideoPreview", "Video preview error for $mediaName: ${error.errorCodeName}", error)
                hasError = true
            }
        }
        player.addListener(listener)

        val lifecycleObserver = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> player.pause()
                Lifecycle.Event.ON_START -> {
                    if (!hasError) {
                        player.playWhenReady = true
                        player.play()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            player.removeListener(listener)
            player.stop()
            player.release()
        }
    }

    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center
    ) {
        if (exoPlayer != null && !hasError) {
            AndroidView(
                factory = { ctx ->
                    val view = LayoutInflater.from(ctx)
                        .inflate(R.layout.xmp_video_player_view, null, false) as PlayerView
                    view.apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                        setBackgroundColor(android.graphics.Color.BLACK)
                        player = exoPlayer
                    }
                },
                update = { view ->
                    if (view.player !== exoPlayer) {
                        view.player = exoPlayer
                    }
                },
                onRelease = { view ->
                    view.player = null
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        if (!hasFirstFrame || showErrorFallback) {
            AsyncImage(
                model = thumbnailRequest,
                contentDescription = mediaName,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        }

        val speedCd = stringResource(R.string.xmp_video_speed_cd, speedLabel)
        Surface(
            color = Color.Black.copy(alpha = 0.68f),
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.VolumeOff,
                    contentDescription = stringResource(R.string.xmp_video_muted_cd),
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) {
                            speedIndex = (speedIndex + 1) % XmpVideoSpeedSteps.size
                        }
                        .semantics { contentDescription = speedCd }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("xmp_video_speed_button")
                ) {
                    Text(
                        text = speedLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                }
            }
        }
    }
}
