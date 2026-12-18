package com.example.ui

import android.app.DatePickerDialog
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.automirrored.outlined.Subject
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import com.example.R
import com.example.util.rememberTvCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class VisualQueryRow(
    val openParen: String = "",       // "", "(", "((", etc.
    val attribute: String = "person", // "person", "keyword", "place", "caption", "file-name", "directory", "date", "rating", "person-count"
    val value: String = "",
    val closeParen: String = "",      // "", ")", "))", etc.
    val connector: String = "AND"     // "AND", "OR"
)

private data class QueryAttributeOption(
    val key: String,
    val labelRes: Int,
    val icon: ImageVector
)

private val QUERY_ATTRIBUTE_OPTIONS = listOf(
    QueryAttributeOption("person", R.string.attr_person, Icons.Outlined.Person),
    QueryAttributeOption("keyword", R.string.attr_keyword, Icons.AutoMirrored.Outlined.Label),
    QueryAttributeOption("place", R.string.attr_place, Icons.Outlined.LocationOn),
    QueryAttributeOption("caption", R.string.attr_caption, Icons.AutoMirrored.Outlined.Subject),
    QueryAttributeOption("file-name", R.string.attr_filename, Icons.AutoMirrored.Outlined.InsertDriveFile),
    QueryAttributeOption("directory", R.string.attr_directory, Icons.Outlined.Folder),
    QueryAttributeOption("date", R.string.attr_date, Icons.Outlined.DateRange),
    QueryAttributeOption("rating", R.string.attr_rating, Icons.Outlined.StarOutline),
    QueryAttributeOption("person-count", R.string.attr_person_count, Icons.Outlined.Groups)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdvancedQueryBuilderDialog(
    viewModel: GalleryViewModel,
    canManageAlbums: Boolean = false,
    onDismissRequest: () -> Unit,
    onSearchApplied: (String) -> Unit,
    onSaveAsAlbum: (String) -> Unit = {}
) {
    val tvCapabilities = rememberTvCapabilities()
    val effectiveCanManageAlbums = tvCapabilities.canManageAlbums(canManageAlbums)
    val coroutineScope = rememberCoroutineScope()

    val initialQuery by viewModel.searchQuery.collectAsState()
    var rows by remember(initialQuery) {
        mutableStateOf(
            if (initialQuery.isNotEmpty()) {
                tryParseQueryToRows(initialQuery)
            } else {
                listOf(VisualQueryRow())
            }
        )
    }

    var showGrouping by remember(initialQuery) {
        mutableStateOf(rows.any { it.openParen.isNotEmpty() || it.closeParen.isNotEmpty() })
    }

    val compiledQuery = remember(rows) {
        compileVisualQuery(rows)
    }

    val canReset = remember(rows) {
        rows.size > 1 || rows.any {
            it.value.isNotEmpty() || it.openParen.isNotEmpty() || it.closeParen.isNotEmpty()
        }
    }

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .widthIn(max = 600.dp)
                .fillMaxHeight(0.88f)
                .imePadding(),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 16.dp)
            ) {
                // Header: Title + optional ( ) Grouping Toggle + Close
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    Text(
                        text = stringResource(R.string.advanced_search),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    // Compact ( ) Grouping Toggle (48dp touch target)
                    IconButton(
                        onClick = { showGrouping = !showGrouping },
                        modifier = Modifier
                            .tvFocus(shape = CircleShape)
                            .testTag("query_builder_toggle_grouping")
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (showGrouping) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHighest
                            },
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (showGrouping) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                }
                            )
                        ) {
                            Text(
                                text = "( )",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (showGrouping) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismissRequest,
                        modifier = Modifier
                            .tvFocus(shape = CircleShape)
                            .testTag("query_builder_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.close)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                Spacer(modifier = Modifier.height(12.dp))

                // Scrollable filters list
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    val scrollState = rememberScrollState()
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(scrollState),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rows.forEachIndexed { index, row ->
                            QueryFilterCard(
                                index = index,
                                row = row,
                                canDelete = rows.size > 1,
                                showGrouping = showGrouping,
                                viewModel = viewModel,
                                onDelete = {
                                    rows = rows.toMutableList().apply { removeAt(index) }
                                },
                                onAttributeSelected = { key ->
                                    coroutineScope.launch {
                                        delay(100)
                                        rows = rows.toMutableList().apply {
                                            if (index in indices) {
                                                this[index] = this[index].copy(attribute = key, value = "")
                                            }
                                        }
                                    }
                                },
                                onValueChange = { newValue ->
                                    rows = rows.toMutableList().apply {
                                        if (index in indices) {
                                            this[index] = this[index].copy(value = newValue)
                                        }
                                    }
                                },
                                onOpenParenChange = { openParen ->
                                    rows = rows.toMutableList().apply {
                                        if (index in indices) {
                                            this[index] = this[index].copy(openParen = openParen)
                                        }
                                    }
                                },
                                onCloseParenChange = { closeParen ->
                                    rows = rows.toMutableList().apply {
                                        if (index in indices) {
                                            this[index] = this[index].copy(closeParen = closeParen)
                                        }
                                    }
                                }
                            )

                            // Clear visual AND / OR connector placed cleanly BETWEEN filter cards
                            if (index < rows.size - 1) {
                                QueryConnectorDivider(
                                    index = index,
                                    selectedConnector = row.connector,
                                    onConnectorSelected = { nextConnector ->
                                        rows = rows.toMutableList().apply {
                                            if (index in indices) {
                                                this[index] = this[index].copy(connector = nextConnector)
                                            }
                                        }
                                    }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(2.dp))

                        // Full-width Add Filter button — never wraps mid-word
                        FilledTonalButton(
                            onClick = {
                                rows = rows + VisualQueryRow(connector = "AND")
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .tvFocus(shape = RoundedCornerShape(14.dp))
                                .testTag("query_builder_add_filter_button"),
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.add_filter_attribute),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(modifier = Modifier.height(4.dp))
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                Spacer(modifier = Modifier.height(10.dp))

                // Compact Query Preview with integrated Reset button so nothing crowds the bottom action bar
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.query_preview),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )

                            TextButton(
                                onClick = {
                                    rows = listOf(VisualQueryRow())
                                    showGrouping = false
                                },
                                enabled = canReset,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .tvFocus(shape = RoundedCornerShape(10.dp))
                                    .testTag("query_builder_clear_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.RestartAlt,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.reset_filters),
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Text(
                            text = compiledQuery.ifEmpty { stringResource(R.string.empty_query) },
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = if (compiledQuery.isNotEmpty()) FontFamily.Monospace else FontFamily.Default,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            color = if (compiledQuery.isEmpty()) {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.padding(end = 6.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Spacious primary Action Bar — single-line labels with generous width on every screen size
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (effectiveCanManageAlbums && compiledQuery.isNotBlank()) {
                        FilledTonalIconButton(
                            onClick = { onSaveAsAlbum(compiledQuery) },
                            modifier = Modifier
                                .testTag("query_builder_save_album_button")
                                .tvFocus(shape = CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.Default.BookmarkAdd,
                                contentDescription = stringResource(R.string.save_search_as_album),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    Button(
                        onClick = {
                            onSearchApplied(compiledQuery)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .tvFocus(shape = RoundedCornerShape(14.dp))
                            .testTag("query_builder_search_button"),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.search),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QueryFilterCard(
    index: Int,
    row: VisualQueryRow,
    canDelete: Boolean,
    showGrouping: Boolean,
    viewModel: GalleryViewModel,
    onDelete: () -> Unit,
    onAttributeSelected: (String) -> Unit,
    onValueChange: (String) -> Unit,
    onOpenParenChange: (String) -> Unit,
    onCloseParenChange: (String) -> Unit
) {
    val selectedOption = remember(row.attribute) {
        QUERY_ATTRIBUTE_OPTIONS.firstOrNull { it.key == row.attribute } ?: QUERY_ATTRIBUTE_OPTIONS.first()
    }
    var attributeMenuExpanded by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("query_builder_filter_card_$index"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            // Card Header: Filter badge + optional Delete action
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                ) {
                    Text(
                        text = stringResource(R.string.filter_number, index + 1),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }

                if (canDelete) {
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier
                            .tvFocus(shape = CircleShape)
                            .testTag("query_builder_remove_filter_$index")
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = stringResource(R.string.remove_filter),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Full-width Attribute Selector — never wraps attribute labels across lines
            Box(modifier = Modifier.fillMaxWidth()) {
                Surface(
                    onClick = { attributeMenuExpanded = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp)
                        .tvFocus(shape = RoundedCornerShape(12.dp))
                        .testTag("query_builder_attribute_$index"),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (attributeMenuExpanded) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                        }
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = selectedOption.icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.attribute_label),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = stringResource(selectedOption.labelRes),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                DropdownMenu(
                    expanded = attributeMenuExpanded,
                    onDismissRequest = { attributeMenuExpanded = false }
                ) {
                    QUERY_ATTRIBUTE_OPTIONS.forEach { option ->
                        val isSelected = option.key == row.attribute
                        DropdownMenuItem(
                            leadingIcon = {
                                Icon(
                                    imageVector = option.icon,
                                    contentDescription = null,
                                    tint = if (isSelected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(20.dp)
                                )
                            },
                            text = {
                                Text(
                                    text = stringResource(option.labelRes),
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            trailingIcon = if (isSelected) {
                                {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            } else {
                                null
                            },
                            modifier = Modifier.tvFocus(shape = RoundedCornerShape(8.dp)),
                            onClick = {
                                attributeMenuExpanded = false
                                onAttributeSelected(option.key)
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Value Input field with Autocomplete/Suggestions & quick helpers
            FilterValueInputSection(
                viewModel = viewModel,
                row = row,
                onValueChange = onValueChange
            )

            // Optional Parentheses / Grouping controls on their own clean 2-column row
            AnimatedVisibility(
                visible = showGrouping || row.openParen.isNotEmpty() || row.closeParen.isNotEmpty(),
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ParenthesisSelector(
                        label = stringResource(R.string.open_parenthesis),
                        value = row.openParen,
                        options = listOf("", "(", "((", "((("),
                        testTag = "query_builder_open_paren_$index",
                        onSelected = onOpenParenChange,
                        modifier = Modifier.weight(1f)
                    )
                    ParenthesisSelector(
                        label = stringResource(R.string.close_parenthesis),
                        value = row.closeParen,
                        options = listOf("", ")", "))", ")))"),
                        testTag = "query_builder_close_paren_$index",
                        onSelected = onCloseParenChange,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ParenthesisSelector(
    label: String,
    value: String,
    options: List<String>,
    testTag: String,
    onSelected: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = modifier) {
        Surface(
            onClick = { expanded = true },
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .tvFocus(shape = RoundedCornerShape(10.dp))
                .testTag(testTag),
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(
                width = 1.dp,
                color = if (value.isNotEmpty()) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                }
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = value.ifEmpty { "–" },
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    color = if (value.isNotEmpty()) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    softWrap = false
                )
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = option.ifEmpty { "–" },
                            fontFamily = FontFamily.Monospace,
                            fontWeight = if (option == value) FontWeight.Bold else FontWeight.Normal
                        )
                    },
                    modifier = Modifier.tvFocus(shape = RoundedCornerShape(8.dp)),
                    onClick = {
                        expanded = false
                        onSelected(option)
                    }
                )
            }
        }
    }
}

@Composable
private fun QueryConnectorDivider(
    index: Int,
    selectedConnector: String,
    onConnectorSelected: (String) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
        )

        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        ) {
            Row(
                modifier = Modifier.padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ConnectorSegmentPill(
                    label = stringResource(R.string.connector_and),
                    selected = selectedConnector == "AND",
                    testTag = "query_builder_connector_and_$index",
                    onClick = { onConnectorSelected("AND") }
                )
                ConnectorSegmentPill(
                    label = stringResource(R.string.connector_or),
                    selected = selectedConnector == "OR",
                    testTag = "query_builder_connector_or_$index",
                    onClick = { onConnectorSelected("OR") }
                )
            }
        }

        HorizontalDivider(
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
        )
    }
}

@Composable
private fun ConnectorSegmentPill(
    label: String,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .defaultMinSize(minWidth = 68.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(50))
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    Color.Transparent
                }
            )
            .clickable(role = Role.RadioButton, onClick = onClick)
            .tvFocus(shape = RoundedCornerShape(50))
            .testTag(testTag)
            .padding(horizontal = 16.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            softWrap = false
        )
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun FilterValueInputSection(
    viewModel: GalleryViewModel,
    row: VisualQueryRow,
    onValueChange: (String) -> Unit
) {
    val context = LocalContext.current

    var textInput by remember { mutableStateOf(row.value) }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var displayedSuggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var isFetching by remember { mutableStateOf(false) }
    var suggestionsExpanded by remember { mutableStateOf(false) }
    var suppressNextAutocomplete by remember { mutableStateOf(false) }

    LaunchedEffect(row.value) {
        if (row.value != textInput) {
            textInput = row.value
        }
    }

    // On text change, fetch suggestions if applicable
    LaunchedEffect(textInput, row.attribute) {
        if (suppressNextAutocomplete) {
            suppressNextAutocomplete = false
            return@LaunchedEffect
        }
        if (textInput.isBlank() || row.attribute == "date" || row.attribute == "rating" || row.attribute == "person-count") {
            suggestions = emptyList()
            suggestionsExpanded = false
            return@LaunchedEffect
        }

        delay(120)
        isFetching = true
        val searchType = when (row.attribute) {
            "keyword", "tag" -> 104
            "person" -> 105
            "position", "place" -> 106
            "caption" -> 101
            "file-name", "filename" -> 103
            "directory", "folder" -> 102
            else -> 100
        }

        try {
            val cleaned = withContext(Dispatchers.IO) {
                val result = viewModel.api.getAutocompleteSuggestions(
                    serverUrl = viewModel.prefs.serverUrl,
                    text = textInput,
                    cookies = viewModel.prefs.cookies,
                    apiPrefix = viewModel.prefs.apiPrefix,
                    type = searchType
                )

                val prefixToStrip = when (row.attribute) {
                    "keyword", "tag" -> "keyword:"
                    "person" -> "person:"
                    "position", "place" -> "position:"
                    "caption" -> "caption:"
                    "file-name", "filename" -> "file-name:"
                    "directory", "folder" -> "directory:"
                    else -> ""
                }

                result.map {
                    if (it.startsWith(prefixToStrip, ignoreCase = true)) {
                        it.substring(prefixToStrip.length)
                    } else {
                        it
                    }
                }
            }
            suggestions = cleaned
            if (cleaned.isNotEmpty()) {
                displayedSuggestions = cleaned
                suggestionsExpanded = true
            } else {
                suggestionsExpanded = false
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            suggestions = emptyList()
            suggestionsExpanded = false
        } finally {
            isFetching = false
        }
    }

    val isTv = rememberTvCapabilities().isTvMode

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(modifier = Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = textInput,
                onValueChange = {
                    textInput = it
                    onValueChange(it)
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                label = {
                    Text(
                        text = stringResource(R.string.filter_value),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                placeholder = {
                    val placeholderText = when (row.attribute) {
                        "date" -> stringResource(R.string.placeholder_date)
                        "rating" -> stringResource(R.string.placeholder_rating)
                        "person-count" -> stringResource(R.string.placeholder_person_count)
                        else -> stringResource(R.string.placeholder_enter_value)
                    }
                    Text(
                        text = placeholderText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (row.attribute == "date") {
                            IconButton(
                                onClick = {
                                    val calendar = java.util.Calendar.getInstance()
                                    val datePickerDialog = DatePickerDialog(
                                        context,
                                        { _, year, month, dayOfMonth ->
                                            val monthStr = (month + 1).toString().padStart(2, '0')
                                            val dayStr = dayOfMonth.toString().padStart(2, '0')
                                            val selectedDate = "$year-$monthStr-$dayStr"
                                            textInput = selectedDate
                                            onValueChange(selectedDate)
                                        },
                                        calendar.get(java.util.Calendar.YEAR),
                                        calendar.get(java.util.Calendar.MONTH),
                                        calendar.get(java.util.Calendar.DAY_OF_MONTH)
                                    )
                                    datePickerDialog.show()
                                },
                                modifier = Modifier.tvFocus(shape = CircleShape)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DateRange,
                                    contentDescription = stringResource(R.string.pick_date)
                                )
                            }
                        }
                        if (textInput.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    textInput = ""
                                    onValueChange("")
                                },
                                modifier = Modifier.tvFocus(shape = CircleShape)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Clear,
                                    contentDescription = stringResource(R.string.clear)
                                )
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )

            // Autocomplete suggestions dropdown (for text attributes)
            if (!isTv) {
                DropdownMenu(
                    expanded = suggestionsExpanded && displayedSuggestions.isNotEmpty(),
                    onDismissRequest = { suggestionsExpanded = false },
                    properties = PopupProperties(focusable = false),
                    modifier = Modifier.fillMaxWidth(0.85f)
                ) {
                    displayedSuggestions.forEach { suggestion ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = suggestion,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            onClick = {
                                if (suggestionsExpanded) {
                                    suggestionsExpanded = false
                                    suppressNextAutocomplete = true
                                    textInput = suggestion
                                    onValueChange(suggestion)
                                }
                            }
                        )
                    }
                }
            }
        }

        if (isTv && suggestionsExpanded && suggestions.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                suggestions.forEach { suggestion ->
                    SuggestionChip(
                        onClick = {
                            textInput = suggestion
                            onValueChange(suggestion)
                            suggestionsExpanded = false
                        },
                        label = {
                            Text(
                                text = suggestion,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier.tvFocus(shape = RoundedCornerShape(8.dp))
                    )
                }
            }
        }

        // Quick suggestions for specialized attributes
        if (row.attribute == "date" || row.attribute == "rating" || row.attribute == "person-count") {
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val helpers = when (row.attribute) {
                    "date" -> listOf(
                        stringResource(R.string.quick_today) to java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()),
                        stringResource(R.string.quick_this_year) to java.text.SimpleDateFormat("yyyy", java.util.Locale.US).format(java.util.Date()),
                        stringResource(R.string.quick_last_year) to (java.text.SimpleDateFormat("yyyy", java.util.Locale.US).format(java.util.Date()).toInt() - 1).toString()
                    )
                    "rating" -> listOf(
                        stringResource(R.string.quick_high_rating) to ">=4",
                        stringResource(R.string.quick_five_stars) to "5",
                        stringResource(R.string.quick_unrated) to "0"
                    )
                    "person-count" -> listOf(
                        stringResource(R.string.quick_no_people) to "0",
                        stringResource(R.string.quick_has_people) to ">0",
                        stringResource(R.string.quick_group) to ">=2"
                    )
                    else -> emptyList()
                }

                helpers.forEach { (label, value) ->
                    SuggestionChip(
                        onClick = {
                            textInput = value
                            onValueChange(value)
                        },
                        label = {
                            Text(
                                text = label,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier.tvFocus(shape = RoundedCornerShape(8.dp))
                    )
                }
            }
        }
    }
}

fun compileVisualQuery(rows: List<VisualQueryRow>): String {
    val sb = StringBuilder()
    var pendingConnector: String? = null
    rows.forEach { row ->
        val cleanValue = row.value.trim()
        if (cleanValue.isNotEmpty()) {
            if (sb.isNotEmpty() && pendingConnector != null) {
                sb.append(" ").append(pendingConnector).append(" ")
            }
            if (row.openParen.isNotEmpty()) {
                sb.append(row.openParen).append(" ")
            }

            val key = when (row.attribute) {
                "tag" -> "keyword"
                "place" -> "position"
                "folder" -> "directory"
                "filename" -> "file-name"
                else -> row.attribute
            }

            val hasOperator = cleanValue.startsWith(">") || cleanValue.startsWith("<") || cleanValue.startsWith("=") || cleanValue.startsWith(":") || cleanValue.startsWith("<=") || cleanValue.startsWith(">=")
            if (hasOperator) {
                sb.append(key).append(cleanValue)
            } else {
                val hasSpaces = cleanValue.contains(" ")
                val isRange = cleanValue.contains("..")
                if (hasSpaces && !isRange) {
                    sb.append(key).append(":\"").append(cleanValue).append("\"")
                } else {
                    sb.append(key).append(":").append(cleanValue)
                }
            }

            if (row.closeParen.isNotEmpty()) {
                sb.append(" ").append(row.closeParen)
            }
            pendingConnector = row.connector
        }
    }
    return sb.toString().trim()
}

/**
 * Tokenizes a search query specifically for the visual query builder.
 * Splits by spaces, while preserving quotes and treating parentheses as separate tokens.
 */
fun tokenizeForQueryBuilder(query: String): List<String> {
    val tokens = mutableListOf<String>()
    val current = StringBuilder()
    var inQuotes = false
    var i = 0
    while (i < query.length) {
        val c = query[i]
        if (c == '"') {
            inQuotes = !inQuotes
            current.append(c)
        } else if (!inQuotes && (c == '(' || c == ')')) {
            if (current.isNotEmpty()) {
                tokens.add(current.toString())
                current.setLength(0)
            }
            tokens.add(c.toString())
        } else if (!inQuotes && c.isWhitespace()) {
            if (current.isNotEmpty()) {
                tokens.add(current.toString())
                current.setLength(0)
            }
        } else {
            current.append(c)
        }
        i++
    }
    if (current.isNotEmpty()) {
        tokens.add(current.toString())
    }
    return tokens
}

/**
 * Attempts to parse an existing query string back into VisualQueryRow objects.
 * If too complex, falls back to a single row with the text.
 */
fun tryParseQueryToRows(query: String): List<VisualQueryRow> {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return listOf(VisualQueryRow())

    val parsedTokens = tokenizeForQueryBuilder(trimmed)
    if (parsedTokens.isEmpty()) return listOf(VisualQueryRow())

    val rows = mutableListOf<VisualQueryRow>()
    var accumulatedOpenParen = ""
    var i = 0
    while (i < parsedTokens.size) {
        val token = parsedTokens[i]

        if (token == "(") {
            accumulatedOpenParen += "("
            i++
            continue
        }

        if (token == ")") {
            if (rows.isNotEmpty()) {
                val lastIdx = rows.size - 1
                rows[lastIdx] = rows[lastIdx].copy(closeParen = rows[lastIdx].closeParen + ")")
            }
            i++
            continue
        }

        if (token.equals("and", ignoreCase = true) || token.equals("or", ignoreCase = true)) {
            if (rows.isNotEmpty()) {
                val lastIdx = rows.size - 1
                rows[lastIdx] = rows[lastIdx].copy(connector = token.uppercase())
            }
            i++
            continue
        }

        // Split attribute and value
        val colonIndex = token.indexOf(':')
        var attr = "person"
        var value = token

        if (colonIndex > 0) {
            val key = token.substring(0, colonIndex).lowercase()
            val rawVal = token.substring(colonIndex + 1)

            attr = when (key) {
                "keyword", "tag" -> "keyword"
                "person" -> "person"
                "position", "place" -> "place"
                "caption" -> "caption"
                "file-name", "filename" -> "file-name"
                "directory", "folder" -> "directory"
                "date" -> "date"
                "rating" -> "rating"
                "person-count" -> "person-count"
                else -> "person"
            }
            value = rawVal
        } else {
            // Check for operators
            val ops = listOf(">=", "<=", ">", "<", "=")
            var foundOp = false
            for (op in ops) {
                val opIdx = token.indexOf(op)
                if (opIdx > 0) {
                    val key = token.substring(0, opIdx).lowercase()
                    attr = when (key) {
                        "date" -> "date"
                        "rating" -> "rating"
                        "person-count" -> "person-count"
                        else -> "person"
                    }
                    value = token.substring(opIdx)
                    foundOp = true
                    break
                }
            }
            if (!foundOp) {
                // If it doesn't match any attribute pattern, treat as person search
                attr = "person"
                value = token
            }
        }

        // Strip quotes
        if (value.startsWith("\"") && value.endsWith("\"") && value.length > 1) {
            value = value.substring(1, value.length - 1)
        }

        rows.add(
            VisualQueryRow(
                openParen = accumulatedOpenParen,
                attribute = attr,
                value = value,
                closeParen = "",
                connector = "AND"
            )
        )
        accumulatedOpenParen = ""
        i++
    }

    return if (rows.isEmpty()) listOf(VisualQueryRow()) else rows
}
