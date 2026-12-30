package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.ZoomInMap
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.ApiMedia
import com.example.findActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapBrowserDialog(
    mediaList: List<ApiMedia>,
    viewModel: GalleryViewModel,
    onDismiss: () -> Unit,
    initialMediaId: String? = null
) {
    val tvCapabilities = com.example.util.rememberTvCapabilities()
    if (!tvCapabilities.allowMapView) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val geotaggedMedia = remember(mediaList) {
        mediaList.filter { media ->
            val gps = media.metadata?.gps ?: return@filter false
            gps.latitude.isFinite() && gps.longitude.isFinite() &&
                gps.latitude in -90.0..90.0 && gps.longitude in -180.0..180.0
        }
    }

    var showProviderMenu by remember { mutableStateOf(false) }
    var selectedProvider by remember { mutableStateOf(MapProvider.BASE) }
    var showTravelTrack by remember { mutableStateOf(true) }
    var isPlaying by remember { mutableStateOf(false) }

    BackHandler {
        if (showProviderMenu) {
            showProviderMenu = false
        } else {
            onDismiss()
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (geotaggedMedia.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .testTag("map_empty_state")
                ) {
                    EmptyStateView(
                        title = stringResource(R.string.no_geotagged_media),
                        subtitle = stringResource(R.string.no_geotagged_media_subtitle),
                        icon = Icons.Default.LocationOff,
                        illustration = EmptyStateIllustration.MEMORIES,
                        actionLabel = stringResource(R.string.close),
                        onAction = onDismiss
                    )
                }
            } else {
                MapViewContainer(
                    geotaggedMedia = geotaggedMedia,
                    mediaList = mediaList,
                    viewModel = viewModel,
                    selectedProvider = selectedProvider,
                    onSelectProvider = { selectedProvider = it },
                    showTravelTrack = showTravelTrack,
                    onToggleTravelTrack = { showTravelTrack = !showTravelTrack },
                    showProviderMenu = showProviderMenu,
                    onShowProviderMenuChange = { showProviderMenu = it },
                    isPlaying = isPlaying,
                    onPlayingChange = { isPlaying = it },
                    onDismiss = onDismiss,
                    initialMediaId = initialMediaId
                )
            }
        }
    }
}

