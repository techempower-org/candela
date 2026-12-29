package `in`.jphe.storyvox.feature.voice

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1909 (voice-first, sources): "what sources are on" is a spoken answer, read-only, no yes needed. */
class VoiceReadSourcesTest {
    @Test fun `source question phrases are the ReadSources command, not a title query`() {
        for (p in listOf("what sources are on", "which sources are on", "what sources are switched on", "which sources are switched on", "what sources do I have", "which sources do I have", "list my sources", "read my sources", "please list the sources")) {
            assertEquals("heard $p", VoiceCommand.ReadSources, VoiceCommandParser.parse(p))
            assertNull("heard $p", VoiceCommandParser.titleQuery(p))
        }
    }

    @Test fun `neighbouring phrases are unchanged`() {
        assertEquals(VoiceCommand.ReadLastNote, VoiceCommandParser.parse("read my last note"))
        assertNull(VoiceCommandParser.parse("what sources"))
        assertNull(VoiceCommandParser.parse("list"))
        assertEquals("worm", VoiceCommandParser.titleQuery("read worm"))
    }

    @Test fun `no source on says so`() {
        assertEquals(VoiceTurn.Say("No sources are switched on."), VoiceDialogue.sourcesTurn(emptyList()))
    }

    @Test fun `a few sources are all named`() {
        assertEquals(VoiceTurn.Say("1 source is on: Royal Road."), VoiceDialogue.sourcesTurn(listOf("Royal Road")))
        assertEquals(VoiceTurn.Say("2 sources are on: Royal Road and Gutenberg."), VoiceDialogue.sourcesTurn(listOf("Royal Road", "Gutenberg")))
        assertEquals(VoiceTurn.Say("3 sources are on: A, B and C."), VoiceDialogue.sourcesTurn(listOf("A", "B", "C")))
    }

    @Test fun `more than three name the first three and count the rest`() {
        assertEquals(VoiceTurn.Say("5 sources are on: A, B, C and 2 more."), VoiceDialogue.sourcesTurn(listOf("A", "B", "C", "D", "E")))
        assertEquals(VoiceTurn.Say("4 sources are on: A, B, C and 1 more."), VoiceDialogue.sourcesTurn(listOf("A", "B", "C", "D")))
    }

    @Test fun `a long name is cut and a blank one is called an unnamed source`() {
        val t = VoiceDialogue.sourcesTurn(listOf("x".repeat(200))) as VoiceTurn.Say
        assertEquals("1 source is on: ${"x".repeat(VoiceDialogue.MAX_TITLE_CHARS)}.", t.text)
        assertEquals(VoiceTurn.Say("2 sources are on: an unnamed source and Gutenberg."), VoiceDialogue.sourcesTurn(listOf("  ", "Gutenberg")))
    }

    private class Hands(val sources: List<String> = emptyList(), val throwOnSources: Boolean = false) : VoiceHands {
        val log = mutableListOf<String>()
        override suspend fun facts() = VoicePlayerFacts("Book", "Ch 1", true)
        override suspend fun perform(command: VoiceCommand): Boolean { log += "do:$command"; return true }
        override suspend fun pauseNarration(): Boolean { log += "pauseNarr"; return true }
        override suspend fun resumeNarration() { log += "resumeNarr" }
        override suspend fun speak(text: String) { log += "say:$text" }
        override suspend fun sourceNames(): List<String> {
            log += "sources"
            if (throwOnSources) throw IllegalStateException("settings")
            return sources
        }
    }

    private class Ears(vararg val heard: String?) : VoiceEars {
        private var i = 0
        override suspend fun listenOnce(): String? = heard.getOrNull(i++)
    }

    @Test fun `the loop answers from the sources with no yes and resumes the book`() = runBlocking {
        val h = Hands(listOf("A", "B", "C", "D", "E"))
        VoiceLoop(Ears("what sources are on"), h).runOnce()
        assertEquals(listOf("pauseNarr", "sources", "say:5 sources are on: A, B, C and 2 more.", "resumeNarr"), h.log)
    }

    @Test fun `a source list that cannot be read says it failed, is reported, and the book resumes`() = runBlocking {
        val h = Hands(throwOnSources = true)
        val errors = mutableListOf<Throwable>()
        VoiceLoop(Ears("what sources are on"), h, onActError = { errors += it }).runOnce()
        assertEquals(1, errors.size)
        assertEquals(listOf("pauseNarr", "sources", "say:${VoiceDialogue.FAILED}", "resumeNarr"), h.log)
    }

    @Test fun `another command never reads the sources`() = runBlocking {
        val h = Hands(listOf("A"))
        VoiceLoop(Ears("next chapter", "yes"), h).runOnce()
        assertTrue(h.log.none { it == "sources" })
    }
}
