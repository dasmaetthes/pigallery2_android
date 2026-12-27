package com.example.data

import java.net.URLEncoder

data class SmartSearchExtensionInfo(
    val installed: Boolean,
    val extensionId: String = "",
    val searchEndpoint: String = "",
    val canUse: Boolean = installed,
    val minRole: Int = UserRoles.USER,
    val scriptUrl: String = "",
    val queryPrefix: String = "",
    val discoveredEndpoints: List<String> = emptyList()
)

data class SmartSearchScriptHints(
    val endpoints: List<String> = emptyList(),
    val queryPrefix: String = ""
)

/**
 * Helper for detecting and communicating with the PiGallery2 Smart Search extension
 * (`pigallery2-smart-search-extension`) across PiGallery2 4.0 Extension API payloads.
 */
object SmartSearchExtensionHelper {

    private val DEFAULT_EXTENSION_IDS = listOf(
        "pigallery2-smart-search-extension",
        "pigallery2-smart-search",
        "smart-search",
        "smart-search-extension",
        "smartsearch"
    )

    private val UNSCOPED_EXTENSION_ROUTES = listOf(
        "smart-search",
        "semantic-search",
        "vibe-search",
        "clip-search",
        "smartsearch",
        "search"
    )

    private val STRUCTURED_PREFIXES = setOf(
        "keyword", "tag", "person", "caption", "directory", "folder",
        "file-name", "filename", "position", "place", "date", "from", "to",
        "after", "before", "rating", "min-rating", "max-rating",
        "resolution", "min-resolution", "max-resolution",
        "orientation", "some-of", "nsome-of", "not"
    )

    private val EXTENSION_PATH_ID_REGEX = Regex(
        """/(?:pgapi/|api/)?extension/([^/?#]+)""",
        RegexOption.IGNORE_CASE
    )

    private val HTML_EXTENSION_SCRIPT_REGEX = Regex(
        """(?:src|href)\s*=\s*["']([^"']*(?:/extension/|smart[-_]?search|semantic[-_]?search)[^"']*)["']""",
        RegexOption.IGNORE_CASE
    )

    private val SCRIPT_EXTENSION_ROUTE_REGEX = Regex(
        """["'`]((?:https?://[^"'`\s]+)?/?(?:pgapi/|api/)?extension/[a-zA-Z0-9._~:/?#\[\]@!$&'()*+,;=%-]+)["'`]""",
        RegexOption.IGNORE_CASE
    )

    private val SCRIPT_RELATIVE_SEARCH_ROUTE_REGEX = Regex(
        """["'`](/+(?:search|query|semantic|semantic-search|smart-search|vibe-search|clip-search|similar|find)(?:/[a-zA-Z0-9._~:${'$'}{}-]+)*)["'`]""",
        RegexOption.IGNORE_CASE
    )

    private val SCRIPT_QUERY_PREFIX_REGEX = Regex(
        """["'`]((?:smart|semantic|vibe|clip|similar|ai):)["'`]""",
        RegexOption.IGNORE_CASE
    )

    fun isSmartSearchIdentifier(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        val normalized = value.trim().lowercase()
        return normalized.contains("smart-search") ||
            normalized.contains("smart_search") ||
            normalized.contains("smartsearch") ||
            normalized.contains("smart search") ||
            normalized.contains("semantic-search") ||
            normalized.contains("semantic_search") ||
            normalized.contains("semanticsearch") ||
            normalized.contains("semantic search") ||
            normalized.contains("vibe-search") ||
            normalized.contains("vibe_search") ||
            normalized.contains("vibesearch") ||
            normalized.contains("vibe search") ||
            normalized.contains("clip-search") ||
            normalized.contains("clip_search") ||
            normalized.contains("clipsearch") ||
            normalized.contains("ai-search") ||
            normalized.contains("ai_search") ||
            normalized.contains("vector-search") ||
            normalized.contains("vector_search") ||
            normalized.contains("embedding-search") ||
            normalized.contains("embedding_search")
    }

