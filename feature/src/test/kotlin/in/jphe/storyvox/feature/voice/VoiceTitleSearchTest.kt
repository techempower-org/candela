package `in`.jphe.storyvox.feature.voice

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceTitleSearchTest {
    private fun r(id: String, title: String, author: String = "Ann", src: String = "A") = VoiceResult(id, title, author, src)
    private fun src(name: String, vararg hits: VoiceResult, after: Long = 0L) =
        VoiceSearchSource(name) { delay(after); hits.toList() }

    @Test fun `exact beats prefix beats contains, whatever the source order`() = runTest {
        val a = src("A", r("1", "The Wandering Inn"), r("2", "Inn"), r("3", "Innkeeper Chronicles"))
        assertEquals(listOf("2", "3", "1"), VoiceTitleSearch.search("inn", listOf(a)).map { it.fictionId })
    }

    @Test fun `equal ranks keep the source order, then the order inside a source`() = runTest {
        val a = src("A", r("a1", "Dragon One"), r("a2", "Dragon Two"))
        val b = src("B", r("b1", "Dragon Three"))
        assertEquals(listOf("a1", "a2", "b1"), VoiceTitleSearch.search("dragon", listOf(a, b)).map { it.fictionId })
    }

    @Test fun `the same title and author from two sources is offered once, from the first source`() = runTest {
        val a = src("A", r("a1", "Mother of Learning", "nobody103", "A"))
        val b = src("B", r("b1", "Mother  of Learning!", "Nobody103", "B"), r("b2", "Mother of Learning", "Someone Else", "B"))
        val got = VoiceTitleSearch.search("mother of learning", listOf(a, b))
        assertEquals(listOf("a1", "b2"), got.map { it.fictionId })
        assertEquals("A", got.first().sourceName)
    }

    @Test fun `at most three are offered`() = runTest {
        val a = src("A", r("1", "Dragon 1"), r("2", "Dragon 2"), r("3", "Dragon 3"), r("4", "Dragon 4"))
        assertEquals(3, VoiceTitleSearch.search("dragon", listOf(a)).size)
    }

    @Test fun `sources are asked at once, so two slow ones cost one wait`() = runTest {
        val got = VoiceTitleSearch.search("x", listOf(src("A", r("1", "X"), after = 5_000), src("B", r("2", "X2", "Bob"), after = 5_000)))
        assertEquals(2, got.size)
        assertEquals(5_000L, currentTime)
    }

    @Test fun `at the bound the pass takes what has come back and drops the rest`() = runTest {
        val fast = src("A", r("1", "X"), after = 1_000)
        val slow = src("B", r("2", "X Two", "Bob"), after = 20_000)
        val got = VoiceTitleSearch.search("x", listOf(fast, slow))
        assertEquals(listOf("1"), got.map { it.fictionId })
        assertEquals(VoiceTitleSearch.BOUND_MS, currentTime)
    }

    @Test fun `a source that throws contributes nothing and does not sink the others`() = runTest {
        val bad = VoiceSearchSource("A") { error("offline") }
        val good = src("B", r("2", "X"))
        assertEquals(listOf("2"), VoiceTitleSearch.search("x", listOf(bad, good)).map { it.fictionId })
    }

    @Test fun `a blank query asks nobody`() = runTest {
        var asked = 0
        val s = VoiceSearchSource("A") { asked++; listOf(r("1", "X")) }
        assertEquals(emptyList<VoiceResult>(), VoiceTitleSearch.search("  ", listOf(s)))
        assertEquals(0, asked)
    }
}
