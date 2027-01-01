package com.example.data

import java.net.URLEncoder
import kotlin.math.max
import kotlin.math.min

data class XmpCapabilities(
    val installed: Boolean = false,
    val name: String = "",
    val version: String = "",
    val apiVersion: Int = 1,
    val canEdit: Boolean = false,
    val minEditRole: Int = UserRoles.ADMIN,
    val userRole: Int = -1,
    val delimiter: String = "|",
    val supportsTags: Boolean = true,
    val supportsRating: Boolean = true,
    val supportsTitle: Boolean = true,
    val supportsDescription: Boolean = true,
    val supportsColorLabel: Boolean = true,
    val colorLabels: List<String> = XmpEditorHelper.STANDARD_COLOR_LABEL_IDS,
    val supportsBatch: Boolean = true,
    val supportsFaces: Boolean = true,
    val supportsLocationTags: Boolean = true,
    val reverseGeocodingEnabled: Boolean = false,
    val supportsContentTagSuggestions: Boolean = false,
    val autoTagEnabled: Boolean = false,
    val autoTagModel: String = "",
    val autoTagStatus: String = "disabled",
    val autoTagProblem: String? = null,
    val faceRecognitionEnabled: Boolean = false,
    val faceStatus: String = "disabled",
    val faceProblem: String? = null,
    val maxBatchSize: Int = 100,
    val basePath: String = ""
)

data class XmpColorLabelDef(
    val id: String,
    val colorHex: Long
)

data class XmpContentTagSuggestion(
    val tag: String,
    val label: String = tag,
    val score: Float = 0f
)

data class XmpContentTagsResponse(
    val enabled: Boolean = false,
    val status: String = "disabled",
    val problem: String? = null,
    val model: String = "",
    val tags: List<String> = emptyList(),
    val items: List<XmpContentTagSuggestion> = emptyList()
)

data class XmpLocationTagsResponse(
    val tags: List<String> = emptyList(),
    val place: String = "",
    val city: String = "",
    val state: String = "",
    val country: String = "",
    val source: String = "none",
    val hasCoordinates: Boolean = false,
    val reverseGeocodingEnabled: Boolean = false
)

data class XmpFaceRegion(
    val name: String,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val type: String = "Face",
    val unsaved: Boolean = false,
    val id: String? = null
)

data class XmpNormalizedFaceBox(
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float
)

data class XmpFaceCandidate(
    val name: String,
    val confidence: Float
)

data class XmpFaceSuggestion(
    val id: String,
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val suggestedName: String? = null,
    val confidence: Float = 0f,
    val candidates: List<XmpFaceCandidate> = emptyList(),
    val status: String = "pending"
)

data class XmpPhotoFaces(
    val enabled: Boolean = false,
    val status: String = "disabled",
    val problem: String? = null,
    val regions: List<XmpFaceRegion> = emptyList(),
    val suggestions: List<XmpFaceSuggestion> = emptyList()
)

data class XmpPhotoMetadata(
    val relativePath: String,
    val delimiter: String = "|",
    val mediaType: String = "photo",
    val originalPath: String = "",
    val sidecarFile: String = "",
    val origin: String = "none",
    val conflictStatus: String? = null,
    val tags: List<String> = emptyList(),
    val rating: Int = 0,
    val title: String = "",
    val description: String = "",
    val label: String = "",
    val colorLabels: List<String> = XmpEditorHelper.STANDARD_COLOR_LABEL_IDS,
    val folderTags: List<String> = emptyList(),
    val locationTags: List<String> = emptyList(),
    val locationSource: String = "none",
    val hasGpsCoordinates: Boolean = false,
    val locationNeedsReverseGeocode: Boolean = false,
    val reverseGeocodingEnabled: Boolean = false,
    val autoTagEnabled: Boolean = false,
    val autoTagModel: String = "",
    val faces: XmpPhotoFaces = XmpPhotoFaces(),
    val reloadGalleryAfterSave: Boolean = false
)

data class XmpSaveResult(
    val saved: Boolean,
    val dbSynced: Boolean = false,
    val tags: List<String> = emptyList(),
    val rating: Int = 0,
    val title: String? = null,
    val description: String? = null,
    val label: String? = null,
    val faces: XmpPhotoFaces? = null,
    val reloadGalleryAfterSave: Boolean = false,
    val error: String? = null
)

data class XmpTaxonomy(
    val delimiter: String = "|",
    val allTags: List<String> = emptyList(),
    val lastFive: List<String> = emptyList(),
    val counts: Map<String, Int> = emptyMap(),
    val complete: Boolean = true
)

data class XmpKnownPerson(
    val name: String,
    val count: Int = 0
)

data class XmpBatchItemResult(
    val item: String,
    val saved: Boolean,
    val error: String? = null,
    val tags: List<String>? = null,
    val rating: Int? = null,
    val title: String? = null,
    val description: String? = null,
    val label: String? = null
)

data class XmpBatchResult(
    val saved: Int,
    val failed: Int,
    val results: List<XmpBatchItemResult> = emptyList()
)

data class XmpFaceReviewItem(
    val id: String,
    val relativePath: String,
    val mediaType: String = "photo",
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val suggestedName: String? = null,
    val confidence: Float = 0f,
    val candidates: List<XmpFaceCandidate> = emptyList(),
    val status: String = "pending"
) {
    val fileName: String
        get() = relativePath.substringAfterLast('/', relativePath)

    val folderName: String
        get() {
            val idx = relativePath.lastIndexOf('/')
            return if (idx > 0) relativePath.substring(0, idx) else ""
        }
}

