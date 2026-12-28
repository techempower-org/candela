package `in`.jphe.storyvox.feature.voice

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1908: "continue where I left off" for a book that is not loaded (the last-played record), by voice. */
class VoiceResumeLastTest {
    private val nothingLoaded = VoicePlayerFacts()
    private val loaded = VoicePlayerFacts("Book", "Ch 1", false)

    @Test fun `the left-off phrases parse as ResumeLast`() {
        for (p in listOf(
            "continue where I left off", "resume where I left off", "pick up where I left off", "play where I left off",
            "where I left off", "continue my last book", "resume my last book", "play my last book", "continue listening",
        )) assertEquals(p, VoiceCommand.ResumeLast, VoiceCommandParser.parse(p))
    }

    @Test fun `plain commands and chapters are not ResumeLast`() {
        assertEquals(VoiceCommand.Play, VoiceCommandParser.parse("resume"))
        assertEquals(VoiceCommand.Play, VoiceCommandParser.parse("continue"))
        assertEquals(VoiceCommand.Previous, VoiceCommandParser.parse("last chapter"))
        assertNull("a left-off phrase is not a title to search", VoiceCommandParser.titleQuery("play my last book"))
        assertEquals("last night", VoiceCommandParser.titleQuery("play last night"))
    }

    @Test fun `Spanish left-off phrases parse as ResumeLast`() {
        for (p in listOf("continua donde lo deje", "sigue donde lo deje", "reanuda donde lo dejé", "donde lo deje"))
            assertEquals(p, VoiceCommand.ResumeLast, VoiceCommandParser.parse(p, VoiceLanguage.Spanish))
    }

    @Test fun `play, resume and continue mean the last book only when nothing is loaded`() {
        for (w in listOf("play", "resume", "continue")) {
            assertEquals(w, VoiceTurn.Confirm("Continue where you left off. Say yes.", VoiceCommand.ResumeLast), VoiceDialogue.hear(w, nothingLoaded))
            assertEquals(w, VoiceTurn.Confirm("Play. Say yes.", VoiceCommand.Play), VoiceDialogue.hear(w, loaded))
        }
        assertEquals("pause stays pause", VoiceTurn.Confirm("Pause. Say yes.", VoiceCommand.Pause), VoiceDialogue.hear("pause", nothingLoaded))
        assertEquals("the explicit phrase wins over a loaded book", VoiceCommand.ResumeLast, (VoiceDialogue.hear("continue where I left off", loaded) as VoiceTurn.Confirm).command)
    }

    @Test fun `the sentences`() {
        assertEquals("Continue where you left off. Say yes.", VoiceDialogue.repeatBack(VoiceCommand.ResumeLast))
        assertEquals("Continuing where you left off.", VoiceDialogue.done(VoiceCommand.ResumeLast))
        assertEquals("I could not find anything to continue.", VoiceDialogue.failed(VoiceCommand.ResumeLast))
    }

    private class Hands(val f: VoicePlayerFacts, val playing: Boolean = false, val performOk: Boolean = true, val throwOnPerform: Boolean = false, val cancelOnPerform: Boolean = false) : VoiceHands {
        val log = mutableListOf<String>()
        override suspend fun facts() = f
        override suspend fun perform(command: VoiceCommand): Boolean { log += "do:$command"; if (throwOnPerform) throw IllegalStateException("the last-played lookup failed"); if (cancelOnPerform) throw kotlinx.coroutines.CancellationException("the pass was cancelled"); return performOk }
        override suspend fun pauseNarration(): Boolean { log += "pauseNarr"; return playing }
        override suspend fun resumeNarration() { log += "resumeNarr" }
        override suspend fun speak(text: String) { log += "say:$text" }
    }
    private class Ears(vararg val heard: String?) : VoiceEars {
        private var i = 0
        override suspend fun listenOnce(): String? = heard.getOrNull(i++)
    }

    @Test fun `resume with nothing loaded repeats back, does it on yes, and says so`() = runTest {
        val h = Hands(nothingLoaded)
        VoiceLoop(Ears("resume", "yes"), h).runOnce()
        assertEquals(
            listOf("pauseNarr", "say:Continue where you left off. Say yes.", "do:ResumeLast", "say:Continuing where you left off."),
            h.log,
        )
    }

    @Test fun `nothing is done without a yes`() = runTest {
        val h = Hands(nothingLoaded, playing = true)
        VoiceLoop(Ears("continue where I left off", "no"), h).runOnce()
        assertTrue(h.log.none { it.startsWith("do:") })
        assertEquals("resumeNarr", h.log.last())
    }