@Composable
private fun MapViewContainer(
    geotaggedMedia: List<ApiMedia>,
    mediaList: List<ApiMedia>,
    viewModel: GalleryViewModel,
    selectedProvider: MapProvider,
    onSelectProvider: (MapProvider) -> Unit,
    showTravelTrack: Boolean,
    onToggleTravelTrack: () -> Unit,
    showProviderMenu: Boolean,
    onShowProviderMenuChange: (Boolean) -> Unit,
    isPlaying: Boolean,
    onPlayingChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    initialMediaId: String? = null
) {
    val context = LocalContext.current
    val unknownLabel = stringResource(R.string.unknown)
    val scope = rememberCoroutineScope()

    val sortedMedia = remember(geotaggedMedia) {
        geotaggedMedia
            .distinctBy { it.mapStableKey() }
            .sortedBy {
                DateUtils.getLocalTimeMs(it.metadata?.creationDate, it.metadata?.creationDateOffset, isVideo = it.isVideo)
            }
    }
    var activeMediaId by remember(sortedMedia, initialMediaId) {
        val resolvedInitial = initialMediaId?.takeIf { id ->
            sortedMedia.any { it.mapStableKey() == id }
        }
        mutableStateOf(resolvedInitial ?: sortedMedia.firstOrNull()?.mapStableKey())
    }
    val initialIndex = remember(sortedMedia, initialMediaId) {
        val idx = sortedMedia.indexOfFirst { it.mapStableKey() == initialMediaId }
        if (idx == -1) 0 else idx
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    val mapSlideDuration by viewModel.slideshowDuration.collectAsState()

    val startGps = remember(sortedMedia, initialMediaId) {
        val matching = initialMediaId?.let { id -> sortedMedia.find { it.mapStableKey() == id } }
        (matching ?: sortedMedia.firstOrNull())?.metadata?.gps
    }
    val cameraState = remember(startGps) {
        NativeMapCameraState(
            initialLat = startGps?.latitude ?: 0.0,
            initialLon = startGps?.longitude ?: 0.0,
            initialZoom = if (initialMediaId != null) 14.0 else 10.0
        )
    }

    val activeServerUrl = viewModel.getActiveServerUrl()
    val thumbSuffix = viewModel.prefs.thumbnailPathSuffix

    // Keep screen on during active track playback
    val view = LocalView.current
    val window = remember(view) { context.findActivity()?.window }

    DisposableEffect(isPlaying, window) {
        if (isPlaying) {
            runCatching {
                window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        onDispose {
            runCatching {
                window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    DisposableEffect(window) {
        runCatching {
            window?.let { win ->
                androidx.core.view.WindowInsetsControllerCompat(win, win.decorView).let { controller ->
                    controller.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                }
            }
        }
        onDispose { }
    }

    val currentIsPlaying by rememberUpdatedState(isPlaying)
    val currentMapSlideDuration by rememberUpdatedState(mapSlideDuration)
    val currentOnPlayingChange by rememberUpdatedState(onPlayingChange)

    // Scroll timeline whenever activeMediaId changes, and pan/zoom only on manual selection
    var hasHandledInitialActive by remember(sortedMedia, initialMediaId) { mutableStateOf(false) }
    LaunchedEffect(activeMediaId, sortedMedia) {
        val currentId = activeMediaId ?: return@LaunchedEffect
        val index = sortedMedia.indexOfFirst { it.mapStableKey() == currentId }
        if (index >= 0) {
            runCatching { listState.animateScrollToItem(index) }
                .onFailure {
                    if (it !is kotlinx.coroutines.CancellationException) {
                        runCatching { listState.scrollToItem(index) }
                    }
                }
        }
        val shouldSkipInitialZoom = !hasHandledInitialActive && initialMediaId == null && sortedMedia.size > 1
        hasHandledInitialActive = true
        if (!currentIsPlaying && !shouldSkipInitialZoom) {
            val media = sortedMedia.find { it.mapStableKey() == currentId }
            val gps = media?.metadata?.gps
            if (gps != null && gps.latitude.isFinite() && gps.longitude.isFinite()) {
                cameraState.launchAnimateTo(
                    scope = scope,
                    lat = gps.latitude,
                    lon = gps.longitude,
                    targetZoom = cameraState.zoom.coerceAtLeast(13.0),
                    durationMs = 450
                )
            }
        }
    }

    // Chronological route playback loop (never touches listState directly to avoid MutatorMutex cancellation)
    LaunchedEffect(isPlaying, sortedMedia) {
        if (!isPlaying || sortedMedia.isEmpty()) return@LaunchedEffect

        cameraState.cancelAnimation()

        val activeIdx = sortedMedia.indexOfFirst { it.mapStableKey() == activeMediaId }
        var currentIndex = when {
            activeIdx == -1 -> 0
            activeIdx == sortedMedia.lastIndex -> 0
            else -> {
                val activeGps = sortedMedia[activeIdx].metadata?.gps
                if (activeGps != null && activeGps.latitude.isFinite() && activeGps.longitude.isFinite() && cameraState.zoom >= 12.5) {
                    val norm = latLonToNormalized(activeGps.latitude, activeGps.longitude)
                    val dxNorm = shortestNormalizedDeltaX(cameraState.centerNormX, norm.x)
                    val dyNorm = norm.y - cameraState.centerNormY
                    val worldPx = 256.0 * Math.pow(2.0, cameraState.zoom)
                    val distPx = kotlin.math.hypot(dxNorm * worldPx, dyNorm * worldPx)
                    if (distPx < 48.0) activeIdx + 1 else activeIdx
                } else {
                    activeIdx
                }
            }
        }

        while (currentIsPlaying && currentIndex < sortedMedia.size) {
            val media = sortedMedia[currentIndex]
            activeMediaId = media.mapStableKey()
            val gps = media.metadata?.gps
            val durationSec = currentMapSlideDuration.coerceIn(1, 30)
            if (gps != null && gps.latitude.isFinite() && gps.longitude.isFinite()) {
                val targetZoom = cameraState.zoom.coerceAtLeast(13.5)
                val norm = latLonToNormalized(gps.latitude, gps.longitude)
                val worldPx = 256.0 * Math.pow(2.0, targetZoom)
                val distPx = kotlin.math.hypot(
                    shortestNormalizedDeltaX(cameraState.centerNormX, norm.x) * worldPx,
                    (norm.y - cameraState.centerNormY) * worldPx
                )
                val zoomDelta = kotlin.math.abs(targetZoom - cameraState.zoom)
                if (distPx > 24.0 || zoomDelta > 0.15) {
                    val flightMs = (durationSec * 450L).coerceIn(450L, 1800L).toInt()
                    cameraState.animateTo(
                        lat = gps.latitude,
                        lon = gps.longitude,
                        targetZoom = targetZoom,
                        durationMs = flightMs
                    )
                }
            }
            val dwellMs = (durationSec * 450L).coerceIn(650L, 4500L)
            delay(dwellMs)
            currentIndex++
        }
        if (currentIsPlaying) {
            currentOnPlayingChange(false)
        }
    }

    val activeMedia = remember(activeMediaId, sortedMedia) {
        sortedMedia.find { it.mapStableKey() == activeMediaId }
    }

    val currentSortedMediaState = rememberUpdatedState(sortedMedia)
    val currentActiveMediaIdState = rememberUpdatedState(activeMediaId)
    val currentActiveMediaState = rememberUpdatedState(activeMedia)
    val currentCameraStateHolder = rememberUpdatedState(cameraState)
    val currentOnActiveMediaSelected by rememberUpdatedState<(String) -> Unit> { selectedKey ->
        activeMediaId = selectedKey
    }
    val currentShowTravelTrackState = rememberUpdatedState(showTravelTrack)
    val currentSelectedProviderState = rememberUpdatedState(selectedProvider)
    val currentShowProviderMenu by rememberUpdatedState(showProviderMenu)
    val currentOnSelectProvider by rememberUpdatedState(onSelectProvider)
    val currentOnToggleTravelTrack by rememberUpdatedState(onToggleTravelTrack)
    val currentOnShowProviderMenuChange by rememberUpdatedState(onShowProviderMenuChange)
    val currentOnDismiss by rememberUpdatedState(onDismiss)

    val mapPane = remember {
        movableContentOf<Modifier, Boolean> { paneModifier, isSideBySide ->
            Box(modifier = paneModifier) {
                NativeSlippyMapCanvas(
                    sortedMedia = currentSortedMediaState.value,
                    activeMediaId = currentActiveMediaIdState.value,
                    selectedProvider = currentSelectedProviderState.value,
                    showTravelTrack = currentShowTravelTrackState.value,
                    cameraState = currentCameraStateHolder.value,
                    viewModel = viewModel,
                    onMediaSelected = { selected ->
                        currentOnActiveMediaSelected(selected.mapStableKey())
                        currentOnPlayingChange(false)
                    },
                    onUserInteraction = {
                        if (currentIsPlaying) {
                            currentCameraStateHolder.value.cancelAnimation()
                            currentOnPlayingChange(false)
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // Persistent Floating Close button (Top-Start of map pane)
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
                    tonalElevation = 4.dp,
                    shadowElevation = 4.dp,
                    border = BorderStroke(
                        width = 0.75.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                    ),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .windowInsetsPadding(
                            WindowInsets.statusBars.union(WindowInsets.displayCutout)
                                .only(WindowInsetsSides.Top + WindowInsetsSides.Start)
                        )
                        .padding(16.dp)
                ) {
                    IconButton(
                        onClick = currentOnDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .tvFocus(shape = CircleShape)
                            .testTag("map_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.close_map),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                // Persistent Floating Route Toggle & Layer Selector (Top-End of map pane)
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .windowInsetsPadding(
                            WindowInsets.statusBars.union(WindowInsets.displayCutout).only(
                                if (isSideBySide) WindowInsetsSides.Top
                                else WindowInsetsSides.Top + WindowInsetsSides.End
                            )
                        )
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val trackEnabled = currentShowTravelTrackState.value
                    Surface(
                        shape = CircleShape,
                        color = if (trackEnabled) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.95f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f)
                        },
                        tonalElevation = 4.dp,
                        shadowElevation = 4.dp,
                        border = BorderStroke(
                            width = if (trackEnabled) 1.dp else 0.75.dp,
                            color = if (trackEnabled) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            }
                        )
                    ) {
                        IconButton(
                            onClick = { currentOnToggleTravelTrack() },
                            modifier = Modifier
                                .size(48.dp)
                                .tvFocus(shape = CircleShape)
                                .testTag("map_travel_track_toggle")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Route,
                                contentDescription = stringResource(
                                    if (trackEnabled) R.string.hide_travel_track else R.string.show_travel_track
                                ),
                                tint = if (trackEnabled) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }

                    Box {
                        val activeProvider = currentSelectedProviderState.value
                        Surface(
                            shape = CircleShape,
                            color = if (currentShowProviderMenu) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.95f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f)
                            },
                            tonalElevation = 4.dp,
                            shadowElevation = 4.dp,
                            border = BorderStroke(
                                width = if (currentShowProviderMenu) 1.dp else 0.75.dp,
                                color = if (currentShowProviderMenu) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                }
                            )
                        ) {
                            IconButton(
                                onClick = { currentOnShowProviderMenuChange(true) },
                                modifier = Modifier
                                    .size(48.dp)
                                    .tvFocus(shape = CircleShape)
                                    .testTag("map_menu_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Layers,
                                    contentDescription = stringResource(R.string.map_layers),
                                    tint = if (currentShowProviderMenu) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = currentShowProviderMenu,
                            onDismissRequest = { currentOnShowProviderMenuChange(false) },
                            shape = RoundedCornerShape(16.dp),
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.width(220.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Layers,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.map_style),
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.primary,
                                    textAlign = TextAlign.Center
                                )
                            }
                            HorizontalDivider(
                                modifier = Modifier.padding(bottom = 4.dp),
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                            )
                            MapProvider.values().forEach { provider ->
                                val isSelected = activeProvider == provider
                                val providerLabel = stringResource(provider.labelResId)
                                DropdownMenuItem(
                                    onClick = {
                                        currentOnSelectProvider(provider)
                                        currentOnShowProviderMenuChange(false)
                                    },
                                    modifier = Modifier
                                        .testTag("map_provider_${provider.name.lowercase()}")
                                        .then(
                                            if (isSelected) {
                                                Modifier.background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f))
                                            } else Modifier
                                        ),
                                    text = {
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Card(
                                                modifier = Modifier.size(width = 140.dp, height = 90.dp),
                                                shape = RoundedCornerShape(12.dp),
                                                colors = GalleryCardDefaults.previewCardColors(),
                                                elevation = GalleryCardDefaults.previewCardElevation(),
                                                border = GalleryCardDefaults.previewCardBorder(isSelected = isSelected)
                                            ) {
                                                AsyncImage(
                                                    model = provider.previewUrl,
                                                    contentDescription = stringResource(R.string.map_preview_cd, providerLabel),
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .background(MaterialTheme.colorScheme.surfaceContainer),
                                                    contentScale = ContentScale.Crop
                                                )
                                            }

                                            Spacer(modifier = Modifier.height(6.dp))

                                            Text(
                                                text = providerLabel,
                                                style = if (isSelected) {
                                                    MaterialTheme.typography.labelLarge.copy(
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.primary
                                                    )
                                                } else {
                                                    MaterialTheme.typography.bodyMedium
                                                },
                                                textAlign = TextAlign.Center,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }

                // Floating Controls Column (Zoom +, Zoom -, and Re-center)
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .windowInsetsPadding(
                            if (isSideBySide) WindowInsets(0)
                            else WindowInsets.displayCutout.only(WindowInsetsSides.End)
                        )
                        .padding(end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    SmallFloatingActionButton(
                        onClick = {
                            if (currentIsPlaying) currentOnPlayingChange(false)
                            currentCameraStateHolder.value.launchZoomBy(scope, +1.0)
                        },
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .size(48.dp)
                            .tvFocus(shape = RoundedCornerShape(12.dp))
                            .testTag("map_zoom_in_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = stringResource(R.string.zoom_in)
                        )
                    }

                    SmallFloatingActionButton(
                        onClick = {
                            if (currentIsPlaying) currentOnPlayingChange(false)
                            currentCameraStateHolder.value.launchZoomBy(scope, -1.0)
                        },
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .size(48.dp)
                            .tvFocus(shape = RoundedCornerShape(12.dp))
                            .testTag("map_zoom_out_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Remove,
                            contentDescription = stringResource(R.string.zoom_out)
                        )
                    }

                    SmallFloatingActionButton(
                        onClick = {
                            if (currentIsPlaying) currentOnPlayingChange(false)
                            val gps = currentActiveMediaState.value?.metadata?.gps
                                ?: currentSortedMediaState.value.firstOrNull()?.metadata?.gps
                            val cam = currentCameraStateHolder.value
                            if (gps != null && gps.latitude.isFinite() && gps.longitude.isFinite()) {
                                cam.launchAnimateTo(
                                    scope = scope,
                                    lat = gps.latitude,
                                    lon = gps.longitude,
                                    targetZoom = cam.zoom.coerceAtLeast(14.0),
                                    durationMs = 450
                                )
                            }
                        },
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .size(48.dp)
                            .tvFocus(shape = RoundedCornerShape(12.dp))
                            .testTag("map_center_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.ZoomInMap,
                            contentDescription = stringResource(R.string.center_map)
                        )
                    }
                }
            }
        }
    }

    val previewCardContent: @Composable (Modifier) -> Unit = { cardModifier ->
        val media = activeMedia
        if (media != null) {
            Card(
                onClick = { viewModel.selectMedia(media, mediaList) },
                modifier = cardModifier
                    .tvFocus(shape = RoundedCornerShape(16.dp))
                    .testTag("map_preview_card"),
                shape = RoundedCornerShape(16.dp),
                colors = GalleryCardDefaults.previewCardColors(),
                elevation = GalleryCardDefaults.previewCardElevation(),
                border = GalleryCardDefaults.previewCardBorder()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    val cookies = viewModel.prefs.cookies
                    val thumbUrl = remember(media.id, media.parentPath, media.name, activeServerUrl, thumbSuffix) {
                        viewModel.getThumbnailUrl(media).let {
                            if (it.isNotBlank() && !it.startsWith("http")) "http://$it" else it
                        }
                    }
                    val cacheKey = "thumb_${media.id}_${media.name}"
                    val imgRequest = remember(thumbUrl, cookies, cacheKey) {
                        ImageRequest.Builder(context)
                            .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                            .diskCachePolicy(coil.request.CachePolicy.ENABLED)
                            .networkCachePolicy(coil.request.CachePolicy.ENABLED)
                            .memoryCacheKey(cacheKey)
                            .diskCacheKey(cacheKey)
                            .data(thumbUrl)
                            .apply {
                                if (cookies.isNotBlank()) {
                                    setHeader("Cookie", cookies)
                                }
                            }
                            .crossfade(true)
                            .build()
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                    ) {
                        AsyncImage(
                            model = imgRequest,
                            contentDescription = stringResource(R.string.active_media_preview),
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = media.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )

                        if (media.metadata?.creationDate != null) {
                            val dateStr = DateUtils.formatMediaDate(
                                media.metadata?.creationDate,
                                media.metadata?.creationDateOffset,
                                unknownLabel = unknownLabel,
                                isVideo = media.isVideo
                            )
                            Text(
                                text = dateStr,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val useSideBySide = activeMedia != null &&
                maxWidth >= 480.dp &&
                ((maxWidth >= 600.dp && maxWidth > maxHeight) || maxHeight < 460.dp)

            if (useSideBySide) {
                Row(modifier = Modifier.fillMaxSize()) {
                    mapPane(
                        Modifier
                            .fillMaxHeight()
                            .weight(0.62f),
                        true
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .weight(0.38f)
                            .windowInsetsPadding(
                                WindowInsets.statusBars.union(WindowInsets.displayCutout)
                                    .only(WindowInsetsSides.Top + WindowInsetsSides.End)
                            )
                            .padding(start = 12.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        previewCardContent(Modifier.fillMaxSize())
                    }
                }
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    mapPane(
                        Modifier
                            .fillMaxWidth()
                            .weight(if (activeMedia != null) 0.6f else 1.0f),
                        false
                    )
                    if (activeMedia != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(0.4f)
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            previewCardContent(
                                Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth()
                                    .widthIn(max = 600.dp)
                            )
                        }
                    }
                }
            }
        }

        // Timeline Section (LazyRow of thumbnails)
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(bottom = 8.dp)
            ) {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                )
                val currentIndex = sortedMedia.indexOfFirst { it.mapStableKey() == activeMediaId }
                val progress = if (sortedMedia.isEmpty()) 0f else {
                    if (currentIndex < 0) 0f else (currentIndex.toFloat() / (sortedMedia.size - 1).coerceAtLeast(1).toFloat())
                }
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalIconButton(
                        onClick = { onPlayingChange(!isPlaying) },
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier
                            .size(48.dp)
                            .tvFocus(shape = CircleShape)
                            .testTag("map_play_pause_button")
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (isPlaying) stringResource(R.string.pause) else stringResource(R.string.play)
                        )
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    LazyRow(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("map_timeline_row"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        itemsIndexed(sortedMedia, key = { index, media -> "${media.mapStableKey()}_$index" }) { index, media ->
                            val isSelected = activeMediaId == media.mapStableKey()
                            val cookies = viewModel.prefs.cookies
                            val thumbUrl = remember(media.id, media.parentPath, media.name, activeServerUrl, thumbSuffix) {
                                viewModel.getThumbnailUrl(media).let {
                                    if (it.isNotBlank() && !it.startsWith("http")) "http://$it" else it
                                }
                            }
                            val cacheKey = "thumb_${media.id}_${media.name}"
                            val imgRequest = remember(thumbUrl, cookies, cacheKey) {
                                ImageRequest.Builder(context)
                                    .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                                    .diskCachePolicy(coil.request.CachePolicy.ENABLED)
                                    .networkCachePolicy(coil.request.CachePolicy.ENABLED)
                                    .memoryCacheKey(cacheKey)
                                    .diskCacheKey(cacheKey)
                                    .data(thumbUrl)
                                    .apply {
                                        if (cookies.isNotBlank()) {
                                            setHeader("Cookie", cookies)
                                        }
                                    }
                                    .crossfade(true)
                                    .build()
                            }

                            val cornerRadius by viewModel.cornerRadius.collectAsState()
                            val thumbnailCornerRadius = cornerRadius.coerceAtMost(12).dp
                            var isFocused by remember { mutableStateOf(false) }
                            val surfaceStyle = GalleryCardDefaults.mediaCardSurfaceStyle(
                                cornerRadius = thumbnailCornerRadius,
                                isSelected = isSelected,
                                isFocused = isFocused
                            )
                            Surface(
                                onClick = {
                                    activeMediaId = media.mapStableKey()
                                    onPlayingChange(false)
                                },
                                modifier = Modifier
                                    .size(64.dp)
                                    .onFocusChanged { isFocused = it.isFocused }
                                    .tvFocus(shape = surfaceStyle.shape)
                                    .testTag("map_timeline_item_$index"),
                                shape = surfaceStyle.shape,
                                color = surfaceStyle.containerColor,
                                contentColor = surfaceStyle.contentColor,
                                tonalElevation = surfaceStyle.tonalElevation,
                                shadowElevation = surfaceStyle.shadowElevation,
                                border = surfaceStyle.border
                            ) {
                                AsyncImage(
                                    model = imgRequest,
                                    contentDescription = stringResource(R.string.thumbnail_cd),
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

enum class MapProvider(@StringRes val labelResId: Int, val url: String, val attribution: String) {
    BASE(
        R.string.map_provider_base,
        "https://api.maptiler.com/maps/basic-v2/{z}/{x}/{y}.png?key=lZTC1a9vLiM26GQ9Vxmu",
        "© MapTiler © OpenStreetMap contributors"
    ),
    DARK_MATTER(
        R.string.map_provider_dark_matter,
        "https://api.maptiler.com/maps/dataviz-dark/{z}/{x}/{y}.png?key=lZTC1a9vLiM26GQ9Vxmu",
        "© MapTiler © OpenStreetMap contributors"
    ),
    STREETS(
        R.string.map_provider_streets,
        "https://api.maptiler.com/maps/streets-v2/{z}/{x}/{y}.png?key=lZTC1a9vLiM26GQ9Vxmu",
        "© MapTiler © OpenStreetMap contributors"
    ),
    TOPO(
        R.string.map_provider_topo,
        "https://api.maptiler.com/maps/topo-v2/{z}/{x}/{y}.png?key=lZTC1a9vLiM26GQ9Vxmu",
        "© MapTiler © OpenStreetMap contributors"
    ),
    SATELLITE(
        R.string.map_provider_satellite,
        "https://api.maptiler.com/maps/hybrid/{z}/{x}/{y}.jpg?key=lZTC1a9vLiM26GQ9Vxmu",
        "© MapTiler © OpenStreetMap contributors"
    );

    val previewUrl: String
        get() = when (this) {
            BASE -> "https://api.maptiler.com/maps/basic-v2/3/4/2.png?key=lZTC1a9vLiM26GQ9Vxmu"
            DARK_MATTER -> "https://api.maptiler.com/maps/dataviz-dark/3/4/2.png?key=lZTC1a9vLiM26GQ9Vxmu"
            STREETS -> "https://api.maptiler.com/maps/streets-v2/3/4/2.png?key=lZTC1a9vLiM26GQ9Vxmu"
            TOPO -> "https://api.maptiler.com/maps/topo-v2/3/4/2.png?key=lZTC1a9vLiM26GQ9Vxmu"
            SATELLITE -> "https://api.maptiler.com/maps/hybrid/3/4/2.jpg?key=lZTC1a9vLiM26GQ9Vxmu"
        }
}