data class XmpFaceReviewPersonGroup(
    val name: String,
    val pendingCount: Int,
    val photoCount: Int,
    val confirmedCount: Int,
    val items: List<XmpFaceReviewItem>
)

data class XmpFaceReviewCluster(
    val clusterId: String,
    val count: Int,
    val items: List<XmpFaceReviewItem>
)

data class XmpFaceReviewOverview(
    val enabled: Boolean = false,
    val status: String = "disabled",
    val problem: String? = null,
    val workerRecoverable: Boolean = false,
    val scannedPhotos: Int = 0,
    val confirmedFaces: Int = 0,
    val pendingFaces: Int = 0,
    val dismissedFaces: Int = 0,
    val totalPending: Int = 0,
    val totalMatchedPending: Int = 0,
    val totalUnknownPending: Int = 0,
    val loadedUnknownPending: Int = 0,
    val people: List<XmpFaceReviewPersonGroup> = emptyList(),
    val unknownClusters: List<XmpFaceReviewCluster> = emptyList(),
    val unknownSingles: List<XmpFaceReviewItem> = emptyList(),
    val knownPeople: List<XmpKnownPerson> = emptyList()
) {
    val trackedPhotoCount: Int
        get() = max(scannedPhotos, if (pendingFaces + confirmedFaces + dismissedFaces > 0) 1 else 0)
}

data class XmpFaceDecision(
    val id: String,
    val relativePath: String,
    val action: String, // "confirm" or "dismiss"
    val name: String? = null
)

data class XmpFaceDecisionResult(
    val confirmed: Int = 0,
    val dismissed: Int = 0,
    val failed: Int = 0,
    val error: String? = null,
    val succeededIds: List<String> = emptyList(),
    val failedIds: List<String> = emptyList()
)

data class XmpRestoreDismissedResult(
    val mode: String = "matched",
    val checked: Int = 0,
    val restored: Int = 0,
    val remainingDismissed: Int = 0
)

data class XmpCleanupFaceDbResult(
    val checkedPaths: Int = 0,
    val removedPaths: Int = 0,
    val removedFaces: Int = 0,
    val scannedPhotos: Int = 0,
    val confirmedFaces: Int = 0,
    val pendingFaces: Int = 0,
    val dismissedFaces: Int = 0
)

object XmpEditorHelper {

    val STANDARD_COLOR_LABELS: List<XmpColorLabelDef> = listOf(
        XmpColorLabelDef(id = "Red", colorHex = 0xFFDC3545),
        XmpColorLabelDef(id = "Yellow", colorHex = 0xFFEAB308),
        XmpColorLabelDef(id = "Green", colorHex = 0xFF198754),
        XmpColorLabelDef(id = "Blue", colorHex = 0xFF0D6EFD),
        XmpColorLabelDef(id = "Purple", colorHex = 0xFF7C3AED)
    )

    val STANDARD_COLOR_LABEL_IDS: List<String> = STANDARD_COLOR_LABELS.map { it.id }

    private val STANDARD_COLOR_LABEL_MAP: Map<String, String> =
        STANDARD_COLOR_LABELS.associate { it.id.lowercase() to it.id }

    private val EMPTY_COLOR_LABELS: Set<String> = setOf(
        "none",
        "no color",
        "no-color",
        "no_color",
        "nocolor",
        "no colour",
        "unlabeled",
        "unlabelled",
        "keine farbe",
        "0"
    )

    const val MAX_TITLE_LENGTH = 500
    const val MAX_DESCRIPTION_LENGTH = 4000
    const val MAX_COLOR_LABEL_LENGTH = 64

    fun normalizeColorLabel(raw: Any?, maxLen: Int = MAX_COLOR_LABEL_LENGTH): String? {
        if (raw == null) return null
        val cleaned = raw.toString()
            .replace(Regex("[\\u0000-\\u001f\\u007f]"), "")
            .trim()
        if (cleaned.isEmpty()) return ""
        val lower = cleaned.lowercase()
        if (EMPTY_COLOR_LABELS.contains(lower)) return ""
        STANDARD_COLOR_LABEL_MAP[lower]?.let { return it }
        return cleaned.take(maxLen)
    }

