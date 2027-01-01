package com.example

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.example.data.ApiMedia
import com.example.data.ApiMediaMetadata
import com.example.data.PiGalleryApi
import com.example.data.PreferencesManager
import com.example.data.XmpContentTagSuggestion
import com.example.data.XmpEditorHelper
import com.example.ui.BatchXmpMetadataEditorDialog
import com.example.ui.GalleryViewModel
import com.example.ui.XmpMetadataEditorDialog
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp")
class XmpExtendedMetadataTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var prefs: PreferencesManager
    private lateinit var api: PiGalleryApi

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        prefs = PreferencesManager(context)
        prefs.clear()
        prefs.serverUrl = "http://gallery.local"
        prefs.apiPrefix = "/pgapi"
        prefs.cookies = "sid=test"
        prefs.csrfToken = "csrf-123"
        prefs.xmpEditorExtensionInstalled = true
        prefs.xmpEditorCanEdit = true
        prefs.xmpEditorBasePath = "/pgapi/extension"
        api = PiGalleryApi(context)
    }

    private fun jsonResponse(request: Request, code: Int, body: String): Response {
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Error")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
    }

    private fun readBody(request: Request): String {
        val body = request.body ?: return ""
        val buffer = Buffer()
        body.writeTo(buffer)
        return buffer.readUtf8()
    }

    @Test
    fun `normalization helpers sanitize title description color label and resolve unique taxonomy leaf`() {
        assertEquals("Red", XmpEditorHelper.normalizeColorLabel("red"))
        assertEquals("Purple", XmpEditorHelper.normalizeColorLabel(" PURPLE "))
        assertEquals("", XmpEditorHelper.normalizeColorLabel("none"))
        assertEquals("", XmpEditorHelper.normalizeColorLabel("No Color"))
        assertEquals("", XmpEditorHelper.normalizeColorLabel("unlabelled"))
        assertEquals("", XmpEditorHelper.normalizeColorLabel("Keine Farbe"))
        assertEquals("", XmpEditorHelper.normalizeColorLabel("0"))
        assertEquals("CustomTag", XmpEditorHelper.normalizeColorLabel("CustomTag\n"))
        assertNull(XmpEditorHelper.normalizeColorLabel(null))

        assertEquals("Hello World", XmpEditorHelper.sanitizeTitle("  Hello\n\tWorld  "))
        assertEquals("Line 1\nLine 2", XmpEditorHelper.sanitizeDescription("  Line 1\r\nLine 2  \r"))

        val taxonomy = listOf("Places|Germany|Munich", "Animals|Cat", "Colors|Orange", "Fruit|Orange")
        assertEquals("Places|Germany|Munich", XmpEditorHelper.resolveSuggestedTag("Munich", taxonomy, "|"))
        // Ambiguous leaf stays flat
        assertEquals("Orange", XmpEditorHelper.resolveSuggestedTag("Orange", taxonomy, "|"))
        // Already hierarchical stays as-is
        assertEquals("Nature|Beach", XmpEditorHelper.resolveSuggestedTag("Nature|Beach", taxonomy, "|"))
    }

    @Test
    fun `parsers read capabilities photo metadata location tags and content tags`() {
        val caps = XmpEditorHelper.parseCapabilitiesMap(
            mapOf(
                "name" to "PiGallery2XMPEditor",
                "canEdit" to true,
                "supportsTitle" to true,
                "supportsDescription" to true,
                "supportsColorLabel" to true,
                "colorLabels" to listOf("Red", "Green"),
                "supportsLocationTags" to true,
                "reverseGeocodingEnabled" to true,
                "supportsContentTagSuggestions" to true,
                "autoTagEnabled" to true,
                "autoTagModel" to "clip-vit-b32",
                "autoTagStatus" to "ready"
            ),
            basePath = "/pgapi/extension"
        )!!
        assertTrue(caps.supportsTitle)
        assertTrue(caps.supportsDescription)
        assertTrue(caps.supportsColorLabel)
        assertEquals(listOf("Red", "Green"), caps.colorLabels)
        assertTrue(caps.reverseGeocodingEnabled)
        assertTrue(caps.autoTagEnabled)
        assertEquals("clip-vit-b32", caps.autoTagModel)

        val meta = XmpEditorHelper.parsePhotoMetadata(
            "trip/a.jpg",
            mapOf(
                "title" to "  Alps  \nView ",
                "description" to "First line\r\nSecond line",
                "label" to "blue",
                "locationTags" to listOf("Munich", "Germany"),
                "locationSource" to "db",
                "hasGpsCoordinates" to true,
                "locationNeedsReverseGeocode" to true,
                "reverseGeocodingEnabled" to true,
                "autoTagEnabled" to true,
                "autoTagModel" to "clip-vit-b32"
            )
        )
        assertEquals("Alps View", meta.title)
        assertEquals("First line\nSecond line", meta.description)
        assertEquals("Blue", meta.label)
        assertEquals(listOf("Munich", "Germany"), meta.locationTags)
        assertTrue(meta.hasGpsCoordinates)
        assertTrue(meta.locationNeedsReverseGeocode)
        assertTrue(meta.reverseGeocodingEnabled)
        assertTrue(meta.autoTagEnabled)

        val loc = XmpEditorHelper.parseLocationTagsResponse(
            mapOf("tags" to listOf("Paris", "France"), "source" to "geocoded", "hasCoordinates" to true)
        )
        assertEquals(listOf("Paris", "France"), loc.tags)
        assertEquals("geocoded", loc.source)

        val fallbackContent = XmpEditorHelper.parseContentTagsResponse(
            mapOf("enabled" to true, "status" to "ready", "tags" to listOf("sunset", "ocean"))
        )
        assertEquals(2, fallbackContent.items.size)
        assertEquals("sunset", fallbackContent.items[0].tag)

        val scoredContent = XmpEditorHelper.parseContentTagsResponse(
            mapOf(
                "enabled" to true,
                "status" to "ready",
                "items" to listOf(mapOf("tag" to "Beach", "label" to "Beach", "score" to 0.91))
            )
        )
        assertEquals(0.91f, scoredContent.items[0].score, 0.001f)
    }

    @Test
    fun `savePhotoMetadata and batchUpdateMetadata only include title description label when specified`() {
        val capturedBodies = mutableListOf<String>()
        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                capturedBodies.add("${req.method} ${req.url.encodedPath} :: ${readBody(req)}")
                when (req.url.encodedPath) {
                    "/pgapi/extension/xmp/photo/trip/a.jpg" -> jsonResponse(
                        req,
                        200,
                        """{"result":{"saved":true,"dbSynced":true,"tags":["t1"],"rating":4,"title":"Sunset","description":"Golden hour","label":"Red"}}"""
                    )
                    "/pgapi/extension/xmp/batch" -> jsonResponse(
                        req,
                        200,
                        """{"result":{"saved":1,"failed":0,"results":[{"path":"trip/a.jpg","saved":true,"tags":["t1"],"rating":3,"title":"Batch Title","description":"Batch Desc","label":"Green"}]}}"""
                    )
                    else -> jsonResponse(req, 404, """{"error":"not found"}""")
                }
            }
            .build()

        // Without optional fields -> omitted from JSON
        api.xmpEditorApi.savePhotoMetadata(
            serverUrl = "http://gallery.local",
            relativePath = "trip/a.jpg",
            cookies = "sid=test",
            apiPrefix = "/pgapi",
            tags = listOf("t1"),
            newlyAdded = emptyList(),
            rating = 4
        )
        assertFalse(capturedBodies.last().contains("\"title\""))
        assertFalse(capturedBodies.last().contains("\"description\""))
        assertFalse(capturedBodies.last().contains("\"label\""))

        // With optional fields -> sent & parsed
        val saveRes = api.xmpEditorApi.savePhotoMetadata(
            serverUrl = "http://gallery.local",
            relativePath = "trip/a.jpg",
            cookies = "sid=test",
            apiPrefix = "/pgapi",
            tags = listOf("t1"),
            newlyAdded = emptyList(),
            rating = 4,
            title = "  Sunset  ",
            description = "Golden\r\nhour",
            label = "red"
        )
        assertTrue(capturedBodies.last().contains("\"title\":\"Sunset\""))
        assertTrue(capturedBodies.last().contains("\"description\":\"Golden\\nhour\""))
        assertTrue(capturedBodies.last().contains("\"label\":\"Red\""))
        assertEquals("Sunset", saveRes.title)
        assertEquals("Golden hour", saveRes.description)
        assertEquals("Red", saveRes.label)

        // Batch without optional fields -> omitted
        api.xmpEditorApi.batchUpdateMetadata(
            serverUrl = "http://gallery.local",
            cookies = "sid=test",
            apiPrefix = "/pgapi",
            items = listOf("trip/a.jpg"),
            addTags = listOf("t1"),
            removeTags = emptyList(),
            newlyAdded = listOf("t1")
        )
        assertFalse(capturedBodies.last().contains("\"title\""))
        assertFalse(capturedBodies.last().contains("\"description\""))
        assertFalse(capturedBodies.last().contains("\"label\""))

        // Batch with optional fields -> sent & parsed
        val batchRes = api.xmpEditorApi.batchUpdateMetadata(
            serverUrl = "http://gallery.local",
            cookies = "sid=test",
            apiPrefix = "/pgapi",
            items = listOf("trip/a.jpg"),
            addTags = listOf("t1"),
            removeTags = emptyList(),
            newlyAdded = listOf("t1"),
            rating = 3,
            title = "Batch Title",
            description = "Batch Desc",
            label = "green"
        )
        assertTrue(capturedBodies.last().contains("\"title\":\"Batch Title\""))
        assertTrue(capturedBodies.last().contains("\"description\":\"Batch Desc\""))
        assertTrue(capturedBodies.last().contains("\"label\":\"Green\""))
        assertEquals("Green", batchRes.results.first().label)
    }

    @Test
    fun `single editor supports title description color label geotags and content tag superseded retry`() {
        val savePayloadRef = AtomicReference("")
        val contentTagCalls = AtomicInteger(0)
        val retriedWithoutSeq = AtomicBoolean(false)
        val locationCalls = AtomicInteger(0)

        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path == "/pgapi/extension/xmp/photo/trip/sunset.jpg" && req.method == "GET" -> jsonResponse(
                        req,
                        200,
                        """{"result":{
                            "relativePath":"trip/sunset.jpg",
                            "tags":["Vacation"],
                            "rating":3,
                            "title":"Initial Title",
                            "description":"Initial Desc",
                            "label":"Yellow",
                            "locationTags":["Munich"],
                            "locationNeedsReverseGeocode":true,
                            "reverseGeocodingEnabled":true,
                            "autoTagEnabled":true,
                            "faces":{"enabled":false,"regions":[],"suggestions":[]}
                        }}"""
                    )
                    path == "/pgapi/extension/xmp/photo/trip/sunset.jpg" && req.method == "POST" -> {
                        savePayloadRef.set(readBody(req))
                        jsonResponse(
                            req,
                            200,
                            """{"result":{"saved":true,"dbSynced":true,"tags":["Vacation","Places|Germany|Bavaria","Nature|Sunset"],"rating":3,"title":"Updated Title","description":"Updated Desc","label":"Green"}}"""
                        )
                    }
                    path == "/pgapi/extension/xmp/taxonomy" -> jsonResponse(
                        req,
                        200,
                        """{"result":{"delimiter":"|","allTags":["Places|Germany|Bavaria","Nature|Sunset","Vacation"],"lastFive":[],"counts":{}}}"""
                    )
                    path == "/pgapi/extension/xmp/people" -> jsonResponse(req, 200, """{"result":{"people":[]}}""")
                    path == "/pgapi/extension/xmp/location-tags/trip/sunset.jpg" -> {
                        locationCalls.incrementAndGet()
                        jsonResponse(req, 200, """{"result":{"tags":["Bavaria"],"source":"geocoded"}}""")
                    }
                    path == "/pgapi/extension/xmp/content-tags/trip/sunset.jpg" -> {
                        val callNum = contentTagCalls.incrementAndGet()
                        if (callNum == 1) {
                            jsonResponse(req, 200, """{"result":{"enabled":true,"status":"superseded","items":[]}}""")
                        } else {
                            if (req.url.queryParameter("clientId") == null && req.url.queryParameter("reqSeq") == null) {
                                retriedWithoutSeq.set(true)
                            }
                            jsonResponse(
                                req,
                                200,
                                """{"result":{"enabled":true,"status":"ready","items":[{"tag":"Sunset","label":"Sunset","score":0.88}]}}"""
                            )
                        }
                    }
                    else -> jsonResponse(req, 200, """{"result":{}}""")
                }
            }
            .build()

        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = GalleryViewModel(app).also {
            val apiField = GalleryViewModel::class.java.getDeclaredField("api")
            apiField.isAccessible = true
            apiField.set(it, api)
        }
        val media = ApiMedia(id = 1, name = "sunset.jpg", parentPath = "trip", metadata = ApiMediaMetadata(keywords = listOf("Vacation")))
        var dismissed = false

        composeRule.setContent {
            XmpMetadataEditorDialog(
                media = media,
                viewModel = vm,
                onDismiss = { dismissed = true }
            )
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            contentTagCalls.get() >= 2 && locationCalls.get() >= 1
        }
        composeRule.waitForIdle()

        assertTrue("Expected superseded retry without clientId/reqSeq", retriedWithoutSeq.get())

        composeRule.onNodeWithTag("xmp_location_tag_Bavaria").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("xmp_content_tag_Sunset").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("xmp_color_label_Green").performScrollTo().performClick()
        composeRule.onNodeWithTag("xmp_title_input").performScrollTo().performTextReplacement("Updated Title")
        composeRule.onNodeWithTag("xmp_description_input").performScrollTo().performTextReplacement("Updated Desc")

        composeRule.onNodeWithTag("xmp_editor_save_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            savePayloadRef.get().isNotEmpty()
        }
        val savedJson = savePayloadRef.get()
        assertTrue(savedJson.contains("\"title\":\"Updated Title\""))
        assertTrue(savedJson.contains("\"description\":\"Updated Desc\""))
        assertTrue(savedJson.contains("\"label\":\"Green\""))
        assertTrue(savedJson.contains("Places|Germany|Bavaria"))
        assertTrue(savedJson.contains("Nature|Sunset"))
        // Editor stays open after save
        assertFalse(dismissed)
    }

    @Test
    fun `batch editor sends title description and color label only when edited`() {
        val batchPayloadRef = AtomicReference("")
        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                when (req.url.encodedPath) {
                    "/pgapi/extension/xmp/taxonomy" -> jsonResponse(
                        req,
                        200,
                        """{"result":{"delimiter":"|","allTags":["Travel"],"lastFive":[],"counts":{}}}"""
                    )
                    "/pgapi/extension/xmp/batch" -> {
                        batchPayloadRef.set(readBody(req))
                        jsonResponse(
                            req,
                            200,
                            """{"result":{"saved":2,"failed":0,"results":[{"path":"trip/1.jpg","saved":true},{"path":"trip/2.jpg","saved":true}]}}"""
                        )
                    }
                    else -> jsonResponse(req, 200, """{"result":{}}""")
                }
            }
            .build()

        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = GalleryViewModel(app).also {
            val apiField = GalleryViewModel::class.java.getDeclaredField("api")
            apiField.isAccessible = true
            apiField.set(it, api)
        }
        val items = listOf(
            ApiMedia(id = 1, name = "1.jpg", metadata = ApiMediaMetadata(), parentPath = "trip"),
            ApiMedia(id = 2, name = "2.jpg", metadata = ApiMediaMetadata(), parentPath = "trip")
        )

        composeRule.setContent {
            BatchXmpMetadataEditorDialog(
                initialMedia = items,
                viewModel = vm,
                onDismiss = {}
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("batch_xmp_color_label_Purple").performScrollTo().performClick()
        composeRule.onNodeWithTag("batch_xmp_title_input").performScrollTo().performTextReplacement("Summer Trip")
        composeRule.onNodeWithTag("batch_xmp_description_input").performScrollTo().performTextReplacement("Family vacation")
        composeRule.onNodeWithTag("batch_xmp_save_button").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            batchPayloadRef.get().isNotEmpty()
        }
        val payload = batchPayloadRef.get()
        assertTrue(payload.contains("\"label\":\"Purple\""))
        assertTrue(payload.contains("\"title\":\"Summer Trip\""))
        assertTrue(payload.contains("\"description\":\"Family vacation\""))
    }

    @Test
    fun `intersection helpers reduce geotags and AI content tags to common items only`() {
        val allTags = listOf("Places|Germany|Munich", "Places|Germany|Bavaria", "Nature|Sunset", "Nature|Lake")

        // Case-insensitive + unique leaf resolution
        val commonLoc = XmpEditorHelper.intersectLocationTags(
            perItemTags = listOf(
                listOf("munich", "Bavaria", "Germany"),
                listOf("Places|Germany|Munich", "Austria", "GERMANY")
            ),
            allTags = allTags,
            delimiter = "|"
        )
        assertEquals(listOf("Places|Germany|Munich", "Germany"), commonLoc)

        // Empty item or disjoint lists return empty
        assertTrue(
            XmpEditorHelper.intersectLocationTags(
                perItemTags = listOf(listOf("Munich"), emptyList()),
                allTags = allTags,
                delimiter = "|"
            ).isEmpty()
        )
        assertTrue(
            XmpEditorHelper.intersectLocationTags(
                perItemTags = listOf(listOf("Munich"), listOf("Paris")),
                allTags = allTags,
                delimiter = "|"
            ).isEmpty()
        )
        assertTrue(XmpEditorHelper.intersectLocationTags(emptyList(), allTags, "|").isEmpty())

        // AI content tags averaged & sorted descending by score
        val commonContent = XmpEditorHelper.intersectContentTagSuggestions(
            perItemSuggestions = listOf(
                listOf(
                    XmpContentTagSuggestion(tag = "sunset", label = "sunset", score = 0.6f),
                    XmpContentTagSuggestion(tag = "Beach", label = "Beach", score = 0.9f),
                    XmpContentTagSuggestion(tag = "Mountain", label = "Mountain", score = 0.7f)
                ),
                listOf(
                    XmpContentTagSuggestion(tag = "Nature|Sunset", label = "Sunset", score = 0.8f),
                    XmpContentTagSuggestion(tag = "beach", label = "beach", score = 0.9f),
                    XmpContentTagSuggestion(tag = "Lake", label = "Lake", score = 0.5f)
                )
            ),
            allTags = allTags,
            delimiter = "|"
        )
        assertEquals(2, commonContent.size)
        assertEquals("Beach", commonContent[0].tag)
        assertEquals(0.9f, commonContent[0].score, 0.001f)
        assertEquals("Nature|Sunset", commonContent[1].tag)
        assertEquals(0.7f, commonContent[1].score, 0.001f)

        // Empty item or disjoint AI suggestions return empty
        assertTrue(
            XmpEditorHelper.intersectContentTagSuggestions(
                perItemSuggestions = listOf(
                    listOf(XmpContentTagSuggestion(tag = "Sunset", label = "Sunset", score = 0.8f)),
                    emptyList()
                ),
                allTags = allTags,
                delimiter = "|"
            ).isEmpty()
        )
        assertTrue(
            XmpEditorHelper.intersectContentTagSuggestions(
                perItemSuggestions = listOf(
                    listOf(XmpContentTagSuggestion(tag = "Sunset", label = "Sunset", score = 0.8f)),
                    listOf(XmpContentTagSuggestion(tag = "Snow", label = "Snow", score = 0.9f))
                ),
                allTags = allTags,
                delimiter = "|"
            ).isEmpty()
        )
    }

    @Test
    fun `batch editor shows only common geotags and AI content tags and applies them on save`() {
        val batchPayloadRef = AtomicReference("")
        val photo1ContentCalls = AtomicInteger(0)
        val photo2ContentCalls = AtomicInteger(0)

        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                when (req.url.encodedPath) {
                    "/pgapi/extension/xmp/taxonomy" -> jsonResponse(
                        req,
                        200,
                        """{"result":{"delimiter":"|","allTags":["Places|Germany|Munich","Nature|Sunset"],"lastFive":[],"counts":{}}}"""
                    )
                    "/pgapi/extension/xmp/photo/trip/1.jpg" -> jsonResponse(
                        req,
                        200,
                        """{"result":{"relativePath":"trip/1.jpg","tags":[],"locationTags":["Munich","Bavaria"],"autoTagEnabled":true}}"""
                    )
                    "/pgapi/extension/xmp/photo/trip/2.jpg" -> jsonResponse(
                        req,
                        200,
                        """{"result":{"relativePath":"trip/2.jpg","tags":[],"locationTags":["munich","Austria"],"autoTagEnabled":true}}"""
                    )
                    "/pgapi/extension/xmp/content-tags/trip/1.jpg" -> {
                        photo1ContentCalls.incrementAndGet()
                        jsonResponse(
                            req,
                            200,
                            """{"result":{"enabled":true,"status":"ready","items":[{"tag":"Sunset","label":"Sunset","score":0.8},{"tag":"Mountain","label":"Mountain","score":0.7}]}}"""
                        )
                    }
                    "/pgapi/extension/xmp/content-tags/trip/2.jpg" -> {
                        photo2ContentCalls.incrementAndGet()
                        jsonResponse(
                            req,
                            200,
                            """{"result":{"enabled":true,"status":"ready","items":[{"tag":"Sunset","label":"Sunset","score":0.9},{"tag":"Lake","label":"Lake","score":0.6}]}}"""
                        )
                    }
                    "/pgapi/extension/xmp/batch" -> {
                        batchPayloadRef.set(readBody(req))
                        jsonResponse(
                            req,
                            200,
                            """{"result":{"saved":2,"failed":0,"results":[{"path":"trip/1.jpg","saved":true},{"path":"trip/2.jpg","saved":true}]}}"""
                        )
                    }
                    else -> jsonResponse(req, 200, """{"result":{}}""")
                }
            }
            .build()

        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = GalleryViewModel(app).also {
            val apiField = GalleryViewModel::class.java.getDeclaredField("api")
            apiField.isAccessible = true
            apiField.set(it, api)
        }
        val items = listOf(
            ApiMedia(id = 1, name = "1.jpg", metadata = ApiMediaMetadata(), parentPath = "trip"),
            ApiMedia(id = 2, name = "2.jpg", metadata = ApiMediaMetadata(), parentPath = "trip")
        )

        composeRule.setContent {
            BatchXmpMetadataEditorDialog(
                initialMedia = items,
                viewModel = vm,
                onDismiss = {}
            )
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            photo1ContentCalls.get() >= 1 && photo2ContentCalls.get() >= 1 &&
                composeRule.onAllNodesWithTag("batch_xmp_content_tags_section").fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithTag("batch_xmp_location_tags_section").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("batch_xmp_location_tag_Munich").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("batch_xmp_location_tag_Bavaria").assertDoesNotExist()
        composeRule.onNodeWithTag("batch_xmp_location_tag_Austria").assertDoesNotExist()

        composeRule.onNodeWithTag("batch_xmp_content_tag_Sunset").performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("batch_xmp_content_tag_Mountain").assertDoesNotExist()
        composeRule.onNodeWithTag("batch_xmp_content_tag_Lake").assertDoesNotExist()

        composeRule.onNodeWithTag("batch_xmp_save_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            batchPayloadRef.get().isNotEmpty()
        }
        val payload = batchPayloadRef.get()
        assertTrue(payload.contains("Places|Germany|Munich"))
        assertTrue(payload.contains("Nature|Sunset"))
    }

    @Test
    fun `batch editor hides geotag and AI content sections when no tags match all`() {
        val photo2MetaCalls = AtomicInteger(0)
        val photo2ContentCalls = AtomicInteger(0)

        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                when (req.url.encodedPath) {
                    "/pgapi/extension/xmp/taxonomy" -> jsonResponse(
                        req,
                        200,
                        """{"result":{"delimiter":"|","allTags":[],"lastFive":[],"counts":{}}}"""
                    )
                    "/pgapi/extension/xmp/photo/trip/1.jpg" -> jsonResponse(
                        req,
                        200,
                        """{"result":{"relativePath":"trip/1.jpg","tags":[],"locationTags":["Munich"],"autoTagEnabled":true}}"""
                    )
                    "/pgapi/extension/xmp/photo/trip/2.jpg" -> {
                        photo2MetaCalls.incrementAndGet()
                        jsonResponse(
                            req,
                            200,
                            """{"result":{"relativePath":"trip/2.jpg","tags":[],"locationTags":["Paris"],"autoTagEnabled":true}}"""
                        )
                    }
                    "/pgapi/extension/xmp/content-tags/trip/1.jpg" -> jsonResponse(
                        req,
                        200,
                        """{"result":{"enabled":true,"status":"ready","items":[{"tag":"Sunset","label":"Sunset","score":0.8}]}}"""
                    )
                    "/pgapi/extension/xmp/content-tags/trip/2.jpg" -> {
                        photo2ContentCalls.incrementAndGet()
                        jsonResponse(
                            req,
                            200,
                            """{"result":{"enabled":true,"status":"ready","items":[{"tag":"Snow","label":"Snow","score":0.9}]}}"""
                        )
                    }
                    else -> jsonResponse(req, 200, """{"result":{}}""")
                }
            }
            .build()

        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = GalleryViewModel(app).also {
            val apiField = GalleryViewModel::class.java.getDeclaredField("api")
            apiField.isAccessible = true
            apiField.set(it, api)
        }
        val items = listOf(
            ApiMedia(id = 1, name = "1.jpg", metadata = ApiMediaMetadata(), parentPath = "trip"),
            ApiMedia(id = 2, name = "2.jpg", metadata = ApiMediaMetadata(), parentPath = "trip")
        )

        composeRule.setContent {
            BatchXmpMetadataEditorDialog(
                initialMedia = items,
                viewModel = vm,
                onDismiss = {}
            )
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            photo2MetaCalls.get() >= 1 && photo2ContentCalls.get() >= 1
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("batch_xmp_location_tags_section").assertDoesNotExist()
        composeRule.onNodeWithTag("batch_xmp_content_tags_section").assertDoesNotExist()
    }

    @Test
    fun `batch editor skips AI content tags when video is selected and recalculates after removal`() {
        val contentTagCalls = AtomicInteger(0)

        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                when (req.url.encodedPath) {
                    "/pgapi/extension/xmp/taxonomy" -> jsonResponse(
                        req,
                        200,
                        """{"result":{"delimiter":"|","allTags":[],"lastFive":[],"counts":{}}}"""
                    )
                    "/pgapi/extension/xmp/photo/trip/1.jpg" -> jsonResponse(
                        req,
                        200,
                        """{"result":{"relativePath":"trip/1.jpg","tags":[],"locationTags":["Berlin"],"autoTagEnabled":true}}"""
                    )
                    "/pgapi/extension/xmp/photo/trip/clip.mp4" -> jsonResponse(
                        req,
                        200,
                        """{"result":{"relativePath":"trip/clip.mp4","tags":[],"locationTags":["Berlin"],"autoTagEnabled":true}}"""
                    )
                    "/pgapi/extension/xmp/content-tags/trip/1.jpg" -> {
                        contentTagCalls.incrementAndGet()
                        jsonResponse(
                            req,
                            200,
                            """{"result":{"enabled":true,"status":"ready","items":[{"tag":"Architecture","label":"Architecture","score":0.85}]}}"""
                        )
                    }
                    else -> jsonResponse(req, 200, """{"result":{}}""")
                }
            }
            .build()

        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = GalleryViewModel(app).also {
            val apiField = GalleryViewModel::class.java.getDeclaredField("api")
            apiField.isAccessible = true
            apiField.set(it, api)
        }
        val items = listOf(
            ApiMedia(id = 1, name = "1.jpg", metadata = ApiMediaMetadata(), parentPath = "trip"),
            ApiMedia(id = 2, name = "clip.mp4", metadata = ApiMediaMetadata(), parentPath = "trip")
        )

        composeRule.setContent {
            BatchXmpMetadataEditorDialog(
                initialMedia = items,
                viewModel = vm,
                onDismiss = {}
            )
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("batch_xmp_location_tags_section").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()

        // While video is selected, AI tags must never be requested or shown
        assertEquals(0, contentTagCalls.get())
        composeRule.onNodeWithTag("batch_xmp_content_tags_section").assertDoesNotExist()

        // Remove the video from the batch strip -> AI tags should now load and show
        composeRule.onNodeWithTag("batch_xmp_remove_clip.mp4").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            contentTagCalls.get() >= 1 &&
                composeRule.onAllNodesWithTag("batch_xmp_content_tags_section").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("batch_xmp_content_tag_Architecture").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w915dp-h412dp")
    fun `single editor landscape uses two columns with details on left and tags on right`() {
        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                when (req.url.encodedPath) {
                    "/pgapi/extension/xmp/photo/trip/sunset.jpg" -> jsonResponse(
                        req,
                        200,
                        """{"result":{
                            "relativePath":"trip/sunset.jpg",
                            "tags":["Vacation"],
                            "rating":3,
                            "title":"Sunset",
                            "description":"Nice view",
                            "label":"Green",
                            "locationTags":["Munich"],
                            "autoTagEnabled":false,
                            "faces":{"enabled":true,"regions":[],"suggestions":[]}
                        }}"""
                    )
                    "/pgapi/extension/xmp/taxonomy" -> jsonResponse(
                        req,
                        200,
                        """{"result":{"delimiter":"|","allTags":["Vacation"],"lastFive":["Vacation"],"counts":{}}}"""
                    )
                    "/pgapi/extension/xmp/people" -> jsonResponse(req, 200, """{"result":{"people":[]}}""")
                    else -> jsonResponse(req, 200, """{"result":{}}""")
                }
            }
            .build()

        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = GalleryViewModel(app).also {
            val apiField = GalleryViewModel::class.java.getDeclaredField("api")
            apiField.isAccessible = true
            apiField.set(it, api)
        }
        val media = ApiMedia(id = 1, name = "sunset.jpg", parentPath = "trip", metadata = ApiMediaMetadata())

        composeRule.setContent {
            XmpMetadataEditorDialog(
                media = media,
                viewModel = vm,
                onDismiss = {}
            )
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("xmp_editor_left_column").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()

        val leftCol = composeRule.onNodeWithTag("xmp_editor_left_column").getUnclippedBoundsInRoot()
        val rightCol = composeRule.onNodeWithTag("xmp_editor_right_column").getUnclippedBoundsInRoot()
        assertTrue("Expected right column to the right of left column", rightCol.left >= leftCol.right)

        val preview = composeRule.onNodeWithTag("xmp_photo_preview_surface").getUnclippedBoundsInRoot()
        val title = composeRule.onNodeWithTag("xmp_title_input").getUnclippedBoundsInRoot()
        val desc = composeRule.onNodeWithTag("xmp_description_input").getUnclippedBoundsInRoot()
        val colorLabel = composeRule.onNodeWithTag("xmp_color_label_Green").getUnclippedBoundsInRoot()
        val addTag = composeRule.onNodeWithTag("xmp_add_tag_input").getUnclippedBoundsInRoot()

        assertTrue("Preview should be in left column", preview.left >= leftCol.left && preview.right <= rightCol.left)
        assertTrue("Title should be in left column", title.left >= leftCol.left && title.right <= rightCol.left)
        assertTrue("Description should be in left column", desc.left >= leftCol.left && desc.right <= rightCol.left)
        assertTrue("Color label should be in left column", colorLabel.left >= leftCol.left && colorLabel.right <= rightCol.left)
        assertTrue("Add tag should be in right column", addTag.left >= rightCol.left)

        // Check left column order: preview < title < description < color label
        assertTrue("Preview should appear above title", preview.top < title.top)
        assertTrue("Title should appear above description", title.top < desc.top)
        assertTrue("Description should appear above color label", desc.top < colorLabel.top)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w915dp-h412dp")
    fun `batch editor landscape uses two columns with details on left and tags on right`() {
        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                when (req.url.encodedPath) {
                    "/pgapi/extension/xmp/taxonomy" -> jsonResponse(
                        req,
                        200,
                        """{"result":{"delimiter":"|","allTags":["Travel"],"lastFive":["Travel"],"counts":{}}}"""
                    )
                    else -> jsonResponse(req, 200, """{"result":{}}""")
                }
            }
            .build()

        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = GalleryViewModel(app).also {
            val apiField = GalleryViewModel::class.java.getDeclaredField("api")
            apiField.isAccessible = true
            apiField.set(it, api)
        }
        val items = listOf(
            ApiMedia(id = 1, name = "1.jpg", metadata = ApiMediaMetadata(), parentPath = "trip"),
            ApiMedia(id = 2, name = "2.jpg", metadata = ApiMediaMetadata(), parentPath = "trip")
        )

        composeRule.setContent {
            BatchXmpMetadataEditorDialog(
                initialMedia = items,
                viewModel = vm,
                onDismiss = {}
            )
        }
        composeRule.waitForIdle()

        val leftCol = composeRule.onNodeWithTag("batch_xmp_left_column").getUnclippedBoundsInRoot()
        val rightCol = composeRule.onNodeWithTag("batch_xmp_right_column").getUnclippedBoundsInRoot()
        assertTrue("Expected right column to the right of left column", rightCol.left >= leftCol.right)

        val strip = composeRule.onNodeWithTag("batch_xmp_thumbnail_strip").getUnclippedBoundsInRoot()
        val title = composeRule.onNodeWithTag("batch_xmp_title_input").getUnclippedBoundsInRoot()
        val desc = composeRule.onNodeWithTag("batch_xmp_description_input").getUnclippedBoundsInRoot()
        val colorLabel = composeRule.onNodeWithTag("batch_xmp_color_label_Red").getUnclippedBoundsInRoot()
        val addTag = composeRule.onNodeWithTag("batch_xmp_add_tag_input").getUnclippedBoundsInRoot()

        assertTrue("Thumbnails should be in left column", strip.left >= leftCol.left && strip.right <= rightCol.left)
        assertTrue("Title should be in left column", title.left >= leftCol.left && title.right <= rightCol.left)
        assertTrue("Description should be in left column", desc.left >= leftCol.left && desc.right <= rightCol.left)
        assertTrue("Color label should be in left column", colorLabel.left >= leftCol.left && colorLabel.right <= rightCol.left)
        assertTrue("Add tag should be in right column", addTag.left >= rightCol.left)

        assertTrue("Thumbnails should appear above title", strip.top < title.top)
        assertTrue("Title should appear above description", title.top < desc.top)
        assertTrue("Description should appear above color label", desc.top < colorLabel.top)
    }
}
