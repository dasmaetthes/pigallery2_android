package com.example.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.R
import com.example.data.*
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private sealed class SelectedFaceTarget {
    data class Region(val index: Int) : SelectedFaceTarget()
    data class Suggestion(val id: String) : SelectedFaceTarget()
    data class Draft(val x: Float, val y: Float, val w: Float, val h: Float) : SelectedFaceTarget()
}

/**
 * Full-featured XMP Metadata Editor modal matching PiGallery2XMPEditor (`xmp-tag-editor.js`):
 * - Photo preview with zoom controls and interactive MWG-RS face boxes (confirmed / suggestion / add face / rescan)
 * - 0–5 star rating
 * - Assigned tags, hierarchical tag autocomplete, Last 5 quick-toggle tags
 * - Unsaved changes guard & Save progress indicator
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun XmpMetadataEditorDialog(
    media: ApiMedia,
    viewModel: GalleryViewModel,
    onDismiss: () -> Unit,
    onSaved: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cookies = remember { viewModel.getCookiesHeader() }
    val relativePath = remember(media) { viewModel.getXmpRelativePath(media) }
    val isVideo = media.isVideo
    val lastFivePref by viewModel.xmpEditorLastFiveTags.collectAsState()
    val faceRecCapEnabled by viewModel.isXmpEditorFaceRecognitionEnabled.collectAsState()

    var isLoading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var showUnsavedGuard by remember { mutableStateOf(false) }

    var delimiter by remember { mutableStateOf(viewModel.getXmpDelimiter()) }
    var conflictStatus by remember { mutableStateOf<String?>(null) }
    var folderTags by remember { mutableStateOf<List<String>>(emptyList()) }
    var taxonomy by remember { mutableStateOf(XmpTaxonomy()) }
    var knownPeople by remember { mutableStateOf<List<XmpKnownPerson>>(emptyList()) }

    // Initial snapshot for dirty tracking
    var initialTags by remember { mutableStateOf<List<String>>(emptyList()) }
    var initialRating by remember { mutableStateOf(0) }
    var initialRegions by remember { mutableStateOf<List<XmpFaceRegion>>(emptyList()) }

    // Editable state
    var currentTags by remember { mutableStateOf<List<String>>(emptyList()) }
    var newlyAddedTags by remember { mutableStateOf<Set<String>>(emptySet()) }
    var rating by remember { mutableStateOf(0) }
    var tagInput by remember { mutableStateOf("") }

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

    val hasFaceChanges = remember(regions, initialRegions, dismissedSuggestionIds) {
        regions != initialRegions || dismissedSuggestionIds.isNotEmpty()
    }
    val hasChanges = remember(currentTags, initialTags, rating, initialRating, hasFaceChanges) {
        currentTags != initialTags || rating != initialRating || hasFaceChanges
    }

    val lastFive = remember(lastFivePref, taxonomy.lastFive) {
        XmpEditorHelper.mergeLastFive(lastFivePref, taxonomy.lastFive)
    }

    LaunchedEffect(relativePath) {
        isLoading = true
        loadError = null
        val photoResult = viewModel.loadXmpPhotoMetadata(relativePath)
        photoResult.onSuccess { meta ->
            delimiter = meta.delimiter
            conflictStatus = meta.conflictStatus
            folderTags = meta.folderTags
            initialTags = meta.tags
            currentTags = meta.tags
            initialRating = meta.rating
            rating = meta.rating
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

        launch {
            viewModel.loadXmpTaxonomy().onSuccess { taxonomy = it }
        }
        launch {
            viewModel.loadXmpKnownPeople().onSuccess { knownPeople = it }
        }
    }

    fun requestClose() {
        if (isSaving) return
        if (hasChanges) {
            showUnsavedGuard = true
        } else {
            onDismiss()
        }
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
        isSaving = true
        saveError = null
        scope.launch {
            val result = viewModel.saveXmpPhotoMetadata(
                relativePath = relativePath,
                tags = currentTags,
                newlyAdded = newlyAddedTags.toList(),
                rating = rating,
                faces = if (hasFaceChanges) regions.map { it.copy(unsaved = false) } else null,
                dismissFaceIds = dismissedSuggestionIds.toList().takeIf { it.isNotEmpty() }
            )
            isSaving = false
            result.onSuccess {
                Toast.makeText(context, context.getString(R.string.xmp_saved_success), Toast.LENGTH_SHORT).show()
                onSaved()
                onDismiss()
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
                    val updated = regions.toMutableList()
                    updated[target.index] = updated[target.index].copy(name = cleanName, unsaved = true)
                    regions = updated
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
                    selectedFace = SelectedFaceTarget.Region(regions.lastIndex)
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
                selectedFace = SelectedFaceTarget.Region(regions.lastIndex)
            }
            null -> Unit
        }
        facePersonInput = cleanName
    }

    Dialog(
        onDismissRequest = { requestClose() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false
        )
    ) {
        BackHandler { requestClose() }

        Surface(
            modifier = Modifier
                .fillMaxSize()
                .testTag("xmp_metadata_editor_dialog"),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
            ) {
                // Header
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = stringResource(R.string.edit_metadata),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = media.name,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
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
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    )
                )

                // Unsaved guard banner
                if (showUnsavedGuard) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("xmp_unsaved_guard_banner")
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Text(
                                text = stringResource(R.string.xmp_unsaved_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.xmp_unsaved_message),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                OutlinedButton(
                                    onClick = { showUnsavedGuard = false },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(stringResource(R.string.xmp_keep_editing), maxLines = 1)
                                }
                                Button(
                                    onClick = { onDismiss() },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error,
                                        contentColor = MaterialTheme.colorScheme.onError
                                    ),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(stringResource(R.string.xmp_discard_close), maxLines = 1)
                                }
                            }
                        }
                    }
                }

                // Body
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
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }

                        else -> {
                            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                                val isWide = maxWidth >= 680.dp && !isVideo
                                val previewUrl = remember(relativePath, isVideo) {
                                    val xmpUrl = viewModel.getXmpPreviewUrl(relativePath, minSize = 1280)
                                    xmpUrl.ifBlank { viewModel.getThumbnailUrl(media) }
                                }
                                val previewPane: @Composable (Modifier) -> Unit = { mod ->
                                    XmpPhotoPreviewPane(
                                        previewUrl = previewUrl,
                                        cookies = cookies,
                                        mediaName = media.name,
                                        isVideo = isVideo,
                                        zoomScale = zoomScale,
                                        panOffset = panOffset,
                                        onZoomChange = { newZoom ->
                                            zoomScale = newZoom.coerceIn(1f, 4f)
                                            if (zoomScale <= 1.01f) panOffset = Offset.Zero
                                        },
                                        onPanChange = { delta ->
                                            if (zoomScale > 1f) {
                                                panOffset = Offset(panOffset.x + delta.x, panOffset.y + delta.y)
                                            }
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
                                                zoomScale = 1f
                                                panOffset = Offset.Zero
                                            }
                                        },
                                        onRescanFaces = {
                                            if (!isRescanningFaces) {
                                                isRescanningFaces = true
                                                scope.launch {
                                                    viewModel.rescanXmpPhotoFaces(relativePath, regions)
                                                        .onSuccess { res ->
                                                            suggestions = res.suggestions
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
                                            selectedFace = null
                                            facePersonInput = ""
                                        },
                                        modifier = mod
                                    )
                                }

                                val editPane: @Composable (Modifier) -> Unit = { mod ->
                                    Column(
                                        modifier = mod,
                                        verticalArrangement = Arrangement.spacedBy(16.dp)
                                    ) {
                                        if (!conflictStatus.isNullOrBlank()) {
                                            Surface(
                                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                                                shape = RoundedCornerShape(12.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(12.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Warning,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.onErrorContainer,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Text(
                                                        text = stringResource(R.string.xmp_conflict_warning),
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onErrorContainer
                                                    )
                                                }
                                            }
                                        }

                                        // Rating section
                                        Column {
                                            Text(
                                                text = stringResource(R.string.xmp_rating_label),
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Spacer(modifier = Modifier.height(4.dp))
                                            XmpStarRatingRow(
                                                rating = rating,
                                                onRatingChange = { rating = it },
                                                isModified = rating != initialRating,
                                                enabled = !isSaving
                                            )
                                        }

                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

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
                                            .padding(16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                                    ) {
                                        previewPane(
                                            Modifier
                                                .weight(1.1f)
                                                .fillMaxHeight()
                                                .verticalScroll(rememberScrollState())
                                        )
                                        editPane(
                                            Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                                .verticalScroll(rememberScrollState())
                                        )
                                    }
                                } else {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .verticalScroll(rememberScrollState())
                                            .padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(16.dp)
                                    ) {
                                        if (!isVideo) {
                                            previewPane(Modifier.fillMaxWidth())
                                        }
                                        editPane(Modifier.fillMaxWidth())
                                    }
                                }
                            }
                        }
                    }
                }

                // Footer
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 2.dp
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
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
                                modifier = Modifier.testTag("xmp_editor_save_button")
                            ) {
                                Text(stringResource(R.string.xmp_save_button))
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun XmpPhotoPreviewPane(
    previewUrl: String,
    cookies: String,
    mediaName: String,
    isVideo: Boolean,
    zoomScale: Float,
    panOffset: Offset,
    onZoomChange: (Float) -> Unit,
    onPanChange: (Offset) -> Unit,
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
    var intrinsicSize by remember { mutableStateOf<Size?>(null) }
    var dragStartPx by remember { mutableStateOf<Offset?>(null) }
    var dragCurrentPx by remember { mutableStateOf<Offset?>(null) }
    var adjustMode by remember { mutableStateOf<String?>(null) }
    var adjustOriginBox by remember { mutableStateOf<XmpNormalizedFaceBox?>(null) }
    var adjustTotalDeltaPx by remember { mutableStateOf(Offset.Zero) }
    val request = rememberAuthenticatedImageRequest(url = previewUrl, cookies = cookies)
    val primaryColor = MaterialTheme.colorScheme.primary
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
    val currentOnPanChange by rememberUpdatedState(onPanChange)
    val currentOnDrawDraftFace by rememberUpdatedState(onDrawDraftFace)
    val currentOnAdjustSelectedFaceBox by rememberUpdatedState(onAdjustSelectedFaceBox)

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Photo viewport with zoom & interactive face boxes
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 220.dp, max = 340.dp)
        ) {
            val cw = containerSize.width.toFloat()
            val ch = containerSize.height.toFloat()
            val imgW = intrinsicSize?.width?.takeIf { it > 0f } ?: 0f
            val imgH = intrinsicSize?.height?.takeIf { it > 0f } ?: 0f
            val fitMetrics = remember(cw, ch, imgW, imgH) {
                if (cw > 0f && ch > 0f && imgW > 0f && imgH > 0f) {
                    val s = min(cw / imgW, ch / imgH)
                    val dw = imgW * s
                    val dh = imgH * s
                    floatArrayOf(dw, dh, (cw - dw) / 2f, (ch - dh) / 2f)
                } else null
            }

            val currentFitMetrics by rememberUpdatedState(fitMetrics)
            val currentCw by rememberUpdatedState(cw)
            val currentCh by rememberUpdatedState(ch)

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
                    .onSizeChanged { containerSize = it }
                    .pointerInput(Unit) {
                        val cornerHitPx = 26.dp.toPx()
                        val boxPadPx = 6.dp.toPx()
                        detectDragGestures(
                            onDragStart = { start ->
                                adjustMode = null
                                adjustOriginBox = null
                                adjustTotalDeltaPx = Offset.Zero
                                if (currentIsAddFaceMode) {
                                    dragStartPx = start
                                    dragCurrentPx = start
                                } else if (currentShowFaceBoxes && currentAdjustableBox != null && currentFitMetrics != null) {
                                    val fm = currentFitMetrics!!
                                    val box = currentAdjustableBox!!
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
                                        adjustMode = hitCorner
                                        adjustOriginBox = box
                                    } else {
                                        val pad = boxPadPx / z
                                        if (ux in (leftPx - pad)..(rightPx + pad) && uy in (topPx - pad)..(bottomPx + pad)) {
                                            adjustMode = "move"
                                            adjustOriginBox = box
                                        }
                                    }
                                }
                            },
                            onDrag = { change, dragAmount ->
                                val activeAdjustMode = adjustMode
                                val origin = adjustOriginBox
                                val fm = currentFitMetrics
                                if (currentIsAddFaceMode) {
                                    change.consume()
                                    dragCurrentPx = (dragCurrentPx ?: change.position) + dragAmount
                                } else if (activeAdjustMode != null && origin != null && fm != null) {
                                    change.consume()
                                    adjustTotalDeltaPx += dragAmount
                                    val z = currentZoomScale.coerceAtLeast(1f)
                                    val dxNorm = adjustTotalDeltaPx.x / (fm[0] * z)
                                    val dyNorm = adjustTotalDeltaPx.y / (fm[1] * z)
                                    val adjusted = XmpEditorHelper.adjustFaceBox(
                                        x = origin.x,
                                        y = origin.y,
                                        w = origin.w,
                                        h = origin.h,
                                        mode = activeAdjustMode,
                                        dxNorm = dxNorm,
                                        dyNorm = dyNorm
                                    )
                                    currentOnAdjustSelectedFaceBox(adjusted)
                                } else if (currentZoomScale > 1f) {
                                    change.consume()
                                    currentOnPanChange(dragAmount)
                                }
                            },
                            onDragEnd = {
                                val fm = currentFitMetrics
                                if (currentIsAddFaceMode && fm != null) {
                                    val s = dragStartPx
                                    val e = dragCurrentPx
                                    if (s != null && e != null) {
                                        val dw = fm[0]
                                        val dh = fm[1]
                                        val ox = fm[2]
                                        val oy = fm[3]
                                        val nx1 = ((s.x - ox) / dw).coerceIn(0f, 1f)
                                        val ny1 = ((s.y - oy) / dh).coerceIn(0f, 1f)
                                        val nx2 = ((e.x - ox) / dw).coerceIn(0f, 1f)
                                        val ny2 = ((e.y - oy) / dh).coerceIn(0f, 1f)
                                        val w = abs(nx2 - nx1)
                                        val h = abs(ny2 - ny1)
                                        if (w >= 0.025f && h >= 0.025f) {
                                            currentOnDrawDraftFace((nx1 + nx2) / 2f, (ny1 + ny2) / 2f, w, h)
                                        }
                                    }
                                }
                                dragStartPx = null
                                dragCurrentPx = null
                                adjustMode = null
                                adjustOriginBox = null
                                adjustTotalDeltaPx = Offset.Zero
                            },
                            onDragCancel = {
                                dragStartPx = null
                                dragCurrentPx = null
                                adjustMode = null
                                adjustOriginBox = null
                                adjustTotalDeltaPx = Offset.Zero
                            }
                        )
                    }
                    .pointerInput(showFaceBoxes, regions, suggestions, fitMetrics, zoomScale, panOffset, isAddFaceMode) {
                        detectTapGestures { tap ->
                            if (isAddFaceMode || !showFaceBoxes || fitMetrics == null) return@detectTapGestures
                            val dw = fitMetrics[0]
                            val dh = fitMetrics[1]
                            val ox = fitMetrics[2]
                            val oy = fitMetrics[3]
                            val cx = cw / 2f
                            val cy = ch / 2f
                            val unscaledX = ((tap.x - cx - panOffset.x) / zoomScale) + cx
                            val unscaledY = ((tap.y - cy - panOffset.y) / zoomScale) + cy
                            val nx = (unscaledX - ox) / dw
                            val ny = (unscaledY - oy) / dh
                            if (nx !in 0f..1f || ny !in 0f..1f) return@detectTapGestures

                            val hitRegionIdx = regions.indexOfFirst { r ->
                                nx in (r.x - r.w / 2f)..(r.x + r.w / 2f) &&
                                    ny in (r.y - r.h / 2f)..(r.y + r.h / 2f)
                            }
                            if (hitRegionIdx >= 0) {
                                onSelectFace(SelectedFaceTarget.Region(hitRegionIdx))
                                return@detectTapGestures
                            }
                            val hitSug = suggestions.firstOrNull { s ->
                                nx in (s.x - s.w / 2f)..(s.x + s.w / 2f) &&
                                    ny in (s.y - s.h / 2f)..(s.y + s.h / 2f)
                            }
                            if (hitSug != null) {
                                onSelectFace(SelectedFaceTarget.Suggestion(hitSug.id))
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
                            val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                            regions.forEachIndexed { idx, r ->
                                val selected = selectedFace is SelectedFaceTarget.Region && selectedFace.index == idx
                                val color = if (r.unsaved) XmpUnsavedGreenColor else primaryColor
                                val bw = r.w * dw
                                val bh = r.h * dh
                                drawRect(
                                    color = color,
                                    topLeft = Offset(ox + (r.x - r.w / 2f) * dw, oy + (r.y - r.h / 2f) * dh),
                                    size = Size(bw, bh),
                                    style = Stroke(width = (if (selected) 3.5.dp else 2.2.dp).toPx())
                                )
                            }
                            suggestions.forEach { s ->
                                val selected = selectedFace is SelectedFaceTarget.Suggestion && selectedFace.id == s.id
                                val color = if (!s.suggestedName.isNullOrBlank()) XmpSuggestionAmberColor else Color.White.copy(alpha = 0.85f)
                                val bw = s.w * dw
                                val bh = s.h * dh
                                drawRect(
                                    color = color,
                                    topLeft = Offset(ox + (s.x - s.w / 2f) * dw, oy + (s.y - s.h / 2f) * dh),
                                    size = Size(bw, bh),
                                    style = Stroke(width = (if (selected) 3.5.dp else 2.2.dp).toPx(), pathEffect = dash)
                                )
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
                            // Draw corner resize handles on the selected newly-drawn / unsaved face box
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
                if (isAddFaceMode && dragStartPx != null && dragCurrentPx != null) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val s = dragStartPx!!
                        val e = dragCurrentPx!!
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

                // Zoom controls overlay (bottom-end)
                if (!isVideo) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.62f),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { onZoomChange(zoomScale - 0.5f) },
                                enabled = zoomScale > 1f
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
                            )
                            IconButton(
                                onClick = { onZoomChange(zoomScale + 0.5f) },
                                enabled = zoomScale < 4f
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
        }

        // Face toolbar (only for photos)
        if (!isVideo && (facesEnabled || regions.isNotEmpty() || suggestions.isNotEmpty())) {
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
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = showFaceBoxes,
                    onClick = onToggleBoxes,
                    label = {
                        Text(
                            stringResource(
                                if (showFaceBoxes) R.string.xmp_faces_hide_boxes else R.string.xmp_faces_show_boxes
                            )
                        )
                    }
                )
                FilterChip(
                    selected = isAddFaceMode,
                    onClick = onToggleAddFace,
                    label = {
                        Text(
                            stringResource(
                                if (isAddFaceMode) R.string.xmp_faces_add_active else R.string.xmp_faces_add
                            )
                        )
                    }
                )
                if (facesEnabled) {
                    AssistChip(
                        onClick = onRescanFaces,
                        enabled = !isRescanning,
                        label = {
                            Text(
                                stringResource(
                                    if (isRescanning) R.string.xmp_faces_rescanning else R.string.xmp_faces_rescan
                                )
                            )
                        },
                        leadingIcon = {
                            if (isRescanning) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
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

            // Face selection chips for easy mobile access
            if (regions.isNotEmpty() || suggestions.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    regions.forEachIndexed { idx, r ->
                        val isSelected = selectedFace is SelectedFaceTarget.Region && selectedFace.index == idx
                        FilterChip(
                            selected = isSelected,
                            onClick = { onSelectFace(SelectedFaceTarget.Region(idx)) },
                            label = { Text(r.name.ifBlank { "?" }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Person,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                    }
                    suggestions.forEach { s ->
                        val isSelected = selectedFace is SelectedFaceTarget.Suggestion && selectedFace.id == s.id
                        val label = if (!s.suggestedName.isNullOrBlank()) {
                            "${s.suggestedName} · ${(s.confidence * 100).roundToInt()}%"
                        } else {
                            "?"
                        }
                        FilterChip(
                            selected = isSelected,
                            onClick = { onSelectFace(SelectedFaceTarget.Suggestion(s.id)) },
                            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Face,
                                    contentDescription = null,
                                    tint = XmpSuggestionAmberColor,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                    }
                }
            }

            // Selected Face Editor Card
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
                    modifier = Modifier.fillMaxWidth()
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
                                        FilledTonalButton(onClick = { onApplyFaceName(name) }) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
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

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onApplyFaceName(facePersonInput) },
                                enabled = facePersonInput.isNotBlank(),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.xmp_face_apply), maxLines = 1)
                            }
                            if (selectedFace !is SelectedFaceTarget.Draft) {
                                OutlinedButton(
                                    onClick = onRemoveOrDismissSelectedFace,
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = MaterialTheme.colorScheme.error
                                    ),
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
}