    fun sanitizeTitle(raw: String, maxLen: Int = MAX_TITLE_LENGTH): String {
        return raw
            .replace(Regex("[\\u0000-\\u001f\\u007f]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(maxLen)
    }

    fun sanitizeDescription(raw: String, maxLen: Int = MAX_DESCRIPTION_LENGTH): String {
        return raw
            .replace(Regex("\\r\\n?"), "\n")
            .trim()
            .take(maxLen)
    }

    fun resolveSuggestedTag(rawTag: String, allTags: List<String>, delimiter: String = "|"): String {
        val d = delimiter.ifEmpty { "|" }
        val cleaned = normalizeTag(rawTag, d)
        if (cleaned.isEmpty()) return ""
        if (cleaned.contains(d)) return cleaned
        val lower = cleaned.lowercase()
        val matches = allTags.filter { known ->
            known.contains(d) && getTagLeaf(known, d).equals(lower, ignoreCase = true)
        }
        return if (matches.size == 1) matches[0] else cleaned
    }

    /**
     * Reduces per-item location tag lists to only those tags present on every item
     * (case-insensitive after resolving unique hierarchical leaves against [allTags]).
     * Returns an empty list if [perItemTags] is empty or any item has no tags.
     */
    fun intersectLocationTags(
        perItemTags: List<List<String>>,
        allTags: List<String>,
        delimiter: String = "|"
    ): List<String> {
        if (perItemTags.isEmpty()) return emptyList()
        var commonOrdered: LinkedHashMap<String, String>? = null
        for (rawList in perItemTags) {
            val resolvedMap = LinkedHashMap<String, String>()
            for (raw in rawList) {
                val resolved = resolveSuggestedTag(raw, allTags, delimiter)
                if (resolved.isNotEmpty()) {
                    val key = resolved.lowercase()
                    if (!resolvedMap.containsKey(key)) {
                        resolvedMap[key] = resolved
                    }
                }
            }
            if (resolvedMap.isEmpty()) return emptyList()
            val prev = commonOrdered
            commonOrdered = if (prev == null) {
                resolvedMap
            } else {
                val next = LinkedHashMap<String, String>()
                prev.forEach { (key, value) ->
                    if (resolvedMap.containsKey(key)) {
                        next[key] = value
                    }
                }
                next
            }
            if (commonOrdered.isEmpty()) return emptyList()
        }
        return commonOrdered?.values?.toList().orEmpty()
    }

    /**
     * Reduces per-item AI content tag suggestions to only those tags present on every item
     * (case-insensitive after resolving unique hierarchical leaves against [allTags]).
     * Averages confidence scores across all items and returns an empty list if no tag matches all.
     */
    fun intersectContentTagSuggestions(
        perItemSuggestions: List<List<XmpContentTagSuggestion>>,
        allTags: List<String>,
        delimiter: String = "|"
    ): List<XmpContentTagSuggestion> {
        if (perItemSuggestions.isEmpty()) return emptyList()
        val itemCount = perItemSuggestions.size
        var commonTags: LinkedHashMap<String, XmpContentTagSuggestion>? = null
        val scoreSums = HashMap<String, Float>()
        val scoreCounts = HashMap<String, Int>()
        for (rawList in perItemSuggestions) {
            val resolvedMap = LinkedHashMap<String, XmpContentTagSuggestion>()
            for (item in rawList) {
                val rawTag = item.tag.ifBlank { item.label }
                val resolved = resolveSuggestedTag(rawTag, allTags, delimiter)
                if (resolved.isNotEmpty()) {
                    val key = resolved.lowercase()
                    val existing = resolvedMap[key]
                    val safeScore = if (item.score.isFinite()) item.score.coerceIn(0f, 1f) else 0f
                    if (existing == null || safeScore > existing.score) {
                        resolvedMap[key] = XmpContentTagSuggestion(
                            tag = resolved,
                            label = resolved,
                            score = safeScore
                        )
                    }
                }
            }
            if (resolvedMap.isEmpty()) return emptyList()
            val prev = commonTags
            commonTags = if (prev == null) {
                resolvedMap.forEach { (key, entry) ->
                    if (entry.score > 0f) {
                        scoreSums[key] = entry.score
                        scoreCounts[key] = 1
                    }
                }
                resolvedMap
            } else {
                val next = LinkedHashMap<String, XmpContentTagSuggestion>()
                prev.forEach { (key, entry) ->
                    val other = resolvedMap[key] ?: return@forEach
                    next[key] = entry
                    if (other.score > 0f) {
                        scoreSums[key] = (scoreSums[key] ?: 0f) + other.score
                        scoreCounts[key] = (scoreCounts[key] ?: 0) + 1
                    }
                }
                next
            }
            if (commonTags.isEmpty()) return emptyList()
        }
        val finalTags = commonTags ?: return emptyList()
        return finalTags.entries.map { (key, entry) ->
            val cnt = scoreCounts[key] ?: 0
            val avgScore = if (cnt == itemCount && cnt > 0) {
                ((scoreSums[key] ?: 0f) / cnt).coerceIn(0f, 1f)
            } else if (cnt > 0) {
                ((scoreSums[key] ?: 0f) / cnt).coerceIn(0f, 1f)
            } else {
                0f
            }
            entry.copy(score = avgScore)
        }.sortedWith(
            compareByDescending<XmpContentTagSuggestion> { it.score }
                .thenBy { it.tag.lowercase() }
        )
    }

    fun buildRelativeMediaPath(media: ApiMedia, fallbackDirectoryPath: String = ""): String {
        val rawDir = media.parentPath?.takeIf { it.isNotBlank() } ?: fallbackDirectoryPath
        val cleanDir = PiGalleryApi.cleanServerPath(rawDir)
        val cleanName = media.name.trim().trimStart('/')
        return if (cleanDir.isEmpty()) cleanName else "$cleanDir/$cleanName"
    }

    fun encodeMediaPathSegments(relativePath: String): String {
        val clean = PiGalleryApi.cleanServerPath(relativePath)
        if (clean.isEmpty()) return ""
        return clean.split('/')
            .filter { it.isNotEmpty() }
            .joinToString("/") { segment ->
                URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
            }
    }

    fun normalizeTag(raw: String, delimiter: String = "|"): String {
        val d = delimiter.ifEmpty { "|" }
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return trimmed.split(d)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(d)
    }

    fun getTagLeaf(tag: String, delimiter: String = "|"): String {
        val d = delimiter.ifEmpty { "|" }
        val parts = tag.split(d)
        return parts.lastOrNull()?.trim().orEmpty().ifEmpty { tag }
    }

    fun formatTagHierarchy(tag: String, delimiter: String = "|"): String {
        val d = delimiter.ifEmpty { "|" }
        return tag.split(d)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" / ")
    }

    fun mergeLastFive(local: List<String>, server: List<String>): List<String> {
        val merged = ArrayList<String>(5)
        val seenLower = HashSet<String>()
        fun addUnique(raw: String) {
            val trimmed = raw.trim()
            if (trimmed.isNotEmpty() && seenLower.add(trimmed.lowercase())) {
                merged.add(trimmed)
            }
        }
        local.forEach { addUnique(it) }
        server.forEach { addUnique(it) }
        return merged.take(5)
    }

    fun pushToLastFive(current: List<String>, addedTags: List<String>): List<String> {
        val next = ArrayList<String>()
        for (tag in addedTags.reversed()) {
            val trimmed = tag.trim()
            if (trimmed.isNotEmpty() && !next.any { it.equals(trimmed, ignoreCase = true) }) {
                next.add(trimmed)
            }
        }
        for (existing in current) {
            val trimmed = existing.trim()
            if (trimmed.isNotEmpty() && !next.any { it.equals(trimmed, ignoreCase = true) }) {
                next.add(trimmed)
            }
        }
        return next.take(5)
    }

    fun faceBoxIoU(
        ax: Float, ay: Float, aw: Float, ah: Float,
        bx: Float, by: Float, bw: Float, bh: Float
    ): Float {
        if (!ax.isFinite() || !ay.isFinite() || !aw.isFinite() || !ah.isFinite() ||
            !bx.isFinite() || !by.isFinite() || !bw.isFinite() || !bh.isFinite()
        ) {
            return 0f
        }
        val x1 = max(ax - aw / 2f, bx - bw / 2f)
        val y1 = max(ay - ah / 2f, by - bh / 2f)
        val x2 = min(ax + aw / 2f, bx + bw / 2f)
        val y2 = min(ay + ah / 2f, by + bh / 2f)
        val iw = max(0f, x2 - x1)
        val ih = max(0f, y2 - y1)
        val inter = iw * ih
        if (inter <= 0f) return 0f
        val union = aw * ah + bw * bh - inter
        return if (union > 0f) inter / union else 0f
    }

    fun isSameFaceBox(
        ax: Float, ay: Float, aw: Float, ah: Float,
        bx: Float, by: Float, bw: Float, bh: Float
    ): Boolean {
        if (!ax.isFinite() || !ay.isFinite() || !aw.isFinite() || !ah.isFinite() ||
            !bx.isFinite() || !by.isFinite() || !bw.isFinite() || !bh.isFinite()
        ) {
            return false
        }
        if (faceBoxIoU(ax, ay, aw, ah, bx, by, bw, bh) >= 0.35f) return true
        val dx = ax - bx
        val dy = ay - by
        val dist = kotlin.math.sqrt(dx * dx + dy * dy)
        val scale = max(max(aw, ah), max(bw, bh))
        return scale > 0f && dist < scale * 0.45f
    }

    /**
     * Adjusts a normalized center-based face box (`0..1`) via move or edge/corner resize,
     * mirroring `computeAdjustedFaceBox()` in `xmp-tag-editor.js`.
     */
    fun adjustFaceBox(
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        mode: String,
        dxNorm: Float,
        dyNorm: Float,
        minSide: Float = 0.015f
    ): XmpNormalizedFaceBox {
        val safeX = if (x.isFinite()) x.coerceIn(0f, 1f) else 0.5f
        val safeY = if (y.isFinite()) y.coerceIn(0f, 1f) else 0.5f
        val safeW = if (w.isFinite()) w.coerceIn(0.001f, 1f) else 0.2f
        val safeH = if (h.isFinite()) h.coerceIn(0.001f, 1f) else 0.2f
        val safeDx = if (dxNorm.isFinite()) dxNorm else 0f
        val safeDy = if (dyNorm.isFinite()) dyNorm else 0f
        val safeMinSide = if (minSide.isFinite()) minSide.coerceIn(0.004f, 0.5f) else 0.015f

        val left = (safeX - safeW / 2f).coerceIn(0f, 1f)
        val top = (safeY - safeH / 2f).coerceIn(0f, 1f)
        val right = (safeX + safeW / 2f).coerceIn(0f, 1f)
        val bottom = (safeY + safeH / 2f).coerceIn(0f, 1f)
        val origW = max(0.001f, right - left)
        val origH = max(0.001f, bottom - top)
        val minW = min(max(0.004f, safeMinSide), origW)
        val minH = min(max(0.004f, safeMinSide), origH)

        var nextLeft = left
        var nextTop = top
        var nextRight = right
        var nextBottom = bottom

        if (mode == "move") {
            nextLeft = max(0f, min(1f - origW, left + safeDx))
            nextTop = max(0f, min(1f - origH, top + safeDy))
            nextRight = nextLeft + origW
            nextBottom = nextTop + origH
        } else {
            if (mode.contains('w')) {
                nextLeft = max(0f, min(right - minW, left + safeDx))
            }
            if (mode.contains('e')) {
                nextRight = min(1f, max(left + minW, right + safeDx))
            }
            if (mode.contains('n')) {
                nextTop = max(0f, min(bottom - minH, top + safeDy))
            }
            if (mode.contains('s')) {
                nextBottom = min(1f, max(top + minH, bottom + safeDy))
            }
        }

        val nextW = max(0.001f, nextRight - nextLeft)
        val nextH = max(0.001f, nextBottom - nextTop)
        fun round6(v: Float): Float = kotlin.math.round(v * 1_000_000f) / 1_000_000f
        return XmpNormalizedFaceBox(
            x = round6(nextLeft + nextW / 2f),
            y = round6(nextTop + nextH / 2f),
            w = round6(nextW),
            h = round6(nextH)
        )
    }

    fun buildCapabilitiesProbePaths(apiPrefix: String, discoveredExtensionId: String = ""): List<String> {
        val normalizedPrefix = apiPrefix.trimEnd('/')
        val candidates = LinkedHashSet<String>()
        candidates.add("$normalizedPrefix/extension")
        candidates.add("$normalizedPrefix/extension/PiGallery2XMPEditor")
        val cleanDiscovered = discoveredExtensionId.trim().trim('/')
        if (cleanDiscovered.isNotEmpty()) {
            candidates.add("$normalizedPrefix/extension/$cleanDiscovered")
        }
        return candidates.toList()
    }

    fun discoverXmpExtensionIdFromConfig(root: Any?): String? {
        if (root == null) return null
        val visited = HashSet<Int>()
        return findXmpExtensionIdRecursive(root, visited, 0)
    }

    private fun findXmpExtensionIdRecursive(node: Any?, visited: MutableSet<Int>, depth: Int): String? {
        if (node == null || depth > 8) return null
        val identity = System.identityHashCode(node)
        if (!visited.add(identity)) return null
        when (node) {
            is Map<*, *> -> {
                for ((k, v) in node) {
                    val keyStr = k?.toString().orEmpty()
                    if (keyStr.contains("xmp", ignoreCase = true) &&
                        (keyStr.contains("editor", ignoreCase = true) || keyStr.contains("tag", ignoreCase = true))
                    ) {
                        return keyStr
                    }
                    if (v is String && v.contains("PiGallery2XMPEditor", ignoreCase = true)) {
                        return if (keyStr.isNotBlank() && keyStr != "name") keyStr else "PiGallery2XMPEditor"
                    }
                    val nested = findXmpExtensionIdRecursive(v, visited, depth + 1)
                    if (nested != null) return nested
                }
            }
            is List<*> -> {
                for (item in node) {
                    val nested = findXmpExtensionIdRecursive(item, visited, depth + 1)
                    if (nested != null) return nested
                }
            }
        }
        return null
    }

    fun parseCapabilitiesMap(map: Map<*, *>, basePath: String): XmpCapabilities? {
        val name = map["name"]?.toString().orEmpty()
        val hasSignature = name.contains("xmp", ignoreCase = true) ||
            map.containsKey("supportsTags") ||
            map.containsKey("minEditRole") ||
            map.containsKey("canEdit")
        if (!hasSignature) return null

        val minEditRole = UserRoles.fromValue(map["minEditRole"]) ?: UserRoles.ADMIN
        val userRole = UserRoles.fromValue(map["userRole"]) ?: -1
        val explicitCanEdit = map["canEdit"] as? Boolean
        val computedCanEdit = when {
            explicitCanEdit != null && userRole >= 0 -> explicitCanEdit && userRole >= minEditRole
            explicitCanEdit != null -> explicitCanEdit
            userRole >= 0 -> userRole >= minEditRole
            else -> false
        }

        val colorLabels = (map["colorLabels"] as? List<*>)
            ?.mapNotNull { normalizeColorLabel(it)?.takeIf { s -> s.isNotEmpty() } }
            ?.distinct()
            ?.takeIf { it.isNotEmpty() }
            ?: STANDARD_COLOR_LABEL_IDS

        return XmpCapabilities(
            installed = true,
            name = name.ifBlank { "PiGallery2XMPEditor" },
            version = map["version"]?.toString().orEmpty(),
            apiVersion = (map["apiVersion"] as? Number)?.toInt() ?: 1,
            canEdit = computedCanEdit,
            minEditRole = minEditRole,
            userRole = userRole,
            delimiter = map["delimiter"]?.toString()?.takeIf { it.isNotEmpty() } ?: "|",
            supportsTags = (map["supportsTags"] as? Boolean) ?: true,
            supportsRating = (map["supportsRating"] as? Boolean) ?: true,
            supportsTitle = (map["supportsTitle"] as? Boolean) ?: true,
            supportsDescription = (map["supportsDescription"] as? Boolean) ?: true,
            supportsColorLabel = (map["supportsColorLabel"] as? Boolean) ?: true,
            colorLabels = colorLabels,
            supportsBatch = (map["supportsBatch"] as? Boolean) ?: true,
            supportsFaces = (map["supportsFaces"] as? Boolean) ?: true,
            supportsLocationTags = (map["supportsLocationTags"] as? Boolean) ?: true,
            reverseGeocodingEnabled = (map["reverseGeocodingEnabled"] as? Boolean) ?: false,
            supportsContentTagSuggestions = (map["supportsContentTagSuggestions"] as? Boolean) ?: false,
            autoTagEnabled = (map["autoTagEnabled"] as? Boolean) ?: false,
            autoTagModel = map["autoTagModel"]?.toString().orEmpty(),
            autoTagStatus = map["autoTagStatus"]?.toString().orEmpty().ifBlank { "disabled" },
            autoTagProblem = map["autoTagProblem"]?.toString()?.takeIf { it.isNotBlank() },
            faceRecognitionEnabled = (map["faceRecognitionEnabled"] as? Boolean) ?: false,
            faceStatus = map["faceStatus"]?.toString().orEmpty().ifBlank { "disabled" },
            faceProblem = map["faceProblem"]?.toString()?.takeIf { it.isNotBlank() },
            maxBatchSize = ((map["maxBatchSize"] as? Number)?.toInt() ?: 100).coerceIn(1, 500),
            basePath = basePath
        )
    }

    fun parsePhotoFaces(map: Map<*, *>?): XmpPhotoFaces {
        if (map == null) return XmpPhotoFaces()
        val effectiveMap = (map["faces"] as? Map<*, *>) ?: map
        val regions = (effectiveMap["regions"] as? List<*>)?.mapNotNull { item ->
            val rm = item as? Map<*, *> ?: return@mapNotNull null
            val x = (rm["x"] as? Number)?.toFloat()?.takeIf { it.isFinite() } ?: return@mapNotNull null
            val y = (rm["y"] as? Number)?.toFloat()?.takeIf { it.isFinite() } ?: return@mapNotNull null
            val w = (rm["w"] as? Number)?.toFloat()?.takeIf { it.isFinite() && it > 0f } ?: return@mapNotNull null
            val h = (rm["h"] as? Number)?.toFloat()?.takeIf { it.isFinite() && it > 0f } ?: return@mapNotNull null
            XmpFaceRegion(
                name = rm["name"]?.toString().orEmpty(),
                x = x.coerceIn(0f, 1f),
                y = y.coerceIn(0f, 1f),
                w = w.coerceIn(0.001f, 1f),
                h = h.coerceIn(0.001f, 1f),
                type = rm["type"]?.toString()?.ifBlank { "Face" } ?: "Face",
                id = rm["id"]?.toString()?.takeIf { it.isNotBlank() }
            )
        } ?: emptyList()

        val suggestions = (effectiveMap["suggestions"] as? List<*>)?.mapNotNull { item ->
            parseFaceSuggestion(item as? Map<*, *>)
        }?.distinctBy { it.id } ?: emptyList()

        return XmpPhotoFaces(
            enabled = (effectiveMap["enabled"] as? Boolean) ?: false,
            status = effectiveMap["status"]?.toString().orEmpty().ifBlank { "disabled" },
            problem = effectiveMap["problem"]?.toString()?.takeIf { it.isNotBlank() },
            regions = regions,
            suggestions = suggestions
        )
    }

    private fun parseFaceCandidates(raw: Any?): List<XmpFaceCandidate> {
        val list = raw as? List<*> ?: return emptyList()
        return list.mapNotNull { entry ->
            val m = entry as? Map<*, *> ?: return@mapNotNull null
            val name = m["name"]?.toString()?.trim().orEmpty()
            if (name.isEmpty()) return@mapNotNull null
            val rawConf = (m["confidence"] as? Number)?.toFloat() ?: 0f
            val conf = if (rawConf.isFinite()) rawConf.coerceIn(0f, 1f) else 0f
            XmpFaceCandidate(name = name, confidence = conf)
        }
    }

    private fun parseFaceSuggestion(map: Map<*, *>?): XmpFaceSuggestion? {
        if (map == null) return null
        val id = map["id"]?.toString()?.takeIf { it.isNotBlank() } ?: return null
        val x = (map["x"] as? Number)?.toFloat()?.takeIf { it.isFinite() } ?: return null
        val y = (map["y"] as? Number)?.toFloat()?.takeIf { it.isFinite() } ?: return null
        val w = (map["w"] as? Number)?.toFloat()?.takeIf { it.isFinite() && it > 0f } ?: return null
        val h = (map["h"] as? Number)?.toFloat()?.takeIf { it.isFinite() && it > 0f } ?: return null
        val rawConf = (map["confidence"] as? Number)?.toFloat() ?: 0f
        return XmpFaceSuggestion(
            id = id,
            x = x.coerceIn(0f, 1f),
            y = y.coerceIn(0f, 1f),
            w = w.coerceIn(0.001f, 1f),
            h = h.coerceIn(0.001f, 1f),
            suggestedName = map["suggestedName"]?.toString()?.takeIf { it.isNotBlank() },
            confidence = if (rawConf.isFinite()) rawConf.coerceIn(0f, 1f) else 0f,
            candidates = parseFaceCandidates(map["candidates"]),
            status = map["status"]?.toString().orEmpty().ifBlank { "pending" }
        )
    }

    fun parsePhotoMetadata(relativePath: String, map: Map<*, *>): XmpPhotoMetadata {
        val tags = (map["tags"] as? List<*>)?.mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } } ?: emptyList()
        val folderTags = (map["folderTags"] as? List<*>)?.mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } } ?: emptyList()
        val locationTags = (map["locationTags"] as? List<*>)?.mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } } ?: emptyList()
        val colorLabels = (map["colorLabels"] as? List<*>)
            ?.mapNotNull { normalizeColorLabel(it)?.takeIf { s -> s.isNotEmpty() } }
            ?.distinct()
            ?.takeIf { it.isNotEmpty() }
            ?: STANDARD_COLOR_LABEL_IDS
        val resolvedPath = PiGalleryApi.cleanServerPath(
            map["relativePath"]?.toString()?.takeIf { it.isNotBlank() } ?: relativePath
        )
        return XmpPhotoMetadata(
            relativePath = resolvedPath,
            delimiter = map["delimiter"]?.toString()?.takeIf { it.isNotEmpty() } ?: "|",
            mediaType = map["mediaType"]?.toString().orEmpty().ifBlank { "photo" },
            originalPath = map["originalPath"]?.toString().orEmpty(),
            sidecarFile = map["sidecarFile"]?.toString().orEmpty(),
            origin = map["origin"]?.toString().orEmpty().ifBlank { "none" },
            conflictStatus = map["conflictStatus"]?.toString()?.takeIf { it.isNotBlank() },
            tags = tags,
            rating = ((map["rating"] as? Number)?.toInt() ?: 0).coerceIn(0, 5),
            title = map["title"]?.toString()?.let { sanitizeTitle(it) }.orEmpty(),
            description = map["description"]?.toString()?.let { sanitizeDescription(it) }.orEmpty(),
            label = normalizeColorLabel(map["label"]).orEmpty(),
            colorLabels = colorLabels,
            folderTags = folderTags,
            locationTags = locationTags,
            locationSource = map["locationSource"]?.toString().orEmpty().ifBlank { "none" },
            hasGpsCoordinates = (map["hasGpsCoordinates"] as? Boolean) ?: false,
            locationNeedsReverseGeocode = (map["locationNeedsReverseGeocode"] as? Boolean) ?: false,
            reverseGeocodingEnabled = (map["reverseGeocodingEnabled"] as? Boolean) ?: false,
            autoTagEnabled = (map["autoTagEnabled"] as? Boolean) ?: false,
            autoTagModel = map["autoTagModel"]?.toString().orEmpty(),
            faces = parsePhotoFaces(map["faces"] as? Map<*, *>),
            reloadGalleryAfterSave = (map["reloadGalleryAfterSave"] as? Boolean) ?: false
        )
    }

    fun parseLocationTagsResponse(map: Map<*, *>): XmpLocationTagsResponse {
        val tags = (map["tags"] as? List<*>)
            ?.mapNotNull { it?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() } }
            ?: emptyList()
        return XmpLocationTagsResponse(
            tags = tags,
            place = map["place"]?.toString().orEmpty(),
            city = map["city"]?.toString().orEmpty(),
            state = map["state"]?.toString().orEmpty(),
            country = map["country"]?.toString().orEmpty(),
            source = map["source"]?.toString().orEmpty().ifBlank { "none" },
            hasCoordinates = (map["hasCoordinates"] as? Boolean) ?: false,
            reverseGeocodingEnabled = (map["reverseGeocodingEnabled"] as? Boolean) ?: false
        )
    }

    fun parseContentTagsResponse(map: Map<*, *>): XmpContentTagsResponse {
        val enabled = (map["enabled"] as? Boolean) ?: false
        val status = map["status"]?.toString().orEmpty().ifBlank { if (enabled) "ready" else "disabled" }
        val problem = map["problem"]?.toString()?.takeIf { it.isNotBlank() }
        val model = map["model"]?.toString().orEmpty()
        val tags = (map["tags"] as? List<*>)
            ?.mapNotNull { it?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() } }
            ?: emptyList()
        val rawItems = (map["items"] as? List<*>)?.mapNotNull { entry ->
            val m = entry as? Map<*, *> ?: return@mapNotNull null
            val tag = (m["tag"] ?: m["label"])?.toString()?.trim().orEmpty()
            if (tag.isEmpty()) return@mapNotNull null
            val label = m["label"]?.toString()?.trim().orEmpty().ifEmpty { tag }
            val rawScore = (m["score"] as? Number)?.toFloat() ?: 0f
            val score = if (rawScore.isFinite()) rawScore.coerceIn(0f, 1f) else 0f
            XmpContentTagSuggestion(tag = tag, label = label, score = score)
        }.orEmpty()
        val items = if (rawItems.isNotEmpty()) {
            rawItems
        } else {
            tags.map { XmpContentTagSuggestion(tag = it, label = it, score = 0f) }
        }
        return XmpContentTagsResponse(
            enabled = enabled,
            status = status,
            problem = problem,
            model = model,
            tags = tags,
            items = items
        )
    }

    fun parseTaxonomy(map: Map<*, *>): XmpTaxonomy {
        val allTags = (map["allTags"] as? List<*>)?.mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } } ?: emptyList()
        val lastFive = (map["lastFive"] as? List<*>)?.mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } } ?: emptyList()
        val countsMap = (map["counts"] as? Map<*, *>)?.entries?.mapNotNull { (k, v) ->
            val key = k?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val num = (v as? Number)?.toInt() ?: return@mapNotNull null
            key to num
        }?.toMap() ?: emptyMap()
        return XmpTaxonomy(
            delimiter = map["delimiter"]?.toString()?.takeIf { it.isNotEmpty() } ?: "|",
            allTags = allTags,
            lastFive = lastFive,
            counts = countsMap,
            complete = (map["complete"] as? Boolean) ?: true
        )
    }

    fun parseKnownPeople(rawList: Any?): List<XmpKnownPerson> {
        val list = rawList as? List<*> ?: return emptyList()
        val deduped = linkedMapOf<String, XmpKnownPerson>()
        list.forEach { item ->
            val person = when (item) {
                is String -> {
                    val name = item.trim()
                    if (name.isEmpty()) null else XmpKnownPerson(name = name, count = 0)
                }
                is Map<*, *> -> {
                    val name = item["name"]?.toString()?.trim().orEmpty()
                    if (name.isEmpty()) null else XmpKnownPerson(
                        name = name,
                        count = ((item["count"] as? Number)?.toInt() ?: 0).coerceAtLeast(0)
                    )
                }
                else -> null
            } ?: return@forEach
            val key = person.name.lowercase()
            val prev = deduped[key]
            if (prev == null || person.count > prev.count) {
                deduped[key] = person
            }
        }
        return deduped.values.toList()
    }

    fun parseFaceReviewItem(map: Map<*, *>?): XmpFaceReviewItem? {
        if (map == null) return null
        val id = map["id"]?.toString()?.takeIf { it.isNotBlank() } ?: return null
        val rawPath = map["relativePath"]?.toString()?.takeIf { it.isNotBlank() } ?: return null
        val relPath = PiGalleryApi.cleanServerPath(rawPath).ifEmpty { rawPath.trim() }
        val x = (map["x"] as? Number)?.toFloat()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.5f
        val y = (map["y"] as? Number)?.toFloat()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.5f
        val w = (map["w"] as? Number)?.toFloat()?.takeIf { it.isFinite() && it > 0f }?.coerceIn(0.001f, 1f) ?: 0.2f
        val h = (map["h"] as? Number)?.toFloat()?.takeIf { it.isFinite() && it > 0f }?.coerceIn(0.001f, 1f) ?: 0.2f
        val rawConf = (map["confidence"] as? Number)?.toFloat() ?: 0f
        return XmpFaceReviewItem(
            id = id,
            relativePath = relPath,
            mediaType = map["mediaType"]?.toString().orEmpty().ifBlank { "photo" },
            x = x,
            y = y,
            w = w,
            h = h,
            suggestedName = map["suggestedName"]?.toString()?.takeIf { it.isNotBlank() },
            confidence = if (rawConf.isFinite()) rawConf.coerceIn(0f, 1f) else 0f,
            candidates = parseFaceCandidates(map["candidates"]),
            status = map["status"]?.toString().orEmpty().ifBlank { "pending" }
        )
    }

    fun parseFaceReviewOverview(map: Map<*, *>): XmpFaceReviewOverview {
        val statsMap = map["stats"] as? Map<*, *>
        val people = (map["people"] as? List<*>)?.mapNotNull { entry ->
            val pm = entry as? Map<*, *> ?: return@mapNotNull null
            val name = pm["name"]?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val items = (pm["items"] as? List<*>)?.mapNotNull { parseFaceReviewItem(it as? Map<*, *>) }
                ?.distinctBy { it.id } ?: emptyList()
            XmpFaceReviewPersonGroup(
                name = name,
                pendingCount = (pm["pendingCount"] as? Number)?.toInt() ?: items.size,
                photoCount = (pm["photoCount"] as? Number)?.toInt() ?: items.map { it.relativePath }.distinct().size,
                confirmedCount = (pm["confirmedCount"] as? Number)?.toInt() ?: 0,
                items = items
            )
        } ?: emptyList()

        val unknownClusters = (map["unknownClusters"] as? List<*>)?.mapIndexedNotNull { idx, entry ->
            val cm = entry as? Map<*, *> ?: return@mapIndexedNotNull null
            val items = (cm["items"] as? List<*>)?.mapNotNull { parseFaceReviewItem(it as? Map<*, *>) }
                ?.distinctBy { it.id } ?: emptyList()
            if (items.isEmpty()) return@mapIndexedNotNull null
            val rawClusterId = cm["clusterId"]?.toString()?.trim().takeIf { !it.isNullOrEmpty() }
            XmpFaceReviewCluster(
                clusterId = rawClusterId ?: "unk_${idx + 1}",
                count = (cm["count"] as? Number)?.toInt() ?: items.size,
                items = items
            )
        } ?: emptyList()

        val unknownSingles = (map["unknownSingles"] as? List<*>)?.mapNotNull {
            parseFaceReviewItem(it as? Map<*, *>)
        }?.distinctBy { it.id } ?: emptyList()

        val totalMatchedPending = (map["totalMatchedPending"] as? Number)?.toInt() ?: people.sumOf { it.pendingCount }
        val totalUnknownPending = (map["totalUnknownPending"] as? Number)?.toInt()
            ?: (unknownClusters.sumOf { it.count } + unknownSingles.size)
        val loadedUnknownPending = (map["loadedUnknownPending"] as? Number)?.toInt()
            ?: (unknownClusters.sumOf { it.items.size } + unknownSingles.size)
        val totalPending = (map["totalPending"] as? Number)?.toInt()
            ?: (totalMatchedPending + totalUnknownPending)

        return XmpFaceReviewOverview(
            enabled = (map["enabled"] as? Boolean) ?: false,
            status = map["status"]?.toString().orEmpty().ifBlank { "disabled" },
            problem = map["problem"]?.toString()?.takeIf { it.isNotBlank() },
            workerRecoverable = (map["workerRecoverable"] as? Boolean) ?: false,
            scannedPhotos = (statsMap?.get("scannedPhotos") as? Number)?.toInt() ?: 0,
            confirmedFaces = (statsMap?.get("confirmedFaces") as? Number)?.toInt() ?: 0,
            pendingFaces = (statsMap?.get("pendingFaces") as? Number)?.toInt() ?: 0,
            dismissedFaces = (statsMap?.get("dismissedFaces") as? Number)?.toInt() ?: 0,
            totalPending = totalPending.coerceAtLeast(0),
            totalMatchedPending = totalMatchedPending.coerceAtLeast(0),
            totalUnknownPending = totalUnknownPending.coerceAtLeast(0),
            loadedUnknownPending = loadedUnknownPending.coerceAtLeast(0),
            people = people,
            unknownClusters = unknownClusters,
            unknownSingles = unknownSingles,
            knownPeople = parseKnownPeople(map["knownPeople"])
        )
    }
}
