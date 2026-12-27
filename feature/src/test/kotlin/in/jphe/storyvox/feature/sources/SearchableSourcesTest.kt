package `in`.jphe.storyvox.feature.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchableSourcesTest {
    private fun s(id: String, default: Boolean, search: Boolean, enabled: Map<String, Boolean> = emptyMap()) =
        SearchableSources.isSearchable(id, default, search, enabled)

    @Test fun `a source on by default that supports search is searchable`() = assertTrue(s("a", true, true))

    @Test fun `a source off by default is not searchable until switched on`() {
        assertFalse(s("a", false, true))
        assertTrue(s("a", false, true, mapOf("a" to true)))
    }

    @Test fun `an explicit off beats the default`() = assertFalse(s("a", true, true, mapOf("a" to false)))

    @Test fun `a source without search is never searchable, switched on or not`() {
        assertFalse(s("a", true, false))
        assertFalse(s("a", false, false, mapOf("a" to true)))
    }

    @Test fun `another source's setting does not leak`() = assertTrue(s("a", true, true, mapOf("b" to false)))

    @Test fun `switched on is an explicit setting, else the default`() {
        assertTrue(SearchableSources.isEnabled("a", true, emptyMap()))
        assertFalse(SearchableSources.isEnabled("a", false, emptyMap()))
        assertTrue(SearchableSources.isEnabled("a", false, mapOf("a" to true)))
        assertFalse(SearchableSources.isEnabled("a", true, mapOf("a" to false)))
    }

    @Test fun `searchable is exactly switched on and supports search, for every combination`() {
        for (default in listOf(true, false)) for (search in listOf(true, false)) for (explicit in listOf(null, true, false)) {
            val map = if (explicit == null) emptyMap() else mapOf("a" to explicit)
            assertEquals(
                "default=$default search=$search explicit=$explicit",
                search && SearchableSources.isEnabled("a", default, map),
                SearchableSources.isSearchable("a", default, search, map),
            )
        }
    }
}
