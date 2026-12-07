package com.example

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.ApiMedia
import com.example.data.ApiMediaMetadata
import com.example.data.GalleryRepository
import com.example.data.PreferencesManager
import com.example.data.database.AppDatabase
import com.example.data.database.DateBucketEntity
import com.example.data.search.DateCacheSyncPlanner
import com.example.data.search.DateCacheSyncPlanner.DateSyncStep
import com.example.data.search.DateSearchQueryHelper
import com.example.data.search.RangeSearch
import com.example.data.search.SearchQueryParser
import com.example.data.search.SearchQueryTypes
import com.example.ui.DateUtils
import com.example.ui.GalleryScreen
import com.example.ui.GalleryViewMode
import com.example.ui.GalleryViewModel
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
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
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class DateViewOptimizationTest {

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
    fun `DateSearchQueryHelper builds timezone-padded month and year DATE queries with optional directory scope`() {
        // Leap year February 2024 has 29 days; non-leap February 2025 has 28 days
        val (feb2024Start, feb2024End) = DateSearchQueryHelper.monthUtcBounds(2024, 2)
        val (feb2025Start, feb2025End) = DateSearchQueryHelper.monthUtcBounds(2025, 2)
        assertEquals(29L * 24 * 60 * 60 * 1000L - 1L, feb2024End - feb2024Start)
        assertEquals(28L * 24 * 60 * 60 * 1000L - 1L, feb2025End - feb2025Start)

        // Plain month query (no rootPath) -> type 10 DATE RangeSearch padded by ±14h
        val monthQuery = DateSearchQueryHelper.buildMonthQuery(2025, 7)
        assertEquals(SearchQueryTypes.DATE.value, monthQuery["type"])
        val (julyStart, julyEnd) = DateSearchQueryHelper.monthUtcBounds(2025, 7)
        assertEquals(julyStart - DateSearchQueryHelper.TIMEZONE_PADDING_MS, monthQuery["min"])
        assertEquals(julyEnd + DateSearchQueryHelper.TIMEZONE_PADDING_MS, monthQuery["max"])

        // Scoped year query with defaultRootPath -> AND(DATE, DIRECTORY)
        val scopedYearQuery = DateSearchQueryHelper.buildYearQuery(2025, rootPath = "/Family/Trips/")
        assertEquals(SearchQueryTypes.AND.value, scopedYearQuery["type"])
        val list = scopedYearQuery["list"] as? List<*>
        assertNotNull(list)
        assertEquals(2, list!!.size)
        val datePart = list[0] as Map<*, *>
        val dirPart = list[1] as Map<*, *>
        assertEquals(SearchQueryTypes.DATE.value, datePart["type"])
        assertEquals(SearchQueryTypes.DIRECTORY.value, dirPart["type"])
        assertEquals("Family/Trips", dirPart["value"])

        // matchesRootPath enforces exact directory prefix boundary
        assertTrue(DateSearchQueryHelper.matchesRootPath(ApiMedia(1, "a.jpg", null, "Family/Trips/2025"), "Family/Trips"))
        assertFalse(DateSearchQueryHelper.matchesRootPath(ApiMedia(2, "b.jpg", null, "Family/TripsExtra"), "Family/Trips"))
    }

    @Test
    fun `DateSearchQueryHelper date paths and search text round-trip cleanly with SearchQueryParser`() {
        val yearPath = DateSearchQueryHelper.buildDatePath(2025)
        val monthPath = DateSearchQueryHelper.buildDatePath(2025, 7)
        assertEquals("year:2025", yearPath)
        assertEquals("year:2025/month:7", monthPath)
        assertEquals(2025, DateSearchQueryHelper.parseYearFromPath(monthPath))
        assertEquals(7, DateSearchQueryHelper.parseMonthFromPath(monthPath))
        assertNull(DateSearchQueryHelper.parseMonthFromPath(yearPath))

        val searchText = DateSearchQueryHelper.buildSearchTextForDate(2025, 7)
        assertEquals("date:2025-07", searchText)
        val parsed = SearchQueryParser.parse(searchText) as? RangeSearch
        assertNotNull(parsed)
        assertEquals(SearchQueryTypes.DATE, parsed!!.type)
        assertTrue((parsed.min ?: 0L) > 0L)
        assertTrue((parsed.max ?: 0L) > (parsed.min ?: 0L))
    }

    @Test
    fun `DateQuickJumpBar jumps directly to year and month and omits removed search in period chip`() {
        val vm = GalleryViewModel(context.applicationContext as Application)
        vm.setGalleryViewMode(GalleryViewMode.DATE)

        composeTestRule.setContent {
            MyApplicationTheme {
                GalleryScreen(viewModel = vm)
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("date_quick_jump_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("date_quick_year_chip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("date_quick_month_chip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("date_search_in_period_chip").assertDoesNotExist()

        // Jump directly to July 2025 via ViewModel
        vm.jumpToDate(2025, 7)
        composeTestRule.waitForIdle()
        assertEquals(listOf("", "year:2025", "year:2025/month:7"), vm.pathHistory.value)
        assertEquals(GalleryViewMode.DATE, vm.galleryViewMode.value)

        // "Search in period" chip remains removed inside year/month periods too
        composeTestRule.onNodeWithTag("date_search_in_period_chip").assertDoesNotExist()
        assertFalse(vm.isSearchActive.value)
    }

    @Test
    fun `DateUtils zero-allocation UTC year and month extraction matches Calendar across leap days and units`() {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        val cases = listOf(
            Triple(1970, 5, 1),
            Triple(2000, 2, 29),
            Triple(2024, 2, 29),
            Triple(2024, 3, 1),
            Triple(2025, 12, 31),
            Triple(2026, 11, 28)
        )
        for ((year, month, day) in cases) {
            cal.clear()
            cal.set(year, month - 1, day, 12, 30, 0)
            val ms = cal.timeInMillis
            assertEquals("Year mismatch (ms) for $year-$month-$day", year, DateUtils.getUtcYear(ms))
            assertEquals("Month mismatch (ms) for $year-$month-$day", month, DateUtils.getUtcMonth(ms))

            val seconds = ms / 1000L
            if (seconds > 0L) {
                assertEquals("Year mismatch (sec) for $year-$month-$day", year, DateUtils.getUtcYear(seconds))
                assertEquals("Month mismatch (sec) for $year-$month-$day", month, DateUtils.getUtcMonth(seconds))
            }
        }
        assertEquals(0, DateUtils.getUtcYear(0L))
        assertEquals(0, DateUtils.getUtcMonth(-100L))
    }

    @Test
    fun `DateCacheSyncPlanner computes order-independent fingerprints and detects changes`() {
        val itemA = ApiMedia(1, "a.jpg", ApiMediaMetadata(creationDate = 1_700_000_000_000L, fileSize = 100L), "Trips/2025")
        val itemB = ApiMedia(2, "b.jpg", ApiMediaMetadata(creationDate = 1_700_050_000_000L, fileSize = 200L), "Trips/2025")
        val itemBModified = ApiMedia(2, "b.jpg", ApiMediaMetadata(creationDate = 1_700_050_000_000L, fileSize = 250L), "Trips/2025")

        val fp1 = DateCacheSyncPlanner.computeBucketFingerprint(listOf(itemA, itemB))
        val fp2 = DateCacheSyncPlanner.computeBucketFingerprint(listOf(itemB, itemA))
        assertEquals(fp1, fp2)

        val fpRemoved = DateCacheSyncPlanner.computeBucketFingerprint(listOf(itemA))
        assertNotEquals(fp1, fpRemoved)

        val fpModified = DateCacheSyncPlanner.computeBucketFingerprint(listOf(itemA, itemBModified))
        assertNotEquals(fp1, fpModified)
    }

    @Test
    fun `DateCacheSyncPlanner prioritizes current year-month then current year then past years and skips fresh cache`() {
        val nowMs = 1_800_000_000_000L
        val scope = "https://gallery.local|"

        // 1. Cold/stale cache with known past years 2024 and 2025 -> strict priority order
        val staleYearBuckets = listOf(
            DateBucketEntity(scope, 2024, 0, 42, lastSyncedAt = 1L),
            DateBucketEntity(scope, 2026, 0, 10, lastSyncedAt = 1L),
            DateBucketEntity(scope, 2025, 0, 88, lastSyncedAt = 1L)
        )
        val coldPlan = DateCacheSyncPlanner.buildPrioritizedSyncPlan(
            nowYear = 2026,
            nowMonth = 11,
            nowMs = nowMs,
            currentMonthBucket = null,
            yearBuckets = staleYearBuckets,
            rootDiscoveryBucket = null,
            forceRefresh = false
        )
        assertEquals(
            listOf(
                DateSyncStep.CheckCurrentMonth(2026, 11),
                DateSyncStep.CheckCurrentYear(2026, alreadyCheckedMonth = 11),
                DateSyncStep.CheckPastYear(2025),
                DateSyncStep.CheckPastYear(2024),
                DateSyncStep.DiscoverOlderYears(beforeYearExclusive = 2024)
            ),
            coldPlan
        )

        // 2. All buckets fresh + discovery complete -> zero network steps when not forced
        val freshCurrentMonth = DateBucketEntity(scope, 2026, 11, 5, lastSyncedAt = nowMs - 30_000L)
        val freshYearBuckets = listOf(
            DateBucketEntity(scope, 2026, 0, 10, lastSyncedAt = nowMs - 60_000L),
            DateBucketEntity(scope, 2025, 0, 88, lastSyncedAt = nowMs - 60_000L),
            DateBucketEntity(scope, 2024, 0, 42, lastSyncedAt = nowMs - 60_000L)
        )
        val freshRoot = DateBucketEntity(
            scopeRoot = scope,
            year = 0,
            month = 0,
            mediaCount = 3,
            fingerprint = DateCacheSyncPlanner.ROOT_DISCOVERY_FINGERPRINT,
            lastSyncedAt = nowMs - 60_000L
        )
        val freshPlan = DateCacheSyncPlanner.buildPrioritizedSyncPlan(
            nowYear = 2026,
            nowMonth = 11,
            nowMs = nowMs,
            currentMonthBucket = freshCurrentMonth,
            yearBuckets = freshYearBuckets,
            rootDiscoveryBucket = freshRoot,
            forceRefresh = false
        )
        assertTrue("Expected no sync steps when all buckets are fresh", freshPlan.isEmpty())

        // 3. Only current month expired (> 5 min old) -> checks current month only, skipping fresh current & past years
        val slightlyStaleMonth = freshCurrentMonth.copy(
            lastSyncedAt = nowMs - (DateCacheSyncPlanner.CURRENT_MONTH_TTL_MS + 60_000L)
        )
        val monthOnlyPlan = DateCacheSyncPlanner.buildPrioritizedSyncPlan(
            nowYear = 2026,
            nowMonth = 11,
            nowMs = nowMs,
            currentMonthBucket = slightlyStaleMonth,
            yearBuckets = freshYearBuckets,
            rootDiscoveryBucket = freshRoot,
            forceRefresh = false
        )
        assertEquals(listOf(DateSyncStep.CheckCurrentMonth(2026, 11)), monthOnlyPlan)

        // 4. forceRefresh = true -> checks everything in strict recency order
        val forcedPlan = DateCacheSyncPlanner.buildPrioritizedSyncPlan(
            nowYear = 2026,
            nowMonth = 11,
            nowMs = nowMs,
            currentMonthBucket = freshCurrentMonth,
            yearBuckets = freshYearBuckets,
            rootDiscoveryBucket = freshRoot,
            forceRefresh = true
        )
        assertEquals(
            listOf(
                DateSyncStep.CheckCurrentMonth(2026, 11),
                DateSyncStep.CheckCurrentYear(2026, alreadyCheckedMonth = 11),
                DateSyncStep.CheckPastYear(2025),
                DateSyncStep.CheckPastYear(2024),
                DateSyncStep.DiscoverOlderYears(beforeYearExclusive = 2024)
            ),
            forcedPlan
        )
    }

    @Test
    fun `DateCacheSyncPlanner resumes interrupted discovery from saved cursor and caps auto past-year checks`() {
        val nowMs = 1_800_000_000_000L
        val scope = "https://gallery.local|ROOT"

        val freshCurrentMonth = DateBucketEntity(scope, 2026, 11, 5, lastSyncedAt = nowMs - 30_000L)
        val manyStaleYears = listOf(
            DateBucketEntity(scope, 2026, 0, 10, lastSyncedAt = nowMs - 60_000L),
            DateBucketEntity(scope, 2025, 0, 50, lastSyncedAt = 1L),
            DateBucketEntity(scope, 2024, 0, 40, lastSyncedAt = 1L),
            DateBucketEntity(scope, 2023, 0, 30, lastSyncedAt = 1L),
            DateBucketEntity(scope, 2022, 0, 20, lastSyncedAt = 1L)
        )
        val partialDiscovery = DateBucketEntity(
            scopeRoot = scope,
            year = 0,
            month = 0,
            mediaCount = 5,
            fingerprint = DateCacheSyncPlanner.formatDiscoveryInProgressFingerprint(2019),
            lastSyncedAt = nowMs - 60_000L
        )

        // Automatic startup sync caps past-year re-checks to MAX_AUTO_PAST_YEARS_PER_SYNC (2)
        // and resumes older-year discovery strictly at saved cursor 2019 (skipping already probed empty years 2021..2019)
        val autoPlan = DateCacheSyncPlanner.buildPrioritizedSyncPlan(
            nowYear = 2026,
            nowMonth = 11,
            nowMs = nowMs,
            currentMonthBucket = freshCurrentMonth,
            yearBuckets = manyStaleYears,
            rootDiscoveryBucket = partialDiscovery,
            forceRefresh = false
        )
        assertEquals(
            listOf(
                DateSyncStep.CheckPastYear(2025),
                DateSyncStep.CheckPastYear(2024),
                DateSyncStep.DiscoverOlderYears(beforeYearExclusive = 2019)
            ),
            autoPlan
        )

        // Explicit forceRefresh checks all known past years newest-to-oldest
        val forcedPlan = DateCacheSyncPlanner.buildPrioritizedSyncPlan(
            nowYear = 2026,
            nowMonth = 11,
            nowMs = nowMs,
            currentMonthBucket = freshCurrentMonth,
            yearBuckets = manyStaleYears,
            rootDiscoveryBucket = partialDiscovery,
            forceRefresh = true
        )
        assertEquals(
            listOf(
                DateSyncStep.CheckCurrentMonth(2026, 11),
                DateSyncStep.CheckCurrentYear(2026, alreadyCheckedMonth = 11),
                DateSyncStep.CheckPastYear(2025),
                DateSyncStep.CheckPastYear(2024),
                DateSyncStep.CheckPastYear(2023),
                DateSyncStep.CheckPastYear(2022),
                DateSyncStep.DiscoverOlderYears(beforeYearExclusive = 2022)
            ),
            forcedPlan
        )
    }

    @Test
    fun `Cold app restart in View by Date restores Room years, months, and photos without wiping cache on offline error`() = runBlocking {
        val db = com.example.data.database.DatabaseProvider.getDatabase(context)
        val repo = GalleryRepository(db)
        repo.clearAllCache()

        val testServerUrl = "http://127.0.0.1:1" // Unreachable server to verify offline/error resilience
        val rootPath = "Family/Trips"
        val scopeKey = "${com.example.data.AlbumBackupManager.normalizeServerKey(testServerUrl)}|$rootPath"
        val nowMs = System.currentTimeMillis()
        val cal = Calendar.getInstance()
        val nowYear = cal.get(Calendar.YEAR)
        val nowMonth = cal.get(Calendar.MONTH) + 1
        val pastYear = (nowYear - 1).coerceAtLeast(2020)

        // Persist cached year/month buckets + a real photo into Room before "restarting" ViewModel
        val julyPastMs = DateSearchQueryHelper.monthUtcBounds(pastYear, 7).first + 12L * 60L * 60L * 1000L
        val pastPhoto = ApiMedia(
            id = 9001,
            name = "summer.jpg",
            metadata = ApiMediaMetadata(creationDate = julyPastMs, fileSize = 2048L),
            parentPath = "$rootPath/$pastYear"
        )
        repo.saveAllMedia(listOf(pastPhoto))
        repo.saveDateBuckets(
            listOf(
                DateBucketEntity(scopeKey, nowYear, 0, 3, "recent.jpg", "$rootPath/$nowYear", "fpNow", nowMs),
                DateBucketEntity(scopeKey, nowYear, nowMonth, 3, "recent.jpg", "$rootPath/$nowYear", "fpNowM", nowMs),
                DateBucketEntity(scopeKey, pastYear, 0, 1, "summer.jpg", "$rootPath/$pastYear", "fpPast", nowMs),
                DateBucketEntity(scopeKey, pastYear, 7, 1, "summer.jpg", "$rootPath/$pastYear", "fpPast7", nowMs),
                DateBucketEntity(
                    scopeRoot = scopeKey,
                    year = 0,
                    month = 0,
                    mediaCount = 2,
                    fingerprint = DateCacheSyncPlanner.ROOT_DISCOVERY_FINGERPRINT,
                    lastSyncedAt = nowMs
                )
            )
        )

        // Configure persisted preferences simulating an app that was closed in View by Date with a defaultRootPath
        prefs.isLoggedIn = true
        prefs.serverUrl = testServerUrl
        prefs.defaultRootPath = rootPath
        prefs.galleryViewMode = GalleryViewMode.DATE.name

        // Cold restart: instantiate a brand-new GalleryViewModel (empty RAM caches)
        val restartedVm = GalleryViewModel(context.applicationContext as Application)

        // 1. Path history MUST start at Date Root [""], NOT defaultRootPath!
        assertEquals(GalleryViewMode.DATE, restartedVm.galleryViewMode.value)
        assertEquals(listOf(""), restartedVm.pathHistory.value)

        // Wait briefly for IO coroutine to restore Room buckets
        val deadline = System.currentTimeMillis() + 5_000L
        while (restartedVm.galleryState.value !is com.example.ui.GalleryUiState.Success && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(25)
        }

        val rootSuccess = restartedVm.galleryState.value as? com.example.ui.GalleryUiState.Success
        assertNotNull("Expected Date Root to restore from Room after restart", rootSuccess)
        val restoredYearIds = rootSuccess!!.directory.directories.orEmpty().mapNotNull { it.id }
        assertTrue("Expected current and past year restored from Room, got $restoredYearIds", restoredYearIds.containsAll(listOf(nowYear, pastYear)))
        assertTrue("Expected availableDateYears pre-populated from Room", restartedVm.availableDateYears.value.containsAll(listOf(nowYear, pastYear)))

        // 2. Opening cached past year restores months straight from Room without network
        restartedVm.jumpToDate(pastYear)
        val yearDeadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < yearDeadline) {
            val st = restartedVm.galleryState.value as? com.example.ui.GalleryUiState.Success
            if (st != null && st.directory.path == "year:$pastYear") break
            kotlinx.coroutines.delay(25)
        }
        val yearSuccess = restartedVm.galleryState.value as? com.example.ui.GalleryUiState.Success
        assertNotNull(yearSuccess)
        assertEquals("year:$pastYear", yearSuccess!!.directory.path)
        assertEquals(listOf("year:$pastYear/month:7"), yearSuccess.directory.directories.orEmpty().map { it.path })

        // 3. Opening cached month restores photos straight from Room without network
        restartedVm.jumpToDate(pastYear, 7)
        val monthDeadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < monthDeadline) {
            val st = restartedVm.galleryState.value as? com.example.ui.GalleryUiState.Success
            if (st != null && st.directory.path == "year:$pastYear/month:7") break
            kotlinx.coroutines.delay(25)
        }
        val monthSuccess = restartedVm.galleryState.value as? com.example.ui.GalleryUiState.Success
        assertNotNull(monthSuccess)
        assertEquals(listOf("summer.jpg"), monthSuccess!!.directory.media.orEmpty().map { it.name })

        // 4. Forced refresh against unreachable server must NOT wipe cached years from Date Root
        restartedVm.jumpToDate(null)
        restartedVm.loadCurrentDirectory(forceRefresh = true)
        kotlinx.coroutines.delay(400)
        val afterFailedRefresh = restartedVm.galleryState.value as? com.example.ui.GalleryUiState.Success
        assertNotNull("Cached Date Root should remain displayed when refresh fails offline", afterFailedRefresh)
        assertTrue(
            "Cached years must not be wiped on network failure",
            afterFailedRefresh!!.directory.directories.orEmpty().mapNotNull { it.id }.containsAll(listOf(nowYear, pastYear))
        )

        repo.clearAllCache()
    }

    @Test
    fun `Room DateBucketDao and GalleryRepository persist date summaries and reconcile changed media`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = GalleryRepository(db)
            val scope = "https://gallery.local|"

            repo.saveDateBuckets(
                listOf(
                    DateBucketEntity(scope, 2026, 0, 12, "cover26.jpg", "2026", "fp26", 1000L),
                    DateBucketEntity(scope, 2025, 0, 40, "cover25.jpg", "2025", "fp25", 1000L),
                    DateBucketEntity(scope, 2024, 0, 0, null, null, "0:0", 1000L),
                    DateBucketEntity(scope, 2026, 11, 4, "nov.jpg", "2026/11", "fp2611", 1000L),
                    DateBucketEntity(scope, 2026, 5, 8, "may.jpg", "2026/05", "fp2605", 1000L)
                )
            )

            // Non-empty year summaries are returned descending, excluding empty year 2024
            val nonEmptyYears = repo.getDateYearSummaries(scope)
            assertEquals(listOf(2026, 2025), nonEmptyYears.map { it.year })
            assertEquals(listOf(2026, 2025, 2024), repo.getAllDateYearBuckets(scope).map { it.year })

            // Non-empty month summaries for 2026 are returned descending
            val nonEmptyMonths = repo.getDateMonthSummaries(scope, 2026)
            assertEquals(listOf(11, 5), nonEmptyMonths.map { it.month })

            // Reconcile media: start with items 1 & 2, then update to items 2 & 3 -> item 1 deleted, item 3 added
            val photo1 = ApiMedia(1, "old.jpg", ApiMediaMetadata(creationDate = 1_760_000_000_000L), "2025")
            val photo2 = ApiMedia(2, "keep.jpg", ApiMediaMetadata(creationDate = 1_760_010_000_000L), "2025")
            val photo3 = ApiMedia(3, "new.jpg", ApiMediaMetadata(creationDate = 1_760_020_000_000L), "2025")

            repo.saveAllMedia(listOf(photo1, photo2))
            repo.reconcileDateMedia(previousMedia = listOf(photo1, photo2), freshMedia = listOf(photo2, photo3))

            val stored = repo.getAllMedia().orEmpty().mapNotNull { it.id }.sorted()
            assertEquals(listOf(2, 3), stored)

            // clearAllCache wipes date buckets as well
            repo.clearAllCache()
            assertTrue(repo.getAllDateYearBuckets(scope).isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun `DateCacheSyncPlanner applies tiered TTLs and ignores provisional buckets for discovery cursor`() {
        val nowMs = 1_800_000_000_000L
        val scope = "https://gallery.local|ROOT"

        // Tiered TTL checks for 2026-06
        assertEquals(DateCacheSyncPlanner.CURRENT_MONTH_TTL_MS, DateCacheSyncPlanner.ttlForPeriod(2026, 6, 2026, 6))
        assertEquals(DateCacheSyncPlanner.RECENT_MONTH_TTL_MS, DateCacheSyncPlanner.ttlForPeriod(2026, 5, 2026, 6))
        assertEquals(DateCacheSyncPlanner.EARLIER_CURRENT_YEAR_MONTH_TTL_MS, DateCacheSyncPlanner.ttlForPeriod(2026, 2, 2026, 6))
        assertEquals(DateCacheSyncPlanner.CURRENT_YEAR_TTL_MS, DateCacheSyncPlanner.ttlForPeriod(2026, null, 2026, 6))
        assertEquals(DateCacheSyncPlanner.PREVIOUS_YEAR_TTL_MS, DateCacheSyncPlanner.ttlForPeriod(2025, null, 2026, 6))
        assertEquals(DateCacheSyncPlanner.OLDER_YEAR_TTL_MS, DateCacheSyncPlanner.ttlForPeriod(2024, null, 2026, 6))

        // In January, December of previous year is treated as recent month (6h)
        assertEquals(DateCacheSyncPlanner.RECENT_MONTH_TTL_MS, DateCacheSyncPlanner.ttlForPeriod(2025, 12, 2026, 1))
        assertEquals(DateCacheSyncPlanner.PREVIOUS_YEAR_TTL_MS, DateCacheSyncPlanner.ttlForPeriod(2025, 11, 2026, 1))

        // Provisional buckets (lastSyncedAt = 0L) from overflow probes must NOT advance oldestSyncedYear past undiscovered years
        val freshCurrentMonth = DateBucketEntity(scope, 2026, 6, 5, lastSyncedAt = nowMs - 30_000L)
        val bucketsWithProvisional = listOf(
            DateBucketEntity(scope, 2026, 0, 12, lastSyncedAt = nowMs - 60_000L),
            DateBucketEntity(scope, 2025, 0, 50, lastSyncedAt = nowMs - 60_000L), // synced
            DateBucketEntity(scope, 2018, 0, 10, lastSyncedAt = 0L)              // provisional only
        )
        val plan = DateCacheSyncPlanner.buildPrioritizedSyncPlan(
            nowYear = 2026,
            nowMonth = 6,
            nowMs = nowMs,
            currentMonthBucket = freshCurrentMonth,
            yearBuckets = bucketsWithProvisional,
            rootDiscoveryBucket = DateBucketEntity(
                scopeRoot = scope,
                year = 0,
                month = 0,
                mediaCount = 3,
                fingerprint = DateCacheSyncPlanner.formatDiscoveryInProgressFingerprint(2025),
                lastSyncedAt = nowMs - 60_000L
            ),
            forceRefresh = false
        )
        assertEquals(
            listOf(
                DateSyncStep.CheckPastYear(2018),
                DateSyncStep.DiscoverOlderYears(beforeYearExclusive = 2025)
            ),
            plan
        )
    }

    @Test
    fun `Cold restart restores Date Root synchronously on Frame 1 from persisted snapshot without Loading flash`() = runBlocking {
        val db = com.example.data.database.DatabaseProvider.getDatabase(context)
        val repo = GalleryRepository(db)
        repo.clearAllCache()

        val testServerUrl = "http://127.0.0.1:1"
        val scopeKey = "${com.example.data.AlbumBackupManager.normalizeServerKey(testServerUrl)}|ROOT"
        val nowMs = System.currentTimeMillis()
        val cal = Calendar.getInstance()
        val nowYear = cal.get(Calendar.YEAR)
        val nowMonth = cal.get(Calendar.MONTH) + 1
        val pastYear = (nowYear - 1).coerceAtLeast(2020)

        // Seed fresh Room buckets
        repo.saveDateBuckets(
            listOf(
                DateBucketEntity(scopeKey, nowYear, 0, 12, "now.jpg", "$nowYear", "fpNow", nowMs),
                DateBucketEntity(scopeKey, nowYear, nowMonth, 4, "now.jpg", "$nowYear", "fpNowM", nowMs),
                DateBucketEntity(scopeKey, pastYear, 0, 35, "past.jpg", "$pastYear", "fpPast", nowMs),
                DateBucketEntity(
                    scopeRoot = scopeKey,
                    year = 0,
                    month = 0,
                    mediaCount = 2,
                    fingerprint = DateCacheSyncPlanner.ROOT_DISCOVERY_FINGERPRINT,
                    lastSyncedAt = nowMs
                )
            )
        )

        prefs.isLoggedIn = true
        prefs.serverUrl = testServerUrl
        prefs.defaultRootPath = ""
        prefs.galleryViewMode = GalleryViewMode.DATE.name

        // Session 1: populates Date Root from Room and persists lightweight Date Root snapshot
        val firstVm = GalleryViewModel(context.applicationContext as Application)
        val deadline = System.currentTimeMillis() + 5_000L
        while (firstVm.galleryState.value !is com.example.ui.GalleryUiState.Success && System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(25)
        }
        assertNotNull("Expected Session 1 to persist Date Root snapshot", prefs.getDateRootSnapshot(scopeKey))

        // Session 2 (cold restart after app kill): brand-new ViewModel MUST have Success synchronously on Frame 1!
        val secondVm = GalleryViewModel(context.applicationContext as Application)
        val immediateState = secondVm.galleryState.value as? com.example.ui.GalleryUiState.Success
        assertNotNull("Expected synchronous Frame-1 Date Root restore without Loading flash", immediateState)
        assertEquals(
            listOf(nowYear, pastYear),
            immediateState!!.directory.directories.orEmpty().mapNotNull { it.id }
        )
        assertEquals(listOf(nowYear, pastYear), secondVm.availableDateYears.value)
        assertFalse("Expected no indexing progress bar when cached years restored", secondVm.isDateIndexLoading.value)

        repo.clearAllCache()
    }
}

