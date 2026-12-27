package `in`.jphe.storyvox.feature.voice

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

/** #1908 S2 P3: "play <title>" for a book that is not in the library: search, offer, pick, confirm, play. */
class VoiceSearchLoopTest {
    private val a = VoiceResult("f1", "Dune", "Frank Herbert", "Royal Road")
    private val b = VoiceResult("f2", "Dune Messiah", "Frank Herbert", "Project Gutenberg")
    private val c = VoiceResult("f3", "Dune Three", "Someone", "Archive")

    private class Hands(
        val library: List<VoiceBook> = emptyList(),
        val search: suspend (String) -> List<VoiceResult> = { emptyList() },
        val performOk: Boolean = true,
    ) : VoiceHands {
        val log = mutableListOf<String>()
        override suspend fun facts() = VoicePlayerFacts("Book", "Ch 1", true)
        override suspend fun findBooks(query: String) = library
        override suspend fun searchTitle(query: String): List<VoiceResult> { log += "search:$query"; return search(query) }
        override suspend fun perform(command: VoiceCommand): Boolean { log += "do:$command"; return performOk }
        override suspend fun pauseNarration(): Boolean { log += "pauseNarr"; return true }
        override suspend fun resumeNarration() { log += "resumeNarr" }
        override suspend fun speak(text: String) { log += "say:$text" }
        fun said() = log.filter { it.startsWith("say:") }.map { it.removePrefix("say:") }
        fun did() = log.filter { it.startsWith("do:") }
    }
    private class Ears(vararg val heard: String?) : VoiceEars {
        private var i = 0
        val asked get() = i
        override suspend fun listenOnce(): String? = heard.getOrNull(i++)
    }

    private val three = listOf(a, b, c)

    @Test fun `three results are offered, a pick is repeated back, a yes plays THAT row`() = runTest {
        val h = Hands(search = { three })
        VoiceLoop(Ears("play dune", "two", "yes"), h).runOnce()
        assertEquals(
            listOf(
                "I found 3: one, Dune by Frank Herbert on Royal Road; two, Dune Messiah by Frank Herbert on Project Gutenberg; three, Dune Three by Someone on Archive. Which one?",
                "Play Dune Messiah from Project Gutenberg? Say yes.",
                "Playing Dune Messiah.",
            ),
            h.said(),
        )
        assertEquals(listOf("do:PlayTitle(fictionId=f2, title=Dune Messiah)"), h.did())
        assertTrue("the new book is the narration: no resume", h.log.none { it == "resumeNarr" })
    }

    @Test fun `one result goes straight to a yes`() = runTest {
        val h = Hands(search = { listOf(a) })
        VoiceLoop(Ears("play dune", "yes"), h).runOnce()
        assertEquals(listOf("I found Dune by Frank Herbert on Royal Road. Play it?", "Playing Dune."), h.said())
        assertEquals(listOf("do:PlayTitle(fictionId=f1, title=Dune)"), h.did())
    }

    @Test fun `a confirmed play that fails resumes the old narration and says it could not play`() = runTest {
        // the book was found by search but cannot be started (no chapters, offline): the paused narration must not stay paused
        val h = Hands(search = { listOf(a) }, performOk = false)
        VoiceLoop(Ears("play dune", "yes"), h).runOnce()
        assertEquals("I found Dune by Frank Herbert on Royal Road. Play it?", h.said().first())
        assertEquals("Sorry, I could not play Dune.", h.said().last())
        assertEquals("resumeNarr", h.log.last())
    }

    @Test fun `one result and no plays nothing and the old narration resumes`() = runTest {
        val h = Hands(search = { listOf(a) })
        VoiceLoop(Ears("play dune", "no"), h).runOnce()
        assertTrue(h.did().isEmpty())
        assertEquals(VoiceDialogue.CANCELLED, h.said().last())
        assertEquals("resumeNarr", h.log.last())
    }

    @Test fun `no result says so, plays nothing, resumes`() = runTest {
        val h = Hands(search = { emptyList() })
        VoiceLoop(Ears("play dune"), h).runOnce()
        assertEquals(listOf("I could not find dune."), h.said())
        assertTrue(h.did().isEmpty())
        assertEquals("resumeNarr", h.log.last())
    }

    @Test fun `a search that throws is the same as no result`() = runTest {
        val h = Hands(search = { throw IllegalStateException("offline") })
        VoiceLoop(Ears("play dune"), h).runOnce()
        assertEquals(listOf("I could not find dune."), h.said())
    }

    @Test fun `none or silence at the pick plays nothing and resumes`() = runTest {
        for (reply in listOf("none", null)) {
            val h = Hands(search = { three })
            VoiceLoop(Ears("play dune", reply), h).runOnce()
            assertTrue(reply.toString(), h.did().isEmpty())
            assertEquals(VoiceDialogue.CANCELLED, h.said().last())
            assertEquals("resumeNarr", h.log.last())
        }
    }

