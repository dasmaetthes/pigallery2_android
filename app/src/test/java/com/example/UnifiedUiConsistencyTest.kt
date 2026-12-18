package com.example

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.ApiGPSData
import com.example.data.ApiMedia
import com.example.data.ApiMediaMetadata
import com.example.data.ApiSize
import com.example.data.PreferencesManager
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.ActiveTab
import com.example.ui.CollectionCard
import com.example.ui.GalleryCardDefaults
import com.example.ui.GalleryScreen
import com.example.ui.GalleryViewModel
import com.example.ui.MediaGridCard
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.getDarkColorSchemeForOption
import com.example.ui.theme.getLightColorSchemeForOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
@Config(sdk = [33])
class UnifiedUiConsistencyTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var prefs: PreferencesManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        prefs = PreferencesManager(context)
        prefs.clear()
        prefs.isLoggedIn = true
        prefs.serverUrl = ""
    }

    @Test
    fun `Albums and Persons tabs expose unified TopAppBar search icon and inline search field`() {
        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.setActiveTab(ActiveTab.ALBUMS)

        composeTestRule.setContent {
            MaterialTheme {
                GalleryScreen(viewModel = vm)
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("topbar_search_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("topbar_search_field").assertIsDisplayed().performTextInput("Summer")
        composeTestRule.waitForIdle()
        assertEquals("Summer", vm.albumsFilterQuery.value)

        // First close click clears text; second closes search
        composeTestRule.onNodeWithTag("topbar_search_close_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals("", vm.albumsFilterQuery.value)
        assertTrue(vm.isAlbumsSearchActive.value)

        composeTestRule.onNodeWithTag("topbar_search_close_button").performClick()
        composeTestRule.waitForIdle()
        assertFalse(vm.isAlbumsSearchActive.value)

        // Switch to Persons tab and verify identical TopAppBar search behavior
        composeTestRule.onNodeWithTag("nav_tab_persons").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("topbar_search_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("topbar_search_field").assertIsDisplayed().performTextInput("Alex")
        composeTestRule.waitForIdle()
        assertEquals("Alex", vm.personsFilterQuery.value)
    }

    @Test
    fun `3-dot menu omits Refresh and Select items, shows global entries cleanly, and is hidden on Settings with Back navigation`() {
        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.setActiveTab(ActiveTab.ALBUMS)

        composeTestRule.setContent {
            MaterialTheme {
                GalleryScreen(viewModel = vm)
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("more_options_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("menu_refresh").assertDoesNotExist()
        composeTestRule.onNodeWithTag("menu_select_items").assertDoesNotExist()
        composeTestRule.onNodeWithTag("menu_global_divider").assertDoesNotExist()
        composeTestRule.onNodeWithTag("menu_settings").assertIsDisplayed()
        composeTestRule.onNodeWithTag("menu_about").assertIsDisplayed()

        // Navigate to Settings via ViewModel (avoiding menu 200ms delay flakiness) and verify 3-dot menu is hidden
        vm.setActiveTab(ActiveTab.SETTINGS)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("more_options_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("topbar_back_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        // Back from Settings returns to the previous non-Settings tab (ALBUMS)
        assertEquals(ActiveTab.ALBUMS, vm.activeTab.value)
    }

    @Test
    fun `toggleSelectAllMedia selects and clears all visible items and goBackFolder clears active tab search first`() {
        val vm = GalleryViewModel(context.applicationContext as Application)
        val media = listOf(
            ApiMedia(id = 1, name = "a.jpg", metadata = null, parentPath = "p"),
            ApiMedia(id = 2, name = "b.jpg", metadata = null, parentPath = "p")
        )

        vm.toggleSelectAllMedia(media)
        assertTrue(vm.isSelectMode.value)
        assertEquals(2, vm.selectedMediaForShare.value.size)

        vm.toggleSelectAllMedia(media)
        assertEquals(0, vm.selectedMediaForShare.value.size)

        // Exiting select mode via back
        assertTrue(vm.goBackFolder())
        assertFalse(vm.isSelectMode.value)

        // Back on Albums tab clears search/filter before leaving tab
        vm.setActiveTab(ActiveTab.ALBUMS)
        vm.setAlbumsSearchActive(true)
        vm.setAlbumsFilterQuery("Vacation")
        assertTrue(vm.goBackFolder())
        assertFalse(vm.isAlbumsSearchActive.value)
        assertEquals("", vm.albumsFilterQuery.value)
        assertEquals(ActiveTab.ALBUMS, vm.activeTab.value)
    }

    @Test
    fun `theme color schemes populate distinct Material 3 surface container hierarchy across light, dark, and OLED modes`() {
        val colorOptions = listOf("Purple", "Blue", "Green", "Orange", "Teal", "Pink", "Grey", "White")

        colorOptions.forEach { option ->
            val light = getLightColorSchemeForOption(option)
            assertNotEquals("Light $option low vs default", light.surfaceContainerLow, light.surfaceContainer)
            assertNotEquals("Light $option default vs high", light.surfaceContainer, light.surfaceContainerHigh)
            assertNotEquals("Light $option high vs highest", light.surfaceContainerHigh, light.surfaceContainerHighest)

            val dark = getDarkColorSchemeForOption(option, isOled = false)
            assertNotEquals("Dark $option low vs default", dark.surfaceContainerLow, dark.surfaceContainer)
            assertNotEquals("Dark $option default vs high", dark.surfaceContainer, dark.surfaceContainerHigh)
            assertNotEquals("Dark $option high vs highest", dark.surfaceContainerHigh, dark.surfaceContainerHighest)
        }

        val oled = getDarkColorSchemeForOption("Blue", isOled = true)
        assertEquals(Color(0xFF000000), oled.background)
        assertEquals(Color(0xFF000000), oled.surfaceContainerLowest)
        assertNotEquals(oled.surfaceContainerLowest, oled.surfaceContainerLow)
        assertNotEquals(oled.surfaceContainerLow, oled.surfaceContainer)
        assertNotEquals(oled.surfaceContainer, oled.surfaceContainerHigh)
        assertNotEquals(oled.surfaceContainerHigh, oled.surfaceContainerHighest)
    }

    @Test
    fun `GalleryCardDefaults defines uniform Material 3 Surface elevation and shape configuration`() {
        assertTrue(GalleryCardDefaults.PreviewElevation > GalleryCardDefaults.CollectionElevation)
        assertTrue(GalleryCardDefaults.CollectionElevation > GalleryCardDefaults.MediaElevation)
        assertTrue(GalleryCardDefaults.MediaSelectedElevation > GalleryCardDefaults.MediaElevation)
        assertTrue(GalleryCardDefaults.MediaPressedElevation > GalleryCardDefaults.MediaSelectedElevation)
        assertTrue(GalleryCardDefaults.CollectionPressedElevation > GalleryCardDefaults.CollectionElevation)

        val vm = GalleryViewModel(context.applicationContext as Application)
        val media = ApiMedia(id = 42, name = "sunset.jpg", metadata = null, parentPath = "vacation")
        var albumClicked = false
        var mediaClicked = false

        lateinit var restingMediaStyle: com.example.ui.MediaCardSurfaceStyle
        lateinit var restingCollectionStyle: com.example.ui.MediaCardSurfaceStyle
        lateinit var selectedMediaStyle: com.example.ui.MediaCardSurfaceStyle
        lateinit var pressedMediaStyle: com.example.ui.MediaCardSurfaceStyle
        lateinit var defaultShape: androidx.compose.ui.graphics.Shape
        lateinit var themeMediumShape: androidx.compose.ui.graphics.Shape

        composeTestRule.setContent {
            MyApplicationTheme(themeColorOption = "Blue", darkTheme = true, isOledMode = false) {
                themeMediumShape = MaterialTheme.shapes.medium
                defaultShape = GalleryCardDefaults.mediaCardShape()
                restingMediaStyle = GalleryCardDefaults.mediaCardSurfaceStyle(cornerRadius = 12.dp)
                restingCollectionStyle = GalleryCardDefaults.collectionCardSurfaceStyle(cornerRadius = 12.dp)
                selectedMediaStyle = GalleryCardDefaults.mediaCardSurfaceStyle(cornerRadius = 12.dp, isSelected = true)
                pressedMediaStyle = GalleryCardDefaults.mediaCardSurfaceStyle(cornerRadius = 12.dp, isPressed = true)

                androidx.compose.foundation.layout.Column {
                    CollectionCard(
                        name = "Summer 2026",
                        count = "18",
                        coverUrl = null,
                        cacheKey = "album_1",
                        cookies = "",
                        placeholderIcon = Icons.Outlined.PhotoLibrary,
                        cornerRadius = 12.dp,
                        aspectRatio = 1f,
                        onClick = { albumClicked = true },
                        modifier = Modifier.testTag("test_collection_card")
                    )
                    MediaGridCard(
                        media = media,
                        aspectRatio = 1f,
                        cornerRadiusDp = 12.dp,
                        isSelectMode = false,
                        isSelected = false,
                        cookies = "",
                        viewModel = vm,
                        onMediaClick = { mediaClicked = true },
                        onToggleSelect = {},
                        modifier = Modifier.testTag("test_media_card")
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        assertEquals(themeMediumShape, defaultShape)
        assertEquals(GalleryCardDefaults.MediaTonalElevation, restingMediaStyle.tonalElevation)
        assertEquals(GalleryCardDefaults.MediaElevation, restingMediaStyle.shadowElevation)
        assertNull(restingMediaStyle.border)
        assertNull(restingCollectionStyle.border)
        assertNotNull(selectedMediaStyle.border)
        assertTrue(selectedMediaStyle.tonalElevation > restingMediaStyle.tonalElevation)
        assertTrue(selectedMediaStyle.shadowElevation > restingMediaStyle.shadowElevation)
        assertTrue(pressedMediaStyle.shadowElevation > selectedMediaStyle.shadowElevation)

        composeTestRule.onNodeWithTag("test_collection_card").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("test_media_card").assertIsDisplayed().performClick()
        assertTrue(albumClicked)
        assertTrue(mediaClicked)
    }

    @Test
    fun `Appearance settings displays language options including Ukrainian and persists selection`() {
        val previousLocale = java.util.Locale.getDefault()
        try {
            val vm = GalleryViewModel(context.applicationContext as Application)
            vm.setActiveTab(ActiveTab.SETTINGS)
            vm.setSelectedSettingsTab(0)

            composeTestRule.setContent {
                MyApplicationTheme {
                    GalleryScreen(viewModel = vm)
                }
            }

            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("settings_language_card").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithTag("language_option_system").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithTag("language_option_en").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithTag("language_option_de").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithTag("language_option_uk").performScrollTo().assertIsDisplayed().performClick()

            composeTestRule.waitForIdle()
            assertEquals(com.example.util.LocaleHelper.LANGUAGE_UKRAINIAN, vm.appLanguage.value)
            assertEquals(com.example.util.LocaleHelper.LANGUAGE_UKRAINIAN, prefs.appLanguage)

            val ukContext = com.example.util.LocaleHelper.wrapContext(context)
            assertEquals("Мова", ukContext.getString(R.string.language))
            assertEquals("Оформлення", ukContext.getString(R.string.settings_tab_appearance))
            assertEquals("Галерея", ukContext.getString(R.string.gallery))
        } finally {
            java.util.Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun `UnifiedGlobalTopAppBar keeps consistent search placement across Gallery, Albums, People, and Rediscover`() {
        val vm = GalleryViewModel(context.applicationContext as Application)

        composeTestRule.setContent {
            MyApplicationTheme {
                GalleryScreen(viewModel = vm)
            }
        }

        // Verify unified TopAppBar and Search icon across all 4 primary screens
        listOf(
            ActiveTab.GALLERY,
            ActiveTab.ALBUMS,
            ActiveTab.PERSONS,
            ActiveTab.REDISCOVER
        ).forEach { tab ->
            vm.setActiveTab(tab)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("unified_top_app_bar").assertIsDisplayed()
            composeTestRule.onNodeWithTag("topbar_search_button").assertIsDisplayed()
            composeTestRule.onNodeWithTag("more_options_button").assertIsDisplayed()
        }

        // Clicking Search on Rediscover opens global search in Gallery
        composeTestRule.onNodeWithTag("topbar_search_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals(ActiveTab.GALLERY, vm.activeTab.value)
        assertTrue(vm.isSearchActive.value)
        composeTestRule.onNodeWithTag("topbar_search_field").assertIsDisplayed()
    }

    @Test
    fun `EmptyStateView renders Material 3 illustration, guidance tip, and primary and secondary actions`() {
        var primaryClicked = false
        var secondaryClicked = false

        composeTestRule.setContent {
            MyApplicationTheme {
                com.example.ui.EmptyStateView(
                    title = "No matching items found",
                    subtitle = "No media matches your current search criteria.",
                    illustration = com.example.ui.EmptyStateIllustration.SEARCH,
                    guidanceText = "Try broader keywords or adjust filters in Advanced Search.",
                    actionLabel = "Clear search",
                    onAction = { primaryClicked = true },
                    secondaryActionLabel = "Advanced search",
                    onSecondaryAction = { secondaryClicked = true }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("empty_state_container").assertIsDisplayed()
        composeTestRule.onNodeWithTag("empty_state_illustration").assertIsDisplayed()
        composeTestRule.onNodeWithTag("empty_state_title").assertIsDisplayed()
        composeTestRule.onNodeWithTag("empty_state_subtitle").assertIsDisplayed()
        composeTestRule.onNodeWithTag("empty_state_guidance").assertIsDisplayed()

        composeTestRule.onNodeWithTag("empty_state_action_button").performScrollTo().assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("empty_state_secondary_action_button").performScrollTo().assertIsDisplayed().performClick()

        assertTrue(primaryClicked)
        assertTrue(secondaryClicked)
    }

    @Test
    @Config(qualifiers = "w840dp-h600dp")
    fun `GalleryScreen adapts to NavigationRail on wide screens and uses custom Manrope and Inter typography`() {
        val vm = GalleryViewModel(context.applicationContext as Application)

        assertEquals(com.example.ui.theme.DisplayFontFamily, com.example.ui.theme.Typography.titleLarge.fontFamily)
        assertEquals(com.example.ui.theme.DisplayFontFamily, com.example.ui.theme.Typography.headlineMedium.fontFamily)
        assertEquals(com.example.ui.theme.BodyFontFamily, com.example.ui.theme.Typography.bodyMedium.fontFamily)
        assertEquals(com.example.ui.theme.BodyFontFamily, com.example.ui.theme.Typography.labelLarge.fontFamily)

        composeTestRule.setContent {
            MyApplicationTheme {
                GalleryScreen(viewModel = vm)
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("adaptive_navigation_rail").assertIsDisplayed()
        composeTestRule.onNodeWithTag("adaptive_navigation_bar").assertDoesNotExist()
        composeTestRule.onNodeWithTag("nav_tab_albums").performClick()
        composeTestRule.waitForIdle()
        assertEquals(ActiveTab.ALBUMS, vm.activeTab.value)
    }

    @Test
    fun `TopAppBar displays Map button next to Sort for Album and Person detail views`() {
        val vm = GalleryViewModel(context.applicationContext as Application)
        val album = com.example.data.ApiAlbum(
            id = 1,
            name = "Vacation",
            locked = false,
            searchQuery = mapOf("type" to 100, "value" to "Vacation"),
            cache = null
        )
        val person = com.example.data.ApiPerson(
            id = 2,
            name = "Alex",
            isFavourite = false,
            cache = com.example.data.ApiPersonCache(count = 1)
        )
        val sampleDir = com.example.data.ApiDirectory(
            id = 10,
            name = "Results",
            path = "",
            directories = emptyList(),
            media = listOf(
                ApiMedia(
                    id = 101,
                    name = "photo.jpg",
                    metadata = com.example.data.ApiMediaMetadata(
                        gps = com.example.data.ApiGPSData(48.1351, 11.5820)
                    ),
                    parentPath = "2025/Trip"
                )
            )
        )

        val selectedAlbumField = GalleryViewModel::class.java.getDeclaredField("_selectedAlbum")
        selectedAlbumField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val selectedAlbumFlow = selectedAlbumField.get(vm) as kotlinx.coroutines.flow.MutableStateFlow<com.example.data.ApiAlbum?>

        val albumContentField = GalleryViewModel::class.java.getDeclaredField("_albumContentState")
        albumContentField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val albumContentFlow = albumContentField.get(vm) as kotlinx.coroutines.flow.MutableStateFlow<com.example.ui.GalleryUiState?>

        val selectedPersonField = GalleryViewModel::class.java.getDeclaredField("_selectedPerson")
        selectedPersonField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val selectedPersonFlow = selectedPersonField.get(vm) as kotlinx.coroutines.flow.MutableStateFlow<com.example.data.ApiPerson?>

        val personContentField = GalleryViewModel::class.java.getDeclaredField("_personContentState")
        personContentField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val personContentFlow = personContentField.get(vm) as kotlinx.coroutines.flow.MutableStateFlow<com.example.ui.GalleryUiState?>

        composeTestRule.setContent {
            MyApplicationTheme {
                GalleryScreen(viewModel = vm)
            }
        }

        // Album detail: Map button is displayed directly to the right of Sort
        vm.setActiveTab(ActiveTab.ALBUMS)
        selectedAlbumFlow.value = album
        albumContentFlow.value = com.example.ui.GalleryUiState.Success(sampleDir)
        composeTestRule.waitForIdle()

        val albumSortBounds = composeTestRule.onNodeWithTag("topbar_sort_button").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val albumMapBounds = composeTestRule.onNodeWithTag("topbar_map_button").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("Map button should be positioned to the right of Sort in Album detail", albumMapBounds.left >= albumSortBounds.right - 1f)

        // Person detail: Map button is displayed directly to the right of Sort
        vm.setActiveTab(ActiveTab.PERSONS)
        selectedPersonFlow.value = person
        personContentFlow.value = com.example.ui.GalleryUiState.Success(sampleDir)
        composeTestRule.waitForIdle()

        val personSortBounds = composeTestRule.onNodeWithTag("topbar_sort_button").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val personMapBounds = composeTestRule.onNodeWithTag("topbar_map_button").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        composeTestRule.onNodeWithTag("topbar_person_favorite_button").assertDoesNotExist()
        assertTrue("Map button should be positioned to the right of Sort in Person detail", personMapBounds.left >= personSortBounds.right - 1f)
    }

    @Test
    fun `LoginScreen renders unified Material 3 logo badge, inputs, and demo server action`() {
        prefs.isLoggedIn = false
        val vm = GalleryViewModel(context.applicationContext as Application)

        composeTestRule.setContent {
            MyApplicationTheme(themeColorOption = "Blue", darkTheme = false, isOledMode = false) {
                com.example.ui.LoginScreen(viewModel = vm)
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("login_app_logo").assertIsDisplayed()
        composeTestRule.onNodeWithTag("server_url_input").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("local_server_url_input").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("username_input").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("password_input").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("connect_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("demo_server_button").performScrollTo().assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("connect_button").assertIsDisplayed()
    }

    @Test
    fun `SettingsTabContent and AboutScreen expose unified sections, buttons, and navigation`() {
        prefs.autoCheckUpdates = false
        val vm = GalleryViewModel(context.applicationContext as Application)
        var aboutOpened = false
        var aboutBackClicked = false
        val showAbout = androidx.compose.runtime.mutableStateOf(false)

        composeTestRule.setContent {
            MyApplicationTheme {
                if (showAbout.value) {
                    com.example.ui.AboutScreen(
                        viewModel = vm,
                        onBack = {
                            aboutBackClicked = true
                            showAbout.value = false
                        }
                    )
                } else {
                    com.example.ui.SettingsTabContent(
                        viewModel = vm,
                        onOpenAbout = {
                            aboutOpened = true
                            showAbout.value = true
                        }
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_tab_0").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_tab_1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_tab_2").assertIsDisplayed()

        // Switch to Server tab and navigate to AboutScreen
        composeTestRule.onNodeWithTag("settings_tab_2").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_local_server_input").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_disconnect_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_about_card").performScrollTo().assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        assertTrue(aboutOpened)
        composeTestRule.onNodeWithTag("about_top_app_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("about_hero_logo").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("about_check_updates_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("about_github_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("about_issues_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("about_back_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        assertTrue(aboutBackClicked)
    }

    @Test
    fun `MapBrowserDialog displays unified empty state when no geotagged media exists`() {
        prefs.autoCheckUpdates = false
        val vm = GalleryViewModel(context.applicationContext as Application)
        var dismissed = false

        composeTestRule.setContent {
            MyApplicationTheme(themeColorOption = "Teal", darkTheme = false, isOledMode = false) {
                com.example.ui.MapBrowserDialog(
                    mediaList = listOf(
                        ApiMedia(id = 1, name = "no_gps.jpg", metadata = null, parentPath = "p")
                    ),
                    viewModel = vm,
                    onDismiss = { dismissed = true }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("map_empty_state").assertIsDisplayed()
        composeTestRule.onNodeWithTag("empty_state_action_button").performScrollTo().assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        assertTrue(dismissed)
    }

    @Test
    @Config(qualifiers = "w840dp-h480dp")
    fun `MapBrowserDialog adapts side by side in wide landscape and renders unified floating controls, preview card, and timeline`() {
        prefs.autoCheckUpdates = false
        val vm = GalleryViewModel(context.applicationContext as Application)
        var dismissed = false
        val geoMedia = listOf(
            ApiMedia(
                id = 10,
                name = "alps.jpg",
                metadata = com.example.data.ApiMediaMetadata(
                    gps = com.example.data.ApiGPSData(47.2692, 11.4041)
                ),
                parentPath = "trip"
            ),
            ApiMedia(
                id = 11,
                name = "lake.jpg",
                metadata = com.example.data.ApiMediaMetadata(
                    gps = com.example.data.ApiGPSData(47.3769, 8.5417)
                ),
                parentPath = "trip"
            )
        )

        composeTestRule.setContent {
            MyApplicationTheme(themeColorOption = "Blue", darkTheme = true, isOledMode = false) {
                com.example.ui.MapBrowserDialog(
                    mediaList = geoMedia,
                    viewModel = vm,
                    onDismiss = { dismissed = true }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("native_map_canvas").assertIsDisplayed()
        composeTestRule.onNodeWithTag("map_close_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("map_travel_track_toggle").assertIsDisplayed()
        composeTestRule.onNodeWithTag("map_menu_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("map_zoom_in_button").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("map_zoom_out_button").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("map_center_button").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("map_preview_card").assertIsDisplayed()
        composeTestRule.onNodeWithText("1 / 2", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithTag("map_play_pause_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("map_timeline_row").assertIsDisplayed()
        composeTestRule.onNodeWithTag("map_timeline_item_0").assertIsDisplayed()
        composeTestRule.onNodeWithTag("map_timeline_item_1").assertIsDisplayed()

        // Side-by-side layout in landscape: preview card is positioned to the right of the map pane and its controls
        val zoomInBounds = composeTestRule.onNodeWithTag("map_zoom_in_button").fetchSemanticsNode().boundsInRoot
        val layersBounds = composeTestRule.onNodeWithTag("map_menu_button").fetchSemanticsNode().boundsInRoot
        val previewBounds = composeTestRule.onNodeWithTag("map_preview_card").fetchSemanticsNode().boundsInRoot
        assertTrue("Preview card should be side-by-side to the right of the map in landscape", previewBounds.left >= zoomInBounds.right - 1f)
        assertTrue("Layer button should sit on the map pane to the left of the preview card", previewBounds.left >= layersBounds.right - 1f)

        // Controls remain permanently visible after advancing time past 5 seconds and during playback
        composeTestRule.mainClock.advanceTimeBy(5000L)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("map_close_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("map_travel_track_toggle").assertIsDisplayed()
        composeTestRule.onNodeWithTag("map_menu_button").assertIsDisplayed()

        // Toggle travel track directly in 1 tap and verify accessibility label updates
        composeTestRule.onNodeWithTag("map_travel_track_toggle").performClick()
        composeTestRule.waitForIdle()
        val toggledSemantics = composeTestRule.onNodeWithTag("map_travel_track_toggle").fetchSemanticsNode()
        val contentDesc = toggledSemantics.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription) { emptyList() }
        assertTrue("Route toggle should now offer showing travel track", contentDesc.contains("Show Travel Track"))

        // Open Map layer selector menu and select a different layer
        composeTestRule.onNodeWithTag("map_menu_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("map_provider_base").assertIsDisplayed()
        composeTestRule.onNodeWithTag("map_provider_dark_matter").performScrollTo().assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("map_menu_button").assertIsDisplayed()

        // Close button remains clickable
        composeTestRule.onNodeWithTag("map_close_button").performClick()
        composeTestRule.waitForIdle()
        assertTrue(dismissed)
    }

    @Test
    fun `Map cluster expansion zooms to split spread markers and spiderfies co-located markers`() {
        val vm = GalleryViewModel(context.applicationContext as Application)
        // Spread markers across a city: should choose ZoomToBounds
        val spreadCoords = listOf(
            com.example.ui.latLonToNormalized(48.1351, 11.5820),
            com.example.ui.latLonToNormalized(48.1651, 11.6120)
        )
        val spreadAction = com.example.ui.computeClusterExpansionTarget(
            coords = spreadCoords,
            currentZoom = 6.0,
            viewportWidth = 1080f,
            viewportHeight = 1920f,
            tileSizePx = 768f,
            clusterRadiusPx = 144f
        )
        assertTrue("Spread markers should zoom in to split cluster", spreadAction is com.example.ui.ClusterExpansionAction.ZoomToBounds)
        val zoomAction = spreadAction as com.example.ui.ClusterExpansionAction.ZoomToBounds
        assertTrue("Target zoom should increase substantially to split cluster", zoomAction.targetZoom >= 10.0)

        // Co-located markers at identical GPS: should choose SpiderfyInPlace
        val colocatedCoords = listOf(
            com.example.ui.latLonToNormalized(48.1351, 11.5820),
            com.example.ui.latLonToNormalized(48.1351, 11.5820),
            com.example.ui.latLonToNormalized(48.1351, 11.5820)
        )
        val colocatedAction = com.example.ui.computeClusterExpansionTarget(
            coords = colocatedCoords,
            currentZoom = 12.0,
            viewportWidth = 1080f,
            viewportHeight = 1920f,
            tileSizePx = 768f,
            clusterRadiusPx = 144f
        )
        assertTrue("Co-located markers should spiderfy in-place", colocatedAction is com.example.ui.ClusterExpansionAction.SpiderfyInPlace)

        // Spiderfy offsets must be non-overlapping
        val offsets = com.example.ui.computeSpiderfyOffsets(count = 10, baseRadiusPx = 150f, itemDiameterPx = 100f)
        assertEquals(10, offsets.size)
        for (i in offsets.indices) {
            for (j in i + 1 until offsets.size) {
                val dist = kotlin.math.hypot((offsets[i].x - offsets[j].x).toDouble(), (offsets[i].y - offsets[j].y).toDouble())
                assertTrue("Spiderfy items $i and $j should not overlap (dist=$dist)", dist >= 95.0)
            }
        }

        // UI test: clicking a co-located cluster in MapBrowserDialog expands individual clickable markers
        val colocatedMedia = listOf(
            ApiMedia(
                id = 901,
                name = "spot_1.jpg",
                parentPath = "Trip",
                metadata = ApiMediaMetadata(
                    size = ApiSize(1920, 1080),
                    creationDate = 1715000000000L,
                    gps = ApiGPSData(latitude = 48.1351, longitude = 11.5820)
                )
            ),
            ApiMedia(
                id = 902,
                name = "spot_2.jpg",
                parentPath = "Trip",
                metadata = ApiMediaMetadata(
                    size = ApiSize(1920, 1080),
                    creationDate = 1715000060000L,
                    gps = ApiGPSData(latitude = 48.1351, longitude = 11.5820)
                )
            ),
            ApiMedia(
                id = 903,
                name = "spot_3.jpg",
                parentPath = "Trip",
                metadata = ApiMediaMetadata(
                    size = ApiSize(1920, 1080),
                    creationDate = 1715000120000L,
                    gps = ApiGPSData(latitude = 48.1351, longitude = 11.5820)
                )
            )
        )

        composeTestRule.setContent {
            MyApplicationTheme(themeColorOption = "Blue", darkTheme = true, isOledMode = false) {
                com.example.ui.MapBrowserDialog(
                    mediaList = colocatedMedia,
                    viewModel = vm,
                    onDismiss = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        // Cluster bubble shows "3" and clicking it spiderfies into 3 individual markers + close hub
        composeTestRule.onNodeWithText("3").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("map_spiderfy_close").assertIsDisplayed()
        composeTestRule.onNodeWithTag("map_spiderfy_item_901").assertIsDisplayed()
        composeTestRule.onNodeWithTag("map_spiderfy_item_902").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("map_spiderfy_item_903").assertIsDisplayed()

        // Clicking the center collapse hub collapses the spiderfied ring back into the cluster
        composeTestRule.onNodeWithTag("map_spiderfy_close").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("map_spiderfy_close").assertDoesNotExist()
        composeTestRule.onNodeWithText("3").assertIsDisplayed()
    }

    @Test
    fun `Settings Server tab renders clean readable single-line labels and editable suffix fields`() {
        prefs.serverUrl = "https://gallery.example.com"
        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.setSelectedSettingsTab(2) // Server tab

        composeTestRule.setContent {
            MyApplicationTheme(themeColorOption = "White", darkTheme = true, isOledMode = true) {
                com.example.ui.SettingsTabContent(
                    viewModel = vm,
                    onOpenAbout = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_local_server_input").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_default_root_path_input").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_thumb_suffix_input").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_preload_suffix_input").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_video_suffix_input").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithText("Thumbnail Path Suffix").assertIsDisplayed()
        composeTestRule.onNodeWithText("Fullscreen Preload Suffix").assertIsDisplayed()
        composeTestRule.onNodeWithText("Video Path Suffix").assertIsDisplayed()
    }

    @Test
    fun `Map route playback advances smoothly across multiple stops without stalling and pauses on tap`() {
        prefs.autoCheckUpdates = false
        prefs.slideshowDuration = 1
        val vm = GalleryViewModel(context.applicationContext as Application)
        val routeMedia = listOf(
            ApiMedia(
                id = 201,
                name = "stop_one.jpg",
                parentPath = "Route",
                metadata = ApiMediaMetadata(
                    creationDate = 1715000000000L,
                    gps = ApiGPSData(48.1351, 11.5820)
                )
            ),
            ApiMedia(
                id = 202,
                name = "stop_two.jpg",
                parentPath = "Route",
                metadata = ApiMediaMetadata(
                    creationDate = 1715003600000L,
                    gps = ApiGPSData(48.2082, 16.3738)
                )
            ),
            ApiMedia(
                id = 203,
                name = "stop_three.jpg",
                parentPath = "Route",
                metadata = ApiMediaMetadata(
                    creationDate = 1715007200000L,
                    gps = ApiGPSData(47.3769, 8.5417)
                )
            )
        )

        composeTestRule.setContent {
            MyApplicationTheme(themeColorOption = "Blue", darkTheme = true, isOledMode = false) {
                com.example.ui.MapBrowserDialog(
                    mediaList = routeMedia,
                    viewModel = vm,
                    onDismiss = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("stop_one.jpg").assertIsDisplayed()

        // Start playback
        composeTestRule.onNodeWithTag("map_play_pause_button").performClick()
        composeTestRule.waitForIdle()

        // Advance past first stop dwell (650ms) so playback moves cleanly to stop 2
        composeTestRule.mainClock.advanceTimeBy(800L)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("stop_two.jpg").assertIsDisplayed()

        // Advance past stop 2 flight+dwell (1100ms) so playback reaches stop 3
        composeTestRule.mainClock.advanceTimeBy(1200L)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("stop_three.jpg").assertIsDisplayed()

        // Finish route, restart playback, and verify tapping a timeline item pauses playback
        composeTestRule.mainClock.advanceTimeBy(1000L)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("map_play_pause_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("map_timeline_item_0").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.mainClock.advanceTimeBy(1500L)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("stop_one.jpg").assertIsDisplayed()
    }

    @Test
    fun `MapBrowserDialog safely handles large co-located clusters via +N picker and ignores invalid or duplicate GPS`() {
        prefs.autoCheckUpdates = false
        val vm = GalleryViewModel(context.applicationContext as Application)

        val largeColocatedPlusInvalid = buildList {
            for (i in 1..15) {
                add(
                    ApiMedia(
                        id = 500 + i,
                        name = "burst_$i.jpg",
                        parentPath = "Burst",
                        metadata = ApiMediaMetadata(
                            creationDate = 1715000000000L + i * 1000L,
                            gps = ApiGPSData(48.1351, 11.5820)
                        )
                    )
                )
            }
            // Duplicate of existing item + NaN/out-of-bounds GPS items should not crash composition or projection
            add(first())
            add(
                ApiMedia(
                    id = 998,
                    name = "nan_gps.jpg",
                    parentPath = "Broken",
                    metadata = ApiMediaMetadata(
                        gps = ApiGPSData(Double.NaN, 11.5820)
                    )
                )
            )
            add(
                ApiMedia(
                    id = 999,
                    name = "oob_gps.jpg",
                    parentPath = "Broken",
                    metadata = ApiMediaMetadata(
                        gps = ApiGPSData(120.0, Double.POSITIVE_INFINITY)
                    )
                )
            )
        }

        composeTestRule.setContent {
            MyApplicationTheme(themeColorOption = "Blue", darkTheme = true, isOledMode = false) {
                com.example.ui.MapBrowserDialog(
                    mediaList = largeColocatedPlusInvalid,
                    viewModel = vm,
                    onDismiss = {}
                )
            }
        }

        composeTestRule.waitForIdle()
        // Cluster badge shows deduplicated 15 items; clicking spiderfies and renders "+4" overflow hub
        composeTestRule.onNodeWithText("15").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("map_spiderfy_close").assertIsDisplayed()
        composeTestRule.onNodeWithTag("map_spiderfy_more").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("map_cluster_picker").assertIsDisplayed()
        composeTestRule.onNodeWithTag("map_cluster_picker_item_501").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("map_cluster_picker_close").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("map_cluster_picker").assertDoesNotExist()
    }

    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
    @Test
    fun `MyApplicationTheme disables framework sparkle ripple and provides SmoothRippleIndication across navigation and settings tabs`() {
        var capturedRippleConfig: Any? = Any()
        var capturedIndication: Any? = null
        val vm = GalleryViewModel(context.applicationContext as Application)

        composeTestRule.setContent {
            MyApplicationTheme(themeColorOption = "Purple", darkTheme = true, isOledMode = false) {
                capturedRippleConfig = androidx.compose.material3.LocalRippleConfiguration.current
                capturedIndication = androidx.compose.foundation.LocalIndication.current
                GalleryScreen(viewModel = vm)
            }
        }

        composeTestRule.waitForIdle()
        assertEquals(null, capturedRippleConfig)
        assertTrue(
            "Expected SmoothRippleIndication to replace platform sparkle RippleDrawable",
            capturedIndication is com.example.ui.theme.SmoothRippleIndication
        )

        // Switch across all main tabs cleanly with smooth highlight indication
        composeTestRule.onNodeWithTag("nav_tab_albums").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("nav_tab_persons").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("nav_tab_rediscover").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("nav_tab_gallery").performClick()
        composeTestRule.waitForIdle()

        // Switch into Settings and cycle through all Settings tabs
        vm.setActiveTab(com.example.ui.ActiveTab.SETTINGS)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_tab_1").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_tab_2").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_tab_0").performClick()
        composeTestRule.waitForIdle()
    }

    @Test
    fun `AdvancedQueryBuilderDialog renders clean full-width attributes, visible AND-OR connector, toggleable grouping, and non-wrapping actions`() {
        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.updateSearchQueryText("keyword:Paris AND keyword:2022")
        var appliedQuery: String? = null

        composeTestRule.setContent {
            MyApplicationTheme(themeColorOption = "Purple", darkTheme = true, isOledMode = false) {
                com.example.ui.AdvancedQueryBuilderDialog(
                    viewModel = vm,
                    canManageAlbums = true,
                    onDismissRequest = {},
                    onSearchApplied = { appliedQuery = it }
                )
            }
        }

        composeTestRule.waitForIdle()

        // Full-width attribute selectors and centered AND/OR connectors between filters are displayed
        composeTestRule.onNodeWithTag("query_builder_attribute_0").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("query_builder_connector_and_0").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("query_builder_connector_or_0").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("query_builder_attribute_1").performScrollTo().assertIsDisplayed()

        // Grouping parentheses stay hidden by default until toggled on
        composeTestRule.onNodeWithTag("query_builder_open_paren_0").assertDoesNotExist()
        composeTestRule.onNodeWithTag("query_builder_toggle_grouping").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("query_builder_open_paren_0").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("query_builder_close_paren_0").performScrollTo().assertIsDisplayed()

        // Switch connector from AND to OR and apply search
        composeTestRule.onNodeWithTag("query_builder_connector_or_0").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("query_builder_clear_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("query_builder_save_album_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("query_builder_search_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        assertEquals("keyword:Paris OR keyword:2022", appliedQuery)
    }
}

