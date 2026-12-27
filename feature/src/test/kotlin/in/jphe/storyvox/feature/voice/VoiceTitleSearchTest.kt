package `in`.jphe.storyvox.feature.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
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

    @Test fun `a source that ignores cancellation cannot hold the pass past the bound`() = runTest {
        // r2: coroutineScope joins its children, so a source that keeps running after it is cancelled held search() open
        val stubborn = VoiceSearchSource("B") {
            withContext(NonCancellable) { delay(20_000) }
            listOf(r("2", "X Two", "Bob"))
        }
        val got = VoiceTitleSearch.search("x", listOf(src("A", r("1", "X"), after = 1_000), stubborn))
        assertEquals(listOf("1"), got.map { it.fictionId })
        assertEquals(VoiceTitleSearch.BOUND_MS, currentTime)
    }

    @Test fun `two different titles that reduce to nothing are not merged by the dedupe`() {
        // the normaliser keeps a-z, 0-9 only, so a title in another script reduces to an empty string
        val a = r("1", "\u9F8D\u306E\u7269\u8A9E", "Ann")
        val b = r("2", "\u661F\u306E\u65C5", "Ann")
        assertEquals(listOf("1", "2"), VoiceTitleSearch.dedupe(listOf(a, b)).map { it.fictionId })
        assertEquals(listOf("1"), VoiceTitleSearch.dedupe(listOf(a, a)).map { it.fictionId })   // the same row twice is still one
    }

    @Test fun `a hit whose title does not contain what was said is not offered`() = runTest {
        val a = src("A", r("1", "Mother of Learning"), r("2", "Something Else Entirely"))
        assertEquals(listOf("1"), VoiceTitleSearch.search("learning", listOf(a)).map { it.fictionId })
    }

    @Test fun `cancelling the caller mid-search cancels the sources too`() = runTest {
        // r3: the sources run in a scope of their own, so the caller's cancellation does not reach them by itself
        var observed = false
        val cooperating = VoiceSearchSource("A") {
            try { delay(20_000); listOf(r("1", "X")) } catch (e: CancellationException) { observed = true; throw e }
        }
        val caller = launch { VoiceTitleSearch.search("x", listOf(cooperating)) }
        advanceTimeBy(1_000)
        runCurrent()
        caller.cancel()
        advanceUntilIdle()
        assertEquals(true, observed)
    }
}