    @Test fun `plain play with nothing loaded and a no starts nothing and gives the narration back`() = runTest {
        // something other than the loaded book may be playing (a briefing): the pass paused it, a no must put it back
        val playing = Hands(nothingLoaded, playing = true)
        VoiceLoop(Ears("play", "no"), playing).runOnce()
        assertEquals(
            listOf("pauseNarr", "say:Continue where you left off. Say yes.", "say:${VoiceDialogue.CANCELLED}", "resumeNarr"),
            playing.log,
        )
        // nothing was playing: nothing to give back, and still nothing started
        val quiet = Hands(nothingLoaded, playing = false)
        VoiceLoop(Ears("play", "no"), quiet).runOnce()
        assertEquals(listOf("pauseNarr", "say:Continue where you left off. Say yes.", "say:${VoiceDialogue.CANCELLED}"), quiet.log)
        // silence and noise are a no too
        for (reply in listOf(null, "banana")) {
            val h = Hands(nothingLoaded, playing = true)
            VoiceLoop(Ears("play", reply), h).runOnce()
            assertTrue(reply.toString(), h.log.none { it.startsWith("do:") })
            assertEquals("resumeNarr", h.log.last())
        }
    }

    @Test fun `a hands that throws while resuming is the same as nothing to continue`() = runTest {
        // the last-played lookup can throw (a database error): the pass must say so and give the narration back, never end by the throw
        val h = Hands(nothingLoaded, playing = true, throwOnPerform = true)
        VoiceLoop(Ears("continue where I left off", "yes"), h).runOnce()
        assertEquals("say:I could not find anything to continue.", h.log[h.log.size - 2])
        assertEquals("resumeNarr", h.log.last())
    }

    @Test fun `a throw from perform reaches onActError once, and the pass still says it failed`() = runTest {
        val seen = mutableListOf<Throwable>()
        val h = Hands(nothingLoaded, playing = true, throwOnPerform = true)
        VoiceLoop(Ears("continue where I left off", "yes"), h, onActError = { seen += it }).runOnce()
        assertEquals(1, seen.size)
        assertEquals("the last-played lookup failed", seen[0].message)
        assertEquals("say:I could not find anything to continue.", h.log[h.log.size - 2])
        assertEquals("resumeNarr", h.log.last())
    }

    @Test fun `a command that fails without throwing is not reported to onActError`() = runTest {
        val seen = mutableListOf<Throwable>()
        val h = Hands(nothingLoaded, playing = true, performOk = false)
        VoiceLoop(Ears("continue where I left off", "yes"), h, onActError = { seen += it }).runOnce()
        assertEquals(emptyList<Throwable>(), seen)
        assertEquals("say:I could not find anything to continue.", h.log[h.log.size - 2])
    }

    @Test fun `a cancel thrown by perform is not reported, the pass is cancelled and the narration comes back`() = runTest {
        val seen = mutableListOf<Throwable>()
        val h = Hands(nothingLoaded, playing = true, cancelOnPerform = true)
        var cancelled = false
        try {
            VoiceLoop(Ears("continue where I left off", "yes"), h, onActError = { seen += it }).runOnce()
        } catch (e: kotlinx.coroutines.CancellationException) {
            cancelled = true
        }
        assertTrue("the cancel must reach the caller", cancelled)
        assertEquals(emptyList<Throwable>(), seen)
        assertEquals("resumeNarr", h.log.last())
    }

    @Test fun `start, go and keep going with nothing loaded mean the last book too`() {
        for (w in listOf("start", "go", "keep going")) {
            assertEquals(w, VoiceTurn.Confirm("Continue where you left off. Say yes.", VoiceCommand.ResumeLast), VoiceDialogue.hear(w, nothingLoaded))
            assertEquals(w, VoiceTurn.Confirm("Play. Say yes.", VoiceCommand.Play), VoiceDialogue.hear(w, loaded))
        }
    }

    @Test fun `a resume that worked leaves the old narration alone, one that could not gives it back`() = runTest {
        val ok = Hands(loaded, playing = true)
        VoiceLoop(Ears("continue where I left off", "yes"), ok).runOnce()
        assertTrue("the resumed book is the narration", ok.log.none { it == "resumeNarr" })
        val failed = Hands(loaded, playing = true, performOk = false)
        VoiceLoop(Ears("continue where I left off", "yes"), failed).runOnce()
        assertEquals("say:I could not find anything to continue.", failed.log[failed.log.size - 2])
        assertEquals("resumeNarr", failed.log.last())
    }
}
