package com.example

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.ApiFace
import com.example.data.ApiMedia
import com.example.data.ApiMediaMetadata
import com.example.data.PreferencesManager
import com.example.ui.GalleryViewModel
import com.example.ui.MediaGridCard
import com.example.ui.SettingsTabContent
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
class MediaGridBadgesTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var prefs: PreferencesManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        prefs = PreferencesManager(context)
        prefs.clear()
    }

    @Test
    fun `hasTags handles null empty blank and valid keywords`() {
        val noMeta = ApiMedia(id = 1, name = "a.jpg", metadata = null)
        val emptyKeywords = ApiMedia(id = 2, name = "b.jpg", metadata = ApiMediaMetadata(keywords = emptyList()))
        val blankKeywords = ApiMedia(id = 3, name = "c.jpg", metadata = ApiMediaMetadata(keywords = listOf("", "   ")))
        val tagged = ApiMedia(id = 4, name = "d.jpg", metadata = ApiMediaMetadata(keywords = listOf("Vacation")))

        assertFalse(noMeta.hasTags)
        assertFalse(emptyKeywords.hasTags)
        assertFalse(blankKeywords.hasTags)
        assertTrue(tagged.hasTags)
    }

    @Test
    fun `isWithoutTagsOrPerson matches only items with neither tags nor named person`() {
        val neither = ApiMedia(id = 1, name = "none.jpg", metadata = null)
        val blankOnly = ApiMedia(
            id = 2,
            name = "blank.jpg",
            metadata = ApiMediaMetadata(
                keywords = listOf("  "),
                faces = listOf(ApiFace(name = "  "), ApiFace(name = null))
            )
        )
        val tagsOnly = ApiMedia(
            id = 3,
            name = "tags.jpg",
            metadata = ApiMediaMetadata(keywords = listOf("Vacation"))
        )
        val personOnly = ApiMedia(
            id = 4,
            name = "person.jpg",
            metadata = ApiMediaMetadata(faces = listOf(ApiFace(name = "Alice")))
        )
        val both = ApiMedia(
            id = 5,
            name = "both.jpg",
            metadata = ApiMediaMetadata(
                keywords = listOf("Vacation"),
                faces = listOf(ApiFace(name = "Alice"))
            )
        )

        assertTrue(neither.isWithoutTagsOrPerson)
        assertTrue(blankOnly.isWithoutTagsOrPerson)
        assertFalse(tagsOnly.isWithoutTagsOrPerson)
        assertFalse(personOnly.isWithoutTagsOrPerson)
        assertFalse(both.isWithoutTagsOrPerson)
    }

    @Test
    fun `media grid card shows tag badge only when enabled and tagged`() {
        val vm = GalleryViewModel(context.applicationContext as Application)
        val taggedPhoto = ApiMedia(
            id = 10,
            name = "tagged.jpg",
            metadata = ApiMediaMetadata(keywords = listOf("Summer"))
        )

        composeRule.setContent {
            MaterialTheme {
                val showTagBadge by vm.showTagBadge.collectAsState()
                MediaGridCard(
                    media = taggedPhoto,
                    aspectRatio = 1f,
                    cornerRadiusDp = 4.dp,
                    isSelectMode = false,
                    isSelected = false,
                    cookies = "",
                    viewModel = vm,
                    onMediaClick = {},
                    onToggleSelect = {},
                    modifier = Modifier.size(120.dp),
                    showTagBadge = showTagBadge
                )
            }
        }

        // Enabled by default
        assertTrue(vm.showTagBadge.value)
        composeRule.onNodeWithTag("media_tag_badge", useUnmergedTree = true).assertIsDisplayed()

        // Disabling preference hides the badge immediately
        composeRule.runOnIdle { vm.setShowTagBadge(false) }
        composeRule.waitForIdle()
        assertFalse(prefs.showTagBadge)
        composeRule.onNodeWithTag("media_tag_badge", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `media grid card hides tag badge when disabled or untagged`() {
        val vm = GalleryViewModel(context.applicationContext as Application)
        val untaggedVideo = ApiMedia(
            id = 20,
            name = "clip.mp4",
            metadata = ApiMediaMetadata(duration = 31_000.0)
        )

        composeRule.setContent {
            MaterialTheme {
                MediaGridCard(
                    media = untaggedVideo,
                    aspectRatio = 1f,
                    cornerRadiusDp = 4.dp,
                    isSelectMode = false,
                    isSelected = false,
                    cookies = "",
                    viewModel = vm,
                    onMediaClick = {},
                    onToggleSelect = {},
                    modifier = Modifier.size(120.dp),
                    showTagBadge = true
                )
            }
        }

        composeRule.onNodeWithTag("media_tag_badge", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("video_duration_badge", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("0:31", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `settings appearance tab toggles show tag badge preference`() {
        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.setSelectedSettingsTab(0)

        composeRule.setContent {
            MaterialTheme {
                SettingsTabContent(viewModel = vm)
            }
        }

        val toggleRow = composeRule.onNodeWithTag("settings_show_tag_badge_row")
        toggleRow.performScrollTo()
        composeRule.onNodeWithTag("settings_show_tag_badge_switch").assertIsOn()

        toggleRow.performClick()
        composeRule.waitForIdle()
        assertFalse(vm.showTagBadge.value)
        assertFalse(prefs.showTagBadge)
        composeRule.onNodeWithTag("settings_show_tag_badge_switch").assertIsOff()
    }
}
