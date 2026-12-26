package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.example.R
import com.example.data.XmpEditorHelper
import kotlin.math.max
import kotlin.math.min

internal val XmpStarActiveColor = Color(0xFFF5A623)
internal val XmpSuggestionAmberColor = Color(0xFFFFB300)
internal val XmpUnsavedGreenColor = Color(0xFF2E7D32)

@Composable
internal fun rememberAuthenticatedImageRequest(
    url: String,
    cookies: String,
    cacheKey: String? = null
): ImageRequest {
    val context = LocalContext.current
    return remember(url, cookies, cacheKey) {
        ImageRequest.Builder(context)
            .data(url)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .networkCachePolicy(CachePolicy.ENABLED)
            .apply {
                if (!cacheKey.isNullOrBlank()) {
                    memoryCacheKey(cacheKey)
                    diskCacheKey(cacheKey)
                }
                if (cookies.isNotEmpty()) {
                    setHeader("Cookie", cookies)
                }
            }
            .build()
    }
}

/**
 * Renders either a face-centered cropped preview or the full image with a dashed face-box overlay
 * for normalized MWG-RS coordinates `(x, y, w, h)`.
 */
@Composable
fun FaceCropThumbnail(
    imageUrl: String,
    cookies: String,
    faceX: Float,
    faceY: Float,
    faceW: Float,
    faceH: Float,
    contentDescription: String,
    modifier: Modifier = Modifier,
    showFullPhoto: Boolean = false,
    fillFaceFraction: Float = 0.56f,
    boxColor: Color = XmpSuggestionAmberColor
) {
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var intrinsicSize by remember { mutableStateOf<Size?>(null) }
    val request = rememberAuthenticatedImageRequest(url = imageUrl, cookies = cookies)

    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clipToBounds()
            .onSizeChanged { containerSize = it }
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
                val ox = (cw - dw) / 2f
                val oy = (ch - dh) / 2f
                floatArrayOf(dw, dh, ox, oy)
            } else null
        }

        val imageModifier = if (!showFullPhoto && fitMetrics != null) {
            val dispW = fitMetrics[0]
            val dispH = fitMetrics[1]
            val safeW = faceW.coerceIn(0.03f, 1f)
            val safeH = faceH.coerceIn(0.03f, 1f)
            val facePxW = safeW * dispW
            val facePxH = safeH * dispH
            val coverMinScale = max(cw / max(dispW, 1f), ch / max(dispH, 1f))
            val targetScale = min(cw / max(facePxW, 1f), ch / max(facePxH, 1f)) * fillFaceFraction
            val scale = targetScale.coerceIn(coverMinScale, 8f)
            val dxFromCenter = (faceX.coerceIn(0f, 1f) - 0.5f) * dispW
            val dyFromCenter = (faceY.coerceIn(0f, 1f) - 0.5f) * dispH
            val maxTx = max(0f, (dispW * scale - cw) / 2f)
            val maxTy = max(0f, (dispH * scale - ch) / 2f)
            val tx = (-dxFromCenter * scale).coerceIn(-maxTx, maxTx)
            val ty = (-dyFromCenter * scale).coerceIn(-maxTy, maxTy)
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = tx
                    translationY = ty
                }
        } else {
            Modifier.fillMaxSize()
        }

        AsyncImage(
            model = request,
            contentDescription = contentDescription,
            contentScale = if (showFullPhoto || fitMetrics != null) ContentScale.Fit else ContentScale.Crop,
            onSuccess = { state ->
                val size = state.painter.intrinsicSize
                if (size.width > 0f && size.height > 0f) {
                    intrinsicSize = size
                }
            },
            modifier = imageModifier
        )

        if (showFullPhoto && fitMetrics != null) {
            val dispW = fitMetrics[0]
            val dispH = fitMetrics[1]
            val ox = fitMetrics[2]
            val oy = fitMetrics[3]
            Canvas(modifier = Modifier.fillMaxSize()) {
                val bw = faceW.coerceIn(0.02f, 1f) * dispW
                val bh = faceH.coerceIn(0.02f, 1f) * dispH
                val left = (ox + (faceX - faceW / 2f) * dispW).coerceIn(ox, ox + dispW - bw)
                val top = (oy + (faceY - faceH / 2f) * dispH).coerceIn(oy, oy + dispH - bh)
                drawRect(
                    color = boxColor,
                    topLeft = Offset(left, top),
                    size = Size(bw, bh),
                    style = Stroke(
                        width = 2.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                    )
                )
            }
        }
    }
}

