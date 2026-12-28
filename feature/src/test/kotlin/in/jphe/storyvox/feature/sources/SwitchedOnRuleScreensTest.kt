package `in`.jphe.storyvox.feature.sources

import `in`.jphe.storyvox.data.source.FictionSource
import `in`.jphe.storyvox.data.source.model.ChapterContent
import `in`.jphe.storyvox.data.source.model.FictionDetail
import `in`.jphe.storyvox.data.source.model.FictionResult
import `in`.jphe.storyvox.data.source.model.FictionSummary
import `in`.jphe.storyvox.data.source.model.ListPage
import `in`.jphe.storyvox.data.source.model.SearchQuery
import `in`.jphe.storyvox.data.source.plugin.SourceCategory
import `in`.jphe.storyvox.data.source.plugin.SourcePluginDescriptor
import `in`.jphe.storyvox.feature.browse.catalog.catalogRows
import `in`.jphe.storyvox.feature.onboarding.sourcePickRows
import `in`.jphe.storyvox.feature.settings.plugins.pluginRows
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * #1946: the catalog, the plugin manager and the onboarding picker show a source as switched on by
 * the same rule as the chat tool and the voice loop (an explicit setting wins, else the plugin's
 * default). One row per screen, over the same four sources, so a change to the rule (or a screen
 * going back to its own copy that differs) turns each of them red.
 */
class SwitchedOnRuleScreensTest {

    // a: on by default, switched off. b: off by default, switched on. c: on by default, untouched. d: off by default, untouched.
    private val descriptors = listOf(d("a", true), d("b", false), d("c", true), d("d", false))
    private val settings = mapOf("a" to false, "b" to true, "zzz" to true)
    private val expected = listOf(false, true, true, false)

    @Test fun `the catalog shows a source on by the shared rule`() {
        assertEquals(expected, catalogRows(descriptors, settings).map { it.enabled })
    }

    @Test fun `the plugin manager shows a source on by the shared rule`() {
        assertEquals(expected, pluginRows(descriptors, settings).map { it.enabled })
    }

    @Test fun `the onboarding picker shows a source on by the shared rule`() {
        assertEquals(expected, sourcePickRows(descriptors, settings).map { it.enabled })
    }

    @Test fun `every screen keeps the registry order and every source`() {
        val ids = descriptors.map { it.id }
        assertEquals(ids, catalogRows(descriptors, settings).map { it.descriptor.id })
        assertEquals(ids, pluginRows(descriptors, settings).map { it.descriptor.id })
        assertEquals(ids, sourcePickRows(descriptors, settings).map { it.id })
    }

    private fun d(id: String, default: Boolean) = SourcePluginDescriptor(
        id = id,
        displayName = id,
        defaultEnabled = default,
        category = SourceCategory.Text,
        supportsFollow = false,
        supportsSearch = true,
        description = "",
        sourceUrl = "",
        source = FakeFictionSource(id),
    )

    private class FakeFictionSource(override val id: String) : FictionSource {
        override val displayName: String = id
        override suspend fun popular(page: Int): FictionResult<ListPage<FictionSummary>> =
            FictionResult.Success(ListPage(items = emptyList(), page = page, hasNext = false))
        override suspend fun latestUpdates(page: Int): FictionResult<ListPage<FictionSummary>> = popular(page)
        override suspend fun byGenre(genre: String, page: Int): FictionResult<ListPage<FictionSummary>> = popular(page)
        override suspend fun search(query: SearchQuery): FictionResult<ListPage<FictionSummary>> = popular(1)
        override suspend fun fictionDetail(fictionId: String): FictionResult<FictionDetail> = FictionResult.NotFound("fake")
        override suspend fun chapter(fictionId: String, chapterId: String): FictionResult<ChapterContent> = FictionResult.NotFound("fake")
        override suspend fun followsList(page: Int): FictionResult<ListPage<FictionSummary>> = popular(page)
        override suspend fun setFollowed(fictionId: String, followed: Boolean): FictionResult<Unit> = FictionResult.Success(Unit)
        override suspend fun genres(): FictionResult<List<String>> = FictionResult.Success(emptyList())
    }
}
