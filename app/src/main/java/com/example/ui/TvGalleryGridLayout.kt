package com.example.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.data.ApiMedia
import com.example.data.ApiSubFolder

/**
 * Computed responsive layout metrics for the Android TV gallery grid.
 */
@Immutable
data class TvGalleryLayoutMetrics(
    val columns: Int,
    val contentPadding: PaddingValues,
    val itemSpacing: Dp
)

/**
 * Calculates an ergonomic 10-foot Android TV column count, overscan-safe content padding,
 * and tile spacing based on the available grid width (after NavigationRail) and the user's
 * preferred column count.
 *
 * Ensures tiles stay large enough for comfortable living-room viewing (~148.dp minimum tile
 * width) while allowing focused cards to scale up cleanly without clipping.
 */
fun calculateTvGalleryLayoutMetrics(
    availableWidth: Dp,
    preferredColumns: Int,
    baseSpacingDp: Dp
): TvGalleryLayoutMetrics {
    val effectiveSpacing = baseSpacingDp.coerceAtLeast(14.dp)
    val horizontalPadding = when {
        availableWidth >= 1100.dp -> 28.dp
        availableWidth >= 720.dp -> 24.dp
        else -> 18.dp
    }
    val verticalPadding = if (availableWidth >= 720.dp) 22.dp else 18.dp

    val usableWidth = (availableWidth - (horizontalPadding * 2)).coerceAtLeast(240.dp)
    val minTvTileWidth = 148.dp
    val maxColumnsByWidth = ((usableWidth + effectiveSpacing) / (minTvTileWidth + effectiveSpacing))
        .toInt()
        .coerceIn(2, 7)

    val minColumns = if (availableWidth >= 600.dp) 3 else 2
    val clampedColumns = preferredColumns.coerceIn(minColumns, maxColumnsByWidth.coerceAtLeast(minColumns))

    return TvGalleryLayoutMetrics(
        columns = clampedColumns,
        contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = verticalPadding),
        itemSpacing = effectiveSpacing
    )
}

/**
 * Coordinates for an item within [TvGridFocusModel].
 */
@Immutable
data class TvGridCellPosition(
    val rowIndex: Int,
    val colIndex: Int
)

/**
 * Structural representation of all focusable rows in the gallery grid (subfolders + media
 * groups) used to drive deterministic Compose `focusProperties` transitions across photos,
 * videos, subfolders, and unequal-length date sections.
 */
@Immutable
data class TvGridFocusModel(
    val rows: List<List<String>>,
    val positions: Map<String, TvGridCellPosition>
) {
    val firstItemKey: String? get() = rows.firstOrNull()?.firstOrNull()

    fun positionOf(key: String): TvGridCellPosition? = positions[key]

    fun leftKey(key: String): String? {
        val pos = positions[key] ?: return null
        return if (pos.colIndex > 0) rows[pos.rowIndex][pos.colIndex - 1] else null
    }

    fun rightKey(key: String): String? {
        val pos = positions[key] ?: return null
        val row = rows[pos.rowIndex]
        return if (pos.colIndex < row.lastIndex) row[pos.colIndex + 1] else null
    }

    fun upKey(key: String): String? {
        val pos = positions[key] ?: return null
        if (pos.rowIndex <= 0) return null
        val prevRow = rows[pos.rowIndex - 1]
        return prevRow[pos.colIndex.coerceAtMost(prevRow.lastIndex)]
    }

    fun downKey(key: String): String? {
        val pos = positions[key] ?: return null
        if (pos.rowIndex >= rows.lastIndex) return null
        val nextRow = rows[pos.rowIndex + 1]
        return nextRow[pos.colIndex.coerceAtMost(nextRow.lastIndex)]
    }

    fun isFirstRow(key: String): Boolean = positions[key]?.rowIndex == 0

    fun isLastRow(key: String): Boolean = positions[key]?.rowIndex == rows.lastIndex

    fun isFirstColumn(key: String): Boolean = positions[key]?.colIndex == 0

    fun isLastInRow(key: String): Boolean {
        val pos = positions[key] ?: return false
        return pos.colIndex == rows[pos.rowIndex].lastIndex
    }
}

fun galleryFolderGridKey(folder: ApiSubFolder, index: Int): String =
    "folder_${folder.path}_$index"

fun galleryMediaGridKey(media: ApiMedia, index: Int, sectionKey: String = ""): String =
    "media_${sectionKey}_${media.id ?: "none"}_${media.parentPath ?: ""}_${media.name}_$index"

/**
 * Builds the flat row-by-row focus topology for [GalleryContentGrid] given the resolved
 * column count, subfolders, and flat or date-grouped media items.
 */