@Composable
fun XmpStarRatingRow(
    rating: Int,
    onRatingChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    isModified: Boolean = false,
    enabled: Boolean = true,
    showClearButton: Boolean = true
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (star in 1..5) {
            val active = star <= rating
            IconButton(
                onClick = {
                    if (enabled) {
                        onRatingChange(if (rating == star) 0 else star)
                    }
                },
                enabled = enabled,
                modifier = Modifier.testTag("xmp_star_$star")
            ) {
                Icon(
                    imageVector = if (active) Icons.Filled.Star else Icons.Outlined.StarOutline,
                    contentDescription = "$star / 5",
                    tint = when {
                        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
                        active && isModified -> XmpUnsavedGreenColor
                        active -> XmpStarActiveColor
                        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    },
                    modifier = Modifier.size(28.dp)
                )
            }
        }
        if (showClearButton && rating > 0 && enabled) {
            TextButton(
                onClick = { onRatingChange(0) },
                modifier = Modifier.testTag("xmp_rating_clear_button")
            ) {
                Text(stringResource(R.string.xmp_rating_clear))
            }
        }
    }
}

data class XmpAutocompleteOption(
    val value: String,
    val label: String,
    val subtitle: String? = null,
    val count: Int? = null,
    val isCreateNew: Boolean = false
)

