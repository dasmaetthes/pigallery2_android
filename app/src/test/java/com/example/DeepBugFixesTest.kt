package com.example

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import coil.Coil
import com.example.data.ApiAlbum
import com.example.data.ApiMedia
import com.example.data.ApiMediaMetadata
import com.example.data.ApiPerson
import com.example.data.PreferencesManager
import com.example.ui.GalleryUiState
import com.example.ui.GalleryViewModel
import com.example.ui.PersonsUiState
import com.example.ui.RediscoverUiState
import com.example.ui.sanitizeDownloadFileName
import com.example.util.AppImageLoaderFactory
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeepBugFixesTest {

    private lateinit var context: Context
    private lateinit var prefs: PreferencesManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        prefs = PreferencesManager(context)
        prefs.clear()
    }

    private fun jsonResponse(req: okhttp3.Request, json: String, code: Int = 200): Response =
        Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code == 200) "OK" else "Error")
            .body(json.toResponseBody("application/json".toMediaType()))
            .build()

    private fun waitUntil(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(20)
        }
        assertTrue("Condition not met within ${timeoutMs}ms", predicate())
    }

    @Test
    fun `loadPersons with empty serverUrl emits Error immediately`() {
        prefs.serverUrl = ""
        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.loadPersons()
        assertTrue(
            "Expected PersonsUiState.Error when serverUrl is blank, got ${vm.personsState.value}",
            vm.personsState.value is PersonsUiState.Error
        )
    }

    @Test
    fun `stale person content error or response never clobbers newer person or cleared selection`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.cookies = "session=ok"

        val aliceStarted = CountDownLatch(1)
        val releaseAlice = CountDownLatch(1)

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val decoded = java.net.URLDecoder.decode(req.url.toString(), "UTF-8")
                if (decoded.contains("Alice")) {
                    aliceStarted.countDown()
                    releaseAlice.await(5, TimeUnit.SECONDS)
                    throw IOException("Alice timed out")
                }
                val bobJson = """
                    {
                      "error": null,
                      "result": {
                        "searchResult": {
                          "media": [
                            {"id": 202, "name": "bob_photo.jpg", "directory": {"path": "Trips", "name": "Trips"}, "metadata": {"size": {"width": 800, "height": 600}}}
                          ],
                          "directories": []
                        }
                      }
                    }
                """.trimIndent()
                jsonResponse(req, bobJson)
            }
            .build()

        val alice = ApiPerson(id = 1, name = "Alice")
        val bob = ApiPerson(id = 2, name = "Bob")

        vm.selectPerson(alice)
        assertTrue(aliceStarted.await(5, TimeUnit.SECONDS))

        // User switches to Bob while Alice's request is still in-flight
        vm.selectPerson(bob)
        waitUntil {
            val st = vm.personContentState.value
            st is GalleryUiState.Success && st.directory.media?.any { it.name == "bob_photo.jpg" } == true
        }

        // Now Alice fails; Bob's displayed Success state must NOT be replaced by Error
        releaseAlice.countDown()
        Thread.sleep(150)

        val stateAfterStaleError = vm.personContentState.value
        assertTrue(
            "Bob's Success state should remain intact, got $stateAfterStaleError",
            stateAfterStaleError is GalleryUiState.Success &&
                stateAfterStaleError.directory.media?.any { it.name == "bob_photo.jpg" } == true
        )

        // Now start a refresh for Bob and back out via clearSelectedPerson before it completes
        val refreshStarted = CountDownLatch(1)
        val releaseRefresh = CountDownLatch(1)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                refreshStarted.countDown()
                releaseRefresh.await(5, TimeUnit.SECONDS)
                val bobJson = """{"error": null, "result": {"searchResult": {"media": [{"id": 202, "name": "bob_photo.jpg"}], "directories": []}}}"""
                jsonResponse(chain.request(), bobJson)
            }
            .build()

        vm.refreshPersonContent(bob)
        assertTrue(refreshStarted.await(5, TimeUnit.SECONDS))
        vm.clearSelectedPerson()
        releaseRefresh.countDown()
        Thread.sleep(150)

        assertNull("Selected person must stay cleared", vm.selectedPerson.value)
        assertNull("Person content must stay null after clearing selection", vm.personContentState.value)
        assertFalse("Refreshing flag must be cleared", vm.isPersonContentRefreshing.value)
    }

    @Test
    fun `stale album content error or response never clobbers newer album or cleared selection`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.cookies = "session=ok"

        val albumAStarted = CountDownLatch(1)
        val releaseAlbumA = CountDownLatch(1)

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val decoded = java.net.URLDecoder.decode(req.url.toString(), "UTF-8")
                if (decoded.contains("AlbumA")) {
                    albumAStarted.countDown()
                    releaseAlbumA.await(5, TimeUnit.SECONDS)
                    throw IOException("AlbumA failed")
                }
                val albumBJson = """
                    {
                      "error": null,
                      "result": {
                        "searchResult": {
                          "media": [
                            {"id": 303, "name": "album_b.jpg", "directory": {"path": "B", "name": "B"}, "metadata": {"size": {"width": 640, "height": 480}}}
                          ],
                          "directories": []
                        }
                      }
                    }
                """.trimIndent()
                jsonResponse(req, albumBJson)
            }
            .build()

        val albumA = ApiAlbum(id = 10, name = "Album A", locked = false, searchQuery = mapOf("type" to 100, "value" to "AlbumA"), cache = null)
        val albumB = ApiAlbum(id = 20, name = "Album B", locked = false, searchQuery = mapOf("type" to 100, "value" to "AlbumB"), cache = null)

        vm.selectAlbum(albumA)
        assertTrue(albumAStarted.await(5, TimeUnit.SECONDS))

        vm.selectAlbum(albumB)
        waitUntil {
            val st = vm.albumContentState.value
            st is GalleryUiState.Success && st.directory.media?.any { it.name == "album_b.jpg" } == true
        }

        releaseAlbumA.countDown()
        Thread.sleep(150)

        val stateAfterStale = vm.albumContentState.value
        assertTrue(
            "Album B Success state must not be clobbered by Album A error, got $stateAfterStale",
            stateAfterStale is GalleryUiState.Success &&
                stateAfterStale.directory.media?.any { it.name == "album_b.jpg" } == true
        )

        // Back out from album while refresh is in flight
        val refreshStarted = CountDownLatch(1)
        val releaseRefresh = CountDownLatch(1)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                refreshStarted.countDown()
                releaseRefresh.await(5, TimeUnit.SECONDS)
                val albumBJson = """{"error": null, "result": {"searchResult": {"media": [{"id": 303, "name": "album_b.jpg"}], "directories": []}}}"""
                jsonResponse(chain.request(), albumBJson)
            }
            .build()

        vm.refreshAlbumContent(albumB)
        assertTrue(refreshStarted.await(5, TimeUnit.SECONDS))
        vm.selectAlbum(null)
        releaseRefresh.countDown()
        Thread.sleep(150)

        assertNull(vm.selectedAlbum.value)
        assertNull(vm.albumContentState.value)
        assertFalse(vm.isAlbumContentRefreshing.value)
    }

    @Test
    fun `rapid setRediscoverDays ignores stale slower response`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.cookies = "session=ok"

        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val callCount = AtomicInteger(0)

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val n = callCount.incrementAndGet()
                if (n == 1) {
                    firstStarted.countDown()
                    releaseFirst.await(5, TimeUnit.SECONDS)
                    val oldJson = """
                        {
                          "error": null,
                          "result": {
                            "searchResult": {
                              "media": [
                                {"id": 1, "name": "old_2020.jpg", "metadata": {"creationDate": 1590000000000}}
                              ],
                              "directories": []
                            }
                          }
                        }
                    """.trimIndent()
                    jsonResponse(req, oldJson)
                } else {
                    val newJson = """
                        {
                          "error": null,
                          "result": {
                            "searchResult": {
                              "media": [
                                {"id": 2, "name": "fresh_2021.jpg", "metadata": {"creationDate": 1621500000000}}
                              ],
                              "directories": []
                            }
                          }
                        }
                    """.trimIndent()
                    jsonResponse(req, newJson)
                }
            }
            .build()

        vm.setRediscoverDays(3)
        assertTrue(firstStarted.await(5, TimeUnit.SECONDS))

        vm.setRediscoverDays(14)
        waitUntil {
            val st = vm.rediscoverState.value
            st is RediscoverUiState.Success && st.groupedMedia.values.flatten().any { it.name == "fresh_2021.jpg" }
        }

        // Release first (stale) response and confirm it does not overwrite fresh_2021.jpg
        releaseFirst.countDown()
        Thread.sleep(150)

        val finalState = vm.rediscoverState.value as RediscoverUiState.Success
        val names = finalState.groupedMedia.values.flatten().map { it.name }
        assertEquals(listOf("fresh_2021.jpg"), names)
    }

    @Test
    fun `logout clears active media state and blocks in-flight responses from corrupting state`() {
        prefs.serverUrl = "https://gallery.example.org"
        prefs.cookies = "session=ok"

        val personsStarted = CountDownLatch(1)
        val releasePersons = CountDownLatch(1)

        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.api.client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                personsStarted.countDown()
                releasePersons.await(5, TimeUnit.SECONDS)
                val personsJson = """{"error": null, "result": [{"id": 1, "name": "LeakedPerson", "count": 2}]}"""
                jsonResponse(chain.request(), personsJson)
            }
            .build()

        val media = ApiMedia(id = 42, name = "sunset.jpg", metadata = ApiMediaMetadata(), parentPath = "Trips")
        vm.selectMedia(media, listOf(media))
        assertEquals(1, vm.activeMediaList.value.size)

        vm.refreshPersons()
        assertTrue(personsStarted.await(5, TimeUnit.SECONDS))

        vm.logout()
        releasePersons.countDown()
        Thread.sleep(150)

        assertTrue("activeMediaList must be cleared on logout", vm.activeMediaList.value.isEmpty())
        assertTrue("mediaReloadVersions must be cleared on logout", vm.mediaReloadVersions.value.isEmpty())
        assertFalse("isPersonsRefreshing must be reset on logout", vm.isPersonsRefreshing.value)
        assertTrue(
            "In-flight persons load must not populate post-logout state, got ${vm.personsState.value}",
            vm.personsState.value is PersonsUiState.Loading
        )
    }

    @Test
    fun `cache and download filename sanitization prevents collisions and path traversal`() {
        val vm = GalleryViewModel(context.applicationContext as Application)
        val used = mutableSetOf<String>()

        val first = vm.resolveUniqueSafeCacheFileName("2024/IMG_001.jpg", 1, used)
        val second = vm.resolveUniqueSafeCacheFileName("2025/IMG_001.jpg", 2, used)
        val thirdCaseCollision = vm.resolveUniqueSafeCacheFileName("2026/img_001.JPG", 3, used)
        val traversal = vm.resolveUniqueSafeCacheFileName("../../etc/passwd", 4, used)
        val blankFallback = vm.resolveUniqueSafeCacheFileName("///..", 99, used)

        assertEquals("IMG_001.jpg", first)
        assertEquals("IMG_001_2.jpg", second)
        assertEquals("img_001_3.JPG", thirdCaseCollision)
        assertEquals("passwd", traversal)
        assertEquals("media_99", blankFallback)

        assertEquals("vacation.jpg", sanitizeDownloadFileName("../../folder/vacation.jpg"))
        assertEquals("media_download", sanitizeDownloadFileName("../..\\.."))
    }

    @Test
    fun `AppImageLoaderFactory install with force false reuses existing ImageLoader instance`() {
        AppImageLoaderFactory.install(context, allowInsecureSsl = false, force = true)
        val initialLoader = Coil.imageLoader(context)

        // Simulates Activity recreation (e.g., screen rotation) calling install(..., force = false)
        AppImageLoaderFactory.install(context, allowInsecureSsl = false, force = false)
        val afterRotationLoader = Coil.imageLoader(context)

        assertSame(
            "ImageLoader must be reused across Activity recreations to preserve memory cache",
            initialLoader,
            afterRotationLoader
        )
    }
}
