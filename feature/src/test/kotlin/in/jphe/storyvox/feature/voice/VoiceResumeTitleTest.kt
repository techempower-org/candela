package `in`.jphe.storyvox.feature.voice

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** #1951 item 1: the resume repeat-back names the last-played book when the hands can look it up, so a stale record is caught before the yes. */
class VoiceResumeTitleTest {
    private val nothingLoaded = VoicePlayerFacts()

    @Test fun `the repeat-back names the book`() {
        assertEquals("Continue Dune where you left off. Say yes.", VoiceDialogue.resumeRepeatBack("Dune"))
    }

    @Test fun `without a title the repeat-back is the generic one`() {
        assertEquals("Continue where you left off. Say yes.", VoiceDialogue.resumeRepeatBack(null))
        assertEquals("Continue where you left off. Say yes.", VoiceDialogue.resumeRepeatBack("  "))
    }

    @Test fun `the loop says the title it was given before asking for the yes`() = runTest {
        val h = Hands(title = "Dune")
        VoiceLoop(Ears("continue where I left off", "yes"), h).runOnce()
        assertEquals("say:Continue Dune where you left off. Say yes.", h.log.first { it.startsWith("say:") })
    }

    @Test fun `no known title gives the generic sentence`() = runTest {
        val h = Hands(title = null)
        VoiceLoop(Ears("continue where I left off", "yes"), h).runOnce()
        assertEquals("say:Continue where you left off. Say yes.", h.log.first { it.startsWith("say:") })
    }

    @Test fun `a title lookup that throws gives the generic sentence and the pass goes on`() = runTest {
        val h = Hands(title = "Dune", throwOnLookup = true)
        VoiceLoop(Ears("continue where I left off", "yes"), h).runOnce()
        assertEquals("say:Continue where you left off. Say yes.", h.log.first { it.startsWith("say:") })
        assertEquals("the yes still acts", "do:${VoiceCommand.ResumeLast}", h.log.first { it.startsWith("do:") })
    }

    @Test fun `a title lookup that throws is reported to onActError once`() = runTest {
        val seen = mutableListOf<Throwable>()
        val h = Hands(title = "Dune", throwOnLookup = true)
        VoiceLoop(Ears("continue where I left off", "yes"), h, onActError = { seen += it }).runOnce()
        assertEquals(1, seen.size)
        assertEquals("lookup failed", seen[0].message)
    }

    @Test fun `a very long title is cut before it is spoken`() {
        val said = VoiceDialogue.resumeRepeatBack("x".repeat(200))
        assertEquals("Continue ${"x".repeat(80)} where you left off. Say yes.", said)
    }

    @Test fun `a title of up to eighty characters is spoken whole`() {
        val title = "y".repeat(80)
        assertEquals("Continue $title where you left off. Say yes.", VoiceDialogue.resumeRepeatBack(title))
    }

    @Test fun `a plain play with nothing loaded names the book too`() = runTest {
        val h = Hands(title = "Dune")
        VoiceLoop(Ears("play", "yes"), h).runOnce()
        assertEquals("say:Continue Dune where you left off. Say yes.", h.log.first { it.startsWith("say:") })
    }

    @Test fun `other confirmations never ask for the title`() = runTest {
        val h = Hands(title = "Dune")
        VoiceLoop(Ears("pause", "yes"), h).runOnce()
        assertEquals(0, h.lookups)
    }

    private inner class Hands(val title: String?, val throwOnLookup: Boolean = false) : VoiceHands {
        val log = mutableListOf<String>()
        var lookups = 0
        override suspend fun facts() = nothingLoaded
        override suspend fun perform(command: VoiceCommand): Boolean { log += "do:$command"; return true }
        override suspend fun lastPlayedTitle(): String? { lookups++; if (throwOnLookup) throw IllegalStateException("lookup failed"); return title }
        override suspend fun pauseNarration(): Boolean = false
        override suspend fun resumeNarration() { log += "resumeNarr" }
        override suspend fun speak(text: String) { log += "say:$text" }
    }

    private class Ears(vararg val heard: String?) : VoiceEars {
        private var i = 0
        override suspend fun listenOnce(): String? = heard.getOrNull(i++)
    }
}
