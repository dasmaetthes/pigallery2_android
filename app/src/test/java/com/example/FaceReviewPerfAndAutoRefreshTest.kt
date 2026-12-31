package com.example

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.ApiDirectory
import com.example.data.PreferencesManager
import com.example.data.XmpFaceDecision
import com.example.ui.FaceReviewTabContent
import com.example.ui.GalleryViewModel
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FaceReviewPerfAndAutoRefreshTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var prefs: PreferencesManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        prefs = PreferencesManager(context)
        prefs.clear()
        prefs.serverUrl = "https://gallery.example.org"
        prefs.cookies = "session=ok"
        prefs.csrfToken = "csrf-ok"
        prefs.xmpEditorBasePath = "/pgapi/extension"
    }

    private fun jsonResponse(req: okhttp3.Request, body: String): Response =
        Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()

    @Test
    fun `finishing a person group automatically refreshes face review overview`() {
        val overviewCalls = AtomicInteger(0)
        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                when {
                    url.contains("/xmp/faces-review/decide") -> {
                        jsonResponse(req, """{"error": null, "result": {"confirmed": 1, "dismissed": 0, "failed": 0}}""")
                    }
                    url.contains("/xmp/faces-review") -> {
                        val callNum = overviewCalls.incrementAndGet()
                        val body = if (callNum == 1) {
                            """
                            {
                              "error": null,
                              "result": {
                                "enabled": true,
                                "totalPending": 1,
                                "totalMatchedPending": 1,
                                "totalUnknownPending": 0,
                                "people": [
                                  {
                                    "name": "Alice",
                                    "pendingCount": 1,
                                    "photoCount": 1,
                                    "items": [
                                      {"id": "f1", "relativePath": "Trip/a1.jpg", "suggestedName": "Alice", "confidence": 0.91, "x": 0.5, "y": 0.5, "w": 0.2, "h": 0.2}
                                    ]
                                  }
                                ],
                                "unknownClusters": [],
                                "unknownSingles": [],
                                "knownPeople": [{"name": "Alice", "count": 4}]
                              }
                            }
                            """.trimIndent()
                        } else {
                            """
                            {
                              "error": null,
                              "result": {
                                "enabled": true,
                                "totalPending": 1,
                                "totalMatchedPending": 1,
                                "totalUnknownPending": 0,
                                "people": [
                                  {
                                    "name": "Bob",
                                    "pendingCount": 1,
                                    "photoCount": 1,
                                    "items": [
                                      {"id": "f2", "relativePath": "Trip/b1.jpg", "suggestedName": "Bob", "confidence": 0.88, "x": 0.4, "y": 0.4, "w": 0.2, "h": 0.2}
                                    ]
                                  }
                                ],
                                "unknownClusters": [],
                                "unknownSingles": [],
                                "knownPeople": [{"name": "Alice", "count": 5}, {"name": "Bob", "count": 2}]
                              }
                            }
                            """.trimIndent()
                        }
                        jsonResponse(req, body)
                    }
                    else -> jsonResponse(req, """{"error": null, "result": {"media": [], "directories": []}}""")
                }
            }
            .build()

        composeRule.setContent {
            MaterialTheme {
                FaceReviewTabContent(viewModel = vm)
            }
        }

        composeRule.waitUntil(5_000) { overviewCalls.get() >= 1 && vm.faceReviewTabState.value.overview != null }
        composeRule.onNodeWithTag("face_review_person_card_Alice").performClick()
        composeRule.waitForIdle()

        // Confirm the last face for Alice -> should finish Alice, return to overview, and AUTO-REFRESH
        composeRule.onNodeWithTag("face_review_confirm_button").performClick()
        composeRule.waitUntil(5_000) {
            overviewCalls.get() >= 2 &&
                vm.faceReviewTabState.value.overview?.people?.any { it.name == "Bob" } == true
        }
        composeRule.waitForIdle()
        assertEquals(2, overviewCalls.get())
        composeRule.onNodeWithTag("face_review_person_card_Bob").assertIsDisplayed()
    }

    @Test
    fun `finishing an unknown person cluster automatically refreshes face review overview`() {
        val overviewCalls = AtomicInteger(0)
        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                when {
                    url.contains("/xmp/faces-review/decide") -> {
                        jsonResponse(req, """{"error": null, "result": {"confirmed": 0, "dismissed": 1, "failed": 0}}""")
                    }
                    url.contains("/xmp/faces-review") -> {
                        val callNum = overviewCalls.incrementAndGet()
                        val body = if (callNum == 1) {
                            """
                            {
                              "error": null,
                              "result": {
                                "enabled": true,
                                "totalPending": 1,
                                "totalMatchedPending": 0,
                                "totalUnknownPending": 1,
                                "people": [],
                                "unknownClusters": [
                                  {
                                    "clusterId": "unk_u1",
                                    "count": 1,
                                    "items": [
                                      {"id": "u1", "relativePath": "Trip/u1.jpg", "suggestedName": null, "confidence": 0.0, "x": 0.5, "y": 0.5, "w": 0.2, "h": 0.2}
                                    ]
                                  }
                                ],
                                "unknownSingles": [],
                                "knownPeople": []
                              }
                            }
                            """.trimIndent()
                        } else {
                            """
                            {
                              "error": null,
                              "result": {
                                "enabled": true,
                                "totalPending": 1,
                                "totalMatchedPending": 0,
                                "totalUnknownPending": 1,
                                "people": [],
                                "unknownClusters": [],
                                "unknownSingles": [
                                  {"id": "u2", "relativePath": "Trip/u2.jpg", "suggestedName": null, "confidence": 0.0, "x": 0.5, "y": 0.5, "w": 0.2, "h": 0.2}
                                ],
                                "knownPeople": []
                              }
                            }
                            """.trimIndent()
                        }
                        jsonResponse(req, body)
                    }
                    else -> jsonResponse(req, """{"error": null, "result": {"media": [], "directories": []}}""")
                }
            }
            .build()

        composeRule.setContent {
            MaterialTheme {
                FaceReviewTabContent(viewModel = vm)
            }
        }

        composeRule.waitUntil(5_000) { overviewCalls.get() >= 1 && vm.faceReviewTabState.value.overview != null }
        composeRule.onNodeWithTag("face_review_cluster_card_unk_u1").performClick()
        composeRule.waitForIdle()

        // Dismiss the single face in unknown cluster 1 -> finishes unknown person and triggers auto-refresh
        composeRule.onNodeWithTag("face_review_dismiss_button").performClick()
        composeRule.waitUntil(5_000) {
            overviewCalls.get() >= 2 &&
                vm.faceReviewTabState.value.overview?.unknownSingles?.any { it.id == "u2" } == true
        }
        assertEquals(2, overviewCalls.get())
    }

    @Test
    fun `taxonomy and people caches update incrementally on save and face confirm without redundant fetches`() = runBlocking {
        val taxonomyCalls = AtomicInteger(0)
        val peopleCalls = AtomicInteger(0)
        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                when {
                    url.contains("/xmp/taxonomy") -> {
                        taxonomyCalls.incrementAndGet()
                        jsonResponse(req, """{"error": null, "result": {"delimiter": "|", "allTags": ["Beach"], "counts": {"Beach": 2}, "lastFive": ["Beach"]}}""")
                    }
                    url.contains("/xmp/people") -> {
                        peopleCalls.incrementAndGet()
                        jsonResponse(req, """{"error": null, "result": {"people": [{"name": "Alice", "count": 3}]}}""")
                    }
                    url.contains("/xmp/photo/") && req.method == "POST" -> {
                        jsonResponse(req, """{"error": null, "result": {"saved": true, "dbSynced": true, "tags": ["Beach", "Sunset"], "rating": 5}}""")
                    }
                    url.contains("/xmp/faces-review/decide") -> {
                        jsonResponse(req, """{"error": null, "result": {"confirmed": 1, "dismissed": 0, "failed": 0}}""")
                    }
                    else -> jsonResponse(req, """{"error": null, "result": {"media": [], "directories": []}}""")
                }
            }
            .build()

        // Prime caches
        val initialTax = vm.loadXmpTaxonomy().getOrThrow()
        assertEquals(listOf("Beach"), initialTax.allTags)
        val initialPeople = vm.loadXmpKnownPeople().getOrThrow()
        assertEquals(1, initialPeople.size)
        assertEquals(1, taxonomyCalls.get())
        assertEquals(1, peopleCalls.get())

        // Save new tag -> taxonomy cache should be updated in place (NO second /xmp/taxonomy call!)
        vm.saveXmpPhotoMetadata(
            relativePath = "Trips/pic.jpg",
            tags = listOf("Beach", "Sunset"),
            newlyAdded = listOf("Sunset"),
            rating = 5
        ).getOrThrow()

        val updatedTax = vm.loadXmpTaxonomy().getOrThrow()
        assertEquals(1, taxonomyCalls.get())
        assertTrue(updatedTax.allTags.contains("Sunset"))
        assertEquals(1, updatedTax.counts["Sunset"])

        // Confirm new person -> people cache should be updated in place (NO second /xmp/people call!)
        vm.submitFaceReviewDecisions(
            listOf(XmpFaceDecision(id = "f10", relativePath = "Trips/pic.jpg", action = "confirm", name = "Charlie"))
        ).getOrThrow()

        val updatedPeople = vm.loadXmpKnownPeople().getOrThrow()
        assertEquals(1, peopleCalls.get())
        assertTrue(updatedPeople.any { it.name == "Charlie" && it.count == 1 })
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h800dp")
    fun `deciding inside a person with remaining faces does not refresh until returning to overview`() {
        val overviewCalls = AtomicInteger(0)
        val decideCalls = AtomicInteger(0)
        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                when {
                    url.contains("/xmp/faces-review/decide") -> {
                        decideCalls.incrementAndGet()
                        jsonResponse(req, """{"error": null, "result": {"confirmed": 1, "dismissed": 0, "failed": 0}}""")
                    }
                    url.contains("/xmp/faces-review") -> {
                        overviewCalls.incrementAndGet()
                        val body = """
                            {
                              "error": null,
                              "result": {
                                "enabled": true,
                                "totalPending": 3,
                                "totalMatchedPending": 2,
                                "totalUnknownPending": 1,
                                "people": [
                                  {
                                    "name": "Alice",
                                    "pendingCount": 2,
                                    "photoCount": 2,
                                    "items": [
                                      {"id": "a1", "relativePath": "Trip/shared.jpg", "suggestedName": "Alice", "confidence": 0.92, "x": 0.5, "y": 0.5, "w": 0.2, "h": 0.2},
                                      {"id": "a2", "relativePath": "Trip/a2.jpg", "suggestedName": "Alice", "confidence": 0.85, "x": 0.4, "y": 0.4, "w": 0.2, "h": 0.2}
                                    ]
                                  }
                                ],
                                "unknownClusters": [],
                                "unknownSingles": [
                                  {"id": "s1", "relativePath": "Trip/shared.jpg", "suggestedName": null, "confidence": 0.0, "x": 0.5, "y": 0.5, "w": 0.2, "h": 0.2}
                                ],
                                "knownPeople": [{"name": "Alice", "count": 4}]
                              }
                            }
                        """.trimIndent()
                        jsonResponse(req, body)
                    }
                    else -> jsonResponse(req, """{"error": null, "result": {"media": [], "directories": []}}""")
                }
            }
            .build()

        composeRule.setContent {
            MaterialTheme {
                FaceReviewTabContent(viewModel = vm)
            }
        }

        composeRule.waitUntil(5_000) { overviewCalls.get() == 1 && vm.faceReviewTabState.value.overview != null }
        composeRule.onNodeWithTag("face_review_person_card_Alice").performClick()
        composeRule.waitForIdle()

        // Confirm ONLY a1 (same box as unknown single s1, emptying unknownSingles while Alice still has a2!)
        composeRule.onNodeWithTag("face_review_card_confirm_a1", useUnmergedTree = true).performClick()
        composeRule.waitUntil(5_000) {
            decideCalls.get() == 1 &&
                vm.faceReviewTabState.value.overview?.people?.firstOrNull { it.name == "Alice" }?.items?.size == 1
        }
        composeRule.waitForIdle()

        // Must stay inside Alice and NOT trigger an overview refresh yet
        assertEquals(com.example.ui.FaceReviewRoute.Person("Alice"), vm.faceReviewTabState.value.route)
        assertEquals("Overview must not refresh while still inside a person", 1, overviewCalls.get())
        assertTrue(vm.faceReviewTabState.value.needsOverviewRefresh)

        // Go back to overview -> now trigger the single deferred refresh
        composeRule.onNodeWithTag("face_review_nav_button").performClick()
        composeRule.waitUntil(5_000) { overviewCalls.get() == 2 }
        assertEquals(com.example.ui.FaceReviewRoute.Overview, vm.faceReviewTabState.value.route)
        assertEquals(2, overviewCalls.get())
    }
}
