package com.example.data

import java.net.URLEncoder

data class SmartSearchExtensionInfo(
    val installed: Boolean,
    val extensionId: String = "",
    val searchEndpoint: String = ""
)

/**
 * Helper for detecting and communicating with the PiGallery2 Smart Search extension
 * (`pigallery2-smart-search-extension`) across PiGallery2 4.0 Extension API payloads.
 */
object SmartSearchExtensionHelper {

    private val DEFAULT_EXTENSION_IDS = listOf(
        "pigallery2-smart-search-extension",
        "smart-search",
        "smart-search-extension"
    )

    private val STRUCTURED_PREFIXES = setOf(
        "keyword", "tag", "person", "caption", "directory", "folder",
        "file-name", "filename", "position", "place", "date", "from", "to",
        "after", "before", "rating", "min-rating", "max-rating",
        "resolution", "min-resolution", "max-resolution",
        "orientation", "some-of", "nsome-of", "not"
    )

    fun isSmartSearchIdentifier(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        val normalized = value.trim().lowercase()
        return normalized.contains("smart-search") ||
            normalized.contains("smart_search") ||
            normalized.contains("smartsearch") ||
            normalized == "smart search"
    }

    /**
     * Returns true when [rawQuery] uses explicit PiGallery2 structured query syntax
     * (such as `person:Alice`, `keyword:Paris AND date:2024`, etc.) so standard
     * structured search handles it instead of semantic Smart Search.
     */
    fun isStructuredPiGalleryQuery(rawQuery: String): Boolean {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return false
        val upper = trimmed.uppercase()
        if (upper.contains(" AND ") || upper.contains(" OR ")) return true
        val colonMatch = Regex("""(?:^|[\s(])([a-zA-Z0-9_-]+):""").findAll(trimmed)
        for (match in colonMatch) {
            val prefix = match.groupValues.getOrNull(1)?.lowercase() ?: continue
            if (prefix in STRUCTURED_PREFIXES) return true
        }
        return false
    }

    /**
     * Inspects a PiGallery2 `/settings`, `ConfigInject`, or `/extension/ui-config` JSON payload
     * for evidence of `pigallery2-smart-search-extension`.
     *
     * Returns:
     * - `SmartSearchExtensionInfo(installed = true, ...)` when detected and not disabled.
     * - `SmartSearchExtensionInfo(installed = false)` when explicitly listed with `enabled = false`.
     * - `null` when the payload does not mention any Smart Search extension.
     */
    fun inspectExtensionConfig(raw: Any?): SmartSearchExtensionInfo? {
        if (raw == null) return null

        // Check explicit Server/Client Extensions map first so `enabled: false` is respected accurately
        if (raw is Map<*, *>) {
            val extRoot = (raw["Extensions"] as? Map<*, *>)
                ?: (raw["extensions"] as? Map<*, *>)
            val extMap = (extRoot?.get("extensions") as? Map<*, *>)
                ?: (extRoot?.get("list") as? Map<*, *>)
                ?: extRoot
            if (extMap != null) {
                for ((k, v) in extMap) {
                    val keyStr = k?.toString() ?: continue
                    if (isSmartSearchIdentifier(keyStr)) {
                        val vMap = v as? Map<*, *>
                        val enabled = (vMap?.get("enabled") as? Boolean)
                            ?: (v as? Boolean)
                            ?: true
                        val endpoint = extractEndpointFromMap(vMap)
                        return SmartSearchExtensionInfo(
                            installed = enabled,
                            extensionId = keyStr,
                            searchEndpoint = endpoint
                        )
                    }
                }
            }
        }

        // Recursively inspect `ui-config` entries (pages, actions, extensions, items, etc.)
        return findInUiConfigTree(raw, depth = 0)
    }

    private fun extractEndpointFromMap(map: Map<*, *>?): String {
        if (map == null) return ""
        val candidates = listOf("searchEndpoint", "endpoint", "api", "apiPath", "route", "url", "path")
        for (key in candidates) {
            val value = (map[key] as? String)?.trim()
            if (!value.isNullOrEmpty() && (value.startsWith("/") || value.startsWith("http"))) {
                return value
            }
        }
        val nestedAction = map["action"] as? Map<*, *>
        if (nestedAction != null) {
            val nested = extractEndpointFromMap(nestedAction)
            if (nested.isNotEmpty()) return nested
        }
        return ""
    }

