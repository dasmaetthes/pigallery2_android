@file:Suppress("UNCHECKED_CAST")
package com.example.data

import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.CacheControl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * REST client for the PiGallery2XMPEditor extension (/xmp endpoints).
 * Reuses the app's configured OkHttpClient (SSL settings, connection pool) and session cookies/CSRF token.
 */
class XmpEditorApi(
    private val prefs: PreferencesManager,
    private val clientProvider: () -> OkHttpClient,
    private val ensureCsrf: ((serverUrl: String, cookies: String, apiPrefix: String) -> Unit)? = null
) {
    private val moshi = Moshi.Builder()
        .add(KotlinJsonAdapterFactory())
        .build()
    private val mapType = Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(mapType)
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private fun isHtmlResponse(body: String): Boolean {
        val trimmed = body.trimStart()
        return trimmed.startsWith("<!DOCTYPE", ignoreCase = true) ||
            trimmed.startsWith("<html", ignoreCase = true)
    }

    private fun extractErrorMessage(bodyString: String): String? {
        if (bodyString.isBlank() || isHtmlResponse(bodyString)) return null
        val parsed = try {
            mapAdapter.fromJson(bodyString)
        } catch (_: Exception) {
            null
        } ?: return null
        val err = parsed["error"]
        return when (err) {
            is Map<*, *> -> err["message"]?.toString()?.takeIf { it.isNotBlank() }
                ?: err["details"]?.toString()?.takeIf { it.isNotBlank() }
            is String -> err.takeIf { it.isNotBlank() }
            else -> parsed["message"]?.toString()?.takeIf { it.isNotBlank() }
        }
    }

    private fun unwrapResultMap(bodyString: String): Map<*, *> {
        if (bodyString.isBlank()) throw IOException("Server returned empty response.")
        if (isHtmlResponse(bodyString)) {
            throw IOException("Server returned HTML instead of JSON. Check your session or extension route.")
        }
        val parsed = try {
            mapAdapter.fromJson(bodyString)
        } catch (e: Exception) {
            throw IOException("Failed to parse JSON response: ${e.message}")
        } ?: throw IOException("Server returned invalid JSON.")

        val errorObj = parsed["error"]
        val hasError = when (errorObj) {
            null -> false
            is Boolean -> errorObj
            is String -> errorObj.isNotBlank()
            else -> true
        }
        if (hasError) {
            val msg = when (errorObj) {
                is Map<*, *> -> errorObj["message"]?.toString()?.takeIf { it.isNotBlank() }
                    ?: errorObj["details"]?.toString()?.takeIf { it.isNotBlank() }
                    ?: errorObj.toString()
                else -> errorObj.toString()
            }
            throw IOException(msg)
        }
        return (parsed["result"] as? Map<*, *>) ?: parsed
    }

    private fun resolveBasePath(apiPrefix: String): String {
        val saved = prefs.xmpEditorBasePath.trimEnd('/')
        if (saved.isNotEmpty()) return saved
        return "${apiPrefix.trimEnd('/')}/extension"
    }

    @Volatile
    private var cachedHeavyClientBase: OkHttpClient? = null
    @Volatile
    private var cachedHeavyClient: OkHttpClient? = null

    private val heavyDispatcher by lazy {
        okhttp3.Dispatcher().apply {
            maxRequests = 4
            maxRequestsPerHost = 2
        }
    }
    private val heavyConnectionPool by lazy {
        okhttp3.ConnectionPool(2, 2, TimeUnit.MINUTES)
    }

    internal fun httpClientFor(isHeavy: Boolean): OkHttpClient {
        val base = clientProvider()
        if (!isHeavy) return base
        val cached = cachedHeavyClient
        if (cached != null && cachedHeavyClientBase === base) {
            return cached
        }
        return synchronized(this) {
            val again = cachedHeavyClient
            if (again != null && cachedHeavyClientBase === base) {
                again
            } else {
                base.newBuilder()
                    .dispatcher(heavyDispatcher)
                    .connectionPool(heavyConnectionPool)
                    .readTimeout(120, TimeUnit.SECONDS)
                    .writeTimeout(90, TimeUnit.SECONDS)
                    .build()
                    .also {
                        cachedHeavyClientBase = base
                        cachedHeavyClient = it
                    }
            }
        }
    }

    private fun captureResponseSessionHeaders(activeCookies: String, response: okhttp3.Response) {
        val setCookies = response.headers("Set-Cookie")
        if (setCookies.isNotEmpty()) {
            val merged = PiGalleryApi.mergeSetCookieHeaders(activeCookies, setCookies)
            if (merged.isNotBlank() && merged != prefs.cookies) {
                prefs.cookies = merged
            }
        }
        val rotatedCsrf = response.header("CSRF-Token")?.takeIf { it.isNotBlank() }
            ?: response.header("X-CSRF-Token")?.takeIf { it.isNotBlank() }
        if (rotatedCsrf != null) {
            prefs.csrfToken = rotatedCsrf
        }
    }

    private fun buildRequest(
        url: String,
        cookies: String,
        method: String = "GET",
        jsonBody: Map<String, Any?>? = null,
        includeCsrf: Boolean = false
    ): Request {
        val builder = Request.Builder()
            .url(url)
            .cacheControl(CacheControl.FORCE_NETWORK)
            .header("Accept", "application/json")
        if (cookies.isNotEmpty()) {
            builder.addHeader("Cookie", cookies)
        }
        if (includeCsrf && prefs.csrfToken.isNotBlank()) {
            builder.addHeader("CSRF-Token", prefs.csrfToken)
        }
        if (method == "POST") {
            val payload = if (jsonBody != null) mapAdapter.toJson(jsonBody) else "{}"
            builder.post(payload.toRequestBody(jsonMediaType))
        } else {
            builder.get()
        }
        return builder.build()
    }

    private fun executeJson(
        url: String,
        cookies: String,
        method: String = "GET",
        jsonBody: Map<String, Any?>? = null,
        serverUrl: String = "",
        apiPrefix: String = "",
        isHeavy: Boolean = method != "GET"
    ): Map<*, *> {
        val isWrite = method != "GET"
        if (isWrite && prefs.csrfToken.isBlank() && serverUrl.isNotBlank()) {
            try {
                ensureCsrf?.invoke(serverUrl, prefs.cookies.ifBlank { cookies }, apiPrefix)
            } catch (auth: UnauthorizedSessionException) {
                throw auth
            } catch (_: Exception) {
                // Best effort CSRF refresh
            }
        }
        val activeClient = httpClientFor(isHeavy)
        var attempt = 0
        while (true) {
            val activeCookies = prefs.cookies.ifBlank { cookies }
            val request = buildRequest(
                url = url,
                cookies = activeCookies,
                method = method,
                jsonBody = jsonBody,
                includeCsrf = isWrite
            )
            activeClient.newCall(request).execute().use { response ->
                captureResponseSessionHeaders(activeCookies, response)

                val bodyString = response.body?.string().orEmpty()
                if (response.code == 401) {
                    throw UnauthorizedSessionException(
                        extractErrorMessage(bodyString) ?: "Unauthorized. Session might have expired."
                    )
                }
                if (response.code == 403) {
                    // On writes, a 403 is frequently caused by a stale/rotated CSRF token.
                    // Refresh CSRF + session cookies once and retry automatically.
                    if (isWrite && attempt == 0 && serverUrl.isNotBlank() && ensureCsrf != null) {
                        attempt++
                        val prevCsrf = prefs.csrfToken
                        val prevCookies = prefs.cookies
                        try {
                            ensureCsrf.invoke(serverUrl, prefs.cookies.ifBlank { cookies }, apiPrefix)
                        } catch (auth: UnauthorizedSessionException) {
                            throw auth
                        } catch (_: Exception) {
                            // Fall through to retry or error
                        }
                        if (prefs.csrfToken.isNotBlank() &&
                            (prefs.csrfToken != prevCsrf || prefs.cookies != prevCookies || prevCsrf.isBlank())
                        ) {
                            return@use
                        }
                    }
                    throw IOException(
                        extractErrorMessage(bodyString) ?: "Insufficient permissions for PiGallery2XMPEditor."
                    )
                }
                if (!response.isSuccessful) {
                    throw IOException(
                        extractErrorMessage(bodyString) ?: "Server returned HTTP ${response.code}"
                    )
                }
                return unwrapResultMap(bodyString)
            }
        }
    }

    /**
     * Detects whether PiGallery2XMPEditor is installed on the server and checks the logged-in user's
     * permission (`canEdit` / `minEditRole` / `userRole`) via `GET <base>/xmp/capabilities`.
     * Fail-closed: marks unavailable or non-editable when missing or unauthorized.
     */
    fun detectCapabilities(
        serverUrl: String,
        cookies: String,
        apiPrefix: String
    ): XmpCapabilities {
        val sanitizedUrl = PiGalleryApi.ensureHttpUrl(serverUrl).trimEnd('/')
        if (sanitizedUrl.isEmpty()) {
            return XmpCapabilities(installed = false)
        }

        fun probeBasePath(basePath: String): XmpCapabilities? {
            val url = "$sanitizedUrl$basePath/xmp/capabilities"
            val activeCookies = prefs.cookies.ifBlank { cookies }
            try {
                clientProvider().newCall(buildRequest(url, activeCookies)).execute().use { response ->
                    captureResponseSessionHeaders(activeCookies, response)
                    if (response.code == 401) {
                        throw UnauthorizedSessionException("Unauthorized. Session might have expired.")
                    }
                    if (response.code == 403) {
                        // Endpoint exists, but current user lacks even minimal role
                        val denied = XmpCapabilities(
                            installed = true,
                            name = "PiGallery2XMPEditor",
                            canEdit = false,
                            minEditRole = UserRoles.ADMIN,
                            userRole = prefs.userRole,
                            basePath = basePath
                        )
                        persistCapabilities(denied)
                        return denied
                    }
                    if (response.isSuccessful) {
                        val body = response.body?.string().orEmpty()
                        if (body.isNotBlank() && !isHtmlResponse(body)) {
                            val parsed = try { mapAdapter.fromJson(body) } catch (_: Exception) { null }
                            if (parsed != null && parsed["error"] == null) {
                                val resultMap = (parsed["result"] as? Map<*, *>) ?: parsed
                                val caps = XmpEditorHelper.parseCapabilitiesMap(resultMap, basePath)
                                if (caps != null) {
                                    persistCapabilities(caps)
                                    return caps
                                }
                            }
                        }
                    }
                }
            } catch (auth: UnauthorizedSessionException) {
                throw auth
            } catch (_: Exception) {
                // Try next probe candidate
            }
            return null
        }

        // Fast-path: probe saved basePath and standard /extension/xmp/capabilities first
        // to avoid an extra /extension/ui-config round-trip on standard installations.
        val tried = linkedSetOf<String>()
        val fastCandidates = buildList {
            prefs.xmpEditorBasePath.trimEnd('/').takeIf { it.isNotEmpty() }?.let { add(it) }
            addAll(XmpEditorHelper.buildCapabilitiesProbePaths(apiPrefix))
        }
        for (basePath in fastCandidates) {
            if (tried.add(basePath)) {
                probeBasePath(basePath)?.let { return it }
            }
        }

        // Fallback discovery from /extension/ui-config in case the extension folder id differs
        var discoveredId = ""
        try {
            val activeCookies = prefs.cookies.ifBlank { cookies }
            val req = buildRequest("$sanitizedUrl${apiPrefix.trimEnd('/')}/extension/ui-config", activeCookies)
            clientProvider().newCall(req).execute().use { resp ->
                captureResponseSessionHeaders(activeCookies, resp)
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    if (body.isNotBlank() && !isHtmlResponse(body)) {
                        val parsed = try { mapAdapter.fromJson(body) } catch (_: Exception) { null }
                        val candidate = parsed?.get("result") ?: parsed
                        discoveredId = XmpEditorHelper.discoverXmpExtensionIdFromConfig(candidate).orEmpty()
                    }
                }
            }
        } catch (_: Exception) {
            // Non-fatal
        }

        if (discoveredId.isNotEmpty()) {
            for (basePath in XmpEditorHelper.buildCapabilitiesProbePaths(apiPrefix, discoveredId)) {
                if (tried.add(basePath)) {
                    probeBasePath(basePath)?.let { return it }
                }
            }
        }

        val notInstalled = XmpCapabilities(installed = false, canEdit = false)
        persistCapabilities(notInstalled)
        return notInstalled
    }

    private fun persistCapabilities(caps: XmpCapabilities) {
        prefs.xmpEditorExtensionChecked = true
        prefs.xmpEditorExtensionInstalled = caps.installed
        prefs.xmpEditorCanEdit = caps.installed && caps.canEdit
        prefs.xmpEditorMinEditRole = caps.minEditRole
        prefs.xmpEditorFaceRecognitionEnabled = caps.installed && caps.faceRecognitionEnabled
        prefs.xmpEditorAutoTagEnabled = caps.installed && caps.autoTagEnabled
        prefs.xmpEditorReverseGeocodingEnabled = caps.installed && caps.reverseGeocodingEnabled
        prefs.xmpEditorBasePath = caps.basePath
        prefs.xmpEditorMaxBatchSize = caps.maxBatchSize
        prefs.xmpEditorDelimiter = caps.delimiter
        if (caps.userRole > 0) {
            prefs.userRole = caps.userRole
        }
    }

    fun buildPreviewUrl(
        serverUrl: String,
        relativePath: String,
        apiPrefix: String,
        minSize: Int? = null
    ): String {
        val sanitizedUrl = PiGalleryApi.ensureHttpUrl(serverUrl).trimEnd('/')
        if (sanitizedUrl.isEmpty()) return ""
        val encoded = XmpEditorHelper.encodeMediaPathSegments(relativePath)
        if (encoded.isEmpty()) return ""
        val base = resolveBasePath(apiPrefix)
        val suffix = if (minSize != null && minSize > 0) "?minSize=$minSize" else ""
        return "$sanitizedUrl$base/xmp/preview/$encoded$suffix"
    }

    fun getPhotoMetadata(
        serverUrl: String,
        relativePath: String,
        cookies: String,
        apiPrefix: String
    ): XmpPhotoMetadata {
        val sanitizedUrl = PiGalleryApi.ensureHttpUrl(serverUrl).trimEnd('/')
        val encoded = XmpEditorHelper.encodeMediaPathSegments(relativePath)
        if (encoded.isEmpty()) throw IOException("Invalid media path.")
        val url = "$sanitizedUrl${resolveBasePath(apiPrefix)}/xmp/photo/$encoded"
        val map = executeJson(url = url, cookies = cookies)
        return XmpEditorHelper.parsePhotoMetadata(relativePath, map)
    }

    fun savePhotoMetadata(
        serverUrl: String,
        relativePath: String,
        cookies: String,
        apiPrefix: String,
        tags: List<String>,
        newlyAdded: List<String>,
        rating: Int,
        faces: List<XmpFaceRegion>? = null,
        dismissFaceIds: List<String>? = null,
        title: String? = null,
        description: String? = null,
        label: String? = null
    ): XmpSaveResult {
        val sanitizedUrl = PiGalleryApi.ensureHttpUrl(serverUrl).trimEnd('/')
        val encoded = XmpEditorHelper.encodeMediaPathSegments(relativePath)
        if (encoded.isEmpty()) throw IOException("Invalid media path.")
        val url = "$sanitizedUrl${resolveBasePath(apiPrefix)}/xmp/photo/$encoded"
        val payload = LinkedHashMap<String, Any?>()
        payload["tags"] = tags
        payload["newlyAdded"] = newlyAdded
        payload["rating"] = rating.coerceIn(0, 5)
        if (title != null) {
            payload["title"] = XmpEditorHelper.sanitizeTitle(title)
        }
        if (description != null) {
            payload["description"] = XmpEditorHelper.sanitizeDescription(description)
        }
        if (label != null) {
            payload["label"] = XmpEditorHelper.normalizeColorLabel(label).orEmpty()
        }
        if (faces != null) {
            payload["faces"] = faces.map { f ->
                LinkedHashMap<String, Any?>().apply {
                    put("name", f.name)
                    put("x", f.x)
                    put("y", f.y)
                    put("w", f.w)
                    put("h", f.h)
                    put("type", f.type)
                    if (!f.id.isNullOrBlank()) {
                        put("id", f.id)
                    }
                }
            }
        }
        if (!dismissFaceIds.isNullOrEmpty()) {
            payload["dismissFaceIds"] = dismissFaceIds
        }

        val map = executeJson(
            url = url,
            cookies = cookies,
            method = "POST",
            jsonBody = payload,
            serverUrl = sanitizedUrl,
            apiPrefix = apiPrefix
        )
        val saved = (map["saved"] as? Boolean) ?: true
        val serverErr = map["error"]?.toString()?.takeIf { it.isNotBlank() }
        if (!saved) {
            throw IOException(serverErr ?: "Server reported metadata changes were not saved.")
        }
        val savedTags = (map["tags"] as? List<*>)?.mapNotNull { it?.toString() } ?: tags
        val savedRating = ((map["rating"] as? Number)?.toInt() ?: rating).coerceIn(0, 5)
        val savedTitle = if (map.containsKey("title")) {
            map["title"]?.toString()?.let { XmpEditorHelper.sanitizeTitle(it) }.orEmpty()
        } else {
            title?.let { XmpEditorHelper.sanitizeTitle(it) }
        }
        val savedDescription = if (map.containsKey("description")) {
            map["description"]?.toString()?.let { XmpEditorHelper.sanitizeDescription(it) }.orEmpty()
        } else {
            description?.let { XmpEditorHelper.sanitizeDescription(it) }
        }
        val savedLabel = if (map.containsKey("label")) {
            XmpEditorHelper.normalizeColorLabel(map["label"]).orEmpty()
        } else {
            label?.let { XmpEditorHelper.normalizeColorLabel(it).orEmpty() }
        }
        val savedFaces = (map["faces"] as? Map<*, *>)?.let { XmpEditorHelper.parsePhotoFaces(it) }
        return XmpSaveResult(
            saved = true,
            dbSynced = (map["dbSynced"] as? Boolean) ?: false,
            tags = savedTags,
            rating = savedRating,
            title = savedTitle,
            description = savedDescription,
            label = savedLabel,
            faces = savedFaces,
            reloadGalleryAfterSave = (map["reloadGalleryAfterSave"] as? Boolean) ?: false,
            error = serverErr
        )
    }

    fun getLocationTags(
        serverUrl: String,
        relativePath: String,
        cookies: String,
        apiPrefix: String,
        locale: String = "en"
    ): XmpLocationTagsResponse {
        val sanitizedUrl = PiGalleryApi.ensureHttpUrl(serverUrl).trimEnd('/')
        val encoded = XmpEditorHelper.encodeMediaPathSegments(relativePath)
        if (encoded.isEmpty()) throw IOException("Invalid media path.")
        val safeLocale = URLEncoder.encode(locale.ifBlank { "en" }, "UTF-8")
        val url = "$sanitizedUrl${resolveBasePath(apiPrefix)}/xmp/location-tags/$encoded?locale=$safeLocale"
        val map = executeJson(url = url, cookies = cookies, isHeavy = false)
        return XmpEditorHelper.parseLocationTagsResponse(map)
    }

    fun getContentTags(
        serverUrl: String,
        relativePath: String,
        cookies: String,
        apiPrefix: String,
        locale: String = "en",
        clientId: String? = null,
        reqSeq: Int? = null
    ): XmpContentTagsResponse {
        val sanitizedUrl = PiGalleryApi.ensureHttpUrl(serverUrl).trimEnd('/')
        val encoded = XmpEditorHelper.encodeMediaPathSegments(relativePath)
        if (encoded.isEmpty()) throw IOException("Invalid media path.")
        val params = ArrayList<String>(3)
        params.add("locale=${URLEncoder.encode(locale.ifBlank { "en" }, "UTF-8")}")
        if (!clientId.isNullOrBlank()) {
            params.add("clientId=${URLEncoder.encode(clientId, "UTF-8")}")
        }
        if (reqSeq != null && reqSeq > 0) {
            params.add("reqSeq=$reqSeq")
        }
        val url = "$sanitizedUrl${resolveBasePath(apiPrefix)}/xmp/content-tags/$encoded?${params.joinToString("&")}"
        val map = executeJson(url = url, cookies = cookies, isHeavy = true)
        return XmpEditorHelper.parseContentTagsResponse(map)
    }

    fun rescanPhotoFaces(
        serverUrl: String,
        relativePath: String,
        cookies: String,
        apiPrefix: String,
        regions: List<XmpFaceRegion>
    ): XmpPhotoFaces {
        val sanitizedUrl = PiGalleryApi.ensureHttpUrl(serverUrl).trimEnd('/')
        val encoded = XmpEditorHelper.encodeMediaPathSegments(relativePath)
        if (encoded.isEmpty()) throw IOException("Invalid media path.")
        val url = "$sanitizedUrl${resolveBasePath(apiPrefix)}/xmp/faces-rescan/$encoded"
        val payload = mapOf(
            "regions" to regions.map { f ->
                LinkedHashMap<String, Any?>().apply {
                    put("name", f.name)
                    put("x", f.x)
                    put("y", f.y)
                    put("w", f.w)
                    put("h", f.h)
                    put("type", f.type)
                    if (!f.id.isNullOrBlank()) {
                        put("id", f.id)
                    }
                }
            }
        )
        val map = executeJson(
            url = url,
            cookies = cookies,
            method = "POST",
            jsonBody = payload,
            serverUrl = sanitizedUrl,
            apiPrefix = apiPrefix,
            isHeavy = true
        )
        return XmpEditorHelper.parsePhotoFaces(map)
    }

    fun getTaxonomy(
        serverUrl: String,
        cookies: String,
        apiPrefix: String,
        query: String = "",
        limit: Int = 500
    ): XmpTaxonomy {
        val sanitizedUrl = PiGalleryApi.ensureHttpUrl(serverUrl).trimEnd('/')
        val params = ArrayList<String>()
        if (query.isNotBlank()) {
            params.add("q=${URLEncoder.encode(query.trim(), "UTF-8")}")
        }
        if (limit > 0) {
            params.add("limit=$limit")
        }
        val querySuffix = if (params.isNotEmpty()) "?${params.joinToString("&")}" else ""
        val url = "$sanitizedUrl${resolveBasePath(apiPrefix)}/xmp/taxonomy$querySuffix"
        val map = executeJson(url = url, cookies = cookies)
        return XmpEditorHelper.parseTaxonomy(map)
    }

    fun getPeople(
        serverUrl: String,
        cookies: String,
        apiPrefix: String,
        query: String = "",
        limit: Int = 300
    ): List<XmpKnownPerson> {
        val sanitizedUrl = PiGalleryApi.ensureHttpUrl(serverUrl).trimEnd('/')
        val params = ArrayList<String>()
        if (query.isNotBlank()) {
            params.add("q=${URLEncoder.encode(query.trim(), "UTF-8")}")
        }
        if (limit > 0) {
            params.add("limit=$limit")
        }
        val querySuffix = if (params.isNotEmpty()) "?${params.joinToString("&")}" else ""
        val url = "$sanitizedUrl${resolveBasePath(apiPrefix)}/xmp/people$querySuffix"
        val map = executeJson(url = url, cookies = cookies)
        return XmpEditorHelper.parseKnownPeople(map["people"])
    }

    fun batchUpdateMetadata(
        serverUrl: String,
        cookies: String,
        apiPrefix: String,
        items: List<String>,
        addTags: List<String>,
        removeTags: List<String>,
        newlyAdded: List<String>,
        rating: Int? = null,
        title: String? = null,
        description: String? = null,
        label: String? = null
    ): XmpBatchResult {
        val sanitizedUrl = PiGalleryApi.ensureHttpUrl(serverUrl).trimEnd('/')
        val url = "$sanitizedUrl${resolveBasePath(apiPrefix)}/xmp/batch"
        val cleanItems = items.map { PiGalleryApi.cleanServerPath(it) }.filter { it.isNotEmpty() }.distinct()
        if (cleanItems.isEmpty()) return XmpBatchResult(saved = 0, failed = 0)

        val chunkSize = prefs.xmpEditorMaxBatchSize.coerceIn(1, 500)
        var totalSaved = 0
        var totalFailed = 0
        val allResults = ArrayList<XmpBatchItemResult>()

        val chunks = cleanItems.chunked(chunkSize)
        chunks.forEachIndexed { chunkIdx, chunk ->
            val payload = LinkedHashMap<String, Any?>()
            payload["items"] = chunk
            if (addTags.isNotEmpty()) payload["addTags"] = addTags
            if (removeTags.isNotEmpty()) payload["removeTags"] = removeTags
            if (newlyAdded.isNotEmpty()) payload["newlyAdded"] = newlyAdded
            if (rating != null) payload["rating"] = rating.coerceIn(0, 5)
            if (title != null) payload["title"] = XmpEditorHelper.sanitizeTitle(title)
            if (description != null) payload["description"] = XmpEditorHelper.sanitizeDescription(description)
            if (label != null) payload["label"] = XmpEditorHelper.normalizeColorLabel(label).orEmpty()

            val map = try {
                executeJson(
                    url = url,
                    cookies = cookies,
                    method = "POST",
                    jsonBody = payload,
                    serverUrl = sanitizedUrl,
                    apiPrefix = apiPrefix
                )
            } catch (auth: UnauthorizedSessionException) {
                throw auth
            } catch (e: IOException) {
                if (chunkIdx == 0 || totalSaved == 0) throw e
                val errMsg = e.localizedMessage ?: e.message ?: "Batch chunk failed"
                totalFailed += chunk.size
                chunk.forEach { itemPath ->
                    allResults.add(XmpBatchItemResult(item = itemPath, saved = false, error = errMsg))
                }
                return@forEachIndexed
            }
            totalSaved += (map["saved"] as? Number)?.toInt() ?: 0
            totalFailed += (map["failed"] as? Number)?.toInt() ?: 0
            val resultsList = map["results"] as? List<*>
            resultsList?.forEach { entry ->
                val rm = entry as? Map<*, *> ?: return@forEach
                allResults.add(
                    XmpBatchItemResult(
                        item = (rm["path"] ?: rm["item"])?.toString().orEmpty(),
                        saved = (rm["saved"] as? Boolean) ?: false,
                        error = rm["error"]?.toString()?.takeIf { it.isNotBlank() },
                        tags = (rm["tags"] as? List<*>)?.mapNotNull { it?.toString() },
                        rating = (rm["rating"] as? Number)?.toInt(),
                        title = if (rm.containsKey("title")) {
                            rm["title"]?.toString()?.let { XmpEditorHelper.sanitizeTitle(it) }.orEmpty()
                        } else null,
                        description = if (rm.containsKey("description")) {
                            rm["description"]?.toString()?.let { XmpEditorHelper.sanitizeDescription(it) }.orEmpty()
                        } else null,
                        label = if (rm.containsKey("label")) {
                            XmpEditorHelper.normalizeColorLabel(rm["label"]).orEmpty()
                        } else null
                    )
                )
            }
        }
        return XmpBatchResult(saved = totalSaved, failed = totalFailed, results = allResults)
    }

    fun getFaceReviewOverview(
        serverUrl: String,
        cookies: String,
        apiPrefix: String,
        limit: Int = 500,
        fresh: Boolean = false
    ): XmpFaceReviewOverview {
        val sanitizedUrl = PiGalleryApi.ensureHttpUrl(serverUrl).trimEnd('/')
        val freshParam = if (fresh) "&fresh=1" else ""
        val url = "$sanitizedUrl${resolveBasePath(apiPrefix)}/xmp/faces-review?limit=$limit$freshParam"
        val map = executeJson(url = url, cookies = cookies, isHeavy = true)
        return XmpEditorHelper.parseFaceReviewOverview(map)
    }

    fun decideFaceReviews(
        serverUrl: String,
        cookies: String,
        apiPrefix: String,
        decisions: List<XmpFaceDecision>
    ): XmpFaceDecisionResult {
        if (decisions.isEmpty()) return XmpFaceDecisionResult()
        val sanitizedUrl = PiGalleryApi.ensureHttpUrl(serverUrl).trimEnd('/')
        val url = "$sanitizedUrl${resolveBasePath(apiPrefix)}/xmp/faces-review/decide"
        var confirmed = 0
        var dismissed = 0
        var failed = 0
        var firstError: String? = null
        val succeededIds = LinkedHashSet<String>()
        val failedIds = LinkedHashSet<String>()
        val chunks = decisions.chunked(100)
        chunks.forEachIndexed { chunkIdx, chunk ->
            val payload = mapOf(
                "decisions" to chunk.map { d ->
                    val m = LinkedHashMap<String, Any?>()
                    m["id"] = d.id
                    m["relativePath"] = PiGalleryApi.cleanServerPath(d.relativePath).ifEmpty { d.relativePath }
                    m["action"] = d.action
                    if (!d.name.isNullOrBlank()) m["name"] = d.name.trim()
                    m
                }
            )
            val map = try {
                executeJson(
                    url = url,
                    cookies = cookies,
                    method = "POST",
                    jsonBody = payload,
                    serverUrl = sanitizedUrl,
                    apiPrefix = apiPrefix,
                    isHeavy = true
                )
            } catch (auth: UnauthorizedSessionException) {
                throw auth
            } catch (e: IOException) {
                if (chunkIdx == 0 || (confirmed == 0 && dismissed == 0)) throw e
                failed += chunk.size
                chunk.forEach { failedIds.add(it.id) }
                if (firstError == null) {
                    firstError = e.localizedMessage ?: e.message ?: "Decision chunk failed"
                }
                return@forEachIndexed
            }
            confirmed += (map["confirmed"] as? Number)?.toInt() ?: 0
            dismissed += (map["dismissed"] as? Number)?.toInt() ?: 0
            failed += (map["failed"] as? Number)?.toInt() ?: 0
            val resultsList = map["results"] as? List<*>
            resultsList?.forEach { entry ->
                val rm = entry as? Map<*, *> ?: return@forEach
                val rawSucceeded = rm["succeededIds"] as? List<*>
                val rawFailed = rm["failedIds"] as? List<*>
                if (rawSucceeded != null || rawFailed != null) {
                    rawSucceeded?.forEach { sid ->
                        sid?.toString()?.takeIf { it.isNotBlank() }?.let { succeededIds.add(it) }
                    }
                    rawFailed?.forEach { fid ->
                        fid?.toString()?.takeIf { it.isNotBlank() }?.let { failedIds.add(it) }
                    }
                } else {
                    val ok = rm["ok"] as? Boolean ?: false
                    val pathKey = PiGalleryApi.cleanServerPath(rm["relativePath"]?.toString().orEmpty())
                    if (pathKey.isNotEmpty()) {
                        chunk.filter {
                            PiGalleryApi.cleanServerPath(it.relativePath).equals(pathKey, ignoreCase = true)
                        }.forEach { d ->
                            if (ok) succeededIds.add(d.id) else failedIds.add(d.id)
                        }
                    }
                }
            }
            if (firstError == null) {
                firstError = map["error"]?.toString()?.takeIf { it.isNotBlank() }
                    ?: resultsList?.firstNotNullOfOrNull { entry ->
                        (entry as? Map<*, *>)?.get("error")?.toString()?.takeIf { it.isNotBlank() }
                    }
                    ?: (map["errors"] as? List<*>)?.firstNotNullOfOrNull { entry ->
                        when (entry) {
                            is String -> entry.takeIf { it.isNotBlank() }
                            is Map<*, *> -> entry["error"]?.toString()?.takeIf { it.isNotBlank() }
                                ?: entry["message"]?.toString()?.takeIf { it.isNotBlank() }
                            else -> null
                        }
                    }
            }
        }
        return XmpFaceDecisionResult(
            confirmed = confirmed,
            dismissed = dismissed,
            failed = failed,
            error = firstError,
            succeededIds = succeededIds.toList(),
            failedIds = failedIds.toList()
        )
    }

    fun restoreDismissedFaces(
        serverUrl: String,
        cookies: String,
        apiPrefix: String,
        mode: String = "matched"
    ): XmpRestoreDismissedResult {
        val sanitizedUrl = PiGalleryApi.ensureHttpUrl(serverUrl).trimEnd('/')
        val url = "$sanitizedUrl${resolveBasePath(apiPrefix)}/xmp/faces-review/restore-dismissed"
        val payload = mapOf("mode" to if (mode == "all") "all" else "matched")
        val map = executeJson(
            url = url,
            cookies = cookies,
            method = "POST",
            jsonBody = payload,
            serverUrl = sanitizedUrl,
            apiPrefix = apiPrefix
        )
        return XmpRestoreDismissedResult(
            mode = map["mode"]?.toString().orEmpty().ifBlank { mode },
            checked = (map["checked"] as? Number)?.toInt() ?: 0,
            restored = (map["restored"] as? Number)?.toInt() ?: 0,
            remainingDismissed = (map["remainingDismissed"] as? Number)?.toInt() ?: 0
        )
    }

    fun cleanupFaceReviewDb(
        serverUrl: String,
        cookies: String,
        apiPrefix: String
    ): XmpCleanupFaceDbResult {
        val sanitizedUrl = PiGalleryApi.ensureHttpUrl(serverUrl).trimEnd('/')
        val url = "$sanitizedUrl${resolveBasePath(apiPrefix)}/xmp/faces-review/cleanup"
        val map = executeJson(
            url = url,
            cookies = cookies,
            method = "POST",
            jsonBody = emptyMap(),
            serverUrl = sanitizedUrl,
            apiPrefix = apiPrefix
        )
        val statsMap = map["stats"] as? Map<*, *>
        return XmpCleanupFaceDbResult(
            checkedPaths = (map["checkedPaths"] as? Number)?.toInt() ?: 0,
            removedPaths = (map["removedPaths"] as? Number)?.toInt() ?: 0,
            removedFaces = (map["removedFaces"] as? Number)?.toInt() ?: 0,
            scannedPhotos = (statsMap?.get("scannedPhotos") as? Number)?.toInt() ?: 0,
            confirmedFaces = (statsMap?.get("confirmedFaces") as? Number)?.toInt() ?: 0,
            pendingFaces = (statsMap?.get("pendingFaces") as? Number)?.toInt() ?: 0,
            dismissedFaces = (statsMap?.get("dismissedFaces") as? Number)?.toInt() ?: 0
        )
    }

    fun resetFaceReviewWorker(
        serverUrl: String,
        cookies: String,
        apiPrefix: String
    ): Boolean {
        val sanitizedUrl = PiGalleryApi.ensureHttpUrl(serverUrl).trimEnd('/')
        val url = "$sanitizedUrl${resolveBasePath(apiPrefix)}/xmp/faces-review/reset-worker"
        executeJson(
            url = url,
            cookies = cookies,
            method = "POST",
            jsonBody = emptyMap(),
            serverUrl = sanitizedUrl,
            apiPrefix = apiPrefix
        )
        return true
    }
}
