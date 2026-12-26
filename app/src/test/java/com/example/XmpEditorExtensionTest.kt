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
                composeRule.onNodeWithTag("face_review_restore_menu_button").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        // Open restore menu and choose "Restore all dismissed"
        composeRule.onNodeWithTag("face_review_restore_menu_button").performClick()
        composeRule.waitForIdle()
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

        // Re-open restore menu, choose "Restore all dismissed", and confirm
        composeRule.onNodeWithTag("face_review_restore_menu_button").performClick()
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

        // Maintenance menu is shown even with 0 dismissed faces because trackedPhotoCount > 0
        composeRule.onNodeWithTag("face_review_restore_menu_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("face_review_cleanup_db_item").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("face_review_restore_confirm_dialog").assertIsDisplayed()
        assertEquals(0, cleanupCalls)
        composeRule.onNodeWithTag("face_review_restore_confirm_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { cleanupCalls == 1 }

        // Person filter narrows the 3 known people
        composeRule.onNodeWithTag("face_review_person_search_input").performTextInput("bob")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("face_review_person_card_Bob").assertIsDisplayed()
        composeRule.onNodeWithTag("face_review_person_card_Alice").assertDoesNotExist()
        composeRule.onNodeWithTag("face_review_person_search_clear_button").performClick()
        composeRule.waitForIdle()

        // Load more unknown faces bumps limit from 500 to 1000
        composeRule.onNodeWithTag("face_review_overview_grid")
            .performScrollToNode(hasTestTag("face_review_load_more_unknown_button"))
        composeRule.onNodeWithTag("face_review_load_more_unknown_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { requestedLimits.contains("1000") }
    }
}