    /**
     * Normalizes an extension identifier, extracting the `<extensionId>` segment when given a
     * client script or API path such as `/pgapi/extension/pigallery2-smart-search-extension/client.js`.
     */
    fun normalizeExtensionId(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        val pathMatch = EXTENSION_PATH_ID_REGEX.find(trimmed)
        if (pathMatch != null) {
            val candidate = pathMatch.groupValues.getOrNull(1)?.trim().orEmpty()
            if (candidate.isNotEmpty() && !candidate.endsWith(".js", ignoreCase = true)) {
                return candidate
            }
        }
        if (trimmed.startsWith("/") || trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            val segments = trimmed.substringBefore('?').substringBefore('#')
                .split('/')
                .filter { it.isNotBlank() && !it.endsWith(".js", ignoreCase = true) }
            val smartSeg = segments.firstOrNull { isSmartSearchIdentifier(it) }
            if (smartSeg != null) return smartSeg
            return ""
        }
        return trimmed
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
     * Extracts a balanced JSON object (`{...}`) or JSON array (`[...]`) value assigned to
     * [keyName] inside HTML/JS (such as `ServerInject.UIExtensionConfigs` or `ConfigInject`).
     */
    fun extractBalancedJsonValue(html: String, keyName: String): String? {
        val pattern = Regex("""\b${Regex.escape(keyName)}\s*[:=]\s*""")
        for (match in pattern.findAll(html)) {
            var idx = match.range.last + 1
            while (idx < html.length && html[idx].isWhitespace()) {
                idx++
            }
            if (idx >= html.length) continue
            val openChar = html[idx]
            val closeChar = when (openChar) {
                '{' -> '}'
                '[' -> ']'
                else -> continue
            }

            var depth = 0
            var inString = false
            var escaped = false
            for (i in idx until html.length) {
                val ch = html[i]
                if (escaped) {
                    escaped = false
                    continue
                }
                if (inString) {
                    if (ch == '\\') {
                        escaped = true
                    } else if (ch == '"') {
                        inString = false
                    }
                    continue
                }
                when (ch) {
                    '"' -> inString = true
                    openChar -> depth++
                    closeChar -> {
                        depth--
                        if (depth == 0) {
                            return html.substring(idx, i + 1)
                        }
                    }
                }
            }
        }
        return null
    }

    /**
     * Scans raw PiGallery2 `index.html` for client `<script>` / module references pointing to a
     * Smart Search extension asset (e.g. `/extension/pigallery2-smart-search-extension/...`).
     */
    fun findSmartSearchInHtmlScripts(html: String): SmartSearchExtensionInfo? {
        if (html.isBlank()) return null
        for (match in HTML_EXTENSION_SCRIPT_REGEX.findAll(html)) {
            val url = match.groupValues.getOrNull(1)?.trim() ?: continue
            if (isSmartSearchIdentifier(url)) {
                val extId = normalizeExtensionId(url).ifBlank { "pigallery2-smart-search-extension" }
                return SmartSearchExtensionInfo(
                    installed = true,
                    extensionId = extId,
                    searchEndpoint = "",
                    canUse = true,
                    minRole = UserRoles.USER,
                    scriptUrl = url
                )
            }
        }
        return null
    }

    private fun isStaticAssetPath(value: String): Boolean {
        val clean = value.substringBefore('?').substringBefore('#').lowercase()
        return clean.endsWith(".js") ||
            clean.endsWith(".mjs") ||
            clean.endsWith(".css") ||
            clean.endsWith(".map") ||
            clean.endsWith(".html") ||
            clean.endsWith(".svg") ||
            clean.endsWith(".png") ||
            clean.endsWith(".jpg") ||
            clean.endsWith(".woff") ||
            clean.endsWith(".woff2")
    }

    /**
     * Inspects an extension's client JS bundle (e.g., `client.js`) for custom REST API endpoints
     * or custom search query prefixes (such as `smart:` or `semantic:`).
     */
    fun extractHintsFromClientScript(
        scriptBody: String,
        apiPrefix: String,
        extensionId: String = ""
    ): SmartSearchScriptHints {
        if (scriptBody.isBlank()) return SmartSearchScriptHints()
        val cleanPrefix = apiPrefix.trimEnd('/')
        val cleanExtId = normalizeExtensionId(extensionId)
        val endpoints = LinkedHashSet<String>()

        for (match in SCRIPT_EXTENSION_ROUTE_REGEX.findAll(scriptBody)) {
            val raw = match.groupValues.getOrNull(1)?.trim() ?: continue
            if (isStaticAssetPath(raw)) continue
            val normalized = raw
                .substringBefore('?')
                .substringBefore('#')
                .trimEnd('/')
                .replace("${'$'}{query}", "{query}")
                .replace("${'$'}{q}", "{query}")
                .replace("${'$'}{text}", "{query}")
                .replace(Regex("""\$\{[^}]+\}"""), "{query}")
            if (normalized.isNotBlank()) {
                endpoints.add(normalized)
            }
        }

        for (match in SCRIPT_RELATIVE_SEARCH_ROUTE_REGEX.findAll(scriptBody)) {
            val rawRel = match.groupValues.getOrNull(1)?.trim() ?: continue
            if (isStaticAssetPath(rawRel)) continue
            val cleanRel = rawRel
                .substringBefore('?')
                .substringBefore('#')
                .trimEnd('/')
                .replace("${'$'}{query}", "{query}")
                .replace("${'$'}{q}", "{query}")
                .replace("${'$'}{text}", "{query}")
                .replace(Regex("""\$\{[^}]+\}"""), "{query}")
                .let { if (it.startsWith("/")) it else "/$it" }
            if (cleanExtId.isNotBlank()) {
                endpoints.add("$cleanPrefix/extension/$cleanExtId$cleanRel")
            }
            endpoints.add("$cleanPrefix/extension$cleanRel")
        }

        var queryPrefix = ""
        for (match in SCRIPT_QUERY_PREFIX_REGEX.findAll(scriptBody)) {
            val candidate = match.groupValues.getOrNull(1)?.trim().orEmpty()
            if (candidate.isNotEmpty()) {
                queryPrefix = candidate
                break
            }
        }

        return SmartSearchScriptHints(
            endpoints = endpoints.take(12),
            queryPrefix = queryPrefix
        )
    }

    /**
     * Inspects a PiGallery2 `/settings`, `ConfigInject`, `UIExtensionConfigs`, `/extension/list`,
     * or `/extension/ui-config` JSON payload for evidence of `pigallery2-smart-search-extension`.
     *
     * Returns:
     * - `SmartSearchExtensionInfo(installed = true, ...)` when detected and not disabled.
     * - `SmartSearchExtensionInfo(installed = false)` when explicitly listed with `enabled = false`
     *   or when server extensions are globally disabled.
     * - `null` when the payload does not mention any Smart Search extension.
     */
    fun inspectExtensionConfig(raw: Any?): SmartSearchExtensionInfo? {
        if (raw == null) return null

        // 1. Check explicit Server/Client Extensions sections first so `enabled: false` is respected accurately
        if (raw is Map<*, *>) {
            val extensionRoots = buildList<Map<*, *>> {
                (raw["Server"] as? Map<*, *>)?.let { serverMap ->
                    (serverMap["Extensions"] as? Map<*, *>)?.let { add(it) }
                    (serverMap["extensions"] as? Map<*, *>)?.let { add(it) }
                }
                (raw["server"] as? Map<*, *>)?.let { serverMap ->
                    (serverMap["Extensions"] as? Map<*, *>)?.let { add(it) }
                    (serverMap["extensions"] as? Map<*, *>)?.let { add(it) }
                }
                (raw["Client"] as? Map<*, *>)?.let { clientMap ->
                    (clientMap["Extensions"] as? Map<*, *>)?.let { add(it) }
                    (clientMap["extensions"] as? Map<*, *>)?.let { add(it) }
                }
                (raw["client"] as? Map<*, *>)?.let { clientMap ->
                    (clientMap["Extensions"] as? Map<*, *>)?.let { add(it) }
                    (clientMap["extensions"] as? Map<*, *>)?.let { add(it) }
                }
                (raw["Extensions"] as? Map<*, *>)?.let { add(it) }
                (raw["extensions"] as? Map<*, *>)?.let { add(it) }
            }

            var extensionsGloballyDisabled = false
            for (extRoot in extensionRoots) {
                if (extRoot["enabled"] == false) {
                    extensionsGloballyDisabled = true
                }
                val direct = inspectExtensionRootMap(extRoot)
                if (direct != null) {
                    return if (extensionsGloballyDisabled) {
                        direct.copy(installed = false, canUse = false)
                    } else {
                        direct
                    }
                }
            }
            if (extensionsGloballyDisabled) {
                return SmartSearchExtensionInfo(installed = false, canUse = false)
            }
        }

        // 2. Recursively inspect `ui-config`, `UIExtensionConfigs`, or extension list payloads
        return findInUiConfigTree(raw, depth = 0)
    }

    private fun inspectExtensionRootMap(extRoot: Map<*, *>): SmartSearchExtensionInfo? {
        val mapCandidates = listOfNotNull(
            extRoot["extensions"] as? Map<*, *>,
            extRoot["list"] as? Map<*, *>,
            extRoot["configs"] as? Map<*, *>,
            extRoot
        )
        for (extMap in mapCandidates) {
            for ((k, v) in extMap) {
                val keyStr = k?.toString() ?: continue
                if (isSmartSearchIdentifier(keyStr)) {
                    val vMap = v as? Map<*, *>
                    val enabled = extractEnabledFlag(vMap, fallbackBoolean = v as? Boolean)
                    val endpoint = extractEndpointFromMap(vMap)
                    val scriptUrl = extractScriptUrlFromMap(vMap)
                    val queryPrefix = extractQueryPrefixFromMap(vMap)
                    val minRole = extractMinRoleFromMap(vMap)
                    val cleanId = normalizeExtensionId(keyStr).ifBlank { keyStr }
                    return SmartSearchExtensionInfo(
                        installed = enabled,
                        extensionId = cleanId,
                        searchEndpoint = endpoint,
                        canUse = enabled,
                        minRole = minRole,
                        scriptUrl = scriptUrl,
                        queryPrefix = queryPrefix
                    )
                }
            }
        }
        val listCandidates = listOfNotNull(
            extRoot["extensions"] as? List<*>,
            extRoot["list"] as? List<*>,
            extRoot["items"] as? List<*>
        )
        for (extList in listCandidates) {
            val found = findInUiConfigTree(extList, depth = 0)
            if (found != null) return found
        }
        return null
    }

    private fun extractEnabledFlag(map: Map<*, *>?, fallbackBoolean: Boolean? = null): Boolean {
        if (map != null) {
            (map["enabled"] as? Boolean)?.let { return it }
            (map["active"] as? Boolean)?.let { return it }
            (map["disabled"] as? Boolean)?.let { return !it }
            val configs = (map["configs"] as? Map<*, *>) ?: (map["config"] as? Map<*, *>)
            if (configs != null) {
                (configs["enabled"] as? Boolean)?.let { return it }
                (configs["active"] as? Boolean)?.let { return it }
                (configs["disabled"] as? Boolean)?.let { return !it }
            }
        }
        return fallbackBoolean ?: true
    }

    private fun extractMinRoleFromMap(map: Map<*, *>?): Int {
        if (map == null) return UserRoles.USER
        val keys = listOf("minRole", "minSearchRole", "minUserRole", "requiredRole", "role")
        for (key in keys) {
            val parsed = UserRoles.fromValue(map[key])
            if (parsed != null && parsed >= UserRoles.LIMITED_GUEST) {
                return parsed
            }
        }
        val configs = (map["configs"] as? Map<*, *>) ?: (map["config"] as? Map<*, *>)
        if (configs != null) {
            for (key in keys) {
                val parsed = UserRoles.fromValue(configs[key])
                if (parsed != null && parsed >= UserRoles.LIMITED_GUEST) {
                    return parsed
                }
            }
        }
        return UserRoles.USER
    }

    private fun extractEndpointFromMap(map: Map<*, *>?): String {
        if (map == null) return ""
        val candidates = listOf("searchEndpoint", "endpoint", "api", "apiPath", "route", "url", "path")
        for (key in candidates) {
            val value = (map[key] as? String)?.trim()
            if (!value.isNullOrEmpty() &&
                (value.startsWith("/") || value.startsWith("http")) &&
                !isStaticAssetPath(value)
            ) {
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

    private fun extractScriptUrlFromMap(map: Map<*, *>?): String {
        if (map == null) return ""
        val keys = listOf("script", "scriptUrl", "module", "src", "file", "url", "path")
        for (key in keys) {
            val value = (map[key] as? String)?.trim()
            if (!value.isNullOrEmpty() &&
                (value.endsWith(".js", ignoreCase = true) || value.endsWith(".mjs", ignoreCase = true))
            ) {
                return value
            }
        }
        return ""
    }

    private fun extractQueryPrefixFromMap(map: Map<*, *>?): String {
        if (map == null) return ""
        val keys = listOf("searchPrefix", "queryPrefix", "prefix", "searchTerm", "term", "operator")
        for (key in keys) {
            val value = (map[key] as? String)?.trim()
            if (!value.isNullOrEmpty()) {
                return if (value.endsWith(":")) value else "$value:"
            }
        }
        return ""
    }

    private fun findInUiConfigTree(node: Any?, depth: Int): SmartSearchExtensionInfo? {
        if (node == null || depth > 10) return null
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
                    node["folder"] as? String,
                    node["folderName"] as? String,
                    node["packageName"] as? String,
                    node["id"] as? String,
                    node["name"] as? String,
                    node["pageId"] as? String,
                    node["actionId"] as? String,
                    node["buttonId"] as? String,
                    node["label"] as? String,
                    node["title"] as? String,
                    node["tagName"] as? String,
                    node["tag"] as? String,
                    node["element"] as? String,
                    node["component"] as? String,
                    node["script"] as? String,
                    node["scriptUrl"] as? String,
                    node["module"] as? String,
                    node["src"] as? String,
                    node["file"] as? String,
                    node["path"] as? String,
                    node["url"] as? String,
                    node["route"] as? String,
                    node["api"] as? String,
                    node["endpoint"] as? String,
                    node["searchEndpoint"] as? String
                )
                val matchingId = idCandidates.firstOrNull { isSmartSearchIdentifier(it) }
                if (matchingId != null) {
                    val enabled = extractEnabledFlag(node)
                    val explicitExtId = listOf(
                        node["extensionId"] as? String,
                        node["extension"] as? String,
                        node["folder"] as? String,
                        node["folderName"] as? String,
                        node["packageName"] as? String,
                        node["id"] as? String,
                        node["script"] as? String,
                        node["scriptUrl"] as? String,
                        node["module"] as? String,
                        node["src"] as? String,
                        node["url"] as? String,
                        node["path"] as? String,
                        matchingId
                    ).firstNotNullOfOrNull { candidate ->
                        normalizeExtensionId(candidate).takeIf { it.isNotBlank() }
                    } ?: "pigallery2-smart-search-extension"
                    return SmartSearchExtensionInfo(
                        installed = enabled,
                        extensionId = explicitExtId,
                        searchEndpoint = extractEndpointFromMap(node),
                        canUse = enabled,
                        minRole = extractMinRoleFromMap(node),
                        scriptUrl = extractScriptUrlFromMap(node),
                        queryPrefix = extractQueryPrefixFromMap(node)
                    )
                }

                for ((k, v) in node) {
                    val keyStr = k?.toString() ?: continue
                    if (isSmartSearchIdentifier(keyStr)) {
                        val vMap = v as? Map<*, *>
                        val enabled = extractEnabledFlag(vMap, fallbackBoolean = v as? Boolean)
                        val cleanId = normalizeExtensionId(keyStr).ifBlank { keyStr }
                        return SmartSearchExtensionInfo(
                            installed = enabled,
                            extensionId = cleanId,
                            searchEndpoint = extractEndpointFromMap(vMap),
                            canUse = enabled,
                            minRole = extractMinRoleFromMap(vMap),
                            scriptUrl = extractScriptUrlFromMap(vMap),
                            queryPrefix = extractQueryPrefixFromMap(vMap)
                        )
                    }
                    val nested = findInUiConfigTree(v, depth + 1)
                    if (nested != null) return nested
                }
                null
            }
            is String -> {
                if (isSmartSearchIdentifier(node)) {
                    val cleanId = normalizeExtensionId(node).ifBlank { node.trim() }
                    SmartSearchExtensionInfo(
                        installed = true,
                        extensionId = cleanId,
                        canUse = true,
                        minRole = UserRoles.USER,
                        scriptUrl = if (node.endsWith(".js", ignoreCase = true) || node.endsWith(".mjs", ignoreCase = true)) node else ""
                    )
                } else {
                    null
                }
            }
            else -> null
        }
    }

    /**
     * Status/health/capabilities probe candidates covering both direct PiGallery2 4.0
     * `extension.RESTApi` mount paths (`/extension/smart-search/...`) and extension-ID
     * prefixed paths (`/extension/<extId>/...`).
     */
    fun buildStatusProbeCandidates(
        baseUrl: String,
        apiPrefix: String,
        discoveredExtensionId: String = ""
    ): List<Pair<String, String>> {
        val sanitizedBase = baseUrl.trimEnd('/')
        val cleanPrefix = apiPrefix.trimEnd('/')
        val result = LinkedHashSet<Pair<String, String>>()

        val extIds = buildList {
            if (discoveredExtensionId.isNotBlank()) {
                val normalized = normalizeExtensionId(discoveredExtensionId)
                if (normalized.isNotBlank()) add(normalized)
            }
            addAll(DEFAULT_EXTENSION_IDS)
        }.distinct()

        for (extId in extIds) {
            val encodedId = URLEncoder.encode(extId, "UTF-8").replace("+", "%20")
            val baseExt = "$sanitizedBase$cleanPrefix/extension/$encodedId"
            result.add(extId to "$baseExt/status")
            result.add(extId to "$baseExt/health")
            result.add(extId to "$baseExt/capabilities")
            result.add(extId to "$baseExt/info")
        }

        // Direct short routes used by extensions via extension.RESTApi
        result.add("smart-search" to "$sanitizedBase$cleanPrefix/extension/smart-search/status")
        result.add("semantic-search" to "$sanitizedBase$cleanPrefix/extension/semantic-search/status")
        return result.toList()
    }

    /**
     * Non-destructive search endpoint probes used as a final fallback when an extension does not
     * expose `/status` or `/health` and does not appear in `UIExtensionConfigs` or `/settings`
     * (for instance, when logged in as a non-Admin user where `/settings` returns HTTP 403).
     *
     * Returns `(extensionId, endpointUrl)` pairs.
     */
    fun buildSearchEndpointProbeCandidates(
        baseUrl: String,
        apiPrefix: String,
        discoveredExtensionId: String = ""
    ): List<Pair<String, String>> {
        val sanitizedBase = baseUrl.trimEnd('/')
        val cleanPrefix = apiPrefix.trimEnd('/')
        val result = LinkedHashSet<Pair<String, String>>()

        val extIds = buildList {
            if (discoveredExtensionId.isNotBlank()) {
                val normalized = normalizeExtensionId(discoveredExtensionId)
                if (normalized.isNotBlank()) add(normalized)
            }
            addAll(DEFAULT_EXTENSION_IDS)
        }.distinct()

        for (extId in extIds) {
            val encodedId = URLEncoder.encode(extId, "UTF-8").replace("+", "%20")
            val baseExt = "$sanitizedBase$cleanPrefix/extension/$encodedId"
            result.add(extId to "$baseExt/search")
            result.add(extId to baseExt)
        }
        result.add("smart-search" to "$sanitizedBase$cleanPrefix/extension/smart-search")
        result.add("semantic-search" to "$sanitizedBase$cleanPrefix/extension/semantic-search")
        result.add("semantic-search" to "$sanitizedBase$cleanPrefix/extension/semantic-search/search")
        return result.toList()
    }

    private fun resolveEndpointUrl(
        sanitizedBase: String,
        cleanPrefix: String,
        rawEndpoint: String
    ): String {
        val trimmed = rawEndpoint.trim()
        return when {
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed.trimEnd('/')
            trimmed.startsWith(cleanPrefix) -> "$sanitizedBase${trimmed.trimEnd('/')}"
            trimmed.startsWith("/") -> "$sanitizedBase$cleanPrefix${trimmed.trimEnd('/')}"
            else -> "$sanitizedBase$cleanPrefix/${trimmed.trimEnd('/')}"
        }
    }

    private fun appendEndpointCandidates(
        target: LinkedHashSet<Pair<String, String>>,
        resolvedUrl: String,
        encodedQuery: String
    ) {
        if (resolvedUrl.isBlank()) return
        if (resolvedUrl.contains("{query}") || resolvedUrl.contains(":query")) {
            val expanded = resolvedUrl
                .replace("{query}", encodedQuery)
                .replace(":query", encodedQuery)
            target.add("GET" to expanded)
            return
        }
        val baseWithoutQuery = resolvedUrl.substringBefore('?')
        val queryJoiner = if ('?' in resolvedUrl) {
            if (resolvedUrl.endsWith("?") || resolvedUrl.endsWith("&")) "" else "&"
        } else {
            "?"
        }
        target.add("GET" to "$resolvedUrl${queryJoiner}q=$encodedQuery&query=$encodedQuery&text=$encodedQuery")
        target.add("GET" to "$baseWithoutQuery/$encodedQuery")
        target.add("POST" to baseWithoutQuery)
    }

    /**
     * Builds ordered `(HTTP method, URL)` candidates for executing a Smart Search query.
     */
    fun buildSearchCandidates(
        baseUrl: String,
        apiPrefix: String,
        discoveredExtensionId: String,
        customEndpoint: String,
        query: String,
        extraDiscoveredEndpoints: List<String> = emptyList()
    ): List<Pair<String, String>> {
        val sanitizedBase = baseUrl.trimEnd('/')
        val cleanPrefix = apiPrefix.trimEnd('/')
        val encodedQuery = URLEncoder.encode(query, "UTF-8").replace("+", "%20")
        val result = LinkedHashSet<Pair<String, String>>()

        val trimmedCustom = customEndpoint.trim()
        if (trimmedCustom.isNotEmpty()) {
            val resolvedUrl = resolveEndpointUrl(sanitizedBase, cleanPrefix, trimmedCustom)
            appendEndpointCandidates(result, resolvedUrl, encodedQuery)
        }

        for (extra in extraDiscoveredEndpoints) {
            val trimmed = extra.trim()
            if (trimmed.isNotEmpty()) {
                val resolvedUrl = resolveEndpointUrl(sanitizedBase, cleanPrefix, trimmed)
                appendEndpointCandidates(result, resolvedUrl, encodedQuery)
            }
        }

        val extIds = buildList {
            if (discoveredExtensionId.isNotBlank()) {
                val normalized = normalizeExtensionId(discoveredExtensionId)
                if (normalized.isNotBlank()) add(normalized)
            }
            addAll(DEFAULT_EXTENSION_IDS)
        }.distinct()

        for (extId in extIds) {
            val encodedId = URLEncoder.encode(extId, "UTF-8").replace("+", "%20")
            val baseExt = "$sanitizedBase$cleanPrefix/extension/$encodedId"
            result.add("GET" to "$baseExt/search?q=$encodedQuery&query=$encodedQuery")
            result.add("GET" to "$baseExt/search/$encodedQuery")
            result.add("POST" to "$baseExt/search")
            result.add("GET" to "$baseExt?q=$encodedQuery&query=$encodedQuery")
            result.add("GET" to "$baseExt/$encodedQuery")
            result.add("POST" to baseExt)
            result.add("GET" to "$baseExt/query?q=$encodedQuery&query=$encodedQuery")
            result.add("GET" to "$baseExt/query/$encodedQuery")
            result.add("POST" to "$baseExt/query")
        }

        // Unscoped extension routes (when extension.RESTApi mounts directly under /extension/<route>)
        for (shortRoute in UNSCOPED_EXTENSION_ROUTES) {
            val directBase = "$sanitizedBase$cleanPrefix/extension/$shortRoute"
            result.add("GET" to "$directBase?q=$encodedQuery&query=$encodedQuery")
            result.add("GET" to "$directBase/$encodedQuery")
            result.add("POST" to directBase)
            if (shortRoute != "search") {
                result.add("GET" to "$directBase/search?q=$encodedQuery&query=$encodedQuery")
                result.add("GET" to "$directBase/search/$encodedQuery")
                result.add("POST" to "$directBase/search")
            }
        }

        return result.toList()
    }
}
