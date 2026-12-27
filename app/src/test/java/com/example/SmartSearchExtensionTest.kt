package com.example

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.PiGalleryApi
import com.example.data.PreferencesManager
import com.example.data.SmartSearchExtensionHelper
import com.example.ui.GalleryViewModel
import com.example.ui.SearchSuggestionsOverlay
import com.example.ui.SettingsTabContent
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SmartSearchExtensionTest {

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
    fun `inspectExtensionConfig detects installed extension and respects explicit disabled flag`() {
        val enabledUiConfig = mapOf(
            "extensions" to mapOf(
                "pigallery2-smart-search-extension" to mapOf(
                    "enabled" to true,
                    "searchEndpoint" to "/pgapi/extension/pigallery2-smart-search-extension/search"
                )
            )
        )
        val detected = SmartSearchExtensionHelper.inspectExtensionConfig(enabledUiConfig)
        assertNotNull(detected)
        assertTrue(detected!!.installed)
        assertEquals("pigallery2-smart-search-extension", detected.extensionId)
        assertEquals("/pgapi/extension/pigallery2-smart-search-extension/search", detected.searchEndpoint)

        val disabledUiConfig = mapOf(
            "Extensions" to mapOf(
                "extensions" to mapOf(
                    "smart-search" to mapOf("enabled" to false)
                )
            )
        )
        val disabled = SmartSearchExtensionHelper.inspectExtensionConfig(disabledUiConfig)
        assertNotNull(disabled)
        assertFalse(disabled!!.installed)

        val unrelatedConfig = mapOf(
            "extensions" to mapOf(
                "watermark-extension" to mapOf("enabled" to true)
            )
        )
        assertNull(SmartSearchExtensionHelper.inspectExtensionConfig(unrelatedConfig))
    }

    @Test
    fun `isStructuredPiGalleryQuery distinguishes natural language from structured queries`() {
        assertFalse(SmartSearchExtensionHelper.isStructuredPiGalleryQuery("sunset on the beach"))
        assertFalse(SmartSearchExtensionHelper.isStructuredPiGalleryQuery("golden retriever playing in snow"))
        assertTrue(SmartSearchExtensionHelper.isStructuredPiGalleryQuery("person:Alice"))
        assertTrue(SmartSearchExtensionHelper.isStructuredPiGalleryQuery("keyword:Paris AND date:2024"))
        assertTrue(SmartSearchExtensionHelper.isStructuredPiGalleryQuery("rating:5 OR caption:holiday"))
    }

    @Test
    fun `detectSmartSearchExtension enables Smart Search automatically when extension is installed`() {
        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                val (code, body) = if (path == "/pgapi/extension/ui-config") {
                    200 to """
                        {
                          "error": null,
                          "result": {
                            "extensions": [
                              {
                                "id": "pigallery2-smart-search-extension",
                                "name": "Smart Search",
                                "enabled": true
                              }
                            ]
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

        val info = api.detectSmartSearchExtension("https://gallery.example.org", "c=1", "/pgapi")
        assertTrue(info.installed)
        assertEquals("pigallery2-smart-search-extension", info.extensionId)
        assertTrue(prefs.smartSearchExtensionChecked)
        assertTrue(prefs.smartSearchExtensionInstalled)
        assertTrue("Smart Search should be automatically enabled when installed", prefs.isSmartSearchEffectivelyEnabled)
    }

    @Test
    fun `detectSmartSearchExtension fails closed when extension is missing`() {
        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(404)
                    .message("Not Found")
                    .body("""{"error":{"code":404,"message":"Not found"},"result":null}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val info = api.detectSmartSearchExtension("https://gallery.example.org", "c=1", "/pgapi")
        assertFalse(info.installed)
        assertTrue(prefs.smartSearchExtensionChecked)
        assertFalse(prefs.smartSearchExtensionInstalled)
        assertFalse(prefs.isSmartSearchEffectivelyEnabled)
    }

    @Test
    fun `smartSearch queries extension endpoint, caches working path, and parses results`() {
        prefs.smartSearchExtensionInstalled = true
        prefs.smartSearchExtensionId = "pigallery2-smart-search-extension"

        val requestedPaths = mutableListOf<String>()
        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                requestedPaths.add("${req.method} ${req.url.encodedPath}?${req.url.encodedQuery.orEmpty()}")
                val isSearchEndpoint = req.url.encodedPath == "/pgapi/extension/pigallery2-smart-search-extension/search"
                val (code, body) = if (isSearchEndpoint) {
                    200 to """
                        {
                          "error": null,
                          "result": {
                            "searchResult": {
                              "media": [
                                {
                                  "id": 501,
                                  "name": "sunset_beach.jpg",
                                  "directory": { "path": "Vacation", "name": "2026" },
                                  "metadata": { "size": { "width": 1920, "height": 1080 } }
                                }
                              ]
                            }
                          }
                        }
                    """.trimIndent()
                } else {
                    404 to """{"error":{"code":404},"result":null}"""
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

        val result = api.smartSearch("https://gallery.example.org", "sunset on the beach", "c=1", "/pgapi")
        assertEquals(1, result.media?.size)
        assertEquals("sunset_beach.jpg", result.media?.first()?.name)
        assertEquals("Vacation/2026", result.media?.first()?.parentPath)
        assertEquals("/pgapi/extension/pigallery2-smart-search-extension/search", prefs.smartSearchEndpoint)
        assertTrue(requestedPaths.any { it.contains("/pgapi/extension/pigallery2-smart-search-extension/search") })
    }

    @Test
    fun `GalleryViewModel blocks enabling Smart Search when extension is missing and defaults to normal mode when installed`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.smartSearchExtensionChecked = true
        prefs.smartSearchExtensionInstalled = false

        val vmMissing = GalleryViewModel(context.applicationContext as Application)
        assertFalse(vmMissing.isSmartSearchEnabled.value)
        assertFalse(vmMissing.isSmartSearchModeActive.value)

        // Attempting to enable when extension is missing MUST stay disabled
        vmMissing.setSmartSearchEnabled(true)
        assertFalse(vmMissing.isSmartSearchEnabled.value)
        assertFalse(vmMissing.isSmartSearchModeActive.value)
        assertFalse(vmMissing.shouldUseSmartSearchFor("sunset at the beach"))

        // When extension is installed, Smart Search capability is enabled automatically,
        // while Normal Search stays the default mode until toggled in the search bar
        prefs.smartSearchExtensionInstalled = true
        prefs.smartSearchUserPref = -1
        val vmInstalled = GalleryViewModel(context.applicationContext as Application)
        assertTrue(vmInstalled.isSmartSearchEnabled.value)
        assertFalse(vmInstalled.isSmartSearchModeActive.value)
        assertFalse(vmInstalled.shouldUseSmartSearchFor("sunset at the beach"))

        // Toggling Smart Search mode active routes natural-language queries to Smart Search
        vmInstalled.setSmartSearchModeActive(true)
        assertTrue(vmInstalled.isSmartSearchModeActive.value)
        assertTrue(vmInstalled.shouldUseSmartSearchFor("sunset at the beach"))
        assertFalse(
            "Explicit structured queries must route to standard search",
            vmInstalled.shouldUseSmartSearchFor("person:Alice AND keyword:Paris")
        )

        vmInstalled.setSmartSearchEnabled(false)
        assertFalse(vmInstalled.isSmartSearchEnabled.value)
        assertFalse(vmInstalled.isSmartSearchModeActive.value)

        vmInstalled.setSmartSearchEnabled(true)
        assertTrue(vmInstalled.isSmartSearchEnabled.value)
        assertFalse(vmInstalled.isSmartSearchModeActive.value)
    }

    @Test
    fun `Settings Features UI disables Smart Search switch with missing extension hint when extension is absent`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.smartSearchExtensionChecked = true
        prefs.smartSearchExtensionInstalled = false

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.setSelectedSettingsTab(1)

        composeRule.setContent {
            SettingsTabContent(viewModel = vm)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_smart_search_missing_hint", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("settings_smart_search_switch")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assertIsOff()
    }

    @Test
    fun `Settings Features UI enables Smart Search switch when extension is installed and toggles cleanly`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.smartSearchExtensionChecked = true
        prefs.smartSearchExtensionInstalled = true
        prefs.smartSearchUserPref = -1

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.setSelectedSettingsTab(1)

        composeRule.setContent {
            SettingsTabContent(viewModel = vm)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_smart_search_row").performScrollTo()
        composeRule.onNodeWithTag("settings_smart_search_missing_hint").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_smart_search_switch")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertIsOn()
            .performClick()

        composeRule.waitForIdle()
        assertFalse(vm.isSmartSearchEnabled.value)
        composeRule.onNodeWithTag("settings_smart_search_switch").assertIsOff()
    }

    @Test
    fun `SearchSuggestionsOverlay omits bulky mode chips while TopAppBar inline sparkle toggles Smart Search`() {
        prefs.isLoggedIn = true
        prefs.serverUrl = ""
        prefs.smartSearchExtensionChecked = true
        prefs.smartSearchExtensionInstalled = true
        prefs.smartSearchCanUse = true
        prefs.smartSearchUserPref = -1

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.openGlobalSearch()

        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                com.example.ui.GalleryScreen(viewModel = vm)
            }
        }
        composeRule.waitForIdle()

        // Bulky chips in suggestions overlay are gone
        composeRule.onNodeWithTag("search_mode_smart_chip").assertDoesNotExist()
        composeRule.onNodeWithTag("search_mode_standard_chip").assertDoesNotExist()

        // Normal search is active by default, minimal inline toggle switches between Normal & Smart Search
        assertFalse(vm.isSmartSearchModeActive.value)
        composeRule.onNodeWithTag("topbar_smart_search_toggle").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(vm.isSmartSearchModeActive.value)

        composeRule.onNodeWithTag("topbar_smart_search_toggle").performClick()
        composeRule.waitForIdle()
        assertFalse(vm.isSmartSearchModeActive.value)
    }

    @Test
    fun `detectSmartSearchExtension detects via index html ServerInject UIExtensionConfigs for normal User when settings returns 403`() {
        prefs.userRole = com.example.data.UserRoles.USER
        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when (path) {
                    "/" -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(
                            """
                            <!doctype html>
                            <html><head><script>
                            var ServerInject = {
                              user: {"id": 2, "name": "alice", "role": 3},
                              ConfigInject: {"Gallery": {"maxPhotoSize": 100}},
                              UIExtensionConfigs: [
                                {
                                  "tagName": "pg-smart-search",
                                  "label": "PiGallery2 Smart Search",
                                  "script": "/pgapi/extension/pigallery2-smart-search-extension/client.js"
                                }
                              ]
                            };
                            </script></head><body></body></html>
                            """.trimIndent().toResponseBody("text/html".toMediaType())
                        )
                        .build()
                    "/pgapi/settings" -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(403)
                        .message("Forbidden")
                        .body("""{"error":{"code":403,"message":"Admin required"},"result":null}""".toResponseBody("application/json".toMediaType()))
                        .build()
                    else -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("""{"error":{"code":404,"message":"Not found"},"result":null}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        val info = api.detectSmartSearchExtension("https://gallery.example.org", "c=1", "/pgapi")
        assertTrue("Normal User should detect Smart Search from ServerInject.UIExtensionConfigs", info.installed)
        assertTrue("Normal User should be allowed to use Smart Search", info.canUse)
        assertEquals("pigallery2-smart-search-extension", info.extensionId)
        assertTrue(prefs.smartSearchExtensionInstalled)
        assertTrue(prefs.smartSearchCanUse)
        assertTrue(prefs.isSmartSearchEffectivelyEnabled)
    }

    @Test
    fun `detectSmartSearchExtension detects nested Server Extensions in settings and respects global disabled flag`() {
        val nestedEnabled = mapOf(
            "Server" to mapOf(
                "Extensions" to mapOf(
                    "enabled" to true,
                    "extensions" to mapOf(
                        "pigallery2-smart-search-extension" to mapOf(
                            "enabled" to true,
                            "configs" to mapOf("minRole" to 3)
                        )
                    )
                )
            )
        )
        val detected = SmartSearchExtensionHelper.inspectExtensionConfig(nestedEnabled)
        assertNotNull(detected)
        assertTrue(detected!!.installed)
        assertEquals("pigallery2-smart-search-extension", detected.extensionId)

        val globallyDisabled = mapOf(
            "Server" to mapOf(
                "Extensions" to mapOf(
                    "enabled" to false,
                    "extensions" to mapOf(
                        "pigallery2-smart-search-extension" to mapOf("enabled" to true)
                    )
                )
            )
        )
        val disabled = SmartSearchExtensionHelper.inspectExtensionConfig(globallyDisabled)
        assertNotNull(disabled)
        assertFalse(disabled!!.installed)
    }

    @Test
    fun `detectSmartSearchExtension detects direct search route returning JSON 400 when status and settings unavailable`() {
        prefs.userRole = com.example.data.UserRoles.USER
        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when (path) {
                    "/" -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("<!doctype html><html><body>PiGallery2</body></html>".toResponseBody("text/html".toMediaType()))
                        .build()
                    "/pgapi/settings" -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(403)
                        .message("Forbidden")
                        .body("""{"error":{"code":403},"result":null}""".toResponseBody("application/json".toMediaType()))
                        .build()
                    "/pgapi/extension/smart-search/search" -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(400)
                        .message("Bad Request")
                        .body("""{"error":{"code":400,"message":"Missing query parameter"},"result":null}""".toResponseBody("application/json".toMediaType()))
                        .build()
                    else -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("""{"error":{"code":404},"result":null}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        val info = api.detectSmartSearchExtension("https://gallery.example.org", "c=1", "/pgapi")
        assertTrue(info.installed)
        assertTrue(info.canUse)
        assertEquals("/pgapi/extension/smart-search/search", info.searchEndpoint)
        assertEquals("/pgapi/extension/smart-search/search", prefs.smartSearchEndpoint)
    }

    @Test
    fun `detectSmartSearchExtension marks installed but role-restricted when extension endpoint itself returns 403`() {
        prefs.userRole = com.example.data.UserRoles.USER
        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when (path) {
                    "/pgapi/extension/smart-search/status" -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(403)
                        .message("Forbidden")
                        .body("""{"error":{"code":403,"message":"Admin role required"},"result":null}""".toResponseBody("application/json".toMediaType()))
                        .build()
                    else -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("""{"error":{"code":404},"result":null}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        val info = api.detectSmartSearchExtension("https://gallery.example.org", "c=1", "/pgapi")
        assertTrue(info.installed)
        assertFalse(info.canUse)
        assertEquals(com.example.data.UserRoles.ADMIN, info.minRole)
        assertFalse(prefs.isSmartSearchEffectivelyEnabled)

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.setSelectedSettingsTab(1)
        composeRule.setContent {
            SettingsTabContent(viewModel = vm)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_smart_search_permission_hint", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("settings_smart_search_missing_hint").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_smart_search_switch")
            .performScrollTo()
            .assertIsNotEnabled()
            .assertIsOff()
    }

    @Test
    fun `detectSmartSearchExtension inspects client js script to discover custom search route`() {
        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                when (req.url.encodedPath) {
                    "/pgapi/extension/ui-config" -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(
                            """
                            {
                              "error": null,
                              "result": {
                                "extensions": [
                                  {
                                    "id": "pigallery2-smart-search-extension",
                                    "script": "/pgapi/extension/pigallery2-smart-search-extension/client.js",
                                    "enabled": true
                                  }
                                ]
                              }
                            }
                            """.trimIndent().toResponseBody("application/json".toMediaType())
                        )
                        .build()
                    "/pgapi/extension/pigallery2-smart-search-extension/client.js" -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(
                            """
                            fetch('/pgapi/extension/pigallery2-smart-search-extension/vibe?q=' + encodeURIComponent(query));
                            """.trimIndent().toResponseBody("application/javascript".toMediaType())
                        )
                        .build()
                    "/pgapi/extension/pigallery2-smart-search-extension/vibe" -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(
                            """
                            {"error": null, "result": {"searchResult": {"media": [{"id": 77, "name": "snow_car.jpg", "directory": {"path": "Winter", "name": "2026"}}]}}}
                            """.trimIndent().toResponseBody("application/json".toMediaType())
                        )
                        .build()
                    else -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("""{"error":{"code":404},"result":null}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        val info = api.detectSmartSearchExtension("https://gallery.example.org", "c=1", "/pgapi")
        assertTrue(info.installed)
        assertEquals("/pgapi/extension/pigallery2-smart-search-extension/vibe", info.searchEndpoint)
        assertTrue(prefs.smartSearchDiscoveredEndpoints.contains("/pgapi/extension/pigallery2-smart-search-extension/vibe"))

        val searchDir = api.smartSearch("https://gallery.example.org", "car with snow", "c=1", "/pgapi")
        assertEquals(1, searchDir.media?.size)
        assertEquals("snow_car.jpg", searchDir.media?.first()?.name)
    }

    @Test
    fun `smartSearch clears stale endpoint and throws SmartSearchEndpointNotFoundException when all routes 404`() {
        prefs.smartSearchExtensionInstalled = true
        prefs.smartSearchEndpoint = "/pgapi/extension/semantic-search/search"

        api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(404)
                    .message("Not Found")
                    .body("""{"error":{"code":404},"result":null}""".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        var caught: Throwable? = null
        try {
            api.smartSearch("https://gallery.example.org", "car with snow", "c=1", "/pgapi")
        } catch (t: Throwable) {
            caught = t
        }
        assertTrue(caught is com.example.data.SmartSearchEndpointNotFoundException)
        assertEquals("", prefs.smartSearchEndpoint)
    }

    @Test
    fun `Smart Search mode is strictly scoped to Gallery tab and resets when switching tabs`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.smartSearchExtensionChecked = true
        prefs.smartSearchExtensionInstalled = true
        prefs.smartSearchCanUse = true
        prefs.smartSearchUserPref = -1

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.setActiveTab(com.example.ui.ActiveTab.GALLERY)
        vm.setSmartSearchModeActive(true)
        assertTrue(vm.isSmartSearchModeActive.value)
        assertTrue(vm.shouldUseSmartSearchFor("sunset at the beach"))

        // Switching to Albums resets Smart Search mode
        vm.setActiveTab(com.example.ui.ActiveTab.ALBUMS)
        assertFalse(vm.isSmartSearchModeActive.value)
        assertFalse(vm.shouldUseSmartSearchFor("sunset at the beach"))

        // Cannot activate Smart Search while on non-Gallery tabs
        vm.setSmartSearchModeActive(true)
        assertFalse(vm.isSmartSearchModeActive.value)
        assertFalse(vm.shouldUseSmartSearchFor("sunset at the beach"))

        vm.setActiveTab(com.example.ui.ActiveTab.PERSONS)
        vm.setSmartSearchModeActive(true)
        assertFalse(vm.isSmartSearchModeActive.value)
        assertFalse(vm.shouldUseSmartSearchFor("sunset at the beach"))

        vm.setActiveTab(com.example.ui.ActiveTab.REDISCOVER)
        vm.setSmartSearchModeActive(true)
        assertFalse(vm.isSmartSearchModeActive.value)
        assertFalse(vm.shouldUseSmartSearchFor("sunset at the beach"))

        // Calling openGlobalSearch from another tab switches to Gallery and defaults to Normal Search
        vm.setActiveTab(com.example.ui.ActiveTab.GALLERY)
        vm.setSmartSearchModeActive(true)
        assertTrue(vm.isSmartSearchModeActive.value)
        vm.setActiveTab(com.example.ui.ActiveTab.ALBUMS)
        assertFalse(vm.isSmartSearchModeActive.value)
        vm.openGlobalSearch()
        assertEquals(com.example.ui.ActiveTab.GALLERY, vm.activeTab.value)
        assertFalse(vm.isSmartSearchModeActive.value)
    }

    @Test
    fun `TopAppBar Smart Search toggle appears only in Gallery search and never in Albums or Persons search`() {
        prefs.isLoggedIn = true
        prefs.serverUrl = ""
        prefs.smartSearchExtensionChecked = true
        prefs.smartSearchExtensionInstalled = true
        prefs.smartSearchCanUse = true
        prefs.smartSearchUserPref = -1

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.openGlobalSearch()

        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                com.example.ui.GalleryScreen(viewModel = vm)
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("topbar_smart_search_toggle").assertIsDisplayed()

        // Albums search bar must never show Smart Search toggle
        vm.setActiveTab(com.example.ui.ActiveTab.ALBUMS)
        vm.setAlbumsSearchActive(true)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("topbar_search_field").assertIsDisplayed()
        composeRule.onNodeWithTag("topbar_smart_search_toggle").assertDoesNotExist()

        // Persons search bar must never show Smart Search toggle
        vm.setActiveTab(com.example.ui.ActiveTab.PERSONS)
        vm.setPersonsSearchActive(true)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("topbar_search_field").assertIsDisplayed()
        composeRule.onNodeWithTag("topbar_smart_search_toggle").assertDoesNotExist()
    }
}
