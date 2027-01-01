package com.example.ui

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.example.R
import com.example.data.XmpEditorHelper
import com.example.findActivity
import kotlin.math.max
import kotlin.math.min

internal val XmpStarActiveColor = Color(0xFFF5A623)
internal val XmpSuggestionAmberColor = Color(0xFFFFB300)
internal val XmpUnsavedGreenColor = Color(0xFF2E7D32)

/**
 * Edge-to-edge full-screen in-window modal overlay that absorbs background input and keeps the
 * Activity's status and navigation bars visible even when launched over an immersive media viewer.
 */
@Composable
@Suppress("UNUSED_PARAMETER")
internal fun FullScreenModalDialog(
    onDismissRequest: () -> Unit,
    dismissOnBackPress: Boolean = false,
    content: @Composable () -> Unit
) {
    val isLightSurface = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    val context = LocalContext.current
    val view = LocalView.current
    val activityWindow = remember(context, view) { context.findActivity()?.window }

    DisposableEffect(activityWindow, view, isLightSurface) {
        activityWindow?.let { win ->
            try {
                WindowCompat.setDecorFitsSystemWindows(win, false)
                @Suppress("DEPRECATION")
                win.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
                @Suppress("DEPRECATION")
                win.addFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN)
                @Suppress("DEPRECATION")
                win.statusBarColor = android.graphics.Color.TRANSPARENT
                @Suppress("DEPRECATION")
                win.navigationBarColor = android.graphics.Color.TRANSPARENT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    win.attributes = win.attributes.apply {
                        layoutInDisplayCutoutMode =
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
                val controller = WindowInsetsControllerCompat(win, view)
                controller.show(WindowInsetsCompat.Type.systemBars())
                controller.isAppearanceLightStatusBars = isLightSurface
                controller.isAppearanceLightNavigationBars = isLightSurface
            } catch (_: Exception) {
                // Ignore window customization errors on Robolectric or restricted devices
            }
        }
        onDispose {
            activityWindow?.let { win ->
                try {
                    @Suppress("DEPRECATION")
                    win.clearFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN)
                } catch (_: Exception) {
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Background input shield placed BEHIND content() as a sibling rather than an ancestor.
        // Consuming pointer events on an ancestor Box cancels child IconButton/clickable taps
        // whenever a finger micro-move (ACTION_MOVE) occurs between DOWN and UP during
        // waitForUpOrCancellation(). As a sibling behind content(), interactive controls handle
        // pointer events reliably while empty-area touches are still absorbed before reaching
        // underlying screens.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                        }
                    }
                }
        )
        content()
    }
}

