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
