package `in`.jphe.storyvox.feature.voice

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Voice-first slice 5 (Flow 5949d2d0, audit rank 4): "read my last note" by voice, the read-only half. */
class VoiceReadNoteTest {
    @Test fun `last note phrases are the ReadLastNote command, not a title query`() {
        for (p in listOf("read my last note", "read last note", "Read my latest note", "please read the last note", "play my last note")) {
            assertEquals("heard $p", VoiceCommand.ReadLastNote, VoiceCommandParser.parse(p))
            assertNull("heard $p", VoiceCommandParser.titleQuery(p))
        }
    }

    @Test fun `neighbouring phrases are unchanged`() {
        assertEquals(VoiceCommand.Next, VoiceCommandParser.parse("next chapter"))
        assertEquals("worm", VoiceCommandParser.titleQuery("read worm"))
        assertNull(VoiceCommandParser.parse("read my notes aloud please maybe"))
    }

    @Test fun `no notes says so`() {
        assertEquals(VoiceTurn.Say("You have no notes yet."), VoiceDialogue.noteTurn(null))
    }

    @Test fun `a note still being transcribed says so`() {
        assertEquals(VoiceTurn.Say("Your last note is still being transcribed."), VoiceDialogue.noteTurn(VoiceNote("Groceries", null, transcribing = true)))
    }

    @Test fun `a note with no words says so`() {
        assertEquals(VoiceTurn.Say("Your last note has no text."), VoiceDialogue.noteTurn(VoiceNote("", null, false)))
        assertEquals(VoiceTurn.Say("Your last note has no text."), VoiceDialogue.noteTurn(VoiceNote("", "   ", false)))
    }

    @Test fun `a note is read with its title when it has one`() {
        assertEquals(VoiceTurn.Say("Your last note, Groceries: milk and eggs."), VoiceDialogue.noteTurn(VoiceNote("Groceries", "milk and eggs.", false)))
        assertEquals(VoiceTurn.Say("Your last note: milk and eggs."), VoiceDialogue.noteTurn(VoiceNote("", "milk and eggs.", false)))
    }

    @Test fun `a long note is cut at a word boundary and says it is the start`() {
        val long = (1..200).joinToString(" ") { "word$it" }
        val t = VoiceDialogue.noteTurn(VoiceNote("", long, false)) as VoiceTurn.Say
        assertTrue(t.text, t.text.endsWith(" That is the start of it."))
        assertTrue(t.text, t.text.length < 480)
        assertTrue(t.text, !t.text.contains("word200"))
        assertTrue(t.text, t.text.removeSuffix(" That is the start of it.").endsWith("."))
    }

    private class Hands(val note: VoiceNote?) : VoiceHands {
        val log = mutableListOf<String>()
        override suspend fun facts() = VoicePlayerFacts("Book", "Ch 1", true)
        override suspend fun lastNote(): VoiceNote? { log += "lastNote"; return note }
        override suspend fun perform(command: VoiceCommand): Boolean { log += "do:$command"; return true }
        override suspend fun pauseNarration(): Boolean { log += "pauseNarr"; return true }
        override suspend fun resumeNarration() { log += "resumeNarr" }
        override suspend fun speak(text: String) { log += "say:$text" }
    }
    private class Ears(vararg val heard: String?) : VoiceEars {
        private var i = 0
        override suspend fun listenOnce(): String? = heard.getOrNull(i++)
    }

    @Test fun `the loop reads the last note with no yes needed and resumes the narration`() = runBlocking {
        val h = Hands(VoiceNote("Groceries", "milk and eggs.", false))
        VoiceLoop(Ears("read my last note"), h).runOnce()
        assertEquals(listOf("pauseNarr", "lastNote", "say:Your last note, Groceries: milk and eggs.", "resumeNarr"), h.log)
    }

    @Test fun `with no notes the loop says so, tells nothing else, and resumes`() = runBlocking {
        val h = Hands(null)
        VoiceLoop(Ears("read my last note"), h).runOnce()
        assertEquals(listOf("pauseNarr", "lastNote", "say:You have no notes yet.", "resumeNarr"), h.log)
    }

    @Test fun `another command never asks for a note`() = runBlocking {
        val h = Hands(VoiceNote("x", "y", false))
        VoiceLoop(Ears("next chapter", "yes"), h).runOnce()
        assertTrue(h.log.none { it == "lastNote" })
    }
}
