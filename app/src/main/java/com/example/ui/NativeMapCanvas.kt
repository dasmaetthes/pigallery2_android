package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.data.ApiMedia
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.tan

internal const val MIN_MAP_ZOOM = 2.0
internal const val MAX_MAP_ZOOM = 18.0
private const val LOGICAL_TILE_DP = 256f
private const val MAX_DIRECT_SPIDERFY_ITEMS = 12

internal fun ApiMedia.mapStableKey(): String =
    id?.toString() ?: "${parentPath.orEmpty()}/$name"

internal data class NormalizedCoord(val x: Double, val y: Double)

internal fun latLonToNormalized(lat: Double, lon: Double): NormalizedCoord {
    val safeLat = if (lat.isFinite()) lat else 0.0
    val safeLon = if (lon.isFinite()) lon else 0.0
    val clampedLat = safeLat.coerceIn(-85.05112878, 85.05112878)
    val normX = ((safeLon + 180.0) / 360.0).let { x -> ((x % 1.0) + 1.0) % 1.0 }
    val latRad = Math.toRadians(clampedLat)
    val normY = (0.5 - ln(tan(latRad) + 1.0 / cos(latRad)) / (2.0 * PI)).coerceIn(0.0, 1.0)
    return NormalizedCoord(normX, normY)
}

internal fun normalizedToLatLon(normX: Double, normY: Double): Pair<Double, Double> {
    val safeX = if (normX.isFinite()) normX else 0.5
    val safeY = if (normY.isFinite()) normY else 0.5
    val wrappedX = ((safeX % 1.0) + 1.0) % 1.0
    val lon = wrappedX * 360.0 - 180.0
    val clampedY = safeY.coerceIn(0.0, 1.0)
    val n = PI - 2.0 * PI * clampedY
    val lat = Math.toDegrees(atan(sinh(n)))
    return lat to lon
}

internal fun shortestNormalizedDeltaX(fromX: Double, toX: Double): Double {
    if (!fromX.isFinite() || !toX.isFinite()) return 0.0
    var dx = toX - fromX
    if (dx > 0.5) dx -= 1.0
    if (dx < -0.5) dx += 1.0
    return dx
}

internal fun buildTileUrl(template: String, zoom: Int, x: Int, y: Int): String {
    val sub = charArrayOf('a', 'b', 'c', 'd')[((x + y) and 3)]
    return template
        .replace("{s}", sub.toString())
        .replace("{z}", zoom.toString())
        .replace("{x}", x.toString())
        .replace("{y}", y.toString())
}

@Immutable
internal data class ProjectedMapMarker(
    val media: ApiMedia,
    val id: String,
    val uniqueKey: String,
    val norm: NormalizedCoord,
    val screenX: Float,
    val screenY: Float
)

@Immutable
internal data class MapMarkerCluster(
    val id: String,
    val centerScreenX: Float,
    val centerScreenY: Float,
    val items: List<ProjectedMapMarker>,
    val containsActive: Boolean
) {
    val representative: ProjectedMapMarker
        get() = items.first()
}

internal fun clusterProjectedMarkers(
    markers: List<ProjectedMapMarker>,
    activeMediaId: String?,
    clusterRadiusPx: Float
): List<MapMarkerCluster> {
    if (markers.isEmpty()) return emptyList()
    val radiusSq = clusterRadiusPx * clusterRadiusPx
    val clusters = mutableListOf<MutableList<ProjectedMapMarker>>()
    val centersX = mutableListOf<Double>()
    val centersY = mutableListOf<Double>()

    // Prioritize the active marker so it anchors its cluster cleanly
    val ordered = if (activeMediaId != null) {
        val active = markers.firstOrNull { it.id == activeMediaId }
        if (active != null) listOf(active) + markers.filter { it.id != activeMediaId } else markers
    } else {
        markers
    }

    for (marker in ordered) {
        var bestIdx = -1
        var bestDistSq = Double.MAX_VALUE
        for (i in clusters.indices) {
            val dx = marker.screenX - centersX[i]
            val dy = marker.screenY - centersY[i]
            val dSq = dx * dx + dy * dy
            if (dSq <= radiusSq && dSq < bestDistSq) {
                bestDistSq = dSq
                bestIdx = i
            }
        }
        if (bestIdx >= 0) {
            val list = clusters[bestIdx]
            val oldSize = list.size
            list.add(marker)
            centersX[bestIdx] = (centersX[bestIdx] * oldSize + marker.screenX) / (oldSize + 1)
            centersY[bestIdx] = (centersY[bestIdx] * oldSize + marker.screenY) / (oldSize + 1)
        } else {
            clusters.add(mutableListOf(marker))
            centersX.add(marker.screenX.toDouble())
            centersY.add(marker.screenY.toDouble())
        }
    }

    return clusters.mapIndexed { idx, items ->
        val hasActive = activeMediaId != null && items.any { it.id == activeMediaId }
        val key = if (items.size == 1) "single_${items.first().uniqueKey}" else "cluster_${items.first().uniqueKey}_${items.size}_$idx"
        MapMarkerCluster(
            id = key,
            centerScreenX = centersX[idx].toFloat(),
            centerScreenY = centersY[idx].toFloat(),
            items = items,
            containsActive = hasActive
        )
    }
}

internal sealed interface ClusterExpansionAction {
    data class ZoomToBounds(
        val centerLat: Double,
        val centerLon: Double,
        val targetZoom: Double
    ) : ClusterExpansionAction

    data class SpiderfyInPlace(
        val anchorNorm: NormalizedCoord
    ) : ClusterExpansionAction
}

@Immutable
internal data class SpiderfiedClusterState(
    val anchorNorm: NormalizedCoord,
    val items: List<Pair<ApiMedia, String>>,
    val openedAtZoom: Double
)

private fun wouldSplitAtZoom(
    coords: List<NormalizedCoord>,
    anchor: NormalizedCoord,
    targetZoom: Double,
    tileSizePx: Float,
    clusterRadiusPx: Float
): Boolean {
    if (coords.size <= 1) return false
    val worldPx = tileSizePx * 2.0.pow(targetZoom)
    val radiusSq = clusterRadiusPx * clusterRadiusPx
    val centersX = mutableListOf<Double>()
    val centersY = mutableListOf<Double>()
    val counts = mutableListOf<Int>()

    for (c in coords) {
        val sx = shortestNormalizedDeltaX(anchor.x, c.x) * worldPx
        val sy = (c.y - anchor.y) * worldPx
        var bestIdx = -1
        var bestDistSq = Double.MAX_VALUE
        for (i in centersX.indices) {
            val dx = sx - centersX[i]
            val dy = sy - centersY[i]
            val dSq = dx * dx + dy * dy
            if (dSq <= radiusSq && dSq < bestDistSq) {
                bestDistSq = dSq
                bestIdx = i
            }
        }
        if (bestIdx >= 0) {
            val count = counts[bestIdx]
            centersX[bestIdx] = (centersX[bestIdx] * count + sx) / (count + 1)
            centersY[bestIdx] = (centersY[bestIdx] * count + sy) / (count + 1)
            counts[bestIdx] = count + 1
        } else {
            centersX.add(sx)
            centersY.add(sy)
            counts.add(1)
            if (centersX.size >= 2) return true
        }
    }
    return centersX.size >= 2
}

