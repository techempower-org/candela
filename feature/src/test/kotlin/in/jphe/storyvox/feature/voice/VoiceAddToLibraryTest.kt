package `in`.jphe.storyvox.feature.voice

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1909 (voice-first, library): "add this to my library" puts the playing book in the library, with a repeat-back and a yes. */
class VoiceAddToLibraryTest {
    private val playing = VoicePlayerFacts("Mother of Learning", "Ch 1", true, 1f, fictionId = "f1")

    @Test fun `add to library phrases are the AddThis command`() {
        for (p in listOf("add this to my library", "add to library", "add this book to my library", "add it to my library", "save this to my library", "save this book to my library", "please add this to the library")) {
            assertEquals("heard $p", VoiceCommand.AddThis, VoiceCommandParser.parse(p))
        }
    }

    @Test fun `neighbouring phrases are unchanged`() {
        assertEquals(VoiceCommand.Play, VoiceCommandParser.parse("play"))
        assertEquals(VoiceCommand.ReadLastNote, VoiceCommandParser.parse("read my last note"))
        assertNull(VoiceCommandParser.parse("add"))
        assertNull(VoiceCommandParser.parse("add milk to my notes"))
        assertEquals("worm", VoiceCommandParser.titleQuery("play worm"))
    }

    @Test fun `with a book playing the answer is a repeat-back that names it`() {
        assertEquals(
            VoiceTurn.Confirm("Add Mother of Learning to your library. Say yes.", VoiceCommand.AddToLibrary("f1", "Mother of Learning")),
            VoiceDialogue.hear("add this to my library", playing),
        )
    }

    @Test fun `with nothing playing there is nothing to add`() {
        assertEquals(VoiceTurn.Say("Nothing is playing to add."), VoiceDialogue.hear("add this to my library", VoicePlayerFacts()))
        assertEquals(VoiceTurn.Say("Nothing is playing to add."), VoiceDialogue.hear("add this to my library", VoicePlayerFacts("Orphan title", null, false, 1f, fictionId = " ")))
    }

    @Test fun `a book with no known title is called this book and a long title is cut`() {
        val noTitle = VoiceDialogue.hear("add this to my library", VoicePlayerFacts(null, null, true, 1f, fictionId = "f1")) as VoiceTurn.Confirm
        assertEquals("Add this book to your library. Say yes.", noTitle.text)
        val long = "x".repeat(200)
        val cut = VoiceDialogue.hear("add this to my library", VoicePlayerFacts(long, null, true, 1f, fictionId = "f1")) as VoiceTurn.Confirm
        assertEquals("Add ${"x".repeat(VoiceDialogue.MAX_TITLE_CHARS)} to your library. Say yes.", cut.text)
    }

    @Test fun `yes does it and says so, anything else drops it`() {
        val c = VoiceCommand.AddToLibrary("f1", "Mother of Learning")
        assertEquals(VoiceTurn.Do(c, "Added Mother of Learning to your library."), VoiceDialogue.confirm("yes", c))
        assertEquals(VoiceTurn.Say(VoiceDialogue.CANCELLED), VoiceDialogue.confirm("no", c))
        assertEquals("I could not add Mother of Learning to your library.", VoiceDialogue.failed(c))
    }

    @Test fun `the failure line caps a long title like the confirm and done lines`() {
        val c = VoiceCommand.AddToLibrary("f1", "x".repeat(200))
        assertEquals("I could not add ${"x".repeat(VoiceDialogue.MAX_TITLE_CHARS)} to your library.", VoiceDialogue.failed(c))
    }

    @Test fun `an add is a success only when the row is in the library afterwards`() = runBlocking {
        val calls = mutableListOf<String>()
        assertTrue(addToLibraryChecked("f1", { calls += "add:$it" }, { calls += "check:$it"; true }))
        assertEquals(listOf("add:f1", "check:f1"), calls)
        assertEquals(false, addToLibraryChecked("f1", { }, { false }))
    }

    @Test fun `an add that throws is not swallowed and the row is not checked`() = runBlocking {
        var checked = false
        val thrown = try { addToLibraryChecked("f1", { throw IllegalStateException("db") }, { checked = true; true }); null } catch (e: IllegalStateException) { e }
        assertTrue(thrown != null)
        assertEquals(false, checked)
    }

    private class Hands(val facts: VoicePlayerFacts, val performOk: Boolean = true) : VoiceHands {
        val log = mutableListOf<String>()
        override suspend fun facts() = facts
        override suspend fun perform(command: VoiceCommand): Boolean { log += "do:$command"; return performOk }
        override suspend fun pauseNarration(): Boolean { log += "pauseNarr"; return true }
        override suspend fun resumeNarration() { log += "resumeNarr" }
        override suspend fun speak(text: String) { log += "say:$text" }
    }

    private class Ears(vararg val heard: String?) : VoiceEars {
        private var i = 0
        override suspend fun listenOnce(): String? = heard.getOrNull(i++)
    }

    @Test fun `the loop repeats it back, adds on yes, says so and resumes the book`() = runBlocking {
        val h = Hands(playing)
        VoiceLoop(Ears("add this to my library", "yes"), h).runOnce()
        assertEquals(
            listOf(
                "pauseNarr",
                "say:Add Mother of Learning to your library. Say yes.",
                "do:AddToLibrary(fictionId=f1, title=Mother of Learning)",
                "say:Added Mother of Learning to your library.",
                "resumeNarr",
            ),
            h.log,
        )
    }

    @Test fun `a no adds nothing`() = runBlocking {
        val h = Hands(playing)
        VoiceLoop(Ears("add this to my library", "no"), h).runOnce()
        assertTrue(h.log.none { it.startsWith("do:") })
        assertEquals("resumeNarr", h.log.last())
    }

    @Test fun `an add that fails says so and the book still resumes`() = runBlocking {
        val h = Hands(playing, performOk = false)
        VoiceLoop(Ears("add this to my library", "yes"), h).runOnce()
        assertEquals(listOf("say:I could not add Mother of Learning to your library.", "resumeNarr"), h.log.takeLast(2))
    }

    @Test fun `with nothing playing the loop says so and adds nothing`() = runBlocking {
        val h = Hands(VoicePlayerFacts())
        VoiceLoop(Ears("add this to my library"), h).runOnce()
        assertEquals(listOf("pauseNarr", "say:Nothing is playing to add.", "resumeNarr"), h.log)
    }
}
