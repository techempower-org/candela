package `in`.jphe.storyvox.feature.browse

import `in`.jphe.storyvox.data.source.SourceIds
import `in`.jphe.storyvox.data.source.filter.FilterState
import `in`.jphe.storyvox.feature.api.BrowseSource
import `in`.jphe.storyvox.feature.api.MemPalaceFilter
import org.junit.Assert.assertEquals
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import `in`.jphe.storyvox.feature.api.BrowsePaginator
import `in`.jphe.storyvox.feature.api.UiFiction
import org.junit.Assert.assertSame
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Issue #1871 — a new user enabled Royal Road, searched, and "it just keeps
 * loading". RoyalRoadSource.search has required the captured session since
 * #1243, and Royal Road answers an anonymous search with a Cloudflare
 * challenge, so a signed-out search can never return results. The resolver
 * must not fire one; the sign-in CTA covers the Search tab instead.
 */
class RoyalRoadSearchGateTest {

    private fun resolve(tab: BrowseTab, q: String, signedIn: Boolean): BrowseSource? =
        resolveSource(
            sourceId = SourceIds.ROYAL_ROAD,
            tab = tab,
            q = q,
            filterState = FilterState(),
            palaceFilter = MemPalaceFilter(),
            githubSignedIn = false,
            royalRoadSignedIn = signedIn,
            ao3SignedIn = false,
        )

    @Test fun `signed-out search fires nothing`() {
        assertNull(resolve(BrowseTab.Search, "dragon", signedIn = false))
    }

    @Test fun `signed-out listings fire nothing`() {
        assertNull(resolve(BrowseTab.Popular, "", signedIn = false))
    }

    @Test fun `signed-in search fires the query`() {
        assertEquals(BrowseSource.Search("dragon"), resolve(BrowseTab.Search, "dragon", signedIn = true))
    }

    @Test fun `signed-in blank search waits for a query`() {
        assertNull(resolve(BrowseTab.Search, "  ", signedIn = true))
    }

    @Test fun `signed-in listings still resolve`() {
        assertEquals(BrowseSource.Popular, resolve(BrowseTab.Popular, "", signedIn = true))
    }

    // --- #1871: the sign-in prompt also covers a source-side AuthRequired ---

    @Test fun `cta shows while signed out`() {
        assertTrue(showRoyalRoadSignInCta(SourceIds.ROYAL_ROAD, royalRoadSignedIn = false, authRequired = false, hasItems = false))
    }

    @Test fun `cta shows when the source says auth required despite the legacy flag`() {
        assertTrue(showRoyalRoadSignInCta(SourceIds.ROYAL_ROAD, royalRoadSignedIn = true, authRequired = true, hasItems = false))
    }

    @Test fun `cta stays hidden when auth required but there are items on screen`() {
        assertFalse(showRoyalRoadSignInCta(SourceIds.ROYAL_ROAD, royalRoadSignedIn = true, authRequired = true, hasItems = true))
    }

    @Test fun `cta hidden when signed in and fetching fine`() {
        assertFalse(showRoyalRoadSignInCta(SourceIds.ROYAL_ROAD, royalRoadSignedIn = true, authRequired = false, hasItems = false))
    }

    @Test fun `cta never shows for other sources`() {
        assertFalse(showRoyalRoadSignInCta(SourceIds.AO3, royalRoadSignedIn = false, authRequired = true, hasItems = false))
    }

    @Test fun `a sign-in on Royal Road refreshes the listing`() {
        assertTrue(shouldRefreshAfterRoyalRoadSignIn(seen = true, wasCookie = null, nowCookie = "c1", sourceId = SourceIds.ROYAL_ROAD))
    }

    @Test fun `a replacement session with a new cookie refreshes, the legacy case with no auth row`() {
        assertTrue(shouldRefreshAfterRoyalRoadSignIn(seen = true, wasCookie = "old", nowCookie = "new", sourceId = SourceIds.ROYAL_ROAD))
    }

    @Test fun `the first value seen is not a sign-in`() {
        assertFalse(shouldRefreshAfterRoyalRoadSignIn(seen = false, wasCookie = null, nowCookie = "c1", sourceId = SourceIds.ROYAL_ROAD))
    }

    @Test fun `staying signed in, or signing out, does not refresh`() {
        assertFalse(shouldRefreshAfterRoyalRoadSignIn(seen = true, wasCookie = "c1", nowCookie = "c1", sourceId = SourceIds.ROYAL_ROAD))
        assertFalse(shouldRefreshAfterRoyalRoadSignIn(seen = true, wasCookie = "c1", nowCookie = null, sourceId = SourceIds.ROYAL_ROAD))
    }

