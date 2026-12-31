package com.example

import android.app.Application
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import com.example.data.ApiMedia
import com.example.data.ApiMediaMetadata
import com.example.data.PiGalleryApi
import com.example.data.PreferencesManager
import com.example.data.UserRoles
import com.example.data.XmpEditorHelper
import com.example.data.XmpFaceDecision
import com.example.data.XmpFaceRegion
import com.example.data.XmpKnownPerson
import com.example.ui.BatchXmpMetadataEditorDialog
import com.example.ui.FaceReviewDialog
import com.example.ui.GalleryViewModel
import com.example.ui.SettingsTabContent
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class XmpEditorExtensionTest {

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
        api = PiGalleryApi(context)
    }

    @Test
    fun `detectCapabilities enables XMP Editor when installed and user has permission`() {
        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val (code, body) = if (req.url.encodedPath == "/pgapi/extension/xmp/capabilities") {
                    200 to """
                        {
                          "error": null,
                          "result": {
                            "name": "PiGallery2XMPEditor",
                            "version": "1.1.0",
                            "apiVersion": 1,
                            "canEdit": true,
                            "minEditRole": 3,
                            "userRole": 3,
                            "delimiter": "|",
                            "supportsTags": true,
                            "supportsRating": true,
                            "supportsBatch": true,
                            "supportsFaces": true,
                            "faceRecognitionEnabled": true,
                            "faceStatus": "ready",
                            "maxBatchSize": 100
                          }
                        }
                    """.trimIndent()
                } else {
                    404 to """{"error":{"code":404,"message":"Not found"},"result":null}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code == 200) "OK" else "Not Found")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val caps = api.xmpEditorApi.detectCapabilities("https://gallery.example.org", "c=1", "/pgapi")
        assertTrue(caps.installed)
        assertTrue(caps.canEdit)
        assertEquals(UserRoles.USER, caps.minEditRole)
        assertTrue(caps.faceRecognitionEnabled)
        assertTrue(prefs.xmpEditorExtensionChecked)
        assertTrue(prefs.xmpEditorExtensionInstalled)
        assertTrue(prefs.xmpEditorCanEdit)
        assertTrue(prefs.isXmpEditorEffectivelyEnabled)
    }

    @Test
    fun `detectCapabilities disables XMP Editor when installed but admin permission required for normal user`() {
        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val (code, body) = if (req.url.encodedPath == "/pgapi/extension/xmp/capabilities") {
                    200 to """
                        {
                          "error": null,
                          "result": {
                            "name": "PiGallery2XMPEditor",
                            "version": "1.1.0",
                            "canEdit": false,
                            "minEditRole": 4,
                            "userRole": 3,
                            "delimiter": "|",
                            "supportsTags": true,
                            "faceRecognitionEnabled": true
                          }
                        }
                    """.trimIndent()
                } else {
                    404 to """{"error":{"code":404,"message":"Not found"},"result":null}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code == 200) "OK" else "Not Found")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val caps = api.xmpEditorApi.detectCapabilities("https://gallery.example.org", "c=1", "/pgapi")
        assertTrue(caps.installed)
        assertFalse(caps.canEdit)
        assertEquals(UserRoles.ADMIN, caps.minEditRole)
        assertTrue(prefs.xmpEditorExtensionInstalled)
        assertFalse(prefs.xmpEditorCanEdit)
        assertFalse(prefs.isXmpEditorEffectivelyEnabled)

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.setXmpEditorEnabled(true)
        assertFalse("Normal user must not be able to enable Admin-only XMP Editor", vm.isXmpEditorEnabled.value)
    }

    @Test
    fun `detectCapabilities fails closed when extension is missing`() {
        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(404)
                    .message("Not Found")
                    .body("""{"error":{"code":404,"message":"Not found"}}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val caps = api.xmpEditorApi.detectCapabilities("https://gallery.example.org", "c=1", "/pgapi")
        assertFalse(caps.installed)
        assertFalse(caps.canEdit)
        assertTrue(prefs.xmpEditorExtensionChecked)
        assertFalse(prefs.xmpEditorExtensionInstalled)
        assertFalse(prefs.isXmpEditorEffectivelyEnabled)
    }

    @Test
    fun `XmpEditorApi calls photo, batch, and face review endpoints cleanly`() {
        prefs.xmpEditorBasePath = "/pgapi/extension"
        prefs.csrfToken = "test-csrf-token"
        val recordedPaths = mutableListOf<String>()

        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                recordedPaths.add("${req.method} ${req.url.encodedPath}")
                val body = when {
                    req.method == "GET" && req.url.encodedPath == "/pgapi/extension/xmp/photo/Vacation/beach.jpg" -> """
                        {
                          "error": null,
                          "result": {
                            "delimiter": "|",
                            "mediaType": "photo",
                            "tags": ["Travel|Beach"],
                            "rating": 4,
                            "folderTags": ["Summer"],
                            "faces": {
                              "enabled": true,
                              "status": "ready",
                              "regions": [{"name": "Alice", "x": 0.5, "y": 0.4, "w": 0.2, "h": 0.2}],
                              "suggestions": []
                            }
                          }
                        }
                    """.trimIndent()
                    req.method == "POST" && req.url.encodedPath == "/pgapi/extension/xmp/batch" -> """
                        {
                          "error": null,
                          "result": {
                            "saved": 2,
                            "failed": 0,
                            "results": [
                              {"item": "a.jpg", "saved": true, "tags": ["Holiday"], "rating": 5},
                              {"item": "b.jpg", "saved": true, "tags": ["Holiday"], "rating": 5}
                            ]
                          }
                        }
                    """.trimIndent()
                    req.method == "GET" && req.url.encodedPath == "/pgapi/extension/xmp/faces-review" -> """
                        {
                          "error": null,
                          "result": {
                            "enabled": true,
                            "status": "ready",
                            "stats": {"dismissedFaces": 3},
                            "totalPending": 2,
                            "totalMatchedPending": 1,
                            "totalUnknownPending": 1,
                            "people": [
                              {
                                "name": "Alice",
                                "pendingCount": 1,
                                "photoCount": 1,
                                "confirmedCount": 12,
                                "items": [
                                  {"id": "f1", "relativePath": "Vacation/beach.jpg", "x": 0.5, "y": 0.5, "w": 0.2, "h": 0.2, "suggestedName": "Alice", "confidence": 0.91}
                                ]
                              }
                            ],
                            "unknownClusters": [],
                            "unknownSingles": [
                              {"id": "f2", "relativePath": "Vacation/dinner.jpg", "x": 0.3, "y": 0.4, "w": 0.18, "h": 0.22}
                            ],
                            "knownPeople": [{"name": "Alice", "count": 12}]
                          }
                        }
                    """.trimIndent()
                    req.method == "POST" && req.url.encodedPath == "/pgapi/extension/xmp/faces-review/decide" -> """
                        {"error": null, "result": {"confirmed": 1, "dismissed": 0, "failed": 0}}
                    """.trimIndent()
                    else -> """{"error": null, "result": {}}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val photo = api.xmpEditorApi.getPhotoMetadata("https://gallery.example.org", "Vacation/beach.jpg", "c=1", "/pgapi")
        assertEquals(listOf("Travel|Beach"), photo.tags)
        assertEquals(4, photo.rating)
        assertEquals(1, photo.faces.regions.size)
        assertEquals("Alice", photo.faces.regions.first().name)

        val batch = api.xmpEditorApi.batchUpdateMetadata(
            serverUrl = "https://gallery.example.org",
            cookies = "c=1",
            apiPrefix = "/pgapi",
            items = listOf("a.jpg", "b.jpg"),
            addTags = listOf("Holiday"),
            removeTags = emptyList(),
            newlyAdded = listOf("Holiday"),
            rating = 5
        )
        assertEquals(2, batch.saved)
        assertEquals(0, batch.failed)

        val overview = api.xmpEditorApi.getFaceReviewOverview("https://gallery.example.org", "c=1", "/pgapi")
        assertTrue(overview.enabled)
        assertEquals(3, overview.dismissedFaces)
        assertEquals(1, overview.people.size)
        assertEquals(1, overview.unknownSingles.size)

        val decided = api.xmpEditorApi.decideFaceReviews(
            serverUrl = "https://gallery.example.org",
            cookies = "c=1",
            apiPrefix = "/pgapi",
            decisions = listOf(XmpFaceDecision(id = "f1", relativePath = "Vacation/beach.jpg", action = "confirm", name = "Alice"))
        )
        assertEquals(1, decided.confirmed)
        assertTrue(recordedPaths.contains("POST /pgapi/extension/xmp/batch"))
        assertTrue(recordedPaths.contains("POST /pgapi/extension/xmp/faces-review/decide"))
    }

    @Test
    fun `settings disables XMP Editor switch with missing hint when extension not installed`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.xmpEditorExtensionChecked = true
        prefs.xmpEditorExtensionInstalled = false
        prefs.xmpEditorCanEdit = false
        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.setSelectedSettingsTab(1)

        composeRule.setContent {
            SettingsTabContent(viewModel = vm)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_xmp_editor_row").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_xmp_editor_switch").performScrollTo().assertIsNotEnabled().assertIsOff()
        composeRule.onNodeWithTag("settings_xmp_editor_missing_hint", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `settings disables XMP Editor switch with admin permission hint when normal user lacks minEditRole`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.xmpEditorExtensionChecked = true
        prefs.xmpEditorExtensionInstalled = true
        prefs.xmpEditorCanEdit = false
        prefs.xmpEditorMinEditRole = UserRoles.ADMIN
        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.setSelectedSettingsTab(1)

        composeRule.setContent {
            SettingsTabContent(viewModel = vm)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_xmp_editor_row").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_xmp_editor_switch").performScrollTo().assertIsNotEnabled().assertIsOff()
        composeRule.onNodeWithTag("settings_xmp_editor_permission_hint", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `settings enables and toggles XMP Editor switch when installed and permitted`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.xmpEditorExtensionChecked = true
        prefs.xmpEditorExtensionInstalled = true
        prefs.xmpEditorCanEdit = true
        prefs.xmpEditorMinEditRole = UserRoles.USER
        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.setSelectedSettingsTab(1)

        composeRule.setContent {
            SettingsTabContent(viewModel = vm)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_xmp_editor_row").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_xmp_editor_switch").performScrollTo().assertIsEnabled().assertIsOn()
        composeRule.onNodeWithTag("settings_xmp_editor_switch").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_xmp_editor_switch").assertIsOff()
        assertFalse(vm.isXmpEditorEnabled.value)
    }

    @Test
    fun `batch metadata editor renders thumbnails for all selected images`() {
        prefs.serverUrl = "https://gallery.example.org"
        val vm = GalleryViewModel(context.applicationContext as Application)
        val selected = listOf(
            ApiMedia(id = 1, name = "sunset.jpg", metadata = ApiMediaMetadata(keywords = listOf("Beach")), parentPath = "Trip"),
            ApiMedia(id = 2, name = "mountain.jpg", metadata = ApiMediaMetadata(keywords = listOf("Alps")), parentPath = "Trip")
        )

        composeRule.setContent {
            BatchXmpMetadataEditorDialog(
                initialMedia = selected,
                viewModel = vm,
                onDismiss = {}
            )
        }

        composeRule.onNodeWithTag("batch_xmp_metadata_editor_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("batch_xmp_thumbnail_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("batch_xmp_thumb_sunset.jpg").assertIsDisplayed()
        composeRule.onNodeWithTag("batch_xmp_thumb_mountain.jpg").assertIsDisplayed()
    }

    @Test
    fun `Android TV mode disables and hides XMP metadata editor and face review`() {
        val tvCaps = com.example.util.TvModeHelper.capabilitiesFor(isTvMode = true)
        assertFalse(tvCaps.allowXmpMetadataEditor)
        assertFalse(tvCaps.canUseXmpMetadataEditor(true))

        val mobileCaps = com.example.util.TvModeHelper.capabilitiesFor(isTvMode = false)
        assertTrue(mobileCaps.allowXmpMetadataEditor)
        assertTrue(mobileCaps.canUseXmpMetadataEditor(true))

        prefs.serverUrl = "https://gallery.example.org"
        prefs.xmpEditorExtensionChecked = true
        prefs.xmpEditorExtensionInstalled = true
        prefs.xmpEditorCanEdit = true
        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.setSelectedSettingsTab(1)

        composeRule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                com.example.util.LocalIsAndroidTv provides true
            ) {
                SettingsTabContent(viewModel = vm)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_xmp_editor_row").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_xmp_editor_switch").assertDoesNotExist()
    }

    @Test
    fun `face review restore dismissed requires confirmation before calling API`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.xmpEditorBasePath = "/pgapi/extension"
        prefs.csrfToken = "test-csrf-token"
        prefs.xmpEditorExtensionChecked = true
        prefs.xmpEditorExtensionInstalled = true
        prefs.xmpEditorCanEdit = true

        val restoreRequests = mutableListOf<String>()
        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                val (code, body) = when (path) {
                    "/pgapi/extension/xmp/faces-review" -> 200 to """
                        {
                          "error": null,
                          "result": {
                            "enabled": true,
                            "status": "ready",
                            "problem": null,
                            "totalPending": 0,
                            "totalMatchedPending": 0,
                            "totalUnknownPending": 0,
                            "stats": {
                              "confirmedFaces": 5,
                              "dismissedFaces": 3
                            },
                            "knownPeople": ["Alice"],
                            "people": [],
                            "unknownClusters": [],
                            "unknownSingles": []
                          }
                        }
                    """.trimIndent()
                    "/pgapi/extension/xmp/faces-review/restore-dismissed" -> {
                        val buffer = okio.Buffer()
                        req.body?.writeTo(buffer)
                        restoreRequests.add(buffer.readUtf8())
                        200 to """
                            {
                              "error": null,
                              "result": {
                                "restored": 3,
                                "checked": 3,
                                "mode": "all"
                              }
                            }
                        """.trimIndent()
                    }
                    else -> 404 to """{"error":{"code":404,"message":"Not found"},"result":null}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code == 200) "OK" else "Not Found")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        composeRule.setContent {
            FaceReviewDialog(
                viewModel = vm,
                onDismiss = {}
            )
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("more_options_button").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        // Open 3-dot menu and choose "Restore all dismissed"
        composeRule.onNodeWithTag("more_options_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("face_review_refresh_button").assertIsDisplayed()
        composeRule.onNodeWithTag("face_review_restore_all_item").performClick()
        composeRule.waitForIdle()

        // Confirmation dialog must be shown and API must NOT have been called yet
        composeRule.onNodeWithTag("face_review_restore_confirm_dialog").assertIsDisplayed()
        assertTrue(restoreRequests.isEmpty())

        // Cancel dismisses dialog without calling API
        composeRule.onNodeWithTag("face_review_restore_cancel_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("face_review_restore_confirm_dialog").assertDoesNotExist()
        assertTrue(restoreRequests.isEmpty())

        // Re-open 3-dot menu, choose "Restore all dismissed", and confirm
        composeRule.onNodeWithTag("more_options_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("face_review_restore_all_item").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("face_review_restore_confirm_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("face_review_restore_confirm_button").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            restoreRequests.isNotEmpty()
        }
        assertEquals(1, restoreRequests.size)
        assertTrue(restoreRequests.first().contains("\"mode\":\"all\""))
    }

    @Test
    fun `batchUpdateMetadata parses path field and savePhotoMetadata preserves region id`() {
        prefs.xmpEditorBasePath = "/pgapi/extension"
        prefs.csrfToken = "test-csrf-token"
        var capturedSaveBody = ""

        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val body = when (req.url.encodedPath) {
                    "/pgapi/extension/xmp/batch" -> """
                        {
                          "error": null,
                          "result": {
                            "saved": 1,
                            "failed": 0,
                            "results": [
                              {"path": "Trip/sunset.jpg", "saved": true, "tags": ["Travel"], "rating": 5}
                            ]
                          }
                        }
                    """.trimIndent()
                    "/pgapi/extension/xmp/photo/Trip/sunset.jpg" -> {
                        val buffer = okio.Buffer()
                        req.body?.writeTo(buffer)
                        capturedSaveBody = buffer.readUtf8()
                        """
                        {
                          "error": null,
                          "result": {
                            "saved": true,
                            "tags": ["Travel"],
                            "rating": 5,
                            "faces": {
                              "enabled": true,
                              "status": "ready",
                              "regions": [{"id": "confirmed_0", "name": "Alice", "x": 0.5, "y": 0.4, "w": 0.2, "h": 0.2}],
                              "suggestions": []
                            }
                          }
                        }
                        """.trimIndent()
                    }
                    else -> """{"error": null, "result": {}}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val batch = api.xmpEditorApi.batchUpdateMetadata(
            serverUrl = "https://gallery.example.org",
            cookies = "c=1",
            apiPrefix = "/pgapi",
            items = listOf("Trip/sunset.jpg"),
            addTags = listOf("Travel"),
            removeTags = emptyList(),
            newlyAdded = listOf("Travel"),
            rating = 5
        )
        assertEquals(1, batch.results.size)
        assertEquals("Trip/sunset.jpg", batch.results.first().item)

        val saveRes = api.xmpEditorApi.savePhotoMetadata(
            serverUrl = "https://gallery.example.org",
            relativePath = "Trip/sunset.jpg",
            cookies = "c=1",
            apiPrefix = "/pgapi",
            tags = listOf("Travel"),
            newlyAdded = emptyList(),
            rating = 5,
            faces = listOf(XmpFaceRegion(name = "Alice", x = 0.5f, y = 0.4f, w = 0.2f, h = 0.2f, id = "confirmed_0"))
        )
        assertTrue(capturedSaveBody.contains("\"id\":\"confirmed_0\""))
        assertEquals("confirmed_0", saveRes.faces?.regions?.firstOrNull()?.id)
    }

    @Test
    fun `adjustFaceBox moves and resizes normalized boxes within bounds`() {
        val moved = XmpEditorHelper.adjustFaceBox(0.5f, 0.5f, 0.2f, 0.2f, "move", 0.6f, -0.6f)
        assertEquals(0.9f, moved.x, 0.0001f)
        assertEquals(0.1f, moved.y, 0.0001f)
        assertEquals(0.2f, moved.w, 0.0001f)
        assertEquals(0.2f, moved.h, 0.0001f)

        val resizedSe = XmpEditorHelper.adjustFaceBox(0.5f, 0.5f, 0.2f, 0.2f, "se", 0.1f, 0.1f)
        assertEquals(0.55f, resizedSe.x, 0.0001f)
        assertEquals(0.55f, resizedSe.y, 0.0001f)
        assertEquals(0.3f, resizedSe.w, 0.0001f)
        assertEquals(0.3f, resizedSe.h, 0.0001f)

        val clampedMin = XmpEditorHelper.adjustFaceBox(0.5f, 0.5f, 0.2f, 0.2f, "nw", 0.5f, 0.5f, minSide = 0.02f)
        assertEquals(0.02f, clampedMin.w, 0.0001f)
        assertEquals(0.02f, clampedMin.h, 0.0001f)
    }

    @Test
    fun `face review supports cleanup confirmation, worker restart, person filter, and load more unknown`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.xmpEditorBasePath = "/pgapi/extension"
        prefs.csrfToken = "test-csrf-token"
        prefs.xmpEditorExtensionChecked = true
        prefs.xmpEditorExtensionInstalled = true
        prefs.xmpEditorCanEdit = true
        prefs.userRole = UserRoles.ADMIN

        val requestedLimits = mutableListOf<String>()
        var cleanupCalls = 0
        var resetWorkerCalls = 0

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                val (code, body) = when (path) {
                    "/pgapi/extension/xmp/faces-review" -> {
                        requestedLimits.add(req.url.queryParameter("limit") ?: "")
                        200 to """
                            {
                              "error": null,
                              "result": {
                                "enabled": true,
                                "status": "error",
                                "problem": "Face worker paused temporarily",
                                "workerRecoverable": true,
                                "totalPending": 603,
                                "totalMatchedPending": 3,
                                "totalUnknownPending": 600,
                                "loadedUnknownPending": 500,
                                "stats": {
                                  "scannedPhotos": 120,
                                  "confirmedFaces": 10,
                                  "pendingFaces": 603,
                                  "dismissedFaces": 0
                                },
                                "knownPeople": [
                                  {"name": "Alice", "count": 5},
                                  {"name": "Bob", "count": 4},
                                  {"name": "Charlie", "count": 3}
                                ],
                                "people": [
                                  {
                                    "name": "Alice",
                                    "pendingCount": 1,
                                    "photoCount": 1,
                                    "confirmedCount": 5,
                                    "items": [{"id": "p1", "relativePath": "a.jpg", "x": 0.5, "y": 0.5, "w": 0.2, "h": 0.2, "suggestedName": "Alice", "confidence": 0.9}]
                                  },
                                  {
                                    "name": "Bob",
                                    "pendingCount": 1,
                                    "photoCount": 1,
                                    "confirmedCount": 4,
                                    "items": [{"id": "p2", "relativePath": "b.jpg", "x": 0.5, "y": 0.5, "w": 0.2, "h": 0.2, "suggestedName": "Bob", "confidence": 0.85}]
                                  },
                                  {
                                    "name": "Charlie",
                                    "pendingCount": 1,
                                    "photoCount": 1,
                                    "confirmedCount": 3,
                                    "items": [{"id": "p3", "relativePath": "c.jpg", "x": 0.5, "y": 0.5, "w": 0.2, "h": 0.2, "suggestedName": "Charlie", "confidence": 0.82}]
                                  }
                                ],
                                "unknownClusters": [],
                                "unknownSingles": [
                                  {"id": "u1", "relativePath": "u.jpg", "x": 0.4, "y": 0.4, "w": 0.2, "h": 0.2}
                                ]
                              }
                            }
                        """.trimIndent()
                    }
                    "/pgapi/extension/xmp/faces-review/cleanup" -> {
                        cleanupCalls++
                        200 to """
                            {
                              "error": null,
                              "result": {
                                "checkedPaths": 120,
                                "removedPaths": 2,
                                "removedFaces": 4,
                                "stats": {"scannedPhotos": 118, "confirmedFaces": 10, "pendingFaces": 599, "dismissedFaces": 0}
                              }
                            }
                        """.trimIndent()
                    }
                    "/pgapi/extension/xmp/faces-review/reset-worker" -> {
                        resetWorkerCalls++
                        200 to """{"error": null, "result": {"enabled": true, "status": "ready", "workerRecoverable": false}}"""
                    }
                    else -> 404 to """{"error":{"code":404,"message":"Not found"},"result":null}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code == 200) "OK" else "Not Found")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        composeRule.setContent {
            FaceReviewDialog(viewModel = vm, onDismiss = {})
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("face_review_restart_worker_button").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        assertEquals("500", requestedLimits.first())

        // Restart recoverable worker
        composeRule.onNodeWithTag("face_review_restart_worker_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { resetWorkerCalls == 1 }

        // Maintenance actions live inside the 3-dot overflow menu even when dismissedFaces == 0
        composeRule.onNodeWithTag("more_options_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("face_review_cleanup_db_item").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("face_review_restore_confirm_dialog").assertIsDisplayed()
        assertEquals(0, cleanupCalls)
        composeRule.onNodeWithTag("face_review_restore_confirm_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { cleanupCalls == 1 }

        // Person filter lives behind the TopAppBar magnifying glass icon, matching Albums & Persons tabs
        composeRule.onNodeWithTag("topbar_search_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("topbar_search_field").assertIsDisplayed().performTextInput("bob")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("face_review_person_card_Bob").assertIsDisplayed()
        composeRule.onNodeWithTag("face_review_person_card_Alice").assertDoesNotExist()
        // First click clears query; second closes search bar cleanly
        composeRule.onNodeWithTag("topbar_search_close_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("face_review_person_card_Alice").assertIsDisplayed()
        composeRule.onNodeWithTag("topbar_search_close_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("topbar_search_button").assertIsDisplayed()

        // Load more unknown faces bumps limit from 500 to 1000
        composeRule.onNodeWithTag("face_review_overview_grid")
            .performScrollToNode(hasTestTag("face_review_load_more_unknown_button"))
        composeRule.onNodeWithTag("face_review_load_more_unknown_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { requestedLimits.contains("1000") }
    }

    @Test
    fun `face review tab appears only when pending faces exist, hides on zero, and persons 3-dot menu omits face review`() {
        prefs.isLoggedIn = true
        prefs.serverUrl = ""
        prefs.xmpEditorExtensionChecked = true
        prefs.xmpEditorExtensionInstalled = true
        prefs.xmpEditorCanEdit = true
        prefs.xmpEditorFaceRecognitionEnabled = true

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.setActiveTab(com.example.ui.ActiveTab.PERSONS)

        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                com.example.ui.GalleryScreen(viewModel = vm)
            }
        }
        composeRule.waitForIdle()

        // Hidden when pending count is 0
        composeRule.onNodeWithTag("nav_tab_persons").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_tab_face_review").assertDoesNotExist()

        // Persons 3-dot overflow menu no longer includes Face Review entry
        composeRule.onNodeWithTag("more_options_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("menu_face_review").assertDoesNotExist()

        // When pending faces exist, the Face Review tab appears right next to Persons without a counter badge
        vm.updateFaceReviewPendingCount(4)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("4").assertDoesNotExist()
        composeRule.onNodeWithTag("nav_tab_face_review").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(com.example.ui.ActiveTab.FACE_REVIEW, vm.activeTab.value)
        composeRule.onNodeWithTag("face_review_tab_content").assertIsDisplayed()

        // Face Check tab has 3-dot overflow menu with Refresh, Settings, and About
        composeRule.onNodeWithTag("more_options_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("face_review_refresh_button").assertIsDisplayed()
        composeRule.onNodeWithTag("menu_about").assertIsDisplayed()
        composeRule.onNodeWithTag("menu_settings").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(com.example.ui.ActiveTab.SETTINGS, vm.activeTab.value)

        // Switch back to Face Review before dropping pending count to 0
        vm.setActiveTab(com.example.ui.ActiveTab.FACE_REVIEW)
        composeRule.waitForIdle()
        assertEquals(com.example.ui.ActiveTab.FACE_REVIEW, vm.activeTab.value)

        // Dropping pending count back to 0 hides the tab and returns to Persons
        vm.updateFaceReviewPendingCount(0)
        composeRule.waitForIdle()
        assertEquals(com.example.ui.ActiveTab.PERSONS, vm.activeTab.value)
        composeRule.onNodeWithTag("nav_tab_face_review").assertDoesNotExist()
    }

    @Test
    fun `face review tab stays hidden on Android TV even when pending faces exist`() {
        prefs.isLoggedIn = true
        prefs.serverUrl = ""
        prefs.xmpEditorExtensionChecked = true
        prefs.xmpEditorExtensionInstalled = true
        prefs.xmpEditorCanEdit = true
        prefs.xmpEditorFaceRecognitionEnabled = true

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.updateFaceReviewPendingCount(7)

        composeRule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                com.example.util.LocalIsAndroidTv provides true
            ) {
                androidx.compose.material3.MaterialTheme {
                    com.example.ui.GalleryScreen(viewModel = vm)
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("nav_tab_face_review").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [34], qualifiers = "de")
    fun `german labels use Gesichter pruefen and Auswahl aufheben`() {
        val res = ApplicationProvider.getApplicationContext<Context>().resources
        assertEquals("Gesichter prüfen", res.getString(R.string.face_review_title))
        assertEquals("Gesichter prüfen", res.getString(R.string.face_check_title))
        assertEquals("Auswahl aufheben", res.getString(R.string.face_review_clear_selection))
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h800dp")
    fun `face review detail aligns batch buttons in one row, aligns card badges, and provides 3 per-card icon actions`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.xmpEditorBasePath = "/pgapi/extension"
        prefs.csrfToken = "test-csrf-token"
        prefs.xmpEditorExtensionChecked = true
        prefs.xmpEditorExtensionInstalled = true
        prefs.xmpEditorCanEdit = true

        val decideBodies = mutableListOf<String>()
        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val (code, body) = when (req.url.encodedPath) {
                    "/pgapi/extension/xmp/faces-review" -> 200 to """
                        {
                          "error": null,
                          "result": {
                            "enabled": true,
                            "status": "ready",
                            "totalPending": 1,
                            "totalMatchedPending": 1,
                            "totalUnknownPending": 0,
                            "knownPeople": [
                              {"name": "Dasha", "count": 12},
                              {"name": "Anna", "count": 8}
                            ],
                            "people": [
                              {
                                "name": "Dasha",
                                "pendingCount": 1,
                                "photoCount": 1,
                                "confirmedCount": 12,
                                "items": [
                                  {
                                    "id": "p1",
                                    "relativePath": "Dasha/photo1.jpg",
                                    "x": 0.5,
                                    "y": 0.5,
                                    "w": 0.25,
                                    "h": 0.25,
                                    "suggestedName": "Dasha",
                                    "confidence": 0.64
                                  }
                                ]
                              }
                            ],
                            "unknownClusters": [],
                            "unknownSingles": []
                          }
                        }
                    """.trimIndent()
                    "/pgapi/extension/xmp/faces-review/decide" -> {
                        val buffer = okio.Buffer()
                        req.body?.writeTo(buffer)
                        decideBodies.add(buffer.readUtf8())
                        200 to """{"error": null, "result": {"confirmed": 1, "dismissed": 0, "failed": 0}}"""
                    }
                    else -> 404 to """{"error":{"code":404,"message":"Not found"},"result":null}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code == 200) "OK" else "Not Found")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        // Thumbnail preview URL omits minSize so full-photo toggle uses fast cached thumbnail
        val fastUrl = vm.getXmpPreviewUrl("Dasha/photo1.jpg")
        assertFalse("Preview URL should use fast thumbnail without minSize", fastUrl.contains("minSize="))

        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                com.example.ui.FaceReviewTabContent(viewModel = vm)
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("face_review_person_card_Dasha").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        // Open Dasha's person detail view
        composeRule.onNodeWithTag("face_review_person_card_Dasha").performClick()
        composeRule.waitForIdle()

        // 1. All 3 batch buttons align on the exact same horizontal row
        val confirmBounds = composeRule.onNodeWithTag("face_review_confirm_button")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val otherBounds = composeRule.onNodeWithTag("face_review_other_person_toggle")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val dismissBounds = composeRule.onNodeWithTag("face_review_dismiss_button")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(confirmBounds.center.y, otherBounds.center.y, 4f)
        assertEquals(confirmBounds.center.y, dismissBounds.center.y, 4f)

        // 2. Selected checkmark, confidence %, and full/face toggle share the same vertical center
        val selBounds = composeRule.onNodeWithTag("face_review_selected_badge_p1", useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val confBounds = composeRule.onNodeWithTag("face_review_confidence_p1", useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val toggleBounds = composeRule.onNodeWithTag("face_review_toggle_full_p1", useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val fullscreenBounds = composeRule.onNodeWithTag("face_review_fullscreen_p1", useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(selBounds.center.y, confBounds.center.y, 4f)
        assertEquals(selBounds.center.y, toggleBounds.center.y, 4f)
        assertEquals(selBounds.center.y, fullscreenBounds.center.y, 4f)
        assertTrue("Fullscreen button must sit to the right of full/crop toggle", fullscreenBounds.left >= toggleBounds.right - 2f)

        // Tapping fullscreen icon opens zoomable fullscreen preview and closes cleanly
        composeRule.onNodeWithTag("face_review_fullscreen_p1", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("face_review_fullscreen_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("face_review_fullscreen_close_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("face_review_fullscreen_dialog").assertDoesNotExist()

        // 3. Per-card 3-icon row has Accept, Other person, Reject all aligned on one row
        val cardConfirm = composeRule.onNodeWithTag("face_review_card_confirm_p1", useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val cardOther = composeRule.onNodeWithTag("face_review_card_other_person_p1", useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val cardDismiss = composeRule.onNodeWithTag("face_review_card_dismiss_p1", useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(cardConfirm.center.y, cardOther.center.y, 4f)
        assertEquals(cardConfirm.center.y, cardDismiss.center.y, 4f)

        // Tapping per-card Other person icon opens the single-face assign dialog and submits decision
        composeRule.onNodeWithTag("face_review_card_other_person_p1", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("face_review_single_assign_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("face_review_single_assign_input").performTextInput("Anna")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("face_review_single_assign_confirm_button").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) { decideBodies.isNotEmpty() }
        assertTrue(decideBodies.first().contains("\"name\":\"Anna\""))
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h800dp")
    fun `xmp metadata editor hides conflict warning, aligns 3 face buttons in one row, and keeps save button reachable`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.xmpEditorBasePath = "/pgapi/extension"
        prefs.csrfToken = "test-csrf-token"
        prefs.xmpEditorExtensionChecked = true
        prefs.xmpEditorExtensionInstalled = true
        prefs.xmpEditorCanEdit = true
        prefs.xmpEditorFaceRecognitionEnabled = true

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val (code, body) = when {
                    req.url.encodedPath.startsWith("/pgapi/extension/xmp/photo") -> 200 to """
                        {
                          "error": null,
                          "result": {
                            "relativePath": "Wedding/002.jpg",
                            "delimiter": "|",
                            "tags": ["Dasha", "Matthias", "2018"],
                            "folderTags": [],
                            "rating": 4,
                            "conflictStatus": "conflict",
                            "faces": {
                              "enabled": true,
                              "regions": [
                                {"name": "Dasha", "x": 0.42, "y": 0.34, "w": 0.14, "h": 0.18, "unsaved": false},
                                {"name": "Matthias", "x": 0.56, "y": 0.25, "w": 0.14, "h": 0.18, "unsaved": false}
                              ],
                              "suggestions": []
                            }
                          }
                        }
                    """.trimIndent()
                    req.url.encodedPath == "/pgapi/extension/xmp/taxonomy" -> 200 to """
                        {"error": null, "result": {"delimiter": "|", "allTags": ["2018", "Dasha", "Matthias"], "counts": {}, "lastFive": ["2026", "2018"]}}
                    """.trimIndent()
                    req.url.encodedPath == "/pgapi/extension/xmp/faces-people" -> 200 to """
                        {"error": null, "result": {"people": [{"name": "Dasha", "count": 10}, {"name": "Matthias", "count": 10}]}}
                    """.trimIndent()
                    else -> 404 to """{"error":{"code":404,"message":"Not found"},"result":null}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code == 200) "OK" else "Not Found")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val media = ApiMedia(
            id = 42,
            name = "2018_05_09_hochzeit_kopenhagen_002.jpg",
            metadata = ApiMediaMetadata(),
            parentPath = "Wedding"
        )

        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                com.example.ui.XmpMetadataEditorDialog(
                    media = media,
                    viewModel = vm,
                    onDismiss = {}
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("xmp_faces_toolbar_row").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        // Conflict warning must be completely absent even when API reports conflictStatus = "conflict"
        composeRule.onNodeWithTag("xmp_conflict_warning").assertDoesNotExist()

        // All 3 face action buttons share a single horizontal row
        val toggleBounds = composeRule.onNodeWithTag("xmp_faces_toggle_boxes_button")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val addBounds = composeRule.onNodeWithTag("xmp_faces_add_button")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val rescanBounds = composeRule.onNodeWithTag("xmp_faces_rescan_button")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(toggleBounds.center.y, addBounds.center.y, 4f)
        assertEquals(toggleBounds.center.y, rescanBounds.center.y, 4f)

        // Close button is placed on the left side of the TopAppBar (to the left of the title)
        val closeBounds = composeRule.onNodeWithTag("xmp_editor_close_button")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val titleBounds = composeRule.onNodeWithText(context.getString(R.string.edit_metadata))
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("Close button should be on the left of the title", closeBounds.right <= titleBounds.left + 8f)

        // Face person pills & bottom Save button remain reachable without getting clipped
        composeRule.onNodeWithTag("xmp_face_pill_region_0").assertIsDisplayed()
        composeRule.onNodeWithTag("xmp_face_pill_region_1").assertIsDisplayed()
        composeRule.onNodeWithTag("xmp_editor_save_button").assertIsDisplayed().assertIsEnabled()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h800dp")
    fun `batch metadata editor renders common and partial tags distinctly and applies partial tag on tap`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.xmpEditorBasePath = "/pgapi/extension"
        prefs.csrfToken = "test-csrf-token"

        val vm = GalleryViewModel(context.applicationContext as Application)
        val selected = listOf(
            ApiMedia(
                id = 1,
                name = "sunset.jpg",
                metadata = ApiMediaMetadata(keywords = listOf("Vacation", "Beach")),
                parentPath = "Trip"
            ),
            ApiMedia(
                id = 2,
                name = "mountain.jpg",
                metadata = ApiMediaMetadata(keywords = listOf("Vacation", "Alps")),
                parentPath = "Trip"
            )
        )

        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                BatchXmpMetadataEditorDialog(
                    initialMedia = selected,
                    viewModel = vm,
                    onDismiss = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Close button is placed on the left side of the TopAppBar (to the left of the title)
        val batchCloseBounds = composeRule.onNodeWithTag("batch_xmp_close_button")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val batchTitleBounds = composeRule.onNodeWithText(context.getString(R.string.batch_edit_metadata))
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("Batch close button should be on the left of the title", batchCloseBounds.right <= batchTitleBounds.left + 8f)

        // Common tag (on 2/2 images) renders as solid common tag; partial tags (1/2) render as partial
        composeRule.onNodeWithTag("batch_tag_common_Vacation").assertIsDisplayed()
        composeRule.onNodeWithTag("batch_tag_partial_Beach").assertIsDisplayed()
        composeRule.onNodeWithTag("batch_tag_partial_Alps").assertIsDisplayed()
        composeRule.onNodeWithTag("batch_xmp_partial_hint").assertIsDisplayed()

        // Save starts disabled until user changes something
        composeRule.onNodeWithTag("batch_xmp_save_button").assertIsDisplayed().assertIsNotEnabled()

        // Tapping partial tag "Beach" promotes it to apply to all images (becomes common & enables Save)
        composeRule.onNodeWithTag("batch_tag_partial_Beach").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("batch_tag_common_Beach").assertIsDisplayed()
        composeRule.onNodeWithTag("batch_tag_partial_Beach").assertDoesNotExist()
        composeRule.onNodeWithTag("batch_xmp_save_button").assertIsEnabled()

        // Tapping partial remove on "Alps" removes it and keeps Save enabled
        composeRule.onNodeWithTag("batch_tag_partial_remove_Alps").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("batch_tag_partial_Alps").assertDoesNotExist()
        composeRule.onNodeWithTag("batch_xmp_save_button").assertIsEnabled()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h800dp")
    fun `batch metadata editor allows clearing rating from KEEP state and prunes stale addTags on item removal`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.xmpEditorBasePath = "/pgapi/extension"
        prefs.csrfToken = "test-csrf-token"

        val vm = GalleryViewModel(context.applicationContext as Application)
        val selected = listOf(
            ApiMedia(
                id = 1,
                name = "sunset.jpg",
                metadata = ApiMediaMetadata(keywords = listOf("Vacation", "Beach")),
                parentPath = "Trip"
            ),
            ApiMedia(
                id = 2,
                name = "mountain.jpg",
                metadata = ApiMediaMetadata(keywords = listOf("Vacation", "Alps")),
                parentPath = "Trip"
            )
        )

        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                BatchXmpMetadataEditorDialog(
                    initialMedia = selected,
                    viewModel = vm,
                    onDismiss = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Promote partial tag "Alps" so addTags = ["Alps"], enabling Save
        composeRule.onNodeWithTag("batch_tag_partial_Alps").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("batch_xmp_save_button").assertIsEnabled()

        // Removing sunset.jpg leaves only mountain.jpg which already has "Alps", pruning stale addTags -> Save disabled again
        composeRule.onNodeWithTag("batch_xmp_remove_sunset.jpg").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("batch_xmp_save_button").assertIsNotEnabled()

        // Clear rating button is directly reachable from KEEP state and enables Save
        composeRule.onNodeWithTag("xmp_rating_clear_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("batch_xmp_save_button").assertIsEnabled()
    }

    @Test
    fun `face coordinate parsing and box adjustment safely sanitize NaN and non-finite inputs`() {
        val faces = XmpEditorHelper.parsePhotoFaces(
            mapOf(
                "enabled" to true,
                "regions" to listOf(
                    mapOf("name" to "BadNaN", "x" to Double.NaN, "y" to 0.5, "w" to 0.2, "h" to 0.2),
                    mapOf("name" to "Valid", "x" to 1.4, "y" to -0.2, "w" to 0.25, "h" to 0.3)
                ),
                "suggestions" to listOf(
                    mapOf("id" to "sBad", "x" to 0.5, "y" to Double.POSITIVE_INFINITY, "w" to 0.2, "h" to 0.2),
                    mapOf("id" to "sOk", "x" to 0.4, "y" to 0.5, "w" to 0.2, "h" to 0.2, "confidence" to Double.NaN)
                )
            )
        )
        assertEquals(1, faces.regions.size)
        assertEquals("Valid", faces.regions.first().name)
        assertEquals(1f, faces.regions.first().x, 0.001f)
        assertEquals(0f, faces.regions.first().y, 0.001f)
        assertEquals(1, faces.suggestions.size)
        assertEquals("sOk", faces.suggestions.first().id)
        assertEquals(0f, faces.suggestions.first().confidence, 0.001f)

        val adjusted = XmpEditorHelper.adjustFaceBox(
            x = Float.NaN,
            y = 0.5f,
            w = 0.2f,
            h = Float.POSITIVE_INFINITY,
            mode = "move",
            dxNorm = Float.NaN,
            dyNorm = 0.1f
        )
        assertTrue(adjusted.x.isFinite() && adjusted.y.isFinite())
        assertTrue(adjusted.w.isFinite() && adjusted.h.isFinite())
        assertFalse(XmpEditorHelper.isSameFaceBox(Float.NaN, 0.5f, 0.2f, 0.2f, 0.5f, 0.5f, 0.2f, 0.2f))
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h800dp")
    fun `face review unknown faces aligns name input, icon accept, and icon reject in one row`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.xmpEditorBasePath = "/pgapi/extension"
        prefs.csrfToken = "test-csrf-token"
        prefs.xmpEditorExtensionChecked = true
        prefs.xmpEditorExtensionInstalled = true
        prefs.xmpEditorCanEdit = true
        prefs.xmpEditorFaceRecognitionEnabled = true

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val body = when {
                    req.url.encodedPath == "/pgapi/extension/xmp/faces-review" -> """
                        {
                          "error": null,
                          "result": {
                            "enabled": true,
                            "totalPending": 2,
                            "people": [],
                            "unknownClusters": [],
                            "unknownSingles": [
                              {"id": "u1", "relativePath": "Trip/img1.jpg", "fileName": "img1.jpg", "folderName": "Trip", "x": 0.4, "y": 0.4, "w": 0.2, "h": 0.2, "confidence": 0.0},
                              {"id": "u2", "relativePath": "Trip/img2.jpg", "fileName": "img2.jpg", "folderName": "Trip", "x": 0.5, "y": 0.5, "w": 0.2, "h": 0.2, "confidence": 0.0}
                            ],
                            "knownPeople": [{"name": "Alice", "count": 5}]
                          }
                        }
                    """.trimIndent()
                    else -> """{"error": null, "result": {}}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                com.example.ui.FaceReviewTabContent(viewModel = vm)
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("face_review_singles_card").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        composeRule.onNodeWithTag("face_review_singles_card").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("face_review_unknown_actions_row").assertIsDisplayed()
        val inputBounds = composeRule.onNodeWithTag("face_review_assign_person_input")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val acceptBounds = composeRule.onNodeWithTag("face_review_assign_confirm_button")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val rejectBounds = composeRule.onNodeWithTag("face_review_dismiss_button")
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot

        // Name input, accept icon, and reject icon all share one horizontal row left-to-right
        assertEquals(inputBounds.center.y, acceptBounds.center.y, 12f)
        assertEquals(inputBounds.center.y, rejectBounds.center.y, 12f)
        assertTrue("Accept icon should sit to the right of input", acceptBounds.left >= inputBounds.right - 2f)
        assertTrue("Reject icon should sit to the right of accept icon", rejectBounds.left >= acceptBounds.right - 2f)

        // Accept and Reject use icons only (no button text labels)
        composeRule.onNodeWithText(context.getString(R.string.face_review_assign_confirm)).assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.face_review_dismiss)).assertDoesNotExist()

        // Selecting a face and typing a name enables both icon actions
        composeRule.onNodeWithTag("face_review_assign_confirm_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("face_review_dismiss_button").assertIsNotEnabled()

        composeRule.onNodeWithTag("face_review_item_u1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("face_review_dismiss_button").assertIsEnabled()
        composeRule.onNodeWithTag("face_review_assign_confirm_button").assertIsNotEnabled()

        composeRule.onNodeWithTag("face_review_assign_person_input").performTextInput("Alice")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("face_review_assign_confirm_button").assertIsEnabled()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h800dp")
    fun `metadata editor and batch metadata editor close buttons react reliably with touch micro-movement`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.xmpEditorBasePath = "/pgapi/extension"
        prefs.csrfToken = "test-csrf-token"

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val body = when {
                    req.url.encodedPath.startsWith("/pgapi/extension/xmp/photo") -> """
                        {
                          "error": null,
                          "result": {
                            "relativePath": "Trip/sunset.jpg",
                            "delimiter": "|",
                            "tags": ["Vacation"],
                            "folderTags": [],
                            "rating": 3,
                            "faces": {"enabled": false, "regions": [], "suggestions": []}
                          }
                        }
                    """.trimIndent()
                    req.url.encodedPath == "/pgapi/extension/xmp/taxonomy" -> """
                        {"error": null, "result": {"delimiter": "|", "allTags": ["Vacation"], "counts": {}, "lastFive": []}}
                    """.trimIndent()
                    else -> """{"error": null, "result": {"people": []}}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val media = ApiMedia(
            id = 1,
            name = "sunset.jpg",
            metadata = ApiMediaMetadata(keywords = listOf("Vacation")),
            parentPath = "Trip"
        )
        var showSingle = androidx.compose.runtime.mutableStateOf(true)
        var showBatch = androidx.compose.runtime.mutableStateOf(false)
        var singleDismissed = false
        var batchDismissed = false
        var backgroundClicked = false

        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    // Underlying clickable screen that must NOT receive touches while modal is open
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable { backgroundClicked = true }
                    )
                    if (showSingle.value) {
                        com.example.ui.XmpMetadataEditorDialog(
                            media = media,
                            viewModel = vm,
                            onDismiss = {
                                singleDismissed = true
                                showSingle.value = false
                            }
                        )
                    }
                    if (showBatch.value) {
                        BatchXmpMetadataEditorDialog(
                            initialMedia = listOf(media),
                            viewModel = vm,
                            onDismiss = {
                                batchDismissed = true
                                showBatch.value = false
                            }
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Realistic touch with finger micro-movement (ACTION_MOVE between DOWN and UP) on single editor left close button
        composeRule.onNodeWithTag("xmp_editor_close_button").assertIsDisplayed().performTouchInput {
            down(center)
            moveBy(Offset(4f, 3f))
            up()
        }
        composeRule.waitForIdle()
        assertTrue("Single metadata editor close button must react even with touch micro-movement", singleDismissed)
        assertFalse("Modal touch must not leak to underlying background", backgroundClicked)

        // Now test Batch (multi-edit) metadata editor left close button with touch micro-movement
        showBatch.value = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("batch_xmp_close_button").assertIsDisplayed().performTouchInput {
            down(center)
            moveBy(Offset(4f, 3f))
            up()
        }
        composeRule.waitForIdle()
        assertTrue("Batch metadata editor close button must react even with touch micro-movement", batchDismissed)
        assertFalse("Batch modal touch must not leak to underlying background", backgroundClicked)
    }

    @Test
    fun `savePhotoMetadata refreshes stale CSRF and Set-Cookie on 403 retry and throws when saved is false`() {
        prefs.xmpEditorBasePath = "/pgapi/extension"
        prefs.csrfToken = "stale-csrf-token"
        prefs.cookies = "pigallery2-session=old-sess; _csrf=old-secret"

        var postAttempts = 0
        var csrfRefreshCalls = 0
        val receivedCsrfHeaders = mutableListOf<String?>()
        val receivedCookies = mutableListOf<String?>()

        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    req.method == "POST" && path == "/pgapi/extension/xmp/photo/Trip/beach.jpg" -> {
                        postAttempts++
                        receivedCsrfHeaders.add(req.header("CSRF-Token"))
                        receivedCookies.add(req.header("Cookie"))
                        if (postAttempts == 1) {
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(403)
                                .message("Forbidden")
                                .body("""{"error":{"code":403,"message":"invalid csrf token"}}""".toResponseBody("application/json".toMediaType()))
                                .build()
                        } else {
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body("""{"error":null,"result":{"saved":true,"tags":["Summer"],"rating":5}}""".toResponseBody("application/json".toMediaType()))
                                .build()
                        }
                    }
                    req.method == "GET" && path == "/pgapi/user/me" -> {
                        csrfRefreshCalls++
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .addHeader("Set-Cookie", "_csrf=fresh-secret; Path=/; HttpOnly")
                            .addHeader("CSRF-Token", "fresh-csrf-token")
                            .body("""{"error":null,"result":{"id":1,"name":"alice","role":3,"csrfToken":"fresh-csrf-token"}}""".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    req.method == "POST" && path == "/pgapi/extension/xmp/photo/Trip/fail.jpg" -> {
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("""{"error":null,"result":{"saved":false,"error":"ExifTool write failed"}}""".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    else -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("""{"error":{"code":404,"message":"Not found"}}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        val result = api.xmpEditorApi.savePhotoMetadata(
            serverUrl = "https://gallery.example.org",
            relativePath = "Trip/beach.jpg",
            cookies = prefs.cookies ?: "",
            apiPrefix = "/pgapi",
            tags = listOf("Summer"),
            newlyAdded = listOf("Summer"),
            rating = 5,
            faces = null
        )

        assertTrue(result.saved)
        assertEquals(2, postAttempts)
        assertEquals(1, csrfRefreshCalls)
        assertEquals("stale-csrf-token", receivedCsrfHeaders[0])
        assertEquals("fresh-csrf-token", receivedCsrfHeaders[1])
        assertTrue(
            "Retried POST must include merged _csrf cookie from Set-Cookie",
            receivedCookies[1]?.contains("_csrf=fresh-secret") == true
        )
        assertTrue(
            "Retried POST must preserve session cookie",
            receivedCookies[1]?.contains("pigallery2-session=old-sess") == true
        )
        assertEquals("fresh-csrf-token", prefs.csrfToken)

        // Verify saved == false throws IOException instead of falsely reporting success
        var threwOnSavedFalse = false
        try {
            api.xmpEditorApi.savePhotoMetadata(
                serverUrl = "https://gallery.example.org",
                relativePath = "Trip/fail.jpg",
                cookies = prefs.cookies ?: "",
                apiPrefix = "/pgapi",
                tags = listOf("Summer"),
                newlyAdded = emptyList(),
                rating = 3,
                faces = null
            )
        } catch (e: java.io.IOException) {
            threwOnSavedFalse = e.message?.contains("ExifTool write failed") == true
        }
        assertTrue("savePhotoMetadata must throw IOException when server returns saved=false", threwOnSavedFalse)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp")
    fun `xmp metadata editor scrolls vertically over photo preview and reacts to zoom and rating buttons`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.xmpEditorBasePath = "/pgapi/extension"
        prefs.csrfToken = "test-csrf-token"
        prefs.xmpEditorExtensionChecked = true
        prefs.xmpEditorExtensionInstalled = true
        prefs.xmpEditorCanEdit = true
        prefs.xmpEditorFaceRecognitionEnabled = true

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val body = when {
                    req.url.encodedPath.startsWith("/pgapi/extension/xmp/photo") -> """
                        {
                          "error": null,
                          "result": {
                            "relativePath": "Trip/portrait.jpg",
                            "delimiter": "|",
                            "tags": ["Tag1", "Tag2", "Tag3", "Tag4", "Tag5", "Tag6", "Tag7", "Tag8"],
                            "folderTags": ["FolderTag1", "FolderTag2"],
                            "rating": 2,
                            "faces": {
                              "enabled": true,
                              "status": "ready",
                              "regions": [
                                {"name": "Alice", "x": 0.4, "y": 0.4, "w": 0.2, "h": 0.2},
                                {"name": "Bob", "x": 0.7, "y": 0.4, "w": 0.2, "h": 0.2}
                              ],
                              "suggestions": []
                            }
                          }
                        }
                    """.trimIndent()
                    req.url.encodedPath == "/pgapi/extension/xmp/taxonomy" -> """
                        {"error": null, "result": {"delimiter": "|", "allTags": ["Tag1", "Tag2", "Summer", "Travel"], "counts": {}, "lastFive": ["Summer", "Travel"]}}
                    """.trimIndent()
                    else -> """{"error": null, "result": {"people": [{"name": "Alice", "count": 5}, {"name": "Bob", "count": 3}]}}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val media = ApiMedia(
            id = 77,
            name = "portrait.jpg",
            metadata = ApiMediaMetadata(keywords = listOf("Tag1"), rating = 2),
            parentPath = "Trip"
        )

        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                com.example.ui.XmpMetadataEditorDialog(
                    media = media,
                    viewModel = vm,
                    onDismiss = {}
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("xmp_photo_preview_surface").assertIsDisplayed()
                composeRule.onNodeWithTag("xmp_faces_toolbar_row").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        // Zoom buttons sit outside the drag surface and react immediately
        composeRule.onNodeWithTag("xmp_zoom_in_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("xmp_zoom_reset_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // Measure toolbar Y position before swiping upward directly on the photo preview surface
        val toolbarBeforeY = composeRule.onNodeWithTag("xmp_faces_toolbar_row")
            .fetchSemanticsNode().boundsInRoot.top

        // Swipe vertically upward starting on the photo preview (at zoom=1x, outside any face box)
        composeRule.onNodeWithTag("xmp_photo_preview_surface").performTouchInput {
            swipeUp(
                startY = bottom - 8f,
                endY = top + 8f,
                durationMillis = 200
            )
        }
        composeRule.waitForIdle()

        val toolbarAfterY = composeRule.onNodeWithTag("xmp_faces_toolbar_row")
            .fetchSemanticsNode().boundsInRoot.top
        assertTrue(
            "Swiping vertically on photo preview must scroll the metadata editor (before=$toolbarBeforeY, after=$toolbarAfterY)",
            toolbarAfterY < toolbarBeforeY - 10f
        )

        // Rating star button below the fold can be scrolled to and clicked reliably
        composeRule.onNodeWithTag("xmp_star_5").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("xmp_editor_save_button").assertIsDisplayed().assertIsEnabled()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h800dp")
    fun `xmp metadata editor save commits pending tag, reloads image version, patches activeMediaList, and refreshes PiGallery2 DB`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.xmpEditorBasePath = "/pgapi/extension"
        prefs.csrfToken = "test-csrf-token"
        prefs.cookies = "pigallery2-session=abc"
        prefs.xmpEditorExtensionChecked = true
        prefs.xmpEditorExtensionInstalled = true
        prefs.xmpEditorCanEdit = true

        val capturedSaveBody = java.util.concurrent.atomic.AtomicReference("")
        val galleryDirRequests = java.util.concurrent.CopyOnWriteArrayList<okhttp3.Request>()
        val allRequests = java.util.concurrent.CopyOnWriteArrayList<String>()

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                allRequests.add("${req.method} $path")
                val body = when {
                    req.method == "GET" && path == "/pgapi/extension/xmp/photo/Trip/sunset.jpg" -> """
                        {
                          "error": null,
                          "result": {
                            "relativePath": "Trip/sunset.jpg",
                            "delimiter": "|",
                            "tags": ["Vacation"],
                            "folderTags": [],
                            "rating": 3,
                            "faces": {"enabled": false, "regions": [], "suggestions": []}
                          }
                        }
                    """.trimIndent()
                    req.method == "POST" && path == "/pgapi/extension/xmp/photo/Trip/sunset.jpg" -> {
                        val buffer = okio.Buffer()
                        req.body?.writeTo(buffer)
                        capturedSaveBody.set(buffer.readUtf8())
                        """
                        {
                          "error": null,
                          "result": {
                            "saved": true,
                            "tags": ["Vacation", "GoldenHour"],
                            "rating": 5,
                            "faces": {"enabled": false, "regions": [], "suggestions": []}
                          }
                        }
                        """.trimIndent()
                    }
                    req.method == "GET" && path == "/pgapi/extension/xmp/taxonomy" -> """
                        {"error": null, "result": {"delimiter": "|", "allTags": ["Vacation"], "counts": {}, "lastFive": []}}
                    """.trimIndent()
                    req.method == "GET" && path == "/pgapi/extension/xmp/faces-people" -> """
                        {"error": null, "result": {"people": []}}
                    """.trimIndent()
                    req.method == "GET" && path.startsWith("/pgapi/gallery/content/Trip") -> {
                        galleryDirRequests.add(req)
                        """
                        {
                          "error": null,
                          "result": {
                            "directory": {
                              "id": 10,
                              "name": "Trip",
                              "path": ".",
                              "lastModified": 1700000100,
                              "lastScanned": 1700000100,
                              "media": [
                                {
                                  "id": 99,
                                  "name": "sunset.jpg",
                                  "metadata": {
                                    "keywords": ["Vacation", "GoldenHour"],
                                    "rating": 5,
                                    "size": {"width": 1600, "height": 1200}
                                  }
                                }
                              ],
                              "directories": []
                            }
                          }
                        }
                        """.trimIndent()
                    }
                    else -> """{"error": null, "result": {}}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val initialMedia = ApiMedia(
            id = 99,
            name = "sunset.jpg",
            metadata = ApiMediaMetadata(keywords = listOf("Vacation"), rating = 3),
            parentPath = "Trip"
        )
        vm.selectMedia(initialMedia, listOf(initialMedia))
        assertEquals(0L, vm.mediaReloadVersions.value["Trip/sunset.jpg"] ?: 0L)

        val onSavedCalled = java.util.concurrent.atomic.AtomicBoolean(false)
        val onDismissCalled = java.util.concurrent.atomic.AtomicBoolean(false)

        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                com.example.ui.XmpMetadataEditorDialog(
                    media = initialMedia,
                    viewModel = vm,
                    onDismiss = { onDismissCalled.set(true) },
                    onSaved = { onSavedCalled.set(true) }
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("xmp_add_tag_input").performScrollTo().assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        // Change rating to 5 and type a pending tag WITHOUT clicking Done/Add first
        composeRule.onNodeWithTag("xmp_star_5").performScrollTo().performClick()
        composeRule.onNodeWithTag("xmp_add_tag_input").performScrollTo().performTextInput("GoldenHour")
        composeRule.waitForIdle()

        // Clicking Save directly must commit the pending typed tag + rating
        composeRule.onNodeWithTag("xmp_editor_save_button").assertIsEnabled().performClick()

        try {
            composeRule.waitUntil(timeoutMillis = 5_000) {
                onSavedCalled.get() && galleryDirRequests.isNotEmpty()
            }
        } catch (t: Throwable) {
            throw AssertionError(
                "Timed out: onSaved=${onSavedCalled.get()}, onDismiss=${onDismissCalled.get()}, " +
                    "galleryDirRequests=${galleryDirRequests.size}, capturedSaveBody='${capturedSaveBody.get()}', " +
                    "reloadVersions=${vm.mediaReloadVersions.value}, requests=$allRequests",
                t
            )
        }
        composeRule.waitForIdle()
        assertFalse("Editor must stay open after save so user can swipe to next image directly", onDismissCalled.get())
        composeRule.onNodeWithTag("xmp_editor_save_button").assertIsDisplayed().assertIsEnabled()

        val postBody = capturedSaveBody.get()
        assertTrue("Save POST must include pending typed tag GoldenHour (body=$postBody)", postBody.contains("GoldenHour"))
        assertTrue("Save POST must include rating 5 (body=$postBody)", postBody.contains("\"rating\":5"))

        // Reload version bumped so MediaViewerDialog re-fetches image pixels from server
        assertTrue(
            "mediaReloadVersions must increment for saved photo",
            (vm.mediaReloadVersions.value["Trip/sunset.jpg"] ?: 0L) > 0L
        )

        // Both selectedMedia and activeMediaList are updated immediately with new tags and rating
        val updatedSelected = vm.selectedMedia.value
        assertEquals(listOf("Vacation", "GoldenHour"), updatedSelected?.metadata?.keywords)
        assertEquals(5, updatedSelected?.metadata?.rating)
        val updatedActive = vm.activeMediaList.value.firstOrNull { it.name == "sunset.jpg" }
        assertEquals(listOf("Vacation", "GoldenHour"), updatedActive?.metadata?.keywords)
        assertEquals(5, updatedActive?.metadata?.rating)

        // Parent directory in PiGallery2 DB was force-refreshed without stale klm/kls delta query params
        val dirReq = galleryDirRequests.first()
        assertEquals(null, dirReq.url.queryParameter("klm"))
        assertEquals(null, dirReq.url.queryParameter("kls"))
        assertTrue(
            "Directory DB refresh must bypass HTTP cache",
            dirReq.cacheControl.noCache
        )

        // Closing after save must dismiss immediately without an unsaved-changes dialog
        composeRule.onNodeWithTag("xmp_editor_close_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("xmp_unsaved_dialog").assertDoesNotExist()
        assertTrue("Close button must dismiss editor cleanly after save", onDismissCalled.get())
    }

    @Test
    fun `parseKnownPeople supports string and object entries and deduplicates case-insensitively`() {
        val mixed = listOf(
            "Alice",
            mapOf("name" to "alice", "count" to 7),
            mapOf("name" to "Bob", "count" to 3),
            "  Charlie  ",
            "",
            mapOf("name" to "bob", "count" to 1)
        )
        val parsed = XmpEditorHelper.parseKnownPeople(mixed)
        assertEquals(3, parsed.size)
        assertEquals("alice", parsed[0].name)
        assertEquals(7, parsed[0].count)
        assertEquals("Bob", parsed[1].name)
        assertEquals(3, parsed[1].count)
        assertEquals("Charlie", parsed[2].name)
        assertEquals(0, parsed[2].count)
    }

    @Test
    fun `parsePhotoFaces unwraps nested faces payload and parseFaceReviewOverview computes fallback totalPending`() {
        val nestedFacesPayload = mapOf(
            "faces" to mapOf(
                "enabled" to true,
                "status" to "ready",
                "regions" to listOf(
                    mapOf("id" to "r1", "name" to "Alice", "x" to 0.5, "y" to 0.5, "w" to 0.2, "h" to 0.2)
                ),
                "suggestions" to listOf(
                    mapOf("id" to "s1", "x" to 0.2, "y" to 0.3, "w" to 0.15, "h" to 0.15, "suggestedName" to "Bob", "confidence" to 0.88),
                    mapOf("id" to "s1", "x" to 0.2, "y" to 0.3, "w" to 0.15, "h" to 0.15, "suggestedName" to "Bob", "confidence" to 0.88)
                )
            )
        )
        val faces = XmpEditorHelper.parsePhotoFaces(nestedFacesPayload)
        assertTrue(faces.enabled)
        assertEquals(1, faces.regions.size)
        assertEquals("Alice", faces.regions[0].name)
        assertEquals(1, faces.suggestions.size)
        assertEquals("s1", faces.suggestions[0].id)

        val overviewMap = mapOf(
            "enabled" to true,
            "status" to "ready",
            "knownPeople" to listOf("Alice", "Bob"),
            "people" to listOf(
                mapOf(
                    "name" to "Alice",
                    "items" to listOf(
                        mapOf("id" to "f1", "relativePath" to "/Trip/a.jpg", "x" to 0.5, "y" to 0.5, "w" to 0.2, "h" to 0.2),
                        mapOf("id" to "f1", "relativePath" to "/Trip/a.jpg", "x" to 0.5, "y" to 0.5, "w" to 0.2, "h" to 0.2)
                    )
                )
            ),
            "unknownSingles" to listOf(
                mapOf("id" to "u1", "relativePath" to "./Trip/b.jpg", "x" to 0.4, "y" to 0.4, "w" to 0.2, "h" to 0.2)
            )
        )
        val overview = XmpEditorHelper.parseFaceReviewOverview(overviewMap)
        assertEquals(2, overview.totalPending)
        assertEquals(1, overview.people.first().items.size)
        assertEquals("Trip/a.jpg", overview.people.first().items.first().relativePath)
        assertEquals("Trip/b.jpg", overview.unknownSingles.first().relativePath)
        assertEquals(listOf("Alice", "Bob"), overview.knownPeople.map { it.name })
    }

    @Test
    fun `detectCapabilities fast-paths standard endpoint without extra ui-config call`() {
        val requestedPaths = mutableListOf<String>()
        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                requestedPaths.add(path)
                val body = if (path == "/pgapi/extension/xmp/capabilities") {
                    """{"error": null, "result": {"name": "PiGallery2XMPEditor", "canEdit": true, "minEditRole": 2, "userRole": 4, "maxBatchSize": 250, "faceRecognitionEnabled": true}}"""
                } else {
                    """{"error": {"message": "Not found"}}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(if (path == "/pgapi/extension/xmp/capabilities") 200 else 404)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val caps = api.xmpEditorApi.detectCapabilities("https://gallery.example.org", "c=1", "/pgapi")
        assertTrue(caps.installed)
        assertTrue(caps.canEdit)
        assertEquals(250, caps.maxBatchSize)
        assertEquals(listOf("/pgapi/extension/xmp/capabilities"), requestedPaths)
    }

    @Test
    fun `submitFaceReviewDecisions fails on server failure and bumps media reload version on confirm`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = com.example.ui.GalleryViewModel(app)
        prefs.serverUrl = "https://gallery.example.org"
        prefs.apiPrefix = "/pgapi"
        prefs.isLoggedIn = true
        prefs.cookies = "pigallery2-session=abc"
        prefs.csrfToken = "csrf-ok"
        prefs.xmpEditorBasePath = "/pgapi/extension"

        val apiField = com.example.ui.GalleryViewModel::class.java.getDeclaredField("api")
        apiField.isAccessible = true
        val api = apiField.get(vm) as PiGalleryApi
        val clientField = PiGalleryApi::class.java.getDeclaredField("client")
        clientField.isAccessible = true

        var shouldFail = true
        val dirRefreshes = java.util.Collections.synchronizedList(mutableListOf<String>())
        clientField.set(
            api,
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    val path = req.url.encodedPath
                    val body = when {
                        req.method == "POST" && path == "/pgapi/extension/xmp/faces-review/decide" -> {
                            if (shouldFail) {
                                """{"error": null, "result": {"confirmed": 0, "dismissed": 0, "failed": 1, "results": [{"error": "Disk read-only"}]}}"""
                            } else {
                                """{"error": null, "result": {"confirmed": 1, "dismissed": 0, "failed": 0}}"""
                            }
                        }
                        req.method == "GET" && path.startsWith("/pgapi/gallery/content/Trip") -> {
                            dirRefreshes.add(path)
                            """{"error": null, "result": {"directory": {"id": 1, "name": "Trip", "path": ".", "media": [], "directories": []}}}"""
                        }
                        else -> """{"error": null, "result": {}}"""
                    }
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build()
        )

        val decision = XmpFaceDecision(
            id = "face-1",
            relativePath = "/Trip/portrait.jpg",
            action = "confirm",
            name = "Alice"
        )

        val failedResult = kotlinx.coroutines.runBlocking {
            vm.submitFaceReviewDecisions(listOf(decision))
        }
        assertTrue("Total server failure must return Result.failure", failedResult.isFailure)
        assertTrue(
            "Failure message should surface server error detail",
            failedResult.exceptionOrNull()?.message?.contains("Disk read-only") == true
        )
        assertEquals(0L, vm.mediaReloadVersions.value["Trip/portrait.jpg"] ?: 0L)

        shouldFail = false
        val okResult = kotlinx.coroutines.runBlocking {
            vm.submitFaceReviewDecisions(listOf(decision))
        }
        assertTrue(okResult.isSuccess)
        assertEquals(1, okResult.getOrNull()?.confirmed)
        assertTrue(
            "Confirmed face must bump mediaReloadVersions for affected photo",
            (vm.mediaReloadVersions.value["Trip/portrait.jpg"] ?: 0L) > 0L
        )
    }

    @Test
    fun `mergeLastFive deduplicates case-insensitively and autocomplete never truncates create-new option`() {
        val merged = XmpEditorHelper.mergeLastFive(
            local = listOf("Vacation", "Beach", "vacation"),
            server = listOf("VACATION", "Alps", "beach", "Mountains", "Forest", "Lake")
        )
        assertEquals(listOf("Vacation", "Beach", "Alps", "Mountains", "Forest"), merged)

        val manyTags = (1..10).map { "AlexTag$it" }
        val tagOptions = com.example.ui.buildTagAutocompleteOptions(
            query = "Alex",
            allTags = manyTags,
            folderTags = emptyList(),
            excludeTags = emptyList(),
            counts = emptyMap(),
            delimiter = "|",
            createNewLabel = { "Create \"$it\"" }
        )
        assertTrue(
            "Tag options must include CreateNew even with 10 partial matches",
            tagOptions.any { it.isCreateNew && it.value == "Alex" }
        )
        assertTrue("Tag options should fit within visible dropdown slice", tagOptions.size <= 6)

        val manyPeople = (1..10).map { XmpKnownPerson(name = "Ann Person $it", count = it) }
        val personOptions = com.example.ui.buildPersonAutocompleteOptions(
            query = "Ann",
            people = manyPeople,
            createNewLabel = { "New \"$it\"" }
        )
        assertTrue(
            "Person options must include CreateNew even with 10 partial matches",
            personOptions.any { it.isCreateNew && it.value == "Ann" }
        )
        assertTrue("Person options should fit within visible dropdown slice", personOptions.size <= 6)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h800dp")
    fun `autocomplete field onDone selects exact typed value instead of hijacking to longer prefix match`() {
        var selectedValue: String? = null
        var rawSubmitted = false
        val people = listOf(
            XmpKnownPerson(name = "Alexander", count = 20),
            XmpKnownPerson(name = "Alexandra", count = 12)
        )

        composeRule.setContent {
            var query by remember { mutableStateOf("Alex") }
            val opts = remember(query) {
                com.example.ui.buildPersonAutocompleteOptions(
                    query = query,
                    people = people,
                    createNewLabel = { "New \"$it\"" }
                )
            }
            androidx.compose.material3.MaterialTheme {
                com.example.ui.XmpAutocompleteField(
                    query = query,
                    onQueryChange = { query = it },
                    options = opts,
                    onSelect = { selectedValue = it.value },
                    placeholder = "Person",
                    inputTestTag = "test_autocomplete_input",
                    onSubmitRaw = { rawSubmitted = true }
                )
            }
        }

        composeRule.onNodeWithTag("test_autocomplete_input").performImeAction()
        composeRule.waitForIdle()

        assertEquals(
            "Pressing Done on 'Alex' must select 'Alex' (CreateNew), not hijack to 'Alexander'",
            "Alex",
            selectedValue
        )
        assertFalse("Exact CreateNew match handles submission cleanly", rawSubmitted)
    }

    @Test
    fun `api handles falsy error field and preserves partial chunk progress on later IOException`() {
        prefs.xmpEditorBasePath = "/pgapi/extension"
        prefs.xmpEditorMaxBatchSize = 2
        prefs.csrfToken = "tok"

        var batchCalls = 0
        var decideCalls = 0
        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path == "/pgapi/extension/xmp/taxonomy" -> {
                        val body = """{"error": false, "result": {"delimiter": "|", "allTags": ["Summer"], "counts": {"Summer": 3}, "lastFive": ["Summer"]}}"""
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(body.toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    path == "/pgapi/extension/xmp/batch" -> {
                        batchCalls++
                        if (batchCalls == 1) {
                            val body = """{"error": "", "result": {"saved": 2, "failed": 0, "results": [{"item": "a.jpg", "saved": true}, {"item": "b.jpg", "saved": true}]}}"""
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(body.toResponseBody("application/json".toMediaType()))
                                .build()
                        } else {
                            throw java.io.IOException("Connection reset on chunk 2")
                        }
                    }
                    path == "/pgapi/extension/xmp/faces-review/decide" -> {
                        decideCalls++
                        if (decideCalls == 1) {
                            val body = """{"error": null, "result": {"confirmed": 100, "dismissed": 0, "failed": 0}}"""
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(body.toResponseBody("application/json".toMediaType()))
                                .build()
                        } else {
                            throw java.io.IOException("Socket closed on chunk 2")
                        }
                    }
                    else -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("""{"error":{"message":"Not found"}}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        // 1. Falsy "error": false is not treated as an error
        val taxonomy = api.xmpEditorApi.getTaxonomy("https://gallery.example.org", "c=1", "/pgapi")
        assertEquals(listOf("Summer"), taxonomy.allTags)

        // 2. Partial chunk success in batchUpdateMetadata is preserved when chunk 2 fails
        val batchRes = api.xmpEditorApi.batchUpdateMetadata(
            serverUrl = "https://gallery.example.org",
            cookies = "c=1",
            apiPrefix = "/pgapi",
            items = listOf("a.jpg", "b.jpg", "c.jpg"),
            addTags = listOf("Summer"),
            removeTags = emptyList(),
            newlyAdded = emptyList(),
            rating = null
        )
        assertEquals(2, batchRes.saved)
        assertEquals(1, batchRes.failed)
        assertTrue(batchRes.results.any { it.item == "c.jpg" && !it.saved && it.error?.contains("Connection reset on chunk 2") == true })

        // 3. Partial chunk success in decideFaceReviews is preserved when chunk 2 fails
        val decisions = (1..102).map { i ->
            XmpFaceDecision(id = "f$i", relativePath = "Trip/$i.jpg", action = "confirm", name = "Alice")
        }
        val decideRes = api.xmpEditorApi.decideFaceReviews(
            serverUrl = "https://gallery.example.org",
            cookies = "c=1",
            apiPrefix = "/pgapi",
            decisions = decisions
        )
        assertEquals(100, decideRes.confirmed)
        assertEquals(2, decideRes.failed)
        assertTrue(decideRes.error?.contains("Socket closed on chunk 2") == true)
    }

    @Test
    fun `saveXmpPhotoMetadata preserves saved tags and rating when dbSynced is false and server returns stale DB data`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = com.example.ui.GalleryViewModel(app)
        prefs.serverUrl = "https://gallery.example.org"
        prefs.apiPrefix = "/pgapi"
        prefs.isLoggedIn = true
        prefs.cookies = "pigallery2-session=abc"
        prefs.csrfToken = "csrf-ok"
        prefs.xmpEditorBasePath = "/pgapi/extension"

        val dirRefreshed = java.util.concurrent.CountDownLatch(1)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                val body = when {
                    req.method == "POST" && path == "/pgapi/extension/xmp/photo" -> {
                        """{"error": null, "result": {"saved": true, "dbSynced": false, "tags": ["OldTag", "FreshTag"], "rating": 5}}"""
                    }
                    req.method == "GET" && path.startsWith("/pgapi/gallery/content/Trip") -> {
                        dirRefreshed.countDown()
                        // Simulate PiGallery2 DB still holding stale pre-reindex metadata
                        """
                        {
                          "error": null,
                          "result": {
                            "directory": {
                              "id": 10,
                              "name": "Trip",
                              "path": ".",
                              "media": [
                                {
                                  "id": 7,
                                  "name": "sunset.jpg",
                                  "metadata": {
                                    "keywords": ["OldTag"],
                                    "rating": 2,
                                    "size": {"width": 1200, "height": 800}
                                  }
                                }
                              ],
                              "directories": []
                            }
                          }
                        }
                        """.trimIndent()
                    }
                    else -> """{"error": null, "result": {}}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val initialMedia = ApiMedia(
            id = 7,
            name = "sunset.jpg",
            metadata = ApiMediaMetadata(
                keywords = listOf("OldTag"),
                rating = 2
            ),
            parentPath = "Trip"
        )
        vm.selectMedia(initialMedia, listOf(initialMedia))

        val saveRes = kotlinx.coroutines.runBlocking {
            vm.saveXmpPhotoMetadata(
                relativePath = "Trip/sunset.jpg",
                tags = listOf("OldTag", "FreshTag"),
                newlyAdded = listOf("FreshTag"),
                rating = 5
            )
        }
        assertTrue(saveRes.isSuccess)
        assertTrue("Background directory refresh should complete", dirRefreshed.await(3, java.util.concurrent.TimeUnit.SECONDS))
        Thread.sleep(250)

        assertEquals(
            "Stale DB response must not overwrite freshly saved tags when dbSynced=false",
            listOf("OldTag", "FreshTag"),
            vm.selectedMedia.value?.metadata?.keywords
        )
        assertEquals(
            "Stale DB response must not overwrite freshly saved rating when dbSynced=false",
            5,
            vm.selectedMedia.value?.metadata?.rating
        )
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h800dp")
    fun `face review tab preserves route and overview across tab switches and batch edit title matches single edit`() {
        // 1. Batch edit metadata title matches single edit metadata title
        assertEquals(
            context.getString(R.string.edit_metadata),
            context.getString(R.string.batch_edit_metadata)
        )

        prefs.serverUrl = "https://gallery.example.org"
        prefs.xmpEditorBasePath = "/pgapi/extension"
        prefs.csrfToken = "test-csrf-token"
        prefs.xmpEditorExtensionChecked = true
        prefs.xmpEditorExtensionInstalled = true
        prefs.xmpEditorCanEdit = true
        prefs.xmpEditorFaceRecognitionEnabled = true

        val fetchCount = java.util.concurrent.atomic.AtomicInteger(0)
        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val body = if (req.url.encodedPath == "/pgapi/extension/xmp/faces-review") {
                    fetchCount.incrementAndGet()
                    """
                    {
                      "error": null,
                      "result": {
                        "enabled": true,
                        "status": "ready",
                        "totalPending": 2,
                        "totalMatchedPending": 2,
                        "totalUnknownPending": 0,
                        "knownPeople": [{"name": "Miroslava", "count": 5}],
                        "people": [
                          {
                            "name": "Miroslava",
                            "pendingCount": 2,
                            "photoCount": 2,
                            "confirmedCount": 5,
                            "items": [
                              {"id": "m1", "relativePath": "Trip/m1.jpg", "x": 0.5, "y": 0.5, "w": 0.2, "h": 0.2, "suggestedName": "Miroslava", "confidence": 0.74},
                              {"id": "m2", "relativePath": "Trip/m2.jpg", "x": 0.5, "y": 0.5, "w": 0.2, "h": 0.2, "suggestedName": "Miroslava", "confidence": 0.73}
                            ]
                          }
                        ],
                        "unknownClusters": [],
                        "unknownSingles": []
                      }
                    }
                    """.trimIndent()
                } else {
                    """{"error": null, "result": {}}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        vm.updateFaceReviewPendingCount(2)
        vm.setActiveTab(com.example.ui.ActiveTab.FACE_REVIEW)

        composeRule.setContent {
            val activeTab by vm.activeTab.collectAsState()
            androidx.compose.material3.MaterialTheme {
                if (activeTab == com.example.ui.ActiveTab.FACE_REVIEW) {
                    com.example.ui.FaceReviewTabContent(viewModel = vm)
                } else {
                    Box(modifier = Modifier.fillMaxSize())
                }
            }
        }

        // Wait for initial overview load and open Miroslava's detail view
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("face_review_person_card_Miroslava").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("face_review_person_card_Miroslava").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("face_review_confirm_button").assertIsDisplayed()
        composeRule.onNodeWithTag("face_review_dismiss_button").assertIsDisplayed()
        // Deselect m2 to verify selection state is also preserved across tab switches
        composeRule.onNodeWithTag("face_review_item_m2").performClick()
        composeRule.waitForIdle()
        assertEquals(setOf("m1"), vm.faceReviewTabState.value.selectedIds)
        assertEquals(1, fetchCount.get())

        // Switch away to Gallery tab and back to Face Review tab
        composeRule.runOnIdle { vm.setActiveTab(com.example.ui.ActiveTab.GALLERY) }
        composeRule.waitForIdle()
        composeRule.runOnIdle { vm.setActiveTab(com.example.ui.ActiveTab.FACE_REVIEW) }
        composeRule.waitForIdle()

        // Must immediately remain on Miroslava with m1 selected and ZERO redundant reload
        assertEquals(com.example.ui.FaceReviewRoute.Person("Miroslava"), vm.faceReviewTabState.value.route)
        assertEquals(setOf("m1"), vm.faceReviewTabState.value.selectedIds)
        assertEquals("Returning to Face Review tab must not refetch overview", 1, fetchCount.get())
        composeRule.onNodeWithTag("face_review_confirm_button").assertIsDisplayed()

        // Re-tapping active Face Review tab returns to Overview (matching Albums/Persons behavior)
        composeRule.runOnIdle { vm.setActiveTab(com.example.ui.ActiveTab.FACE_REVIEW) }
        composeRule.waitForIdle()
        assertEquals(com.example.ui.FaceReviewRoute.Overview, vm.faceReviewTabState.value.route)
    }

    @Test
    fun `heavy face recognition requests use isolated HTTP pool and defer until primary startup settles`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.apiPrefix = "/pgapi"
        prefs.isLoggedIn = true
        prefs.cookies = "pigallery2-session=abc"
        prefs.csrfToken = "csrf-ok"
        prefs.xmpEditorBasePath = "/pgapi/extension"
        prefs.xmpEditorExtensionChecked = true
        prefs.xmpEditorExtensionInstalled = true
        prefs.xmpEditorCanEdit = true
        prefs.xmpEditorFaceRecognitionEnabled = true

        // 1. Heavy XMP/face-recognition client must use a separate Dispatcher & ConnectionPool from primary API client
        val baseClient = api.client
        val normalClient = api.xmpEditorApi.httpClientFor(isHeavy = false)
        val heavyClient = api.xmpEditorApi.httpClientFor(isHeavy = true)
        assertTrue("Non-heavy XMP calls should reuse base client", normalClient === baseClient)
        assertTrue("Heavy face-recognition calls must use isolated Dispatcher", heavyClient.dispatcher !== baseClient.dispatcher)
        assertTrue("Heavy face-recognition calls must use isolated ConnectionPool", heavyClient.connectionPool !== baseClient.connectionPool)
        assertTrue("Heavy dispatcher should cap per-host concurrency", heavyClient.dispatcher.maxRequestsPerHost <= 2)

        // 2. Deferred face-review probe must NOT fire while gallery is still Loading, and runs in background once settled
        val releaseGallery = java.util.concurrent.CountDownLatch(1)
        val galleryStarted = java.util.concurrent.CountDownLatch(1)
        val faceReviewFetched = java.util.concurrent.CountDownLatch(1)
        val faceReviewCalledWhileGalleryLoading = java.util.concurrent.atomic.AtomicBoolean(false)
        val galleryFinished = java.util.concurrent.atomic.AtomicBoolean(false)

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                val body = when {
                    path.startsWith("/pgapi/gallery/content/") -> {
                        galleryStarted.countDown()
                        releaseGallery.await(3, java.util.concurrent.TimeUnit.SECONDS)
                        galleryFinished.set(true)
                        """
                        {
                          "error": null,
                          "result": {
                            "directory": {
                              "id": 1,
                              "name": ".",
                              "path": ".",
                              "media": [],
                              "directories": []
                            }
                          }
                        }
                        """.trimIndent()
                    }
                    path == "/pgapi/extension/xmp/faces-review" -> {
                        if (!galleryFinished.get()) {
                            faceReviewCalledWhileGalleryLoading.set(true)
                        }
                        faceReviewFetched.countDown()
                        """
                        {
                          "error": null,
                          "result": {
                            "enabled": true,
                            "totalPending": 7,
                            "people": [],
                            "unknownClusters": [],
                            "unknownSingles": [],
                            "knownPeople": []
                          }
                        }
                        """.trimIndent()
                    }
                    else -> """{"error": null, "result": {}}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        vm.loadCurrentDirectory()
        assertTrue("Gallery request should start promptly", galleryStarted.await(3, java.util.concurrent.TimeUnit.SECONDS))

        // Schedule deferred face-review background refresh while gallery is still loading
        vm.scheduleFaceReviewPendingCountRefresh(
            waitForPrimaryContent = true,
            delayMs = 150L,
            force = true
        )

        // Wait briefly while gallery is still blocked; face-review must NOT have been called yet
        Thread.sleep(300)
        assertEquals(
            "Face review must not fire while primary gallery is still loading",
            1L,
            faceReviewFetched.count
        )
        assertFalse(
            "Face review must not preempt gallery loading",
            faceReviewCalledWhileGalleryLoading.get()
        )

        // Release gallery load -> background face-review probe should now run and update pending count
        releaseGallery.countDown()
        assertTrue(
            "Face review should run in background after gallery finishes loading",
            faceReviewFetched.await(5, java.util.concurrent.TimeUnit.SECONDS)
        )
        val deadline = System.currentTimeMillis() + 3_000L
        while (vm.faceReviewPendingCount.value != 7 && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
        }
        assertEquals(7, vm.faceReviewPendingCount.value)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h800dp")
    fun `single metadata editor supports swipe next and previous with simple unsaved changes reminder`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.xmpEditorBasePath = "/pgapi/extension"
        prefs.csrfToken = "test-csrf-token"

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                val body = when {
                    path == "/pgapi/extension/xmp/photo/Trip/p1.jpg" -> """
                        {
                          "error": null,
                          "result": {
                            "relativePath": "Trip/p1.jpg",
                            "delimiter": "|",
                            "tags": ["FirstTag"],
                            "folderTags": [],
                            "rating": 2,
                            "faces": {"enabled": false, "regions": [], "suggestions": []}
                          }
                        }
                    """.trimIndent()
                    path == "/pgapi/extension/xmp/photo/Trip/p2.jpg" -> """
                        {
                          "error": null,
                          "result": {
                            "relativePath": "Trip/p2.jpg",
                            "delimiter": "|",
                            "tags": ["SecondTag"],
                            "folderTags": [],
                            "rating": 4,
                            "faces": {"enabled": false, "regions": [], "suggestions": []}
                          }
                        }
                    """.trimIndent()
                    path == "/pgapi/extension/xmp/taxonomy" -> """
                        {"error": null, "result": {"delimiter": "|", "allTags": ["FirstTag", "SecondTag"], "counts": {}, "lastFive": []}}
                    """.trimIndent()
                    else -> """{"error": null, "result": {"people": []}}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val mediaList = listOf(
            ApiMedia(id = 1, name = "p1.jpg", metadata = ApiMediaMetadata(), parentPath = "Trip"),
            ApiMedia(id = 2, name = "p2.jpg", metadata = ApiMediaMetadata(), parentPath = "Trip")
        )
        val currentIdxState = androidx.compose.runtime.mutableIntStateOf(0)
        var dismissed = false

        composeRule.setContent {
            val idx = currentIdxState.intValue
            androidx.compose.material3.MaterialTheme {
                com.example.ui.XmpMetadataEditorDialog(
                    media = mediaList[idx],
                    viewModel = vm,
                    onDismiss = { dismissed = true },
                    mediaList = mediaList,
                    currentIndex = idx,
                    onNavigateToIndex = { target -> currentIdxState.intValue = target }
                )
            }
        }

        // Wait for photo 1 metadata to load
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithText("FirstTag").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("xmp_editor_page_indicator").assertIsDisplayed()
        composeRule.onNodeWithText("1 / 2").assertIsDisplayed()
        composeRule.onNodeWithTag("xmp_editor_prev_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("xmp_editor_next_button").assertIsEnabled()

        // 1. Swipe left with NO unsaved changes -> moves directly to photo 2
        composeRule.onNodeWithTag("xmp_editor_swipe_container").performTouchInput {
            swipeLeft(startX = width * 0.85f, endX = width * 0.15f)
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            currentIdxState.intValue == 1 && runCatching {
                composeRule.onNodeWithText("SecondTag").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithText("2 / 2").assertIsDisplayed()
        composeRule.onNodeWithTag("xmp_editor_prev_button").assertIsEnabled()
        composeRule.onNodeWithTag("xmp_editor_next_button").assertIsNotEnabled()

        // 2. Swipe right with NO unsaved changes -> moves directly back to photo 1
        composeRule.onNodeWithTag("xmp_editor_swipe_container").performTouchInput {
            swipeRight(startX = width * 0.15f, endX = width * 0.85f)
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            currentIdxState.intValue == 0 && runCatching {
                composeRule.onNodeWithText("FirstTag").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        // 3. Make an unsaved edit on photo 1, then swipe left -> simple unsaved dialog appears
        composeRule.onNodeWithTag("xmp_star_5").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("xmp_editor_swipe_container").performTouchInput {
            swipeLeft(startX = width * 0.85f, endX = width * 0.15f)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("xmp_unsaved_dialog").assertIsDisplayed()
        assertEquals("Should stay on photo 1 until user confirms discard", 0, currentIdxState.intValue)

        // Tapping Cancel dismisses warning and keeps us on photo 1
        composeRule.onNodeWithTag("xmp_unsaved_cancel_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("xmp_unsaved_dialog").assertDoesNotExist()
        assertEquals(0, currentIdxState.intValue)

        // Swiping left again and tapping Discard moves to photo 2
        composeRule.onNodeWithTag("xmp_editor_swipe_container").performTouchInput {
            swipeLeft(startX = width * 0.85f, endX = width * 0.15f)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("xmp_unsaved_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("xmp_unsaved_discard_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            currentIdxState.intValue == 1 && runCatching {
                composeRule.onNodeWithText("SecondTag").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        // 4. Make an unsaved edit on photo 2 and tap Close -> same simple unsaved dialog, Discard closes editor
        composeRule.onNodeWithTag("xmp_star_1").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("xmp_editor_close_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("xmp_unsaved_dialog").assertIsDisplayed()
        assertFalse(dismissed)
        composeRule.onNodeWithTag("xmp_unsaved_discard_button").performClick()
        composeRule.waitForIdle()
        assertTrue("Discard on close warning must dismiss editor", dismissed)
    }

    @Test
    fun `tab back navigation does not leak into gallery path history and re-tapping gallery returns to root`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.apiPrefix = "/pgapi"
        prefs.isLoggedIn = true
        prefs.cookies = "pigallery2-session=abc"
        prefs.xmpEditorExtensionInstalled = true
        prefs.xmpEditorCanEdit = true
        prefs.xmpEditorUserPref = 1
        prefs.xmpEditorBasePath = "/pgapi/extension"

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val body = """{"error": null, "result": {"directory": {"id": 1, "name": "Trip", "path": ".", "media": [], "directories": []}}}"""
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        vm.setActiveTab(com.example.ui.ActiveTab.GALLERY)
        vm.enterFolder("Trip")
        assertTrue("Gallery should have subfolder on stack", vm.pathHistory.value.size > 1)
        val savedDepth = vm.pathHistory.value.size

        // On ALBUMS, PERSONS, FACE_REVIEW, REDISCOVER at tab root, goBackFolder must NOT pop Gallery's pathHistory
        vm.updateFaceReviewPendingCount(4)
        for (otherTab in listOf(
            com.example.ui.ActiveTab.ALBUMS,
            com.example.ui.ActiveTab.PERSONS,
            com.example.ui.ActiveTab.FACE_REVIEW,
            com.example.ui.ActiveTab.REDISCOVER
        )) {
            vm.setActiveTab(otherTab)
            assertFalse("goBackFolder on $otherTab root should return false", vm.goBackFolder())
            assertEquals(
                "Gallery pathHistory must remain untouched while pressing back on $otherTab",
                savedDepth,
                vm.pathHistory.value.size
            )
        }

        // Entering Settings from FACE_REVIEW and disabling/clearing pending faces must return to PERSONS, not hidden FACE_REVIEW
        vm.setActiveTab(com.example.ui.ActiveTab.FACE_REVIEW)
        vm.setActiveTab(com.example.ui.ActiveTab.SETTINGS)
        vm.updateFaceReviewPendingCount(0)
        vm.navigateBackFromSettings()
        assertEquals(com.example.ui.ActiveTab.PERSONS, vm.activeTab.value)

        // Switching back to GALLERY keeps the subfolder; re-tapping active GALLERY returns to root
        vm.setActiveTab(com.example.ui.ActiveTab.GALLERY)
        assertEquals(savedDepth, vm.pathHistory.value.size)
        vm.setActiveTab(com.example.ui.ActiveTab.GALLERY)
        assertEquals("Re-tapping active GALLERY should return to root folder", 1, vm.pathHistory.value.size)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h800dp")
    fun `face review tab completes load across tab switch and unifies filter bar and detail top bar`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.apiPrefix = "/pgapi"
        prefs.isLoggedIn = true
        prefs.cookies = "pigallery2-session=abc"
        prefs.xmpEditorExtensionInstalled = true
        prefs.xmpEditorCanEdit = true
        prefs.xmpEditorUserPref = 1
        prefs.xmpEditorBasePath = "/pgapi/extension"

        val releaseOverview = java.util.concurrent.CountDownLatch(1)
        val overviewRequested = java.util.concurrent.CountDownLatch(1)
        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                if (path == "/pgapi/extension/xmp/faces-review") {
                    overviewRequested.countDown()
                    releaseOverview.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    val body = """
                        {
                          "error": null,
                          "result": {
                            "enabled": true,
                            "status": "idle",
                            "people": [
                              {
                                "name": "Miroslava",
                                "pendingCount": 2,
                                "photoCount": 2,
                                "items": [
                                  {"id": "f1", "relativePath": "Trip/m1.jpg", "fileName": "m1.jpg", "x": 0.1, "y": 0.1, "w": 0.2, "h": 0.2, "suggestedName": "Miroslava", "similarity": 0.88},
                                  {"id": "f2", "relativePath": "Trip/m2.jpg", "fileName": "m2.jpg", "x": 0.2, "y": 0.2, "w": 0.2, "h": 0.2, "suggestedName": "Miroslava", "similarity": 0.82}
                                ]
                              }
                            ],
                            "unknownClusters": [],
                            "unknownSingles": [],
                            "knownPeople": [{"name": "Miroslava", "count": 10}],
                            "totalMatchedPending": 2,
                            "totalUnknownPending": 0,
                            "loadedUnknownPending": 0,
                            "totalPending": 2
                          }
                        }
                    """.trimIndent()
                    return@addInterceptor Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("""{"error": null, "result": {}}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val showFaceReview = androidx.compose.runtime.mutableStateOf(true)
        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                if (showFaceReview.value) {
                    com.example.ui.FaceReviewTabContent(viewModel = vm)
                } else {
                    androidx.compose.material3.Text("Other tab")
                }
            }
        }

        // Wait until the network call is in flight, then switch away (disposing FaceReviewTabContent)
        assertTrue(overviewRequested.await(5, java.util.concurrent.TimeUnit.SECONDS))
        composeRule.runOnIdle { showFaceReview.value = false }
        composeRule.waitForIdle()

        // Release network response while tab is NOT mounted; ViewModel-scoped load must still finish cleanly
        releaseOverview.countDown()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            !vm.faceReviewTabState.value.isLoading && vm.faceReviewTabState.value.overview != null
        }

        // Switch back to FaceReviewTabContent -> overview is immediately rendered (not stuck loading)
        composeRule.runOnIdle { showFaceReview.value = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("face_review_person_card_Miroslava").assertIsDisplayed()

        // Collapse search with active query -> shared ActiveFilterBar chip must appear
        vm.updateFaceReviewTabState { it.copy(isPersonSearchActive = false, personSearchQuery = "Miro") }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("active_filter_reset_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("active_filter_clear_icon").performClick()
        composeRule.waitForIdle()
        assertEquals("", vm.faceReviewTabState.value.personSearchQuery)

        // Open detail route -> TopAppBar shows person name and selection counter subtitle
        composeRule.onNodeWithTag("face_review_person_card_Miroslava").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Miroslava").assertIsDisplayed()
        composeRule.onNodeWithTag("topbar_subtitle").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h800dp")
    fun `batch metadata editor shows simple unsaved changes dialog when closing with unsaved edits`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.xmpEditorBasePath = "/pgapi/extension"
        prefs.csrfToken = "test-csrf-token"

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val body = """{"error": null, "result": {"delimiter": "|", "allTags": ["Vacation"], "counts": {}, "lastFive": []}}"""
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val items = listOf(
            ApiMedia(id = 1, name = "a.jpg", metadata = ApiMediaMetadata(), parentPath = "Trip"),
            ApiMedia(id = 2, name = "b.jpg", metadata = ApiMediaMetadata(), parentPath = "Trip")
        )
        var dismissed = false

        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                com.example.ui.BatchXmpMetadataEditorDialog(
                    initialMedia = items,
                    viewModel = vm,
                    onDismiss = { dismissed = true }
                )
            }
        }

        // Make an unsaved edit (set rating to 4) and click Close -> simple unsaved dialog must appear
        composeRule.onNodeWithTag("xmp_star_4").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("batch_xmp_close_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("xmp_unsaved_dialog").assertIsDisplayed()
        assertFalse(dismissed)

        // Cancel keeps batch editor open
        composeRule.onNodeWithTag("xmp_unsaved_cancel_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("xmp_unsaved_dialog").assertDoesNotExist()
        assertFalse(dismissed)

        // Close again and tap Discard -> dismisses batch editor
        composeRule.onNodeWithTag("batch_xmp_close_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("xmp_unsaved_discard_button").performClick()
        composeRule.waitForIdle()
        assertTrue("Discard on batch close warning must dismiss dialog", dismissed)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h800dp")
    fun `xmp metadata editor renders video preview and cycles speed 1x 2x 4x`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.xmpEditorBasePath = "/pgapi/extension"
        prefs.csrfToken = "test-csrf-token"
        prefs.cookies = "pigallery2-session=abc"
        prefs.xmpEditorExtensionChecked = true
        prefs.xmpEditorExtensionInstalled = true
        prefs.xmpEditorCanEdit = true

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val path = chain.request().url.encodedPath
                val body = when {
                    path == "/pgapi/extension/xmp/photo/Trip/clip.mp4" -> """
                        {
                          "error": null,
                          "result": {
                            "relativePath": "Trip/clip.mp4",
                            "delimiter": "|",
                            "tags": ["VideoTag"],
                            "folderTags": [],
                            "rating": 0,
                            "faces": {"enabled": false, "regions": [], "suggestions": []}
                          }
                        }
                    """.trimIndent()
                    path.endsWith("/xmp/taxonomy") -> """{"error":null,"result":{"delimiter":"|","allTags":[],"lastFive":[],"counts":{}}}"""
                    path.endsWith("/xmp/people") -> """{"error":null,"result":{"people":[]}}"""
                    else -> """{"error":null,"result":{}}"""
                }
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val videoMedia = ApiMedia(
            id = 99,
            name = "clip.mp4",
            parentPath = "Trip",
            metadata = ApiMediaMetadata(
                size = com.example.data.ApiSize(1920, 1080),
                duration = 6000.0
            )
        )

        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                com.example.ui.XmpMetadataEditorDialog(
                    media = videoMedia,
                    viewModel = vm,
                    onDismiss = {}
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("xmp_photo_preview_surface").assertIsDisplayed()
                composeRule.onNodeWithTag("xmp_video_speed_button").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        composeRule.onNodeWithTag("xmp_video_speed_button").assertTextContains("1x")
        composeRule.onNodeWithTag("xmp_video_speed_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("xmp_video_speed_button").assertTextContains("2x")
        composeRule.onNodeWithTag("xmp_video_speed_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("xmp_video_speed_button").assertTextContains("4x")
        composeRule.onNodeWithTag("xmp_video_speed_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("xmp_video_speed_button").assertTextContains("1x")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h800dp")
    fun `xmp face apply button updates person pill, closes inline editor card, and marks changes unsaved`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.xmpEditorBasePath = "/pgapi/extension"
        prefs.csrfToken = "test-csrf-token"
        prefs.cookies = "pigallery2-session=abc"
        prefs.xmpEditorExtensionChecked = true
        prefs.xmpEditorExtensionInstalled = true
        prefs.xmpEditorCanEdit = true

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val path = chain.request().url.encodedPath
                val body = when {
                    path == "/pgapi/extension/xmp/photo/Trip/portrait.jpg" -> """
                        {
                          "error": null,
                          "result": {
                            "relativePath": "Trip/portrait.jpg",
                            "delimiter": "|",
                            "tags": [],
                            "folderTags": [],
                            "rating": 0,
                            "faces": {
                              "enabled": true,
                              "regions": [
                                {"name": "Anna", "x": 0.4, "y": 0.4, "w": 0.2, "h": 0.2}
                              ],
                              "suggestions": []
                            }
                          }
                        }
                    """.trimIndent()
                    path.endsWith("/xmp/taxonomy") -> """{"error":null,"result":{"delimiter":"|","allTags":[],"lastFive":[],"counts":{}}}"""
                    path.endsWith("/xmp/people") -> """{"error":null,"result":{"people":["Anna","Maria"]}}"""
                    else -> """{"error":null,"result":{}}"""
                }
                okhttp3.Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val photo = ApiMedia(
            id = 101,
            name = "portrait.jpg",
            parentPath = "Trip",
            metadata = ApiMediaMetadata()
        )

        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                com.example.ui.XmpMetadataEditorDialog(
                    media = photo,
                    viewModel = vm,
                    onDismiss = {}
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("xmp_face_pill_region_0").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        composeRule.onNodeWithTag("xmp_face_pill_region_0").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("xmp_face_editor_card").assertIsDisplayed()

        composeRule.onNodeWithTag("xmp_face_person_input")
            .performScrollTo()
            .performTextReplacement("Maria")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("xmp_face_apply_button")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("xmp_face_editor_card").assertDoesNotExist()
        composeRule.onNodeWithTag("xmp_face_pill_region_0").assertTextContains("Maria")

        composeRule.onNodeWithTag("xmp_editor_close_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("xmp_unsaved_dialog").assertIsDisplayed()
    }
}