/**
 * Decides whether clicking a cluster should zoom directly to its split bounds
 * or expand in-place (spiderfy) when photos are co-located, stay merged even at max zoom,
 * or zoom is already near max.
 */
internal fun computeClusterExpansionTarget(
    coords: List<NormalizedCoord>,
    currentZoom: Double,
    viewportWidth: Float,
    viewportHeight: Float,
    tileSizePx: Float,
    clusterRadiusPx: Float
): ClusterExpansionAction {
    require(coords.isNotEmpty()) { "Cluster coordinates must not be empty" }

    val refX = coords.first().x
    var minDx = 0.0
    var maxDx = 0.0
    var minY = coords.first().y
    var maxY = coords.first().y

    for (c in coords) {
        val dx = shortestNormalizedDeltaX(refX, c.x)
        minDx = min(minDx, dx)
        maxDx = max(maxDx, dx)
        minY = min(minY, c.y)
        maxY = max(maxY, c.y)
    }

    val spanX = (maxDx - minDx).coerceAtLeast(0.0)
    val spanY = (maxY - minY).coerceAtLeast(0.0)
    val maxSpan = max(spanX, spanY)
    val centerNormX = (((refX + (minDx + maxDx) / 2.0) % 1.0) + 1.0) % 1.0
    val centerNormY = ((minY + maxY) / 2.0).coerceIn(0.02, 0.98)
    val anchor = NormalizedCoord(centerNormX, centerNormY)

    // Check if even maximum zoom cannot separate the cluster beyond the cluster merge threshold
    val maxWorldPx = tileSizePx * 2.0.pow(MAX_MAP_ZOOM)
    val maxSpanAtMaxZoomPx = maxSpan * maxWorldPx
    if (maxSpanAtMaxZoomPx <= clusterRadiusPx * 1.35 || currentZoom >= MAX_MAP_ZOOM - 0.35) {
        return ClusterExpansionAction.SpiderfyInPlace(anchor)
    }

    val safeWidth = viewportWidth.coerceAtLeast(1f)
    val safeHeight = viewportHeight.coerceAtLeast(1f)
    val zoomX = if (spanX > 1e-9) {
        ln((safeWidth * 0.62) / (tileSizePx * spanX)) / ln(2.0)
    } else {
        MAX_MAP_ZOOM
    }
    val zoomY = if (spanY > 1e-9) {
        ln((safeHeight * 0.62) / (tileSizePx * spanY)) / ln(2.0)
    } else {
        MAX_MAP_ZOOM
    }
    val fitZoom = min(zoomX, zoomY)
    val minSplitZoom = ln((clusterRadiusPx * 1.65) / (tileSizePx * maxSpan)) / ln(2.0)
    var targetZoom = maxOf(fitZoom, minSplitZoom, currentZoom + 2.0).coerceIn(MIN_MAP_ZOOM, MAX_MAP_ZOOM)

    if (!targetZoom.isFinite() || targetZoom - currentZoom < 0.25) {
        return ClusterExpansionAction.SpiderfyInPlace(anchor)
    }

    // Ensure the selected targetZoom actually splits the cluster into >= 2 visual nodes;
    // if greedy clustering still merges them, escalate to MAX_MAP_ZOOM or spiderfy immediately.
    if (!wouldSplitAtZoom(coords, anchor, targetZoom, tileSizePx, clusterRadiusPx)) {
        if (currentZoom < MAX_MAP_ZOOM - 0.5 && wouldSplitAtZoom(coords, anchor, MAX_MAP_ZOOM, tileSizePx, clusterRadiusPx)) {
            targetZoom = MAX_MAP_ZOOM
        } else {
            return ClusterExpansionAction.SpiderfyInPlace(anchor)
        }
    }

    val (centerLat, centerLon) = normalizedToLatLon(centerNormX, centerNormY)
    return ClusterExpansionAction.ZoomToBounds(
        centerLat = centerLat,
        centerLon = centerLon,
        targetZoom = targetZoom
    )
}

/**
 * Computes non-overlapping radial ring offsets around a cluster anchor for in-place spiderfy expansion.
 */
internal fun computeSpiderfyOffsets(
    count: Int,
    baseRadiusPx: Float,
    itemDiameterPx: Float
): List<Offset> {
    if (count <= 0) return emptyList()
    if (count == 1) return listOf(Offset(0f, -baseRadiusPx))

    val minSpacing = itemDiameterPx * 1.18f
    if (count <= 8) {
        val radius = max(baseRadiusPx, (count * minSpacing) / (2.0 * PI).toFloat())
        return List(count) { i ->
            val angle = -PI / 2.0 + (2.0 * PI * i) / count
            Offset(
                x = (cos(angle) * radius).toFloat(),
                y = (sin(angle) * radius).toFloat()
            )
        }
    }

    val offsets = ArrayList<Offset>(count)
    var remaining = count
    var ringIndex = 0
    while (remaining > 0) {
        val radius = baseRadiusPx + ringIndex * (itemDiameterPx * 1.24f)
        val capacity = floor((2.0 * PI * radius) / minSpacing).toInt().coerceAtLeast(6)
        val ringCount = min(remaining, capacity)
        val angleOffset = if (ringIndex % 2 == 1) PI / ringCount else 0.0
        for (i in 0 until ringCount) {
            val angle = -PI / 2.0 + angleOffset + (2.0 * PI * i) / ringCount
            offsets.add(
                Offset(
                    x = (cos(angle) * radius).toFloat(),
                    y = (sin(angle) * radius).toFloat()
                )
            )
        }
        remaining -= ringCount
        ringIndex++
    }
    return offsets
}

/**
 * Holds and animates the native slippy-tile camera in Web Mercator normalized coordinates.
 */