fun buildTvGridFocusModel(
    columns: Int,
    subfolders: List<ApiSubFolder>,
    isDateSort: Boolean,
    groupedMedia: Map<String, List<ApiMedia>>,
    mediaList: List<ApiMedia>
): TvGridFocusModel {
    val safeColumns = columns.coerceAtLeast(1)
    val rows = mutableListOf<List<String>>()

    if (subfolders.isNotEmpty()) {
        val folderKeys = subfolders.mapIndexed { index, folder -> galleryFolderGridKey(folder, index) }
        rows.addAll(folderKeys.chunked(safeColumns))
    }

    if (isDateSort) {
        groupedMedia.entries.forEach { (sectionKey, sectionItems) ->
            if (sectionItems.isNotEmpty()) {
                val sectionKeys = sectionItems.mapIndexed { index, media ->
                    galleryMediaGridKey(media, index, sectionKey = sectionKey)
                }
                rows.addAll(sectionKeys.chunked(safeColumns))
            }
        }
    } else if (mediaList.isNotEmpty()) {
        val mediaKeys = mediaList.mapIndexed { index, media -> galleryMediaGridKey(media, index) }
        rows.addAll(mediaKeys.chunked(safeColumns))
    }

    val positions = HashMap<String, TvGridCellPosition>(rows.sumOf { it.size })
    rows.forEachIndexed { rowIndex, row ->
        row.forEachIndexed { colIndex, itemKey ->
            positions[itemKey] = TvGridCellPosition(rowIndex = rowIndex, colIndex = colIndex)
        }
    }

    return TvGridFocusModel(rows = rows, positions = positions)
}

/**
 * Tracks active [FocusRequester] instances for currently composed tiles in a TV gallery grid
 * so [focusProperties] only ever targets live, attached nodes and never crashes on recycled items.
 */
class TvGridFocusRegistry(
    private val firstItemFocusRequester: FocusRequester
) {
    private val requesters = mutableMapOf<String, FocusRequester>()
    private val attachedKeys = mutableStateMapOf<String, Boolean>()

    var lastFocusedKey by mutableStateOf<String?>(null)

    fun requesterFor(key: String, isFirstOverallItem: Boolean): FocusRequester {
        if (isFirstOverallItem) {
            requesters[key] = firstItemFocusRequester
            return firstItemFocusRequester
        }
        return requesters.getOrPut(key) { FocusRequester() }
    }

    fun markAttached(key: String) {
        attachedKeys[key] = true
    }

    fun markDetached(key: String) {
        attachedKeys.remove(key)
    }

    fun attachedRequesterOrNull(key: String?): FocusRequester? {
        if (key == null) return null
        return if (attachedKeys[key] == true) requesters[key] else null
    }

    fun bestRestoreRequester(firstKey: String?): FocusRequester? {
        return attachedRequesterOrNull(lastFocusedKey) ?: attachedRequesterOrNull(firstKey)
    }
}

@Composable
fun rememberTvGridFocusRegistry(
    firstItemFocusRequester: FocusRequester
): TvGridFocusRegistry {
    return remember(firstItemFocusRequester) {
        TvGridFocusRegistry(firstItemFocusRequester = firstItemFocusRequester)
    }
}

/**
 * Attaches a tile's [FocusRequester] and applies deterministic Compose [focusProperties] for
 * smooth horizontal/vertical TV D-pad transitions across photos, videos, subfolders, and
 * unequal-length date sections.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun Modifier.tvGridItemFocusProperties(
    itemKey: String,
    isFirstOverallItem: Boolean,
    isTv: Boolean,
    focusModel: TvGridFocusModel,
    registry: TvGridFocusRegistry
): Modifier {
    if (!isTv) {
        return if (isFirstOverallItem) {
            this.focusRequester(registry.requesterFor(itemKey, isFirstOverallItem = true))
        } else {
            this
        }
    }

    val itemFocusRequester = remember(registry, itemKey, isFirstOverallItem) {
        registry.requesterFor(itemKey, isFirstOverallItem = isFirstOverallItem)
    }

    DisposableEffect(registry, itemKey) {
        registry.markAttached(itemKey)
        onDispose {
            registry.markDetached(itemKey)
        }
    }

    val leftKey = focusModel.leftKey(itemKey)
    val rightKey = focusModel.rightKey(itemKey)
    val upKey = focusModel.upKey(itemKey)
    val downKey = focusModel.downKey(itemKey)
    val isLastInRow = focusModel.isLastInRow(itemKey)
    val isLastRow = focusModel.isLastRow(itemKey)

    return this
        .focusRequester(itemFocusRequester)
        .onFocusChanged { state ->
            if (state.hasFocus) {
                registry.lastFocusedKey = itemKey
            }
        }
        .focusProperties {
            left = registry.attachedRequesterOrNull(leftKey) ?: FocusRequester.Default
            right = when {
                rightKey != null -> registry.attachedRequesterOrNull(rightKey) ?: FocusRequester.Default
                isLastInRow -> FocusRequester.Cancel
                else -> FocusRequester.Default
            }
            up = registry.attachedRequesterOrNull(upKey) ?: FocusRequester.Default
            down = when {
                downKey != null -> registry.attachedRequesterOrNull(downKey) ?: FocusRequester.Default
                isLastRow -> FocusRequester.Cancel
                else -> FocusRequester.Default
            }
        }
}