    @Test fun `a Royal Road sign-in does not refresh another source's listing`() {
        assertFalse(shouldRefreshAfterRoyalRoadSignIn(seen = true, wasCookie = null, nowCookie = "c1", sourceId = SourceIds.AO3))
    }

    @Test fun `the prompt goes once the source stops answering auth required`() {
        assertTrue(showRoyalRoadSignInCta(SourceIds.ROYAL_ROAD, royalRoadSignedIn = true, authRequired = true, hasItems = false))
        assertFalse(showRoyalRoadSignInCta(SourceIds.ROYAL_ROAD, royalRoadSignedIn = true, authRequired = false, hasItems = false))
    }

    // --- the flow that drives the refresh (#1871 r2): each row is the whole path from sessions to refreshes ---

    private suspend fun refreshes(
        vararg signedIn: String?,
        source: String = SourceIds.ROYAL_ROAD,
        paginator: String? = SourceIds.ROYAL_ROAD,
    ): Int =
        royalRoadSignInRefreshes(signedIn.asFlow(), { source }, { paginator }).toList().size

    @Test fun `signing in on Royal Road refreshes once`() = runTest { assertEquals(1, refreshes(null, "a")) }

    @Test fun `a new cookie over an old session refreshes once, the stuck-prompt legacy case`() = runTest {
        assertEquals(1, refreshes("old", "new"))
    }

    @Test fun `the same cookie with its metadata filled in later refreshes nothing`() = runTest {
        assertEquals(0, refreshes("old", "old"))
    }

    @Test fun `a sign-in while the shown paginator still belongs to the previous source refreshes nothing`() = runTest {
        assertEquals(0, refreshes(null, "a", paginator = SourceIds.AO3))
    }

    @Test fun `a sign-in before any paginator exists refreshes nothing`() = runTest {
        assertEquals(0, refreshes(null, "a", paginator = null))
    }

    // --- which paginator the refresh acts on (#1871 r5) ---

    private class NoopPaginator : BrowsePaginator {
        override val items = flowOf(emptyList<UiFiction>())
        override val isLoading = flowOf(false)
        override val isAppending = flowOf(false)
        override val hasMore = flowOf(false)
        override val error = flowOf<String?>(null)
        override suspend fun loadNext() = Unit
        override suspend fun refresh() = Unit
    }

    @Test fun `the refresh acts on the Royal Road paginator itself`() {
        val rr = NoopPaginator()
        assertSame(rr, royalRoadPaginatorToRefresh(TaggedPaginator(SourceIds.ROYAL_ROAD, rr)))
    }

    @Test fun `a paginator built for another source is never refreshed`() {
        assertNull(royalRoadPaginatorToRefresh(TaggedPaginator(SourceIds.AO3, NoopPaginator())))
    }

    @Test fun `no paginator yet means nothing to refresh`() {
        assertNull(royalRoadPaginatorToRefresh(null))
    }

    @Test fun `already signed in at the start refreshes nothing`() = runTest { assertEquals(0, refreshes("a")) }

    @Test fun `a repeated signed-in value refreshes nothing`() = runTest { assertEquals(0, refreshes("a", "a")) }

    @Test fun `signing in, out and in again refreshes twice`() = runTest { assertEquals(2, refreshes(null, "a", null, "b")) }

    @Test fun `signing in while another source is showing refreshes nothing`() = runTest {
        assertEquals(0, refreshes(null, "a", source = SourceIds.AO3))
    }

    @Test fun `the source is read again for each value, not once at the start`() = runTest {
        val sources = ArrayDeque(listOf(SourceIds.AO3, SourceIds.ROYAL_ROAD))
        val n = royalRoadSignInRefreshes(flowOf(null, "a"), { sources.removeFirst() }).toList().size
        assertEquals(1, n)
    }

    // The sign-in branch has to sit ahead of the skeleton branch in BrowseScreen's
    // content `when`, or a source-side AuthRequired shows a shimmer first.
    @Test fun `the cta branch comes before the skeleton branch`() {
        var dir = File("").absoluteFile
        repeat(8) { if (!File(dir, "settings.gradle.kts").exists()) dir = dir.parentFile ?: dir }
        val text = File(dir, "feature/src/main/kotlin/in/jphe/storyvox/feature/browse/BrowseScreen.kt").readText()
        val cta = text.indexOf("showRoyalRoadSignInCta(")
        val skeleton = text.indexOf("state.isLoading && state.items.isEmpty() -> SkeletonGrid()")
        assertTrue("cta call not found in BrowseScreen.kt", cta >= 0)
        assertTrue("skeleton branch not found in BrowseScreen.kt", skeleton >= 0)
        assertTrue("the sign-in branch must come before the skeleton branch", cta < skeleton)
    }
}