@Stable
internal class NativeMapCameraState(
    initialLat: Double,
    initialLon: Double,
    initialZoom: Double = 10.0
) {
    private val initialNorm = latLonToNormalized(initialLat, initialLon)
    var centerNormX by mutableDoubleStateOf(initialNorm.x)
        private set
    var centerNormY by mutableDoubleStateOf(initialNorm.y)
        private set
    var zoom by mutableDoubleStateOf(initialZoom.coerceIn(MIN_MAP_ZOOM, MAX_MAP_ZOOM))
        private set

    private var animationJob: Job? = null

    fun cancelAnimation() {
        animationJob?.cancel()
        animationJob = null
    }

    fun snapTo(lat: Double, lon: Double, targetZoom: Double = zoom) {
        cancelAnimation()
        if (!lat.isFinite() || !lon.isFinite()) return
        val target = latLonToNormalized(lat, lon)
        centerNormX = target.x
        centerNormY = target.y
        if (targetZoom.isFinite()) {
            zoom = targetZoom.coerceIn(MIN_MAP_ZOOM, MAX_MAP_ZOOM)
        }
    }

    fun applyTransform(
        centroid: Offset,
        pan: Offset,
        zoomChange: Float,
        viewportWidth: Float,
        viewportHeight: Float,
        tileSizePx: Float
    ) {
        cancelAnimation()
        if (viewportWidth <= 0f || viewportHeight <= 0f || tileSizePx <= 0f) return
        if (!centroid.x.isFinite() || !centroid.y.isFinite() || !pan.x.isFinite() || !pan.y.isFinite() || !zoomChange.isFinite()) return
        val oldZoom = zoom
        val oldWorldPx = tileSizePx * 2.0.pow(oldZoom)
        val anchorNormX = centerNormX + (centroid.x - viewportWidth / 2.0) / oldWorldPx
        val anchorNormY = centerNormY + (centroid.y - viewportHeight / 2.0) / oldWorldPx

        val zoomDelta = if (zoomChange > 0f) ln(zoomChange.toDouble()) / ln(2.0) else 0.0
        val newZoom = (oldZoom + zoomDelta).coerceIn(MIN_MAP_ZOOM, MAX_MAP_ZOOM)
        val newWorldPx = tileSizePx * 2.0.pow(newZoom)
        if (!newWorldPx.isFinite() || newWorldPx <= 0.0) return

        val newCenterX = anchorNormX - (centroid.x + pan.x - viewportWidth / 2.0) / newWorldPx
        val newCenterY = anchorNormY - (centroid.y + pan.y - viewportHeight / 2.0) / newWorldPx
        if (!newCenterX.isFinite() || !newCenterY.isFinite()) return

        zoom = newZoom
        centerNormX = ((newCenterX % 1.0) + 1.0) % 1.0
        centerNormY = newCenterY.coerceIn(0.02, 0.98)
    }

    fun panByPixels(dxPx: Float, dyPx: Float, tileSizePx: Float) {
        cancelAnimation()
        if (!dxPx.isFinite() || !dyPx.isFinite() || tileSizePx <= 0f) return
        val worldPx = tileSizePx * 2.0.pow(zoom)
        if (worldPx <= 0.0 || !worldPx.isFinite()) return
        centerNormX = (((centerNormX + dxPx / worldPx) % 1.0) + 1.0) % 1.0
        centerNormY = (centerNormY + dyPx / worldPx).coerceIn(0.02, 0.98)
    }

    suspend fun animateTo(
        lat: Double,
        lon: Double,
        targetZoom: Double = zoom,
        durationMs: Int = 550
    ) {
        cancelAnimation()
        if (!lat.isFinite() || !lon.isFinite()) return
        val startX = centerNormX
        val startY = centerNormY
        val startZoom = zoom
        val target = latLonToNormalized(lat, lon)
        val deltaX = shortestNormalizedDeltaX(startX, target.x)
        val clampedTargetY = target.y.coerceIn(0.02, 0.98)
        val safeTargetZoom = if (targetZoom.isFinite()) targetZoom else startZoom
        val clampedTargetZoom = safeTargetZoom.coerceIn(MIN_MAP_ZOOM, MAX_MAP_ZOOM)

        if (durationMs <= 0) {
            centerNormX = target.x
            centerNormY = clampedTargetY
            zoom = clampedTargetZoom
            return
        }

        val progress = Animatable(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = durationMs, easing = FastOutSlowInEasing)
        ) {
            val t = value.toDouble()
            centerNormX = (((startX + deltaX * t) % 1.0) + 1.0) % 1.0
            centerNormY = (startY + (clampedTargetY - startY) * t).coerceIn(0.02, 0.98)
            zoom = (startZoom + (clampedTargetZoom - startZoom) * t).coerceIn(MIN_MAP_ZOOM, MAX_MAP_ZOOM)
        }
    }

    fun launchAnimateTo(
        scope: CoroutineScope,
        lat: Double,
        lon: Double,
        targetZoom: Double = zoom,
        durationMs: Int = 550
    ) {
        if (!lat.isFinite() || !lon.isFinite()) return
        cancelAnimation()
        animationJob = scope.launch {
            animateTo(lat, lon, targetZoom, durationMs)
        }
    }

    fun launchZoomBy(scope: CoroutineScope, deltaZoom: Double) {
        if (!deltaZoom.isFinite()) return
        val (lat, lon) = normalizedToLatLon(centerNormX, centerNormY)
        launchAnimateTo(
            scope = scope,
            lat = lat,
            lon = lon,
            targetZoom = (zoom + deltaZoom).coerceIn(MIN_MAP_ZOOM, MAX_MAP_ZOOM),
            durationMs = 260
        )
    }

    fun fitPoints(
        coords: List<NormalizedCoord>,
        viewportWidth: Float,
        viewportHeight: Float,
        tileSizePx: Float,
        animateScope: CoroutineScope? = null
    ) {
        if (coords.isEmpty() || viewportWidth <= 0f || viewportHeight <= 0f || tileSizePx <= 0f) return
        if (coords.size == 1) {
            val (lat, lon) = normalizedToLatLon(coords.first().x, coords.first().y)
            if (animateScope != null) {
                launchAnimateTo(animateScope, lat, lon, targetZoom = 13.0, durationMs = 450)
            } else {
                snapTo(lat, lon, targetZoom = 13.0)
            }
            return
        }

        var minX = Double.MAX_VALUE
        var maxX = -Double.MAX_VALUE
        var minY = Double.MAX_VALUE
        var maxY = -Double.MAX_VALUE
        for (c in coords) {
            if (!c.x.isFinite() || !c.y.isFinite()) continue
            minX = min(minX, c.x)
            maxX = max(maxX, c.x)
            minY = min(minY, c.y)
            maxY = max(maxY, c.y)
        }
        if (!minX.isFinite() || !maxX.isFinite() || !minY.isFinite() || !maxY.isFinite()) return

        val spanX = (maxX - minX).coerceAtLeast(1e-6)
        val spanY = (maxY - minY).coerceAtLeast(1e-6)
        val padFactor = 0.78 // Leave generous padding for floating controls and markers
        val zoomX = ln((viewportWidth * padFactor) / (tileSizePx * spanX)) / ln(2.0)
        val zoomY = ln((viewportHeight * padFactor) / (tileSizePx * spanY)) / ln(2.0)
        val rawZoom = min(zoomX, zoomY)
        val targetZoom = if (rawZoom.isFinite()) rawZoom.coerceIn(MIN_MAP_ZOOM, 15.0) else 10.0
        val (centerLat, centerLon) = normalizedToLatLon((minX + maxX) / 2.0, (minY + maxY) / 2.0)

        if (animateScope != null) {
            launchAnimateTo(animateScope, centerLat, centerLon, targetZoom, durationMs = 450)
        } else {
            snapTo(centerLat, centerLon, targetZoom)
        }
    }
}

