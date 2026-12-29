package `in`.jphe.storyvox.feature.browse

import `in`.jphe.storyvox.data.auth.SessionState
import `in`.jphe.storyvox.data.source.SourceIds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test

/**
 * #1871 — the Royal Road sign-in refresh as wired into [BrowseViewModel]: what it refreshes when the session changes
 * while Browse is still moving between sources. Built with [BrowseVmFixture] on a single test scheduler, so the order
 * collectors run in is the order they were resumed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowseViewModelRoyalRoadRefreshTest {

    private val scheduler = TestCoroutineScheduler()

    @Before fun setUp() { Dispatchers.setMain(StandardTestDispatcher(scheduler)) }

    @After fun tearDown() { Dispatchers.resetMain() }

    private class Rig {
        val repo = BrowseVmFixture.RecordingRepo()
        val auth = BrowseVmFixture.FakeAuth()
        val vm: BrowseViewModel

        init {
            // AO3 sorts before Royal Road, so it is the source Browse opens on. Royal Road is signed in the legacy
            // way (the old flag) and its session has no auth row of its own yet: the case #1871 is about.
            val registry = BrowseVmFixture.registry(
                BrowseVmFixture.descriptor(SourceIds.AO3, "AO3"),
                BrowseVmFixture.descriptor(SourceIds.ROYAL_ROAD, "Royal Road"),
            )
            auth.set(SourceIds.ROYAL_ROAD, SessionState.Authenticated(cookieHeader = "old", expiresAt = null))
            val settings = MutableStateFlow(
                BrowseVmFixture.uiSettings(
                    royalRoadLegacySignedIn = true,
                    enabled = mapOf(SourceIds.AO3 to true, SourceIds.ROYAL_ROAD to true),
                ),
            )
            vm = BrowseViewModel(repo, BrowseVmFixture.settingsRepo(settings), registry, auth, BrowseVmFixture.FakeConnectivity(), BrowseVmFixture.FakeDrive())
        }

        fun replaceRoyalRoadSession() =
            auth.set(SourceIds.ROYAL_ROAD, SessionState.Authenticated(cookieHeader = "new", expiresAt = null))
    }

    @Test fun `a session replaced while Royal Road is only just selected does not refresh the previous source`() = runTest(scheduler) {
        val rig = Rig()
        advanceTimeBy(1_000)
        runCurrent()
        val ao3 = rig.repo.latest(SourceIds.AO3)
        assertNotNull("Browse never built the AO3 paginator", ao3)
        // the source moves at once, the paginator a few hops later; the session is replaced in between
        rig.vm.selectSource(SourceIds.ROYAL_ROAD)
        rig.replaceRoyalRoadSession()
        runCurrent()
        assertEquals("the AO3 listing was refreshed by a Royal Road sign-in", 0, ao3!!.refreshes)
    }

    @Test fun `a session replaced while Royal Road is showing refreshes its listing once`() = runTest(scheduler) {
        val rig = Rig()
        rig.vm.selectSource(SourceIds.ROYAL_ROAD)
        advanceTimeBy(1_000)
        runCurrent()
        val rr = rig.repo.latest(SourceIds.ROYAL_ROAD)!!
        rig.replaceRoyalRoadSession()
        runCurrent()
        assertEquals(1, rr.refreshes)
    }
}
