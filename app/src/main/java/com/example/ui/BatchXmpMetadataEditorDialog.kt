package com.example.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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

/**
 * Batch XMP Metadata Editor for multi-selected media items.
 * Shows a horizontal thumbnail strip of all selected items and applies addTags, removeTags,
 * and optional rating changes via `POST /xmp/batch` (automatically chunked by server maxBatchSize).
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
    val cookies = remember { viewModel.getCookiesHeader() }
    val lastFivePref by viewModel.xmpEditorLastFiveTags.collectAsState()

    var selectedItems by remember(initialMedia) { mutableStateOf(initialMedia.distinctBy { viewModel.getXmpRelativePath(it) }) }
    var taxonomy by remember { mutableStateOf(XmpTaxonomy()) }
    var delimiter by remember { mutableStateOf(viewModel.getXmpDelimiter()) }

    var addTags by remember { mutableStateOf<List<String>>(emptyList()) }
    var removeTags by remember { mutableStateOf<List<String>>(emptyList()) }
    var addTagInput by remember { mutableStateOf("") }
    var removeTagInput by remember { mutableStateOf("") }

    var ratingMode by remember { mutableStateOf(BatchRatingMode.KEEP) }
    var batchRating by remember { mutableStateOf(3) }

    var isSaving by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val existingTagsAcrossSelection = remember(selectedItems) {
        selectedItems
            .flatMap { it.metadata?.keywords.orEmpty() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
            .sortedBy { it.lowercase() }
    }

    val lastFive = remember(lastFivePref, taxonomy.lastFive) {
        XmpEditorHelper.mergeLastFive(lastFivePref, taxonomy.lastFive)
    }

    val hasActionableChanges = addTags.isNotEmpty() || removeTags.isNotEmpty() || ratingMode != BatchRatingMode.KEEP

    LaunchedEffect(Unit) {
        viewModel.loadXmpTaxonomy().onSuccess { tax ->
            taxonomy = tax
            delimiter = tax.delimiter
        }
    }

    fun addToAddTags(raw: String) {
        val norm = XmpEditorHelper.normalizeTag(raw, delimiter)
        if (norm.isEmpty()) return
        if (!addTags.any { it.equals(norm, ignoreCase = true) }) {
            addTags = addTags + norm
        }
        removeTags = removeTags.filterNot { it.equals(norm, ignoreCase = true) }
        addTagInput = ""
        errorMessage = null
    }

    fun addToRemoveTags(raw: String) {
        val norm = XmpEditorHelper.normalizeTag(raw, delimiter)
        if (norm.isEmpty()) return
        if (!removeTags.any { it.equals(norm, ignoreCase = true) }) {
            removeTags = removeTags + norm
        }
        addTags = addTags.filterNot { it.equals(norm, ignoreCase = true) }
        removeTagInput = ""
        errorMessage = null
    }

    fun performBatchSave() {
        if (isSaving) return
        if (!hasActionableChanges) {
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
                addTags = addTags,
                removeTags = removeTags,
                newlyAdded = addTags,
                rating = ratingParam
            )
            isSaving = false
            result.onSuccess { res ->
                val summary = if (res.failed > 0) {
                    context.getString(R.string.xmp_batch_saved_with_errors, res.saved, res.failed)
                } else {
                    context.getString(R.string.xmp_batch_saved_summary, res.saved, relativePaths.size)
                }
                Toast.makeText(context, summary, Toast.LENGTH_SHORT).show()
                onSaved()
                onDismiss()
            }.onFailure { err ->
                errorMessage = err.localizedMessage ?: err.message ?: "Batch save failed"
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !isSaving,
            dismissOnClickOutside = false
        )
    ) {
        BackHandler(enabled = !isSaving) { onDismiss() }

        Surface(
            modifier = Modifier
                .fillMaxSize()
                .testTag("batch_xmp_metadata_editor_dialog"),
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
            ) {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = stringResource(R.string.batch_edit_metadata),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = stringResource(R.string.xmp_batch_selected_count, selectedItems.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = { if (!isSaving) onDismiss() },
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
                    )
                )

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    // Thumbnails strip of all selected items
                    Column {
                        Text(
                            text = stringResource(R.string.xmp_batch_selected_count, selectedItems.size),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("batch_xmp_thumbnail_strip")
                        ) {
                            items(
                                items = selectedItems,
                                key = { viewModel.getXmpRelativePath(it) }
                            ) { media ->
                                val thumbUrl = remember(media.id, media.parentPath, media.name) {
                                    viewModel.getThumbnailUrl(media)
                                }
                                val req = rememberAuthenticatedImageRequest(
                                    url = thumbUrl,
                                    cookies = cookies,
                                    cacheKey = "thumb_${media.id}_${media.name}"
                                )
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier
                                        .width(96.dp)
                                        .testTag("batch_xmp_thumb_${media.name}")
                                ) {
                                    Column {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(84.dp)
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
                                                        selectedItems = selectedItems.filterNot {
                                                            viewModel.getXmpRelativePath(it) == targetPath
                                                        }
                                                    },
                                                    modifier = Modifier.align(Alignment.TopEnd)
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
                                        Text(
                                            text = media.name,
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    // Batch rating section
                    Column {
                        Text(
                            text = stringResource(R.string.xmp_rating_label),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = ratingMode == BatchRatingMode.KEEP,
                                onClick = { ratingMode = BatchRatingMode.KEEP },
                                label = { Text(stringResource(R.string.xmp_rating_keep_existing)) }
                            )
                            FilterChip(
                                selected = ratingMode == BatchRatingMode.SET,
                                onClick = {
                                    ratingMode = BatchRatingMode.SET
                                    if (batchRating !in 1..5) batchRating = 3
                                },
                                label = { Text(stringResource(R.string.xmp_rating_set)) }
                            )
                            FilterChip(
                                selected = ratingMode == BatchRatingMode.CLEAR,
                                onClick = { ratingMode = BatchRatingMode.CLEAR },
                                label = { Text(stringResource(R.string.xmp_rating_clear_all)) }
                            )
                        }
                        if (ratingMode == BatchRatingMode.SET) {
                            Spacer(modifier = Modifier.height(6.dp))
                            XmpStarRatingRow(
                                rating = batchRating,
                                onRatingChange = { next ->
                                    if (next == 0) {
                                        ratingMode = BatchRatingMode.CLEAR
                                    } else {
                                        batchRating = next
                                    }
                                },
                                isModified = true,
                                enabled = !isSaving,
                                showClearButton = false
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    // Add Tags section
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.xmp_add_tags_section, addTags.size),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        XmpTagPillsFlow(
                            tags = addTags,
                            delimiter = delimiter,
                            onRemove = { tag -> addTags = addTags.filterNot { it.equals(tag, ignoreCase = true) } },
                            newlyAddedTags = addTags.toSet()
                        )
                        val createNewTemplate = stringResource(R.string.xmp_create_new_tag)
                        val addOptions = remember(addTagInput, taxonomy.allTags, addTags, delimiter) {
                            buildTagAutocompleteOptions(
                                query = addTagInput,
                                allTags = taxonomy.allTags,
                                folderTags = emptyList(),
                                excludeTags = addTags,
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
                        XmpLastFiveSection(
                            lastFiveTags = lastFive,
                            activeTags = addTags,
                            delimiter = delimiter,
                            onToggleTag = { tag ->
                                if (addTags.any { it.equals(tag, ignoreCase = true) }) {
                                    addTags = addTags.filterNot { it.equals(tag, ignoreCase = true) }
                                } else {
                                    addToAddTags(tag)
                                }
                            }
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    // Remove Tags section
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.xmp_remove_tags_section, removeTags.size),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        XmpTagPillsFlow(
                            tags = removeTags,
                            delimiter = delimiter,
                            onRemove = { tag -> removeTags = removeTags.filterNot { it.equals(tag, ignoreCase = true) } },
                            isRemovalList = true
                        )

                        if (existingTagsAcrossSelection.isNotEmpty()) {
                            Text(
                                text = stringResource(R.string.xmp_existing_tags_hint),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                existingTagsAcrossSelection.forEach { tag ->
                                    val marked = removeTags.any { it.equals(tag, ignoreCase = true) }
                                    FilterChip(
                                        selected = marked,
                                        onClick = {
                                            if (marked) {
                                                removeTags = removeTags.filterNot { it.equals(tag, ignoreCase = true) }
                                            } else {
                                                addToRemoveTags(tag)
                                            }
                                        },
                                        label = {
                                            Text(
                                                XmpEditorHelper.getTagLeaf(tag, delimiter),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.Remove,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    )
                                }
                            }
                        }

                        val removeOptions = remember(removeTagInput, taxonomy.allTags, existingTagsAcrossSelection, removeTags, delimiter) {
                            buildTagAutocompleteOptions(
                                query = removeTagInput,
                                allTags = (existingTagsAcrossSelection + taxonomy.allTags).distinct(),
                                folderTags = emptyList(),
                                excludeTags = removeTags,
                                counts = taxonomy.counts,
                                delimiter = delimiter,
                                createNewLabel = { it }
                            ).filterNot { it.isCreateNew }
                        }
                        XmpAutocompleteField(
                            query = removeTagInput,
                            onQueryChange = { removeTagInput = it },
                            options = removeOptions,
                            onSelect = { addToRemoveTags(it.value) },
                            placeholder = stringResource(R.string.xmp_remove_tag_placeholder),
                            inputTestTag = "batch_xmp_remove_tag_input",
                            enabled = !isSaving,
                            onSubmitRaw = { addToRemoveTags(removeTagInput) }
                        )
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
                                onClick = { onDismiss() },
                                enabled = !isSaving
                            ) {
                                Text(stringResource(R.string.cancel))
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = { performBatchSave() },
                                enabled = !isSaving && selectedItems.isNotEmpty() && hasActionableChanges,
                                modifier = Modifier.testTag("batch_xmp_save_button")
                            ) {
                                Text(stringResource(R.string.xmp_save_all_button, selectedItems.size))
                            }
                        }
                    }
                }
            }
        }
    }
}