@Composable
fun XmpAutocompleteField(
    query: String,
    onQueryChange: (String) -> Unit,
    options: List<XmpAutocompleteOption>,
    onSelect: (XmpAutocompleteOption) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    inputTestTag: String = "xmp_autocomplete_input",
    enabled: Boolean = true,
    onSubmitRaw: (() -> Unit)? = null
) {
    Column(modifier = modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            enabled = enabled,
            singleLine = true,
            placeholder = {
                Text(
                    text = placeholder,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.cancel),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(
                onDone = {
                    val first = options.firstOrNull()
                    if (first != null) {
                        onSelect(first)
                    } else {
                        onSubmitRaw?.invoke()
                    }
                }
            ),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(inputTestTag)
        )

        if (options.isNotEmpty() && enabled) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                tonalElevation = 3.dp,
                shadowElevation = 2.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    options.take(6).forEachIndexed { idx, opt ->
                        if (idx > 0) {
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clickable { onSelect(opt) }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = opt.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (opt.isCreateNew) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (opt.isCreateNew) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (!opt.subtitle.isNullOrBlank()) {
                                    Text(
                                        text = opt.subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (opt.count != null && opt.count > 0) {
                                Text(
                                    text = "${opt.count}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 8.dp)
                                )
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
fun XmpTagPillsFlow(
    tags: List<String>,
    delimiter: String,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
    newlyAddedTags: Set<String> = emptySet(),
    isRemovalList: Boolean = false,
    emptyText: String? = null
) {
    if (tags.isEmpty()) {
        if (!emptyText.isNullOrBlank()) {
            Text(
                text = emptyText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = modifier
            )
        }
        return
    }
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        tags.forEach { tag ->
            val leaf = XmpEditorHelper.getTagLeaf(tag, delimiter)
            val fullHierarchy = XmpEditorHelper.formatTagHierarchy(tag, delimiter)
            val isNew = newlyAddedTags.any { it.equals(tag, ignoreCase = true) }
            val containerColor = when {
                isRemovalList -> MaterialTheme.colorScheme.errorContainer
                isNew -> MaterialTheme.colorScheme.tertiaryContainer
                else -> MaterialTheme.colorScheme.secondaryContainer
            }
            val contentColor = when {
                isRemovalList -> MaterialTheme.colorScheme.onErrorContainer
                isNew -> MaterialTheme.colorScheme.onTertiaryContainer
                else -> MaterialTheme.colorScheme.onSecondaryContainer
            }
            InputChip(
                selected = isNew || isRemovalList,
                onClick = { onRemove(tag) },
                label = {
                    Column {
                        Text(
                            text = leaf,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (fullHierarchy != leaf) {
                            Text(
                                text = fullHierarchy,
                                style = MaterialTheme.typography.labelSmall,
                                color = contentColor.copy(alpha = 0.72f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                trailingIcon = {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.cancel),
                        modifier = Modifier.size(16.dp)
                    )
                },
                colors = InputChipDefaults.inputChipColors(
                    containerColor = containerColor,
                    selectedContainerColor = containerColor,
                    labelColor = contentColor,
                    selectedLabelColor = contentColor,
                    trailingIconColor = contentColor,
                    selectedTrailingIconColor = contentColor
                )
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun XmpLastFiveSection(
    lastFiveTags: List<String>,
    activeTags: List<String>,
    delimiter: String,
    onToggleTag: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (lastFiveTags.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.xmp_last_five_label),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            lastFiveTags.forEach { tag ->
                val isActive = activeTags.any { it.equals(tag, ignoreCase = true) }
                val leaf = XmpEditorHelper.getTagLeaf(tag, delimiter)
                FilterChip(
                    selected = isActive,
                    onClick = { onToggleTag(tag) },
                    label = {
                        Text(
                            text = leaf,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = if (isActive) Icons.Default.Check else Icons.Default.Add,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                )
            }
        }
    }
}

internal fun buildTagAutocompleteOptions(
    query: String,
    allTags: List<String>,
    folderTags: List<String>,
    excludeTags: List<String>,
    counts: Map<String, Int>,
    delimiter: String,
    createNewLabel: (String) -> String
): List<XmpAutocompleteOption> {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return emptyList()
    val excludedLower = excludeTags.map { it.lowercase() }.toSet()
    val pool = LinkedHashSet<String>()
    folderTags.forEach { if (it.isNotBlank()) pool.add(it) }
    allTags.forEach { if (it.isNotBlank()) pool.add(it) }

    val lowerQuery = trimmed.lowercase()
    val matches = pool.filter { tag ->
        !excludedLower.contains(tag.lowercase()) && (
            tag.lowercase().contains(lowerQuery) ||
                XmpEditorHelper.formatTagHierarchy(tag, delimiter).lowercase().contains(lowerQuery)
            )
    }.sortedWith(
        compareByDescending<String> { XmpEditorHelper.getTagLeaf(it, delimiter).lowercase().startsWith(lowerQuery) }
            .thenByDescending { counts[it] ?: 0 }
            .thenBy { it.lowercase() }
    ).take(6)

    val result = matches.map { tag ->
        val leaf = XmpEditorHelper.getTagLeaf(tag, delimiter)
        val hierarchy = XmpEditorHelper.formatTagHierarchy(tag, delimiter)
        XmpAutocompleteOption(
            value = tag,
            label = leaf,
            subtitle = if (hierarchy != leaf) hierarchy else null,
            count = counts[tag]
        )
    }.toMutableList()

    val normalized = XmpEditorHelper.normalizeTag(trimmed, delimiter)
    val exactExists = pool.any { it.equals(normalized, ignoreCase = true) } ||
        excludedLower.contains(normalized.lowercase())
    if (normalized.isNotEmpty() && !exactExists) {
        result.add(
            XmpAutocompleteOption(
                value = normalized,
                label = createNewLabel(XmpEditorHelper.formatTagHierarchy(normalized, delimiter)),
                isCreateNew = true
            )
        )
    }
    return result
}

internal fun buildPersonAutocompleteOptions(
    query: String,
    people: List<com.example.data.XmpKnownPerson>,
    createNewLabel: (String) -> String,
    showTopWhenEmpty: Boolean = false
): List<XmpAutocompleteOption> {
    val trimmed = query.trim()
    if (trimmed.isEmpty() && !showTopWhenEmpty) return emptyList()
    val lower = trimmed.lowercase()
    val matches = people.filter { p ->
        lower.isEmpty() || p.name.lowercase().contains(lower)
    }.sortedWith(
        compareByDescending<com.example.data.XmpKnownPerson> { lower.isNotEmpty() && it.name.lowercase().startsWith(lower) }
            .thenByDescending { it.count }
            .thenBy { it.name.lowercase() }
    ).take(6)

    val result = matches.map { p ->
        XmpAutocompleteOption(
            value = p.name,
            label = p.name,
            count = p.count
        )
    }.toMutableList()

    if (trimmed.isNotEmpty() && !people.any { it.name.equals(trimmed, ignoreCase = true) }) {
        result.add(
            XmpAutocompleteOption(
                value = trimmed,
                label = createNewLabel(trimmed),
                isCreateNew = true
            )
        )
    }
    return result
}