    @Test fun `unknown speech at the pick re-prompts once, then a pick goes on`() = runTest {
        val h = Hands(search = { three })
        VoiceLoop(Ears("play dune", "banana", "three", "yes"), h).runOnce()
        assertEquals(1, h.said().count { it == "Say one, two or three, or none." })
        assertEquals(listOf("do:PlayTitle(fictionId=f3, title=Dune Three)"), h.did())
    }

    @Test fun `unknown speech twice cancels`() = runTest {
        val h = Hands(search = { three })
        val ears = Ears("play dune", "banana", "pear", "yes")
        VoiceLoop(ears, h).runOnce()
        assertEquals(1, h.said().count { it == "Say one, two or three, or none." })
        assertTrue(h.did().isEmpty())
        assertEquals(VoiceDialogue.CANCELLED, h.said().last())
        assertEquals("the pass listened three times, not four", 3, ears.asked)
    }

    @Test fun `a pick that is not confirmed plays nothing`() = runTest {
        for (reply in listOf("no", "banana", null)) {
            val h = Hands(search = { three })
            VoiceLoop(Ears("play dune", "one", reply), h).runOnce()
            assertTrue(reply.toString(), h.did().isEmpty())
            assertEquals("resumeNarr", h.log.last())
        }
    }

    @Test fun `nothing is done while the pick or the confirm is open`() = runTest {
        val h = Hands(search = { three })
        VoiceLoop(Ears("play dune", "one", "yes"), h).runOnce()
        val firstDo = h.log.indexOfFirst { it.startsWith("do:") }
        val lastAsk = h.log.indexOfFirst { it == "say:Play Dune from Royal Road? Say yes." }
        assertTrue("the do comes after the confirm sentence", lastAsk in 0 until firstDo)
        assertEquals(1, h.did().size)
    }

    @Test fun `a title in the library never searches`() = runTest {
        val h = Hands(library = listOf(VoiceBook("L1", "Dune")), search = { three })
        VoiceLoop(Ears("play dune", "yes"), h).runOnce()
        assertTrue(h.log.none { it.startsWith("search:") })
        assertEquals(listOf("do:PlayTitle(fictionId=L1, title=Dune)"), h.did())
    }

    @Test fun `a search that takes forever is given up at the bound`() = runTest {
        val h = Hands(search = { delay(60_000); three })
        VoiceLoop(Ears("play dune"), h).runOnce()
        assertEquals(listOf("I could not find dune."), h.said())
        assertTrue("gave up at ${currentTime} ms", currentTime <= VoiceTitleSearch.BOUND_MS + 1_000)
    }

    // item 13: an Error from a source goes to the loop's handler, never to the caller, and the others still count
    @Test fun `an Error from one source reaches the loop's handler once and the other source is still offered`() = runTest {
        val bad = VoiceSearchSource("Bad") { throw OutOfMemoryError("boom") }
        val good = VoiceSearchSource("Good") { listOf(a) }
        val h = Hands(search = { q -> VoiceTitleSearch.search(q, listOf(bad, good)) })
        val seen = mutableListOf<Throwable>()
        VoiceLoop(Ears("play dune", "yes"), h, onSourceError = { seen += it }).runOnce()
        assertEquals(1, seen.size)
        assertTrue(seen[0] is OutOfMemoryError)
        assertEquals("I found Dune by Frank Herbert on Royal Road. Play it?", h.said().first())
    }

    // item 14: sources on a dispatcher of their own cannot hold a one-thread caller past the bound
    @Test fun `a blocking source on its own dispatcher does not hold a one-thread caller past the bound`() {
        val exec = Executors.newSingleThreadExecutor()
        val callerD = exec.asCoroutineDispatcher()
        val latch = CountDownLatch(1)
        val releaser = Thread { Thread.sleep(10_000); latch.countDown() }.apply { isDaemon = true; start() }
        try {
            val started = System.nanoTime()
            val got = runBlocking {
                withTimeoutOrNull(30_000) {
                    withContext(callerD) {
                        VoiceTitleSearch.search(
                            "dune",
                            listOf(VoiceSearchSource("Slow") { latch.await(); listOf(a) }),
                            boundMs = 200,
                            sourceDispatcher = Dispatchers.IO,
                        )
                    }
                }
            }
            val ms = (System.nanoTime() - started) / 1_000_000
            assertEquals("nothing came back by the bound", emptyList<VoiceResult>(), got)
            assertTrue("returned at the bound, not when the source gave up ($ms ms)", ms < 5_000)
        } finally {
            latch.countDown()
            callerD.close()
            exec.shutdownNow()
        }
    }
}