/**
 * Lightweight, bounded LRU in-memory + disk tile cache backed by OkHttp so map tiles load
 * smoothly without spawning Chromium WebView processes or risking renderer crashes.
 */
@Stable
internal class NativeMapTileStore(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val scope: CoroutineScope
) {
    private val memoryCache = LruCache<String, ImageBitmap>(56)
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val failedTiles = ConcurrentHashMap<String, Long>()
    @OptIn(ExperimentalCoroutinesApi::class)
    private val tileDispatcher = Dispatchers.IO.limitedParallelism(4)
    private val diskCacheDir: File by lazy {
        File(context.cacheDir, "native_map_tiles").apply { if (!exists()) mkdirs() }
    }

    var tileVersion by mutableIntStateOf(0)
        private set

    fun getCachedTile(key: String): ImageBitmap? = memoryCache.get(key)

    fun requestTile(provider: MapProvider, zoom: Int, x: Int, y: Int) {
        val key = tileCacheKey(provider, zoom, x, y)
        if (memoryCache.get(key) != null) return
        val failedAt = failedTiles[key]
        if (failedAt != null && System.currentTimeMillis() - failedAt < 20_000L) return
        if (!inFlight.add(key)) return

        scope.launch(tileDispatcher) {
            val diskFile = File(diskCacheDir, "$key.tile")
            try {
                var fromDisk = false
                val bytes: ByteArray? = if (diskFile.exists() && diskFile.length() > 0L) {
                    fromDisk = true
                    runCatching { diskFile.readBytes() }.getOrNull()
                } else {
                    val url = buildTileUrl(provider.url, zoom, x, y)
                    val request = Request.Builder()
                        .url(url)
                        .header("User-Agent", "PiGallery2Android/${com.example.BuildConfig.VERSION_NAME.ifBlank { "27.01" }} (Android)")
                        .build()
                    okHttpClient.newCall(request).execute().use { response ->
                        if (response.isSuccessful) {
                            response.body?.bytes()?.also { downloaded ->
                                if (downloaded.isNotEmpty()) {
                                    runCatching {
                                        val tmp = File(diskCacheDir, "$key.tmp")
                                        tmp.writeBytes(downloaded)
                                        if (!tmp.renameTo(diskFile)) {
                                            diskFile.writeBytes(downloaded)
                                            tmp.delete()
                                        }
                                    }
                                }
                            }
                        } else {
                            null
                        }
                    }
                }

                if (bytes != null && bytes.isNotEmpty()) {
                    val boundsOpts = BitmapFactory.Options().apply {
                        inJustDecodeBounds = true
                    }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
                    val sampleSize = computeTileSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, maxDim = 512)
                    val decodeOpts = BitmapFactory.Options().apply {
                        inPreferredConfig = Bitmap.Config.RGB_565
                        inSampleSize = sampleSize
                    }
                    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
                    if (bitmap != null && bitmap.width > 0 && bitmap.height > 0) {
                        memoryCache.put(key, bitmap.asImageBitmap())
                        failedTiles.remove(key)
                        withContext(Dispatchers.Main) {
                            tileVersion++
                        }
                    } else {
                        if (fromDisk) runCatching { diskFile.delete() }
                        failedTiles[key] = System.currentTimeMillis()
                    }
                } else {
                    if (fromDisk) runCatching { diskFile.delete() }
                    failedTiles[key] = System.currentTimeMillis()
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (oom: OutOfMemoryError) {
                memoryCache.evictAll()
                failedTiles[key] = System.currentTimeMillis()
            } catch (_: Throwable) {
                failedTiles[key] = System.currentTimeMillis()
            } finally {
                inFlight.remove(key)
            }
        }
    }

    private fun computeTileSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var sample = 1
        var w = width
        var h = height
        while (w > maxDim || h > maxDim) {
            sample *= 2
            w /= 2
            h /= 2
        }
        return sample
    }

    fun clearMemory() {
        memoryCache.evictAll()
        inFlight.clear()
    }

    companion object {
        fun tileCacheKey(provider: MapProvider, zoom: Int, x: Int, y: Int): String =
            "${provider.name}_${zoom}_${x}_${y}"
    }
}

/**
 * Pure Jetpack Compose interactive slippy-tile map with pinch/pan/double-tap gestures,
 * parent-tile fallback, travel track polyline + arrows, and clustered photo thumbnail markers.
 */
