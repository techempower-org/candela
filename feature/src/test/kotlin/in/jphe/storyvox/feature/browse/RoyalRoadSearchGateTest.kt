package `in`.jphe.storyvox.feature.browse

import `in`.jphe.storyvox.data.source.SourceIds
import `in`.jphe.storyvox.data.source.filter.FilterState
import `in`.jphe.storyvox.feature.api.BrowseSource
import `in`.jphe.storyvox.feature.api.MemPalaceFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #1871 — a fresh install searching Royal Road "just keeps loading".
 * Since #1243 RoyalRoadSource.search() answers AuthRequired without a
 * session, but Browse still resolved a signed-out Search into a fetch and
 * offered "Search without signing in", so the user got a skeleton shimmer
 * and then a dead-end error. Pins: no signed-out RR fetch on any tab, and
 * the sign-in CTA shows on Search too (and on a source-side AuthRequired).
 */
class RoyalRoadSearchGateTest {

    private fun resolveRr(tab: BrowseTab, q: String, signedIn: Boolean): BrowseSource? =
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

    @Test fun `signed-out search resolves no fetch`() {
        assertNull(resolveRr(BrowseTab.Search, "mother of learning", signedIn = false))
    }

    @Test fun `signed-out listings still resolve no fetch`() {
        assertNull(resolveRr(BrowseTab.Popular, "", signedIn = false))
    }

    @Test fun `signed-in search still resolves a search`() {
        assertEquals(
            BrowseSource.Search("mother of learning"),
            resolveRr(BrowseTab.Search, "mother of learning", signedIn = true),
        )
    }

    @Test fun `signed-in blank search resolves nothing`() {
        assertNull(resolveRr(BrowseTab.Search, "  ", signedIn = true))
    }

    @Test fun `cta shows while signed out`() {
        assertTrue(showRoyalRoadSignInCta(SourceIds.ROYAL_ROAD, false, authRequired = false, hasItems = false))
    }

    @Test fun `cta shows when the source says auth required despite the legacy flag`() {
        assertTrue(showRoyalRoadSignInCta(SourceIds.ROYAL_ROAD, true, authRequired = true, hasItems = false))
    }

    @Test fun `cta hidden when signed in and fetching fine`() {
        assertFalse(showRoyalRoadSignInCta(SourceIds.ROYAL_ROAD, true, authRequired = false, hasItems = false))
    }

    @Test fun `cta never shows for other sources`() {
        assertFalse(showRoyalRoadSignInCta(SourceIds.AO3, false, authRequired = true, hasItems = false))
    }
}