@Composable
internal fun rememberAuthenticatedImageRequest(
    url: String,
    cookies: String,
    cacheKey: String? = null,
    placeholderMemoryCacheKey: String? = null,
    reloadVersion: Long = 0L
): ImageRequest {
    val context = LocalContext.current
    return remember(url, cookies, cacheKey, placeholderMemoryCacheKey, reloadVersion) {
        val effectiveCacheKey = when {
            reloadVersion > 0L && !cacheKey.isNullOrBlank() -> "${cacheKey}_v$reloadVersion"
            reloadVersion > 0L -> "${url}_v$reloadVersion"
            else -> cacheKey
        }
        ImageRequest.Builder(context)
            .data(url)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(if (reloadVersion > 0L) CachePolicy.WRITE_ONLY else CachePolicy.ENABLED)
            .networkCachePolicy(CachePolicy.ENABLED)
            .apply {
                if (!effectiveCacheKey.isNullOrBlank()) {
                    memoryCacheKey(effectiveCacheKey)
                    diskCacheKey(effectiveCacheKey)
                }
                if (reloadVersion == 0L && !placeholderMemoryCacheKey.isNullOrBlank()) {
                    placeholderMemoryCacheKey(placeholderMemoryCacheKey)
                }
                if (reloadVersion > 0L) {
                    setHeader("Cache-Control", "no-cache")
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
    boxColor: Color = XmpSuggestionAmberColor,
    cacheKey: String? = null,
    reloadVersion: Long = 0L,
    maxSizePx: Int = 640
) {
    val context = LocalContext.current
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var intrinsicSize by remember(imageUrl, reloadVersion) { mutableStateOf<Size?>(null) }
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f) }
    val request = remember(imageUrl, cookies, cacheKey, reloadVersion, maxSizePx) {
        val baseKey = cacheKey?.takeIf { it.isNotBlank() } ?: imageUrl.takeIf { it.isNotBlank() }
        val effectiveCacheKey = when {
            baseKey == null -> null
            reloadVersion > 0L -> "${baseKey}_v${reloadVersion}_s${maxSizePx}"
            else -> "${baseKey}_s${maxSizePx}"
        }
        ImageRequest.Builder(context)
            .data(imageUrl)
            .crossfade(false)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(if (reloadVersion > 0L) CachePolicy.WRITE_ONLY else CachePolicy.ENABLED)
            .networkCachePolicy(CachePolicy.ENABLED)
            .size(maxSizePx, maxSizePx)
            .scale(coil.size.Scale.FIT)
            .apply {
                if (!effectiveCacheKey.isNullOrBlank()) {
                    memoryCacheKey(effectiveCacheKey)
                    diskCacheKey(effectiveCacheKey)
                }
                if (reloadVersion > 0L) {
                    setHeader("Cache-Control", "no-cache")
                }
                if (cookies.isNotEmpty()) {
                    setHeader("Cookie", cookies)
                }
            }
            .build()
    }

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

        val safeFaceX = if (faceX.isFinite()) faceX.coerceIn(0f, 1f) else 0.5f
        val safeFaceY = if (faceY.isFinite()) faceY.coerceIn(0f, 1f) else 0.5f
        val safeFaceW = if (faceW.isFinite()) faceW.coerceIn(0.03f, 1f) else 0.2f
        val safeFaceH = if (faceH.isFinite()) faceH.coerceIn(0.03f, 1f) else 0.2f
        val safeFraction = if (fillFaceFraction.isFinite()) fillFaceFraction.coerceIn(0.1f, 0.95f) else 0.56f

        val imageModifier = if (!showFullPhoto && fitMetrics != null) {
            val dispW = fitMetrics[0]
            val dispH = fitMetrics[1]
            val facePxW = safeFaceW * dispW
            val facePxH = safeFaceH * dispH
            val coverMinScale = max(cw / max(dispW, 1f), ch / max(dispH, 1f))
            val targetScale = min(cw / max(facePxW, 1f), ch / max(facePxH, 1f)) * safeFraction
            val rawScale = targetScale.coerceIn(coverMinScale.coerceAtMost(8f), 8f)
            val scale = if (rawScale.isFinite() && rawScale > 0f) rawScale else 1f
            val dxFromCenter = (safeFaceX - 0.5f) * dispW
            val dyFromCenter = (safeFaceY - 0.5f) * dispH
            val maxTx = max(0f, (dispW * scale - cw) / 2f)
            val maxTy = max(0f, (dispH * scale - ch) / 2f)
            val tx = (-dxFromCenter * scale).takeIf { it.isFinite() }?.coerceIn(-maxTx, maxTx) ?: 0f
            val ty = (-dyFromCenter * scale).takeIf { it.isFinite() }?.coerceIn(-maxTy, maxTy) ?: 0f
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
                if (size.width.isFinite() && size.height.isFinite() && size.width > 0f && size.height > 0f) {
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
                val bw = safeFaceW * dispW
                val bh = safeFaceH * dispH
                val left = (ox + (safeFaceX - safeFaceW / 2f) * dispW).coerceIn(ox, (ox + dispW - bw).coerceAtLeast(ox))
                val top = (oy + (safeFaceY - safeFaceH / 2f) * dispH).coerceIn(oy, (oy + dispH - bh).coerceAtLeast(oy))
                drawRect(
                    color = boxColor,
                    topLeft = Offset(left, top),
                    size = Size(bw, bh),
                    style = Stroke(
                        width = 2.5.dp.toPx(),
                        pathEffect = dashEffect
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
    showClearButton: Boolean = true,
    forceShowClearButton: Boolean = false
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 4.dp)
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
                                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                            },
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
        if (showClearButton && (rating > 0 || forceShowClearButton) && enabled) {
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
    onSubmitRaw: (() -> Unit)? = null,
    rowTestTag: String? = null,
    trailingRowContent: (@Composable RowScope.() -> Unit)? = null
) {
    Column(modifier = modifier.fillMaxWidth()) {
        val textField: @Composable (Modifier) -> Unit = { fieldModifier ->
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
                        IconButton(
                            onClick = { onQueryChange("") },
                            enabled = enabled
                        ) {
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
                        val trimmed = query.trim()
                        val exact = options.firstOrNull { opt ->
                            opt.value.equals(trimmed, ignoreCase = true) ||
                                opt.label.equals(trimmed, ignoreCase = true)
                        }
                        when {
                            exact != null -> onSelect(exact)
                            onSubmitRaw != null -> onSubmitRaw.invoke()
                            else -> options.firstOrNull()?.let { onSelect(it) }
                        }
                    }
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = fieldModifier.testTag(inputTestTag)
            )
        }

        if (trailingRowContent != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (rowTestTag != null) Modifier.testTag(rowTestTag) else Modifier),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                textField(Modifier.weight(1f))
                trailingRowContent()
            }
        } else {
            textField(Modifier.fillMaxWidth())
        }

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
                Column(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    options.take(7).forEachIndexed { idx, opt ->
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
                else -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
            }
            val contentColor = when {
                isRemovalList -> MaterialTheme.colorScheme.onErrorContainer
                isNew -> MaterialTheme.colorScheme.onTertiaryContainer
                else -> MaterialTheme.colorScheme.onPrimaryContainer
            }
            InputChip(
                selected = isNew || isRemovalList,
                onClick = { onRemove(tag) },
                shape = RoundedCornerShape(999.dp),
                label = {
                    Text(
                        text = if (fullHierarchy != leaf) fullHierarchy else leaf,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                trailingIcon = {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.cancel),
                        modifier = Modifier.size(16.dp)
                    )
                },
                border = BorderStroke(
                    1.dp,
                    if (isRemovalList) MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                    else MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                ),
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
    val normalized = XmpEditorHelper.normalizeTag(trimmed, delimiter)
    val exactExists = pool.any { it.equals(normalized, ignoreCase = true) } ||
        excludedLower.contains(normalized.lowercase())
    val needsCreateNew = normalized.isNotEmpty() && !exactExists
    val maxMatches = if (needsCreateNew) 5 else 6
    val matches = pool.filter { tag ->
        !excludedLower.contains(tag.lowercase()) && (
            tag.lowercase().contains(lowerQuery) ||
                XmpEditorHelper.formatTagHierarchy(tag, delimiter).lowercase().contains(lowerQuery)
            )
    }.sortedWith(
        compareByDescending<String> { XmpEditorHelper.getTagLeaf(it, delimiter).lowercase().startsWith(lowerQuery) }
            .thenByDescending { counts[it] ?: 0 }
            .thenBy { it.lowercase() }
    ).take(maxMatches)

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

    if (needsCreateNew) {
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
    val needsCreateNew = trimmed.isNotEmpty() && !people.any { it.name.equals(trimmed, ignoreCase = true) }
    val maxMatches = if (needsCreateNew) 5 else 6
    val matches = people.filter { p ->
        lower.isEmpty() || p.name.lowercase().contains(lower)
    }.sortedWith(
        compareByDescending<com.example.data.XmpKnownPerson> { lower.isNotEmpty() && it.name.lowercase().startsWith(lower) }
            .thenByDescending { it.count }
            .thenBy { it.name.lowercase() }
    ).take(maxMatches)

    val result = matches.map { p ->
        XmpAutocompleteOption(
            value = p.name,
            label = p.name,
            count = p.count
        )
    }.toMutableList()

    if (needsCreateNew) {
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

@Composable
private fun colorLabelLocalizedName(labelId: String): String {
    return when (labelId.lowercase()) {
        "red" -> stringResource(R.string.xmp_color_label_red)
        "yellow" -> stringResource(R.string.xmp_color_label_yellow)
        "green" -> stringResource(R.string.xmp_color_label_green)
        "blue" -> stringResource(R.string.xmp_color_label_blue)
        "purple" -> stringResource(R.string.xmp_color_label_purple)
        else -> labelId
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun XmpColorLabelRow(
    selectedLabel: String,
    onLabelChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    isModified: Boolean = false,
    enabled: Boolean = true,
    showClearButton: Boolean = true,
    forceShowClearButton: Boolean = false,
    testTagPrefix: String = "xmp_color_label"
) {
    val normalizedActive = remember(selectedLabel) {
        XmpEditorHelper.normalizeColorLabel(selectedLabel).orEmpty()
    }
    val matchedStandard = remember(normalizedActive) {
        XmpEditorHelper.STANDARD_COLOR_LABELS.any { it.id.equals(normalizedActive, ignoreCase = true) }
    }
    val borderColor = if (isModified) {
        XmpUnsavedGreenColor
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
    }
    val borderWidth = if (isModified) 1.5.dp else 1.dp
    val ringColor = MaterialTheme.colorScheme.onSurface

    FlowRow(
        modifier = modifier.testTag("${testTagPrefix}_row"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(borderWidth, borderColor)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 4.dp)
            ) {
                XmpEditorHelper.STANDARD_COLOR_LABELS.forEach { def ->
                    val isActive = normalizedActive.equals(def.id, ignoreCase = true)
                    val localizedName = colorLabelLocalizedName(def.id)
                    val swatchColor = Color(def.colorHex)
                    val checkTint = if (swatchColor.luminance() > 0.55f) Color.Black else Color.White
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable(
                                enabled = enabled,
                                role = Role.RadioButton
                            ) {
                                onLabelChange(if (isActive) "" else def.id)
                            }
                            .semantics {
                                contentDescription = localizedName
                                selected = isActive
                            }
                            .testTag("${testTagPrefix}_${def.id}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(if (isActive) 28.dp else 24.dp)
                                .then(
                                    if (isActive) {
                                        Modifier
                                            .border(2.dp, ringColor, CircleShape)
                                            .padding(2.dp)
                                    } else {
                                        Modifier
                                    }
                                )
                                .clip(CircleShape)
                                .background(
                                    if (enabled) swatchColor else swatchColor.copy(alpha = 0.4f)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isActive) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = checkTint,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (showClearButton && (normalizedActive.isNotEmpty() || forceShowClearButton) && enabled) {
            IconButton(
                onClick = { onLabelChange("") },
                enabled = enabled && (normalizedActive.isNotEmpty() || forceShowClearButton),
                modifier = Modifier
                    .align(Alignment.CenterVertically)
                    .testTag("${testTagPrefix}_clear")
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.xmp_color_label_clear),
                    tint = if (normalizedActive.isNotEmpty() || forceShowClearButton) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                    },
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        if (normalizedActive.isNotEmpty() && !matchedStandard) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .align(Alignment.CenterVertically)
                    .testTag("${testTagPrefix}_custom_chip")
            ) {
                Text(
                    text = normalizedActive,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }
        }
    }
}

data class XmpSuggestedTagItem(
    val tag: String,
    val score: Float = 0f
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun XmpSuggestedTagsSection(
    title: String,
    items: List<XmpSuggestedTagItem>,
    activeTags: List<String>,
    delimiter: String,
    onToggleTag: (String) -> Unit,
    modifier: Modifier = Modifier,
    isLoading: Boolean = false,
    loadingText: String? = null,
    emptyText: String? = null,
    errorText: String? = null,
    onRetry: (() -> Unit)? = null,
    enabled: Boolean = true,
    sectionTestTag: String = "xmp_suggested_tags_section",
    retryTestTag: String = "xmp_suggested_tags_retry",
    chipTagPrefix: String = "xmp_suggested_tag"
) {
    val showEmpty = items.isEmpty() && !isLoading && errorText.isNullOrBlank() && !emptyText.isNullOrBlank()
    if (items.isEmpty() && !isLoading && errorText.isNullOrBlank() && !showEmpty) {
        return
    }

    Column(modifier = modifier.fillMaxWidth().testTag(sectionTestTag)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items.forEach { item ->
                val isActive = activeTags.any { it.equals(item.tag, ignoreCase = true) }
                val leaf = XmpEditorHelper.getTagLeaf(item.tag, delimiter)
                val hierarchy = XmpEditorHelper.formatTagHierarchy(item.tag, delimiter)
                val pct = if (item.score > 0f) (item.score * 100f).roundToInt() else 0
                val cd = if (pct > 0) "$hierarchy ($pct%)" else hierarchy
                FilterChip(
                    selected = isActive,
                    enabled = enabled,
                    onClick = { onToggleTag(item.tag) },
                    label = {
                        Text(
                            text = if (pct > 0) "$leaf · $pct%" else leaf,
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
                    },
                    modifier = Modifier
                        .semantics { contentDescription = cd }
                        .testTag("${chipTagPrefix}_$leaf")
                )
            }

            if (isLoading) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .align(Alignment.CenterVertically)
                        .padding(vertical = 4.dp)
                ) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(14.dp)
                    )
                    if (!loadingText.isNullOrBlank()) {
                        Text(
                            text = loadingText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else if (!errorText.isNullOrBlank() && items.isEmpty()) {
                Text(
                    text = errorText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterVertically)
                )
                if (onRetry != null) {
                    IconButton(
                        onClick = onRetry,
                        enabled = enabled,
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .testTag(retryTestTag)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.retry),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            } else if (showEmpty && !emptyText.isNullOrBlank()) {
                Text(
                    text = emptyText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .align(Alignment.CenterVertically)
                        .padding(vertical = 4.dp)
                )
            }
        }
    }
}