@Composable
internal fun NativeSlippyMapCanvas(
    sortedMedia: List<ApiMedia>,
    activeMediaId: String?,
    selectedProvider: MapProvider,
    showTravelTrack: Boolean,
    cameraState: NativeMapCameraState,
    viewModel: GalleryViewModel,
    onMediaSelected: (ApiMedia) -> Unit,
    onUserInteraction: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val tileStore = remember(context, viewModel.api.client) {
        NativeMapTileStore(context = context.applicationContext, okHttpClient = viewModel.api.client, scope = scope)
    }

    DisposableEffect(tileStore) {
        onDispose {
            tileStore.clearMemory()
        }
    }

    val tileSizePx = with(density) { LOGICAL_TILE_DP.dp.toPx() }
    val clusterRadiusPx = with(density) { 48.dp.toPx() }
    val activeServerUrl = viewModel.getActiveServerUrl()
    val thumbSuffix = viewModel.prefs.thumbnailPathSuffix
    val cookies = viewModel.prefs.cookies

    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary
    val onPrimaryColor = MaterialTheme.colorScheme.onPrimary
    val bgColor = MaterialTheme.colorScheme.background
    val gridLineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f)

    // Precompute normalized Web Mercator coordinates for all valid geotagged media once
    val normalizedItems = remember(sortedMedia) {
        sortedMedia.mapIndexedNotNull { index, media ->
            val gps = media.metadata?.gps ?: return@mapIndexedNotNull null
            if (!gps.latitude.isFinite() || !gps.longitude.isFinite() ||
                gps.latitude !in -90.0..90.0 || gps.longitude !in -180.0..180.0
            ) {
                return@mapIndexedNotNull null
            }
            val stableId = media.mapStableKey()
            Triple(
                media,
                stableId to "${stableId}#$index",
                latLonToNormalized(gps.latitude, gps.longitude)
            )
        }
    }

    var hasInitialFit by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .background(bgColor)
            .testTag("native_map_canvas")
    ) {
        val viewportW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val viewportH = constraints.maxHeight.toFloat().coerceAtLeast(1f)

        // Initial camera fit to show all markers cleanly when no specific initial photo was targeted
        LaunchedEffect(normalizedItems, viewportW, viewportH) {
            if (!hasInitialFit && normalizedItems.isNotEmpty() && viewportW > 1f && viewportH > 1f) {
                hasInitialFit = true
                if (activeMediaId == null || normalizedItems.size > 1) {
                    cameraState.fitPoints(
                        coords = normalizedItems.map { it.third },
                        viewportWidth = viewportW,
                        viewportHeight = viewportH,
                        tileSizePx = tileSizePx,
                        animateScope = null
                    )
                }
            }
        }

        val currentZoom = cameraState.zoom
        val currentCenterX = cameraState.centerNormX
        val currentCenterY = cameraState.centerNormY

        val worldPx = tileSizePx * 2.0.pow(currentZoom)

        // Project markers to screen coordinates
        val projectedMarkers = remember(normalizedItems, currentCenterX, currentCenterY, worldPx, viewportW, viewportH) {
            normalizedItems.mapNotNull { (media, idPair, norm) ->
                val dx = shortestNormalizedDeltaX(currentCenterX, norm.x)
                val sx = (viewportW / 2.0 + dx * worldPx).toFloat()
                val sy = (viewportH / 2.0 + (norm.y - currentCenterY) * worldPx).toFloat()
                if (!sx.isFinite() || !sy.isFinite()) return@mapNotNull null
                ProjectedMapMarker(
                    media = media,
                    id = idPair.first,
                    uniqueKey = idPair.second,
                    norm = norm,
                    screenX = sx,
                    screenY = sy
                )
            }
        }

        // Only cluster markers near/inside the visible viewport for crisp 60fps performance
        val marginPx = with(density) { 80.dp.toPx() }
        val visibleMarkers = remember(projectedMarkers, viewportW, viewportH, marginPx) {
            projectedMarkers.filter { m ->
                m.screenX >= -marginPx && m.screenX <= viewportW + marginPx &&
                    m.screenY >= -marginPx && m.screenY <= viewportH + marginPx
            }
        }

        var spiderfiedCluster by remember(sortedMedia) { mutableStateOf<SpiderfiedClusterState?>(null) }
        var clusterPickerItems by remember(sortedMedia) { mutableStateOf<List<Pair<ApiMedia, String>>?>(null) }

        // Automatically collapse spiderfy ring if zoom changes significantly (e.g. via +/- zoom buttons)
        LaunchedEffect(currentZoom) {
            val activeSpider = spiderfiedCluster
            if (activeSpider != null && abs(currentZoom - activeSpider.openedAtZoom) > 0.25) {
                spiderfiedCluster = null
            }
        }

        val spiderfiedIds = remember(spiderfiedCluster) {
            spiderfiedCluster?.items?.map { it.second }?.toSet().orEmpty()
        }
        val spiderBaseRadiusPx = with(density) { 58.dp.toPx() }
        val spiderItemDiameterPx = with(density) { 46.dp.toPx() }
        val allSpiderItems = spiderfiedCluster?.items.orEmpty()
        val hasSpiderOverflow = allSpiderItems.size > MAX_DIRECT_SPIDERFY_ITEMS
        val visibleSpiderItems = remember(allSpiderItems, hasSpiderOverflow) {
            if (hasSpiderOverflow) allSpiderItems.take(MAX_DIRECT_SPIDERFY_ITEMS - 1) else allSpiderItems
        }
        val spokeSlotCount = visibleSpiderItems.size + if (hasSpiderOverflow) 1 else 0
        val spiderOffsets = remember(spokeSlotCount, spiderBaseRadiusPx, spiderItemDiameterPx) {
            computeSpiderfyOffsets(
                count = spokeSlotCount,
                baseRadiusPx = spiderBaseRadiusPx,
                itemDiameterPx = spiderItemDiameterPx
            )
        }
        val spiderAnchorScreen: Offset? = spiderfiedCluster?.let { state ->
            val dx = shortestNormalizedDeltaX(currentCenterX, state.anchorNorm.x)
            val sx = (viewportW / 2.0 + dx * worldPx).toFloat()
            val sy = (viewportH / 2.0 + (state.anchorNorm.y - currentCenterY) * worldPx).toFloat()
            if (sx.isFinite() && sy.isFinite()) Offset(sx, sy) else null
        }

        val clusters = remember(visibleMarkers, activeMediaId, clusterRadiusPx) {
            clusterProjectedMarkers(
                markers = visibleMarkers,
                activeMediaId = activeMediaId,
                clusterRadiusPx = clusterRadiusPx
            )
        }

        // Interactive tile & travel-track Canvas
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(viewportW, viewportH, tileSizePx) {
                    detectTransformGestures { centroid, pan, zoomChange, _ ->
                        if (spiderfiedCluster != null && (zoomChange != 1f || pan.getDistance() > 4f)) {
                            spiderfiedCluster = null
                        }
                        if (clusterPickerItems != null && (zoomChange != 1f || pan.getDistance() > 8f)) {
                            clusterPickerItems = null
                        }
                        onUserInteraction()
                        cameraState.applyTransform(
                            centroid = centroid,
                            pan = pan,
                            zoomChange = zoomChange,
                            viewportWidth = viewportW,
                            viewportHeight = viewportH,
                            tileSizePx = tileSizePx
                        )
                    }
                }
                .pointerInput(viewportW, viewportH, tileSizePx) {
                    detectTapGestures(
                        onTap = {
                            if (spiderfiedCluster != null || clusterPickerItems != null) {
                                spiderfiedCluster = null
                                clusterPickerItems = null
                                onUserInteraction()
                            }
                        },
                        onDoubleTap = { tapOffset ->
                            spiderfiedCluster = null
                            clusterPickerItems = null
                            onUserInteraction()
                            val safeWorldPx = tileSizePx * 2.0.pow(cameraState.zoom)
                            if (safeWorldPx > 0.0 && safeWorldPx.isFinite()) {
                                val tapNormX = (((cameraState.centerNormX + (tapOffset.x - viewportW / 2.0) / safeWorldPx) % 1.0) + 1.0) % 1.0
                                val tapNormY = (cameraState.centerNormY + (tapOffset.y - viewportH / 2.0) / safeWorldPx).coerceIn(0.02, 0.98)
                                val (tapLat, tapLon) = normalizedToLatLon(tapNormX, tapNormY)
                                cameraState.launchAnimateTo(
                                    scope = scope,
                                    lat = tapLat,
                                    lon = tapLon,
                                    targetZoom = (cameraState.zoom + 1.5).coerceAtMost(MAX_MAP_ZOOM),
                                    durationMs = 280
                                )
                            }
                        }
                    )
                }
        ) {
            // Observe tileVersion inside Canvas draw scope so tile arrivals only redraw Canvas (zero marker recomposition)
            @Suppress("UNUSED_VARIABLE")
            val version = tileStore.tileVersion

            drawRect(color = bgColor)
            if (size.width <= 0f || size.height <= 0f || !worldPx.isFinite() || worldPx <= 0.0) {
                return@Canvas
            }

            val tileZoom = floor(currentZoom).toInt().coerceIn(MIN_MAP_ZOOM.toInt(), MAX_MAP_ZOOM.toInt())
            val numTiles = 1 shl tileZoom
            val renderedTilePx = (worldPx / numTiles).toFloat()
            if (!renderedTilePx.isFinite() || renderedTilePx <= 0.5f) {
                return@Canvas
            }

            val centerTileX = currentCenterX * numTiles
            val centerTileY = currentCenterY * numTiles

            val halfTilesX = (ceil((size.width / (2f * renderedTilePx)).toDouble()).toInt() + 1).coerceIn(1, 16)
            val halfTilesY = (ceil((size.height / (2f * renderedTilePx)).toDouble()).toInt() + 1).coerceIn(1, 16)

            val minTileX = floor(centerTileX).toInt() - halfTilesX
            val maxTileX = floor(centerTileX).toInt() + halfTilesX
            val minTileY = (floor(centerTileY).toInt() - halfTilesY).coerceAtLeast(0)
            val maxTileY = (floor(centerTileY).toInt() + halfTilesY).coerceAtMost(numTiles - 1)

            for (tx in minTileX..maxTileX) {
                val wrappedX = ((tx % numTiles) + numTiles) % numTiles
                val left = (size.width / 2f + (tx - centerTileX) * renderedTilePx).toFloat()
                val right = (size.width / 2f + (tx + 1 - centerTileX) * renderedTilePx).toFloat()
                val dstX = floor(left).toInt()
                val dstW = (ceil(right).toInt() - dstX).coerceAtLeast(1)

                for (ty in minTileY..maxTileY) {
                    val top = (size.height / 2f + (ty - centerTileY) * renderedTilePx).toFloat()
                    val bottom = (size.height / 2f + (ty + 1 - centerTileY) * renderedTilePx).toFloat()
                    val dstY = floor(top).toInt()
                    val dstH = (ceil(bottom).toInt() - dstY).coerceAtLeast(1)

                    val key = NativeMapTileStore.tileCacheKey(selectedProvider, tileZoom, wrappedX, ty)
                    val bitmap = tileStore.getCachedTile(key)
                    if (bitmap != null && bitmap.width > 0 && bitmap.height > 0) {
                        drawImage(
                            image = bitmap,
                            dstOffset = IntOffset(dstX, dstY),
                            dstSize = IntSize(dstW, dstH)
                        )
                    } else {
                        // Draw parent tile quadrant if cached to avoid blank flickering during zoom
                        var drewFallback = false
                        if (tileZoom > MIN_MAP_ZOOM.toInt()) {
                            val parentKey = NativeMapTileStore.tileCacheKey(
                                selectedProvider,
                                tileZoom - 1,
                                wrappedX / 2,
                                ty / 2
                            )
                            val parentBitmap = tileStore.getCachedTile(parentKey)
                            if (parentBitmap != null && parentBitmap.width >= 2 && parentBitmap.height >= 2) {
                                val halfW = parentBitmap.width / 2
                                val halfH = parentBitmap.height / 2
                                val srcX = if (wrappedX % 2 == 0) 0 else halfW
                                val srcY = if (ty % 2 == 0) 0 else halfH
                                val srcW = min(halfW, parentBitmap.width - srcX).coerceAtLeast(1)
                                val srcH = min(halfH, parentBitmap.height - srcY).coerceAtLeast(1)
                                drawImage(
                                    image = parentBitmap,
                                    srcOffset = IntOffset(srcX, srcY),
                                    srcSize = IntSize(srcW, srcH),
                                    dstOffset = IntOffset(dstX, dstY),
                                    dstSize = IntSize(dstW, dstH)
                                )
                                drewFallback = true
                            }
                        }
                        if (!drewFallback) {
                            drawLine(
                                color = gridLineColor,
                                start = Offset(dstX.toFloat(), dstY.toFloat()),
                                end = Offset((dstX + dstW).toFloat(), dstY.toFloat()),
                                strokeWidth = 1f
                            )
                            drawLine(
                                color = gridLineColor,
                                start = Offset(dstX.toFloat(), dstY.toFloat()),
                                end = Offset(dstX.toFloat(), (dstY + dstH).toFloat()),
                                strokeWidth = 1f
                            )
                        }
                        tileStore.requestTile(selectedProvider, tileZoom, wrappedX, ty)
                    }
                }
            }

            // Draw chronological travel track polyline + directional arrowheads
            if (showTravelTrack && projectedMarkers.size > 1) {
                val trackColor = primaryColor.copy(alpha = 0.85f)
                val strokeWidthPx = 3.dp.toPx()
                val arrowSpacingPx = 110.dp.toPx()
                val arrowSizePx = 7.dp.toPx()
                val path = Path()
                var started = false

                for (i in projectedMarkers.indices) {
                    val m = projectedMarkers[i]
                    if (!started) {
                        path.moveTo(m.screenX, m.screenY)
                        started = true
                    } else {
                        path.lineTo(m.screenX, m.screenY)
                    }
                }

                drawPath(
                    path = path,
                    color = trackColor,
                    style = Stroke(
                        width = strokeWidthPx,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )

                // Draw crisp directional arrows along visible segments
                var accumulated = arrowSpacingPx * 0.5f
                val maxArrows = 60
                var arrowsDrawn = 0
                for (i in 0 until projectedMarkers.lastIndex) {
                    if (arrowsDrawn >= maxArrows) break
                    val a = projectedMarkers[i]
                    val b = projectedMarkers[i + 1]
                    val segDx = b.screenX - a.screenX
                    val segDy = b.screenY - a.screenY
                    val segLen = hypot(segDx.toDouble(), segDy.toDouble()).toFloat()
                    if (segLen < 12f) continue

                    val angle = atan2(segDy.toDouble(), segDx.toDouble())
                    var pos = accumulated
                    while (pos < segLen && arrowsDrawn < maxArrows) {
                        val frac = pos / segLen
                        val px = a.screenX + segDx * frac
                        val py = a.screenY + segDy * frac
                        if (px in -20f..(size.width + 20f) && py in -20f..(size.height + 20f)) {
                            val tipX = px + (cos(angle) * arrowSizePx).toFloat()
                            val tipY = py + (sin(angle) * arrowSizePx).toFloat()
                            val leftAngle = angle + 2.45
                            val rightAngle = angle - 2.45
                            val arrowPath = Path().apply {
                                moveTo(tipX, tipY)
                                lineTo(
                                    px + (cos(leftAngle) * arrowSizePx).toFloat(),
                                    py + (sin(leftAngle) * arrowSizePx).toFloat()
                                )
                                lineTo(
                                    px + (cos(rightAngle) * arrowSizePx).toFloat(),
                                    py + (sin(rightAngle) * arrowSizePx).toFloat()
                                )
                                close()
                            }
                            drawPath(path = arrowPath, color = primaryColor)
                            arrowsDrawn++
                        }
                        pos += arrowSpacingPx
                    }
                    accumulated = (pos - segLen).coerceAtLeast(0f)
                }
            }
            // Draw spiderfy connector spokes when a cluster is expanded in-place
            if (spiderAnchorScreen != null && spiderOffsets.isNotEmpty()) {
                val outerStrokePx = 4.dp.toPx()
                val innerStrokePx = 2.dp.toPx()
                spiderOffsets.forEach { offset ->
                    val end = Offset(spiderAnchorScreen.x + offset.x, spiderAnchorScreen.y + offset.y)
                    drawLine(
                        color = Color.White.copy(alpha = 0.85f),
                        start = spiderAnchorScreen,
                        end = end,
                        strokeWidth = outerStrokePx,
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = primaryColor.copy(alpha = 0.9f),
                        start = spiderAnchorScreen,
                        end = end,
                        strokeWidth = innerStrokePx,
                        cap = StrokeCap.Round
                    )
                }
            }
        }

        // Interactive clustered photo/pin markers overlay
        clusters.forEach { cluster ->
            // Hide the collapsed cluster while its members are actively expanded in spiderfy mode
            if (spiderfiedIds.isNotEmpty() && cluster.items.all { it.id in spiderfiedIds }) {
                return@forEach
            }
            if (!cluster.centerScreenX.isFinite() || !cluster.centerScreenY.isFinite()) {
                return@forEach
            }
            key(cluster.id) {
                val rep = cluster.representative
                val isSingle = cluster.items.size == 1
                val isHighlighted = cluster.containsActive
                val sizeDp = when {
                    !isSingle -> 52.dp
                    isHighlighted -> 52.dp
                    else -> 40.dp
                }
                val halfPx = with(density) { (sizeDp / 2).roundToPx() }
                val clusterColor = when {
                    cluster.items.size >= 100 -> tertiaryColor
                    cluster.items.size >= 10 -> secondaryColor
                    else -> primaryColor
                }

                val thumbUrl = remember(rep.media.id, rep.media.parentPath, rep.media.name, activeServerUrl, thumbSuffix) {
                    viewModel.getThumbnailUrl(rep.media).let {
                        if (it.isNotBlank() && !it.startsWith("http")) "http://$it" else it
                    }
                }
                val cacheKey = "thumb_${rep.media.id}_${rep.media.name}"
                val imgRequest = remember(thumbUrl, cookies, cacheKey) {
                    ImageRequest.Builder(context)
                        .memoryCachePolicy(coil.request.CachePolicy.ENABLED)
                        .diskCachePolicy(coil.request.CachePolicy.ENABLED)
                        .networkCachePolicy(coil.request.CachePolicy.ENABLED)
                        .memoryCacheKey(cacheKey)
                        .diskCacheKey(cacheKey)
                        .size(128)
                        .data(thumbUrl)
                        .apply {
                            if (cookies.isNotBlank()) {
                                setHeader("Cookie", cookies)
                            }
                        }
                        .crossfade(false)
                        .build()
                }

                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                x = cluster.centerScreenX.roundToInt() - halfPx,
                                y = cluster.centerScreenY.roundToInt() - halfPx
                            )
                        }
                        .size(sizeDp)
                        .zIndex(if (isHighlighted) 10f else if (!isSingle) 5f else 1f)
                        .testTag(if (isSingle) "map_marker_${rep.id}" else "map_cluster_${cluster.id}")
                        .clickable {
                            onUserInteraction()
                            if (isSingle) {
                                spiderfiedCluster = null
                                clusterPickerItems = null
                                onMediaSelected(rep.media)
                            } else {
                                clusterPickerItems = null
                                val action = computeClusterExpansionTarget(
                                    coords = cluster.items.map { it.norm },
                                    currentZoom = cameraState.zoom,
                                    viewportWidth = viewportW,
                                    viewportHeight = viewportH,
                                    tileSizePx = tileSizePx,
                                    clusterRadiusPx = clusterRadiusPx
                                )
                                when (action) {
                                    is ClusterExpansionAction.ZoomToBounds -> {
                                        spiderfiedCluster = null
                                        cameraState.launchAnimateTo(
                                            scope = scope,
                                            lat = action.centerLat,
                                            lon = action.centerLon,
                                            targetZoom = action.targetZoom,
                                            durationMs = 380
                                        )
                                    }
                                    is ClusterExpansionAction.SpiderfyInPlace -> {
                                        val (lat, lon) = normalizedToLatLon(action.anchorNorm.x, action.anchorNorm.y)
                                        val outerRadiusPx = spiderBaseRadiusPx +
                                            (if (cluster.items.size > 8) spiderItemDiameterPx * 1.24f else 0f) +
                                            spiderItemDiameterPx * 0.6f
                                        val edgeMarginX = max(viewportW * 0.24f, outerRadiusPx).coerceAtMost(viewportW * 0.45f)
                                        val edgeMarginY = max(viewportH * 0.26f, outerRadiusPx).coerceAtMost(viewportH * 0.45f)
                                        if (cluster.centerScreenX < edgeMarginX ||
                                            cluster.centerScreenX > viewportW - edgeMarginX ||
                                            cluster.centerScreenY < edgeMarginY ||
                                            cluster.centerScreenY > viewportH - edgeMarginY
                                        ) {
                                            cameraState.launchAnimateTo(
                                                scope = scope,
                                                lat = lat,
                                                lon = lon,
                                                targetZoom = cameraState.zoom,
                                                durationMs = 260
                                            )
                                        }
                                        spiderfiedCluster = SpiderfiedClusterState(
                                            anchorNorm = action.anchorNorm,
                                            items = cluster.items.map { it.media to it.id },
                                            openedAtZoom = cameraState.zoom
                                        )
                                    }
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    val circleSize = if (isSingle) sizeDp else 42.dp
                    Surface(
                        shape = CircleShape,
                        color = clusterColor,
                        shadowElevation = if (isHighlighted) 6.dp else 3.dp,
                        border = BorderStroke(
                            width = if (isHighlighted) 3.dp else 2.dp,
                            color = if (isHighlighted) primaryColor else Color.White
                        ),
                        modifier = Modifier.size(circleSize)
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                            Icon(
                                imageVector = Icons.Default.LocationOn,
                                contentDescription = rep.media.name,
                                tint = onPrimaryColor,
                                modifier = Modifier.size(18.dp)
                            )
                            AsyncImage(
                                model = imgRequest,
                                contentDescription = rep.media.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(CircleShape)
                            )
                        }
                    }

                    if (!isSingle) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = clusterColor,
                            border = BorderStroke(1.5.dp, Color.White),
                            shadowElevation = 2.dp,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .widthIn(min = 20.dp)
                        ) {
                            Text(
                                text = "${cluster.items.size}",
                                color = onPrimaryColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
            }
        }

        // Expanded spiderfy markers + center collapse hub for co-located clusters
        if (spiderAnchorScreen != null && visibleSpiderItems.isNotEmpty()) {
            val hubSizeDp = 32.dp
            val hubHalfPx = with(density) { (hubSizeDp / 2).roundToPx() }
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                border = BorderStroke(2.dp, primaryColor),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = spiderAnchorScreen.x.roundToInt() - hubHalfPx,
                            y = spiderAnchorScreen.y.roundToInt() - hubHalfPx
                        )
                    }
                    .size(hubSizeDp)
                    .zIndex(24f)
                    .testTag("map_spiderfy_close")
                    .clickable {
                        onUserInteraction()
                        spiderfiedCluster = null
                        clusterPickerItems = null
                    }
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = null,
                        tint = primaryColor,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            visibleSpiderItems.forEachIndexed { index, (media, itemId) ->
                val offset = spiderOffsets.getOrNull(index) ?: return@forEachIndexed
                key("spiderfy_${itemId}_$index") {
                    val isSelected = itemId == activeMediaId
                    val itemSizeDp = if (isSelected) 52.dp else 46.dp
                    val itemHalfPx = with(density) { (itemSizeDp / 2).roundToPx() }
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
                            .size(128)
                            .data(thumbUrl)
                            .apply {
                                if (cookies.isNotBlank()) {
                                    setHeader("Cookie", cookies)
                                }
                            }
                            .crossfade(false)
                            .build()
                    }

                    Box(
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    x = (spiderAnchorScreen.x + offset.x).roundToInt() - itemHalfPx,
                                    y = (spiderAnchorScreen.y + offset.y).roundToInt() - itemHalfPx
                                )
                            }
                            .size(itemSizeDp)
                            .zIndex(if (isSelected) 28f else 25f)
                            .testTag("map_spiderfy_item_$itemId")
                            .clickable {
                                onUserInteraction()
                                onMediaSelected(media)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = primaryColor,
                            shadowElevation = if (isSelected) 8.dp else 4.dp,
                            border = BorderStroke(
                                width = if (isSelected) 3.dp else 2.dp,
                                color = if (isSelected) primaryColor else Color.White
                            ),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                Icon(
                                    imageVector = Icons.Default.LocationOn,
                                    contentDescription = media.name,
                                    tint = onPrimaryColor,
                                    modifier = Modifier.size(18.dp)
                                )
                                AsyncImage(
                                    model = imgRequest,
                                    contentDescription = media.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(CircleShape)
                                )
                            }
                        }
                    }
                }
            }

            if (hasSpiderOverflow) {
                val overflowOffset = spiderOffsets.lastOrNull()
                if (overflowOffset != null) {
                    val moreCount = allSpiderItems.size - visibleSpiderItems.size
                    val moreSizeDp = 46.dp
                    val moreHalfPx = with(density) { (moreSizeDp / 2).roundToPx() }
                    Surface(
                        shape = CircleShape,
                        color = tertiaryColor,
                        shadowElevation = 6.dp,
                        border = BorderStroke(2.dp, Color.White),
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    x = (spiderAnchorScreen.x + overflowOffset.x).roundToInt() - moreHalfPx,
                                    y = (spiderAnchorScreen.y + overflowOffset.y).roundToInt() - moreHalfPx
                                )
                            }
                            .size(moreSizeDp)
                            .zIndex(27f)
                            .testTag("map_spiderfy_more")
                            .clickable {
                                onUserInteraction()
                                clusterPickerItems = allSpiderItems
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                            Text(
                                text = "+$moreCount",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }

        // Scrollable cluster strip when user taps +N on large co-located clusters
        val pickerItems = clusterPickerItems
        if (!pickerItems.isNullOrEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 12.dp, end = 76.dp, bottom = 12.dp)
                    .fillMaxWidth()
                    .zIndex(35f)
                    .testTag("map_cluster_picker")
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${pickerItems.size}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 6.dp)
                        )
                        IconButton(
                            onClick = { clusterPickerItems = null },
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("map_cluster_picker_close")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp)
                    ) {
                        itemsIndexed(
                            items = pickerItems,
                            key = { idx, pair -> "${pair.second}_$idx" }
                        ) { _, (media, itemId) ->
                            val isSelected = itemId == activeMediaId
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
                                    .size(128)
                                    .data(thumbUrl)
                                    .apply {
                                        if (cookies.isNotBlank()) {
                                            setHeader("Cookie", cookies)
                                        }
                                    }
                                    .crossfade(false)
                                    .build()
                            }
                            Surface(
                                onClick = {
                                    onUserInteraction()
                                    onMediaSelected(media)
                                },
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(
                                    width = if (isSelected) 2.5.dp else 1.dp,
                                    color = if (isSelected) primaryColor else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier
                                    .size(64.dp)
                                    .testTag("map_cluster_picker_item_$itemId")
                            ) {
                                AsyncImage(
                                    model = imgRequest,
                                    contentDescription = media.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                }
            }
        }

        // Subtle MapTiler / OpenStreetMap attribution pill
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 10.dp, bottom = 8.dp)
        ) {
            Text(
                text = selectedProvider.attribution,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}
