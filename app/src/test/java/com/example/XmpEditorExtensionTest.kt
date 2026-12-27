package com.example

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.ApiMedia
import com.example.data.ApiMediaMetadata
import com.example.data.PiGalleryApi
import com.example.data.PreferencesManager
import com.example.data.UserRoles
import com.example.data.XmpEditorHelper
import com.example.data.XmpFaceDecision
import com.example.data.XmpFaceRegion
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
        assertEquals(selBounds.center.y, confBounds.center.y, 4f)
        assertEquals(selBounds.center.y, toggleBounds.center.y, 4f)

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
}
