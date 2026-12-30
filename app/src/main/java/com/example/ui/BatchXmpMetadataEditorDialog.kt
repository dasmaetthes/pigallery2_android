package com.example.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.ApiMedia
import com.example.data.XmpEditorHelper
import com.example.data.XmpTaxonomy
import kotlinx.coroutines.launch

private enum class BatchRatingMode {
    KEEP,
    SET,
    CLEAR
}

private data class BatchTagEntry(
    val tag: String,
    val presentCount: Int,
    val totalCount: Int,
    val isPartial: Boolean,
    val isNewlyAdded: Boolean
)

private data class BatchPersonEntry(
    val name: String,
    val presentCount: Int,
    val totalCount: Int,
    val isPartial: Boolean,
    val isAddedAsTag: Boolean
)

/**
 * Batch XMP Metadata Editor for multi-selected media items.
 * Shares the same clean layout as the single XMP Metadata Editor:
 * - Selected images thumbnail strip card at top
 * - 0–5 star rating row (keep / set / clear)
 * - Unified Assigned Tags flow where common tags appear as solid primary pills and
 *   partial tags (present on some, not all images) appear with a distinct color & dashed border
 * - Add tag autocomplete + Last 5 quick-toggle tags
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun BatchXmpMetadataEditorDialog(
    initialMedia: List<ApiMedia>,
    viewModel: GalleryViewModel,
    onDismiss: () -> Unit,
    onSaved: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lastFivePref by viewModel.xmpEditorLastFiveTags.collectAsState()
    val mediaReloadVersions by viewModel.mediaReloadVersions.collectAsState()

    val initialMediaKey = remember(initialMedia) {
        initialMedia.map { viewModel.getXmpRelativePath(it) }
    }
    var selectedItems by remember(initialMediaKey) {
        mutableStateOf(initialMedia.distinctBy { viewModel.getXmpRelativePath(it) })
    }
    var taxonomy by remember { mutableStateOf(XmpTaxonomy()) }
    var delimiter by remember { mutableStateOf(viewModel.getXmpDelimiter()) }

    var addTags by remember { mutableStateOf<List<String>>(emptyList()) }
    var removeTags by remember { mutableStateOf<List<String>>(emptyList()) }
    var addTagInput by remember { mutableStateOf("") }

    var ratingMode by remember { mutableStateOf(BatchRatingMode.KEEP) }
    var batchRating by remember { mutableStateOf(0) }

    var isSaving by remember { mutableStateOf(false) }
    var showUnsavedDialog by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val cookies = remember(isSaving) { viewModel.getCookiesHeader() }

    val tagCounts = remember(selectedItems) {
        val counts = linkedMapOf<String, Pair<String, Int>>()
        selectedItems.forEach { item ->
            item.metadata?.keywords.orEmpty()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinctBy { it.lowercase() }
                .forEach { rawTag ->
                    val key = rawTag.lowercase()
                    val prev = counts[key]
                    if (prev == null) {
                        counts[key] = rawTag to 1
                    } else {
                        counts[key] = prev.first to (prev.second + 1)
                    }
                }
        }
        counts
    }

    val totalSelected = selectedItems.size
    val removedLower = remember(removeTags) { removeTags.map { it.lowercase() }.toSet() }
    val addedLower = remember(addTags) { addTags.map { it.lowercase() }.toSet() }

    val batchTagEntries = remember(tagCounts, addTags, removeTags, totalSelected) {
        val entries = mutableListOf<BatchTagEntry>()
        val seen = mutableSetOf<String>()
        tagCounts.forEach { (key, pair) ->
            if (removedLower.contains(key)) return@forEach
            seen.add(key)
            val (displayTag, count) = pair
            val addedAll = addedLower.contains(key)
            val partial = !addedAll && totalSelected > 1 && count < totalSelected
            entries.add(
                BatchTagEntry(
                    tag = displayTag,
                    presentCount = if (addedAll) totalSelected else count,
                    totalCount = totalSelected,
                    isPartial = partial,
                    isNewlyAdded = addedAll
                )
            )
        }
        addTags.forEach { tag ->
            val key = tag.lowercase()
            if (!seen.contains(key) && !removedLower.contains(key)) {
                seen.add(key)
                entries.add(
                    BatchTagEntry(
                        tag = tag,
                        presentCount = totalSelected,
                        totalCount = totalSelected,
                        isPartial = false,
                        isNewlyAdded = true
                    )
                )
            }
        }
        entries.sortedWith(compareBy<BatchTagEntry> { it.isPartial }.thenBy { it.tag.lowercase() })
    }

    val commonActiveTags = remember(batchTagEntries) {
        batchTagEntries.filterNot { it.isPartial }.map { it.tag }
    }

    val personCounts = remember(selectedItems) {
        val counts = linkedMapOf<String, Pair<String, Int>>()
        selectedItems.forEach { item ->
            item.metadata?.faces.orEmpty()
                .mapNotNull { it.name?.trim()?.takeIf { n -> n.isNotEmpty() } }
                .distinctBy { it.lowercase() }
                .forEach { personName ->
                    val key = personName.lowercase()
                    val prev = counts[key]
                    if (prev == null) {
                        counts[key] = personName to 1
                    } else {
                        counts[key] = prev.first to (prev.second + 1)
                    }
                }
        }
        counts
    }

    val batchPersonEntries = remember(personCounts, totalSelected, addedLower, tagCounts, removedLower) {
        personCounts.map { (key, pair) ->
            val (displayName, count) = pair
            val isPartial = totalSelected > 1 && count < totalSelected
            val isAddedAsTag = !removedLower.contains(key) &&
                (addedLower.contains(key) || (totalSelected > 0 && (tagCounts[key]?.second ?: 0) >= totalSelected))
            BatchPersonEntry(
                name = displayName,
                presentCount = count,
                totalCount = totalSelected,
                isPartial = isPartial,
                isAddedAsTag = isAddedAsTag
            )
        }.sortedWith(compareBy<BatchPersonEntry> { it.isPartial }.thenBy { it.name.lowercase() })
    }

    val lastFive = remember(lastFivePref, taxonomy.lastFive) {
        XmpEditorHelper.mergeLastFive(lastFivePref, taxonomy.lastFive)
    }

    val hasActionableChanges = addTags.isNotEmpty() || removeTags.isNotEmpty() || ratingMode != BatchRatingMode.KEEP || addTagInput.isNotBlank()

    LaunchedEffect(Unit) {
        viewModel.loadXmpTaxonomy().onSuccess { tax ->
            taxonomy = tax
            delimiter = tax.delimiter
        }
    }

    fun addToAddTags(raw: String) {
        val norm = XmpEditorHelper.normalizeTag(raw, delimiter)
        if (norm.isEmpty()) return
        removeTags = removeTags.filterNot { it.equals(norm, ignoreCase = true) }
        val origCount = tagCounts[norm.lowercase()]?.second ?: 0
        if (origCount < selectedItems.size && !addTags.any { it.equals(norm, ignoreCase = true) }) {
            addTags = addTags + norm
        }
        addTagInput = ""
        errorMessage = null
    }

    fun removeTagEverywhere(raw: String) {
        val norm = XmpEditorHelper.normalizeTag(raw, delimiter)
        if (norm.isEmpty()) return
        addTags = addTags.filterNot { it.equals(norm, ignoreCase = true) }
        val origCount = tagCounts[norm.lowercase()]?.second ?: 0
        if (origCount > 0 && !removeTags.any { it.equals(norm, ignoreCase = true) }) {
            removeTags = removeTags + norm
        }
        errorMessage = null
    }

    fun restoreRemovedTag(raw: String) {
        removeTags = removeTags.filterNot { it.equals(raw, ignoreCase = true) }
        errorMessage = null
    }

    fun performBatchSave() {
        if (isSaving) return
        var effectiveAddTags = addTags
        var effectiveRemoveTags = removeTags
        val pendingAdd = XmpEditorHelper.normalizeTag(addTagInput, delimiter)
        if (pendingAdd.isNotEmpty()) {
            effectiveRemoveTags = effectiveRemoveTags.filterNot { it.equals(pendingAdd, ignoreCase = true) }
            val origCount = tagCounts[pendingAdd.lowercase()]?.second ?: 0
            if (origCount < selectedItems.size && !effectiveAddTags.any { it.equals(pendingAdd, ignoreCase = true) }) {
                effectiveAddTags = effectiveAddTags + pendingAdd
            }
            addTags = effectiveAddTags
            removeTags = effectiveRemoveTags
            addTagInput = ""
        }
        val effectiveHasChanges = effectiveAddTags.isNotEmpty() || effectiveRemoveTags.isNotEmpty() || ratingMode != BatchRatingMode.KEEP
        if (!effectiveHasChanges) {
            errorMessage = context.getString(R.string.xmp_batch_empty_changes)
            return
        }
        if (selectedItems.isEmpty()) {
            onDismiss()
            return
        }
        isSaving = true
        errorMessage = null
        val relativePaths = selectedItems.map { viewModel.getXmpRelativePath(it) }
        val ratingParam: Int? = when (ratingMode) {
            BatchRatingMode.KEEP -> null
            BatchRatingMode.SET -> batchRating.coerceIn(1, 5)
            BatchRatingMode.CLEAR -> 0
        }
        scope.launch {
            val result = viewModel.saveBatchXmpMetadata(
                items = relativePaths,
                addTags = effectiveAddTags,
                removeTags = effectiveRemoveTags,
                newlyAdded = effectiveAddTags,
                rating = ratingParam
            )
            isSaving = false
            result.onSuccess { res ->
                val summary = if (res.failed > 0) {
                    context.getString(R.string.xmp_batch_saved_with_errors, res.saved, res.failed)
                } else {
                    context.getString(R.string.xmp_batch_saved_summary, res.saved, relativePaths.size)
                }
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    Toast.makeText(context, summary, Toast.LENGTH_SHORT).show()
                }
                onSaved()
                onDismiss()
            }.onFailure { err ->
                errorMessage = err.localizedMessage ?: err.message ?: "Batch save failed"
            }
        }
    }

    fun requestClose() {
        if (isSaving) return
        if (hasActionableChanges) {
            showUnsavedDialog = true
        } else {
            onDismiss()
        }
    }

    FullScreenModalDialog(
        onDismissRequest = { requestClose() },
        dismissOnBackPress = false
    ) {
        BackHandler(enabled = !isSaving) {
            if (showUnsavedDialog) {
                showUnsavedDialog = false
            } else {
                requestClose()
            }
        }

        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .testTag("batch_xmp_metadata_editor_dialog"),
            containerColor = MaterialTheme.colorScheme.surface,
            contentWindowInsets = WindowInsets(0),
            topBar = {
                Column {
                    TopAppBar(
                        title = {
                            Text(
                                text = stringResource(R.string.batch_edit_metadata),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        navigationIcon = {
                            IconButton(
                                onClick = { requestClose() },
                                modifier = Modifier.testTag("batch_xmp_close_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.cancel)
                                )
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
                        if (!errorMessage.isNullOrBlank()) {
                            Text(
                                text = errorMessage ?: "",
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
                                onClick = { performBatchSave() },
                                enabled = !isSaving && selectedItems.isNotEmpty() && hasActionableChanges,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.testTag("batch_xmp_save_button")
                            ) {
                                Text(stringResource(R.string.xmp_save_all_button, selectedItems.size))
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                val isWide = maxWidth >= 680.dp

                val selectionCard: @Composable (Modifier) -> Unit = { mod ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
                        modifier = mod.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("batch_xmp_thumbnail_strip")
                            ) {
                                items(
                                    items = selectedItems,
                                    key = { viewModel.getXmpRelativePath(it) }
                                ) { media ->
                                    val relPath = remember(media) { viewModel.getXmpRelativePath(media) }
                                    val reloadVer = mediaReloadVersions[relPath] ?: 0L
                                    val thumbUrl = remember(media.id, media.parentPath, media.name) {
                                        viewModel.getThumbnailUrl(media)
                                    }
                                    val req = rememberAuthenticatedImageRequest(
                                        url = thumbUrl,
                                        cookies = cookies,
                                        cacheKey = "thumb_${media.id}_${media.name}",
                                        reloadVersion = reloadVer
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                        modifier = Modifier
                                            .size(84.dp)
                                            .testTag("batch_xmp_thumb_${media.name}")
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                        ) {
                                            AsyncImage(
                                                model = req,
                                                contentDescription = media.name,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                            if (media.isVideo) {
                                                Box(
                                                    modifier = Modifier
                                                        .align(Alignment.BottomStart)
                                                        .padding(4.dp)
                                                        .clip(CircleShape)
                                                        .background(Color.Black.copy(alpha = 0.65f))
                                                        .padding(3.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.PlayArrow,
                                                        contentDescription = null,
                                                        tint = Color.White,
                                                        modifier = Modifier.size(12.dp)
                                                    )
                                                }
                                            }
                                            if (selectedItems.size > 1 && !isSaving) {
                                                IconButton(
                                                    onClick = {
                                                        val targetPath = viewModel.getXmpRelativePath(media)
                                                        val remaining = selectedItems.filterNot {
                                                            viewModel.getXmpRelativePath(it) == targetPath
                                                        }
                                                        selectedItems = remaining
                                                        val remainingSize = remaining.size
                                                        val remainingCounts = HashMap<String, Int>()
                                                        remaining.forEach { remItem ->
                                                            remItem.metadata?.keywords.orEmpty()
                                                                .map { it.trim() }
                                                                .filter { it.isNotEmpty() }
                                                                .distinctBy { it.lowercase() }
                                                                .forEach { t ->
                                                                    val key = t.lowercase()
                                                                    remainingCounts[key] = (remainingCounts[key] ?: 0) + 1
                                                                }
                                                        }
                                                        addTags = addTags.filter { tag ->
                                                            (remainingCounts[tag.lowercase()] ?: 0) < remainingSize
                                                        }
                                                        removeTags = removeTags.filter { tag ->
                                                            (remainingCounts[tag.lowercase()] ?: 0) > 0
                                                        }
                                                    },
                                                    modifier = Modifier
                                                        .align(Alignment.TopEnd)
                                                        .testTag("batch_xmp_remove_${media.name}")
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(22.dp)
                                                            .clip(CircleShape)
                                                            .background(Color.Black.copy(alpha = 0.68f)),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.Close,
                                                            contentDescription = stringResource(
                                                                R.string.xmp_batch_remove_item_cd,
                                                                media.name
                                                            ),
                                                            tint = Color.White,
                                                            modifier = Modifier.size(14.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                            Text(
                                text = stringResource(R.string.xmp_batch_selected_count, selectedItems.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }
                }

                val editPane: @Composable (Modifier) -> Unit = { mod ->
                    Column(
                        modifier = mod,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        // Rating section (matching single editor boxed 5-star row)
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.xmp_rating_label),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                when (ratingMode) {
                                    BatchRatingMode.KEEP -> {
                                        Text(
                                            text = stringResource(R.string.xmp_rating_keep_existing),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    BatchRatingMode.SET, BatchRatingMode.CLEAR -> {
                                        TextButton(
                                            onClick = {
                                                ratingMode = BatchRatingMode.KEEP
                                                batchRating = 0
                                            },
                                            enabled = !isSaving,
                                            modifier = Modifier.testTag("batch_xmp_rating_keep_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Restore,
                                                contentDescription = null,
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = stringResource(R.string.xmp_rating_keep_existing),
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            XmpStarRatingRow(
                                rating = if (ratingMode == BatchRatingMode.SET) batchRating else 0,
                                onRatingChange = { next ->
                                    if (next == 0) {
                                        ratingMode = BatchRatingMode.CLEAR
                                        batchRating = 0
                                    } else {
                                        ratingMode = BatchRatingMode.SET
                                        batchRating = next
                                    }
                                },
                                isModified = ratingMode != BatchRatingMode.KEEP,
                                enabled = !isSaving,
                                showClearButton = ratingMode != BatchRatingMode.CLEAR,
                                forceShowClearButton = ratingMode == BatchRatingMode.KEEP
                            )
                        }

                        // Tagged persons section (from face metadata; partial persons can be added as a normal tag to all)
                        if (batchPersonEntries.isNotEmpty()) {
                            Column {
                                Text(
                                    text = stringResource(R.string.xmp_batch_tagged_persons_count, batchPersonEntries.size),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                BatchPersonPillsFlow(
                                    entries = batchPersonEntries,
                                    enabled = !isSaving,
                                    onAddPersonAsTag = { addToAddTags(it) }
                                )
                                if (batchPersonEntries.any { it.isPartial && !it.isAddedAsTag }) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = stringResource(R.string.xmp_batch_partial_person_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.testTag("batch_xmp_partial_person_hint")
                                    )
                                }
                            }
                        }

                        // Unified Assigned tags section (solid blue = all images, dashed amber = partial images)
                        Column {
                            Text(
                                text = stringResource(R.string.xmp_assigned_tags_count, batchTagEntries.size),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            BatchTagPillsFlow(
                                entries = batchTagEntries,
                                delimiter = delimiter,
                                onApplyPartialToAll = { addToAddTags(it) },
                                onRemoveTag = { removeTagEverywhere(it) },
                                emptyText = stringResource(R.string.xmp_no_tags_yet)
                            )
                            if (batchTagEntries.any { it.isPartial }) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = stringResource(R.string.xmp_batch_partial_tag_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("batch_xmp_partial_hint")
                                )
                            }
                            if (removeTags.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = stringResource(R.string.xmp_batch_will_remove_label, removeTags.size),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.error
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                XmpTagPillsFlow(
                                    tags = removeTags,
                                    delimiter = delimiter,
                                    onRemove = { restoreRemovedTag(it) },
                                    isRemovalList = true
                                )
                            }
                        }

                        // Add tag autocomplete (matching single editor)
                        Column {
                            Text(
                                text = stringResource(R.string.xmp_add_tag_label),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            val createNewTemplate = stringResource(R.string.xmp_create_new_tag)
                            val addOptions = remember(addTagInput, taxonomy.allTags, commonActiveTags, delimiter) {
                                buildTagAutocompleteOptions(
                                    query = addTagInput,
                                    allTags = taxonomy.allTags,
                                    folderTags = emptyList(),
                                    excludeTags = commonActiveTags,
                                    counts = taxonomy.counts,
                                    delimiter = delimiter,
                                    createNewLabel = { String.format(createNewTemplate, it) }
                                )
                            }
                            XmpAutocompleteField(
                                query = addTagInput,
                                onQueryChange = { addTagInput = it },
                                options = addOptions,
                                onSelect = { addToAddTags(it.value) },
                                placeholder = stringResource(R.string.xmp_add_tag_placeholder),
                                inputTestTag = "batch_xmp_add_tag_input",
                                enabled = !isSaving,
                                onSubmitRaw = { addToAddTags(addTagInput) }
                            )
                        }

                        // Last 5 quick-toggle tags (matching single editor)
                        XmpLastFiveSection(
                            lastFiveTags = lastFive,
                            activeTags = commonActiveTags,
                            delimiter = delimiter,
                            onToggleTag = { tag ->
                                if (commonActiveTags.any { it.equals(tag, ignoreCase = true) }) {
                                    removeTagEverywhere(tag)
                                } else {
                                    addToAddTags(tag)
                                }
                            }
                        )
                    }
                }

                val compactScrollState = rememberScrollState()
                val wideSelectionScrollState = rememberScrollState()
                val wideEditScrollState = rememberScrollState()
                if (isWide) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        selectionCard(
                            Modifier
                                .weight(1f)
                                .verticalScroll(wideSelectionScrollState)
                        )
                        editPane(
                            Modifier
                                .weight(1.1f)
                                .fillMaxHeight()
                                .verticalScroll(wideEditScrollState)
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(compactScrollState)
                            .testTag("batch_xmp_scroll_container")
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        selectionCard(Modifier.fillMaxWidth())
                        editPane(Modifier.fillMaxWidth())
                    }
                }
            }
        }

        if (showUnsavedDialog) {
            AlertDialog(
                onDismissRequest = { showUnsavedDialog = false },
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
                        onClick = { showUnsavedDialog = false },
                        modifier = Modifier.testTag("xmp_unsaved_cancel_button")
                    ) {
                        Text(stringResource(R.string.cancel))
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showUnsavedDialog = false
                            onDismiss()
                        },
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
private fun BatchTagPillsFlow(
    entries: List<BatchTagEntry>,
    delimiter: String,
    onApplyPartialToAll: (String) -> Unit,
    onRemoveTag: (String) -> Unit,
    emptyText: String? = null
) {
    if (entries.isEmpty()) {
        if (!emptyText.isNullOrBlank()) {
            Text(
                text = emptyText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        entries.forEach { entry ->
            val leaf = XmpEditorHelper.getTagLeaf(entry.tag, delimiter)
            val fullHierarchy = XmpEditorHelper.formatTagHierarchy(entry.tag, delimiter)
            val baseLabel = if (fullHierarchy != leaf) fullHierarchy else leaf

            if (!entry.isPartial) {
                val containerColor = if (entry.isNewlyAdded) {
                    MaterialTheme.colorScheme.tertiaryContainer
                } else {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
                }
                val contentColor = if (entry.isNewlyAdded) {
                    MaterialTheme.colorScheme.onTertiaryContainer
                } else {
                    MaterialTheme.colorScheme.onPrimaryContainer
                }
                InputChip(
                    selected = entry.isNewlyAdded,
                    onClick = { onRemoveTag(entry.tag) },
                    shape = RoundedCornerShape(999.dp),
                    label = {
                        Text(
                            text = baseLabel,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    trailingIcon = {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.xmp_batch_remove_tag_cd, baseLabel),
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                    colors = InputChipDefaults.inputChipColors(
                        containerColor = containerColor,
                        selectedContainerColor = containerColor,
                        labelColor = contentColor,
                        selectedLabelColor = contentColor,
                        trailingIconColor = contentColor,
                        selectedTrailingIconColor = contentColor
                    ),
                    modifier = Modifier.testTag("batch_tag_common_${leaf}")
                )
            } else {
                // Partial tag (present in some selected images, not all): distinct amber color + dotted/dashed border
                val borderColor = XmpSuggestionAmberColor
                val fillColor = XmpSuggestionAmberColor.copy(alpha = 0.14f)
                val partialDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f) }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 36.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(fillColor)
                        .drawBehind {
                            val strokePx = 1.5.dp.toPx()
                            val inset = strokePx / 2f
                            val r = (size.height / 2f)
                            drawRoundRect(
                                color = borderColor,
                                topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                                size = androidx.compose.ui.geometry.Size(
                                    (size.width - strokePx).coerceAtLeast(0f),
                                    (size.height - strokePx).coerceAtLeast(0f)
                                ),
                                cornerRadius = CornerRadius(r, r),
                                style = Stroke(
                                    width = strokePx,
                                    pathEffect = partialDashEffect
                                )
                            )
                        }
                        .testTag("batch_tag_partial_container_${leaf}")
                ) {
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable(
                                role = Role.Button,
                                onClickLabel = stringResource(R.string.xmp_batch_apply_to_all_cd, baseLabel),
                                onClick = { onApplyPartialToAll(entry.tag) }
                            )
                            .padding(start = 12.dp, end = 4.dp)
                            .testTag("batch_tag_partial_${leaf}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "$baseLabel (${entry.presentCount}/${entry.totalCount})",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable(
                                role = Role.Button,
                                onClick = { onRemoveTag(entry.tag) }
                            )
                            .padding(start = 2.dp, end = 10.dp)
                            .testTag("batch_tag_partial_remove_${leaf}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.xmp_batch_remove_tag_cd, baseLabel),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BatchPersonPillsFlow(
    entries: List<BatchPersonEntry>,
    enabled: Boolean,
    onAddPersonAsTag: (String) -> Unit
) {
    val partialDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f) }
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("batch_xmp_tagged_persons_flow"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        entries.forEach { entry ->
            if (!entry.isPartial) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f)),
                    modifier = Modifier.testTag("batch_person_common_${entry.name}")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Person,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = entry.name,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else if (entry.isAddedAsTag) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.5f)),
                    modifier = Modifier.testTag("batch_person_added_${entry.name}")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "${entry.name} (${entry.presentCount}/${entry.totalCount})",
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else {
                val borderColor = XmpSuggestionAmberColor
                val fillColor = XmpSuggestionAmberColor.copy(alpha = 0.14f)
                val addCd = stringResource(R.string.xmp_batch_add_person_as_tag_cd, entry.name)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .defaultMinSize(minHeight = 36.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(fillColor)
                        .drawBehind {
                            val strokePx = 1.5.dp.toPx()
                            val inset = strokePx / 2f
                            val r = size.height / 2f
                            drawRoundRect(
                                color = borderColor,
                                topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                                size = androidx.compose.ui.geometry.Size(
                                    (size.width - strokePx).coerceAtLeast(0f),
                                    (size.height - strokePx).coerceAtLeast(0f)
                                ),
                                cornerRadius = CornerRadius(r, r),
                                style = Stroke(
                                    width = strokePx,
                                    pathEffect = partialDashEffect
                                )
                            )
                        }
                        .clickable(
                            enabled = enabled,
                            role = Role.Button,
                            onClickLabel = addCd,
                            onClick = { onAddPersonAsTag(entry.name) }
                        )
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                        .testTag("batch_person_partial_${entry.name}")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Person,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "${entry.name} (${entry.presentCount}/${entry.totalCount})",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