    private fun findInUiConfigTree(node: Any?, depth: Int): SmartSearchExtensionInfo? {
        if (node == null || depth > 8) return null
        return when (node) {
            is List<*> -> {
                for (item in node) {
                    val found = findInUiConfigTree(item, depth + 1)
                    if (found != null) return found
                }
                null
            }
            is Map<*, *> -> {
                val idCandidates = listOf(
                    node["extensionId"] as? String,
                    node["extension"] as? String,
                    node["id"] as? String,
                    node["name"] as? String,
                    node["pageId"] as? String,
                    node["label"] as? String,
                    node["title"] as? String
                )
                val matchingId = idCandidates.firstOrNull { isSmartSearchIdentifier(it) }
                if (matchingId != null) {
                    val enabled = (node["enabled"] as? Boolean) ?: true
                    val extId = (node["extensionId"] as? String)?.takeIf { it.isNotBlank() }
                        ?: (node["extension"] as? String)?.takeIf { it.isNotBlank() }
                        ?: matchingId
                    return SmartSearchExtensionInfo(
                        installed = enabled,
                        extensionId = extId,
                        searchEndpoint = extractEndpointFromMap(node)
                    )
                }

                for ((k, v) in node) {
                    val keyStr = k?.toString() ?: continue
                    if (isSmartSearchIdentifier(keyStr)) {
                        val vMap = v as? Map<*, *>
                        val enabled = (vMap?.get("enabled") as? Boolean)
                            ?: (v as? Boolean)
                            ?: true
                        return SmartSearchExtensionInfo(
                            installed = enabled,
                            extensionId = keyStr,
                            searchEndpoint = extractEndpointFromMap(vMap)
                        )
                    }
                    val nested = findInUiConfigTree(v, depth + 1)
                    if (nested != null) return nested
                }
                null
            }
            is String -> {
                if (isSmartSearchIdentifier(node)) {
                    SmartSearchExtensionInfo(installed = true, extensionId = node.trim())
                } else {
                    null
                }
            }
            else -> null
        }
    }

    fun buildStatusProbeCandidates(
        baseUrl: String,
        apiPrefix: String,
        discoveredExtensionId: String = ""
    ): List<Pair<String, String>> {
        val sanitizedBase = baseUrl.trimEnd('/')
        val extIds = buildList {
            if (discoveredExtensionId.isNotBlank()) add(discoveredExtensionId.trim().trim('/'))
            addAll(DEFAULT_EXTENSION_IDS)
        }.distinct()

        return extIds.flatMap { extId ->
            val encodedId = URLEncoder.encode(extId, "UTF-8").replace("+", "%20")
            listOf(
                extId to "$sanitizedBase$apiPrefix/extension/$encodedId/status",
                extId to "$sanitizedBase$apiPrefix/extension/$encodedId/health"
            )
        }
    }

    /**
     * Builds ordered `(HTTP method, URL)` candidates for executing a Smart Search query.
     */
    fun buildSearchCandidates(
        baseUrl: String,
        apiPrefix: String,
        discoveredExtensionId: String,
        customEndpoint: String,
        query: String
    ): List<Pair<String, String>> {
        val sanitizedBase = baseUrl.trimEnd('/')
        val encodedQuery = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
        val result = LinkedHashSet<Pair<String, String>>()

        val trimmedCustom = customEndpoint.trim()
        if (trimmedCustom.isNotEmpty()) {
            val resolvedUrl = when {
                trimmedCustom.startsWith("http://", ignoreCase = true) ||
                    trimmedCustom.startsWith("https://", ignoreCase = true) -> trimmedCustom.trimEnd('/')
                trimmedCustom.startsWith(apiPrefix) -> "$sanitizedBase${trimmedCustom.trimEnd('/')}"
                trimmedCustom.startsWith("/") -> "$sanitizedBase$apiPrefix${trimmedCustom.trimEnd('/')}"
                else -> "$sanitizedBase$apiPrefix/${trimmedCustom.trimEnd('/')}"
            }
            result.add("GET" to "$resolvedUrl?q=$encodedQuery&query=$encodedQuery")
            result.add("POST" to resolvedUrl)
        }

        val extIds = buildList {
            if (discoveredExtensionId.isNotBlank()) add(discoveredExtensionId.trim().trim('/'))
            addAll(DEFAULT_EXTENSION_IDS)
        }.distinct()

        for (extId in extIds) {
            val encodedId = URLEncoder.encode(extId, "UTF-8").replace("+", "%20")
            val baseExt = "$sanitizedBase$apiPrefix/extension/$encodedId"
            result.add("GET" to "$baseExt/search?q=$encodedQuery&query=$encodedQuery")
            result.add("POST" to "$baseExt/search")
            result.add("GET" to "$baseExt/query?q=$encodedQuery&query=$encodedQuery")
            result.add("POST" to "$baseExt/query")
        }

        return result.toList()
    }
}
