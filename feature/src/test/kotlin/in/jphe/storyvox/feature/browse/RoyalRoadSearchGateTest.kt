package `in`.jphe.storyvox.feature.browse

import `in`.jphe.storyvox.data.source.SourceIds
import `in`.jphe.storyvox.data.source.filter.FilterState
import `in`.jphe.storyvox.feature.api.BrowseSource
import `in`.jphe.storyvox.feature.api.MemPalaceFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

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
}
