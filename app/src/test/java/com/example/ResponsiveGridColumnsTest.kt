package com.example

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.ApiMedia
import com.example.data.PreferencesManager
import com.example.ui.GalleryContentGrid
import com.example.ui.GalleryViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h800dp")
class ResponsiveGridColumnsTest {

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
    fun `gallery grid switches between portrait and landscape column counts from container size`() {
        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.setItemsPerRowPortrait(2)
        vm.setItemsPerRowLandscape(5)

        val media = (1..6).map { idx ->
            ApiMedia(id = idx, name = "photo_$idx.jpg", metadata = null, parentPath = "Trip")
        }
        var useLandscapeBox by mutableStateOf(false)

        composeRule.setContent {
            MaterialTheme {
                Box(
                    modifier = if (useLandscapeBox) {
                        Modifier.size(width = 700.dp, height = 360.dp)
                    } else {
                        Modifier.size(width = 360.dp, height = 700.dp)
                    }
                ) {
                    GalleryContentGrid(
                        subfolders = emptyList(),
                        mediaList = media,
                        viewModel = vm,
                        onFolderClick = {},
                        onMediaClick = {}
                    )
                }
            }
        }

        composeRule.waitForIdle()
        // Portrait (2 columns): items 1 & 2 on row 0; item 3 wraps to row 1
        val p1 = composeRule.onNodeWithTag("gallery_media_card_1", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val p2 = composeRule.onNodeWithTag("gallery_media_card_2", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val p3 = composeRule.onNodeWithTag("gallery_media_card_3", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(p1.top.value, p2.top.value, 1f)
        assertTrue("Expected item 3 on second row in portrait 2-col mode", p3.top.value > p1.bottom.value - 1f)

        // Switch container to landscape (5 columns) without changing Configuration orientation
        composeRule.runOnIdle { useLandscapeBox = true }
        composeRule.waitForIdle()
        val l1 = composeRule.onNodeWithTag("gallery_media_card_1", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val l5 = composeRule.onNodeWithTag("gallery_media_card_5", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val l6 = composeRule.onNodeWithTag("gallery_media_card_6", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(l1.top.value, l5.top.value, 1f)
        assertTrue("Expected item 6 on second row in landscape 5-col mode", l6.top.value > l1.bottom.value - 1f)
    }
}
