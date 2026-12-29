package `in`.jphe.storyvox.feature.voice

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1909 (voice-first, library): "what's in my library" is a spoken answer, read-only, no yes needed. */
class VoiceReadLibraryTest {
    private fun books(vararg t: String) = t.mapIndexed { i, title -> VoiceBook("f$i", title) }

    @Test fun `library question phrases are the ReadLibrary command, not a title query`() {
        for (p in listOf("what's in my library", "what is in my library", "whats in the library", "read my library", "list my library", "what books do I have", "which books do I have", "please read my library")) {
            assertEquals("heard $p", VoiceCommand.ReadLibrary, VoiceCommandParser.parse(p))
            assertNull("heard $p", VoiceCommandParser.titleQuery(p))
        }
    }

    @Test fun `neighbouring phrases are unchanged`() {
        assertEquals(VoiceCommand.ReadLastNote, VoiceCommandParser.parse("read my last note"))
        assertNull(VoiceCommandParser.parse("what is in"))
        assertEquals("worm", VoiceCommandParser.titleQuery("read worm"))
    }

    @Test fun `an empty library says so`() {
        assertEquals(VoiceTurn.Say("Your library is empty."), VoiceDialogue.libraryTurn(emptyList()))
    }

    @Test fun `a few books are all named`() {
        assertEquals(VoiceTurn.Say("You have 1 book: Worm."), VoiceDialogue.libraryTurn(books("Worm")))
        assertEquals(VoiceTurn.Say("You have 2 books: Worm and Mother of Learning."), VoiceDialogue.libraryTurn(books("Worm", "Mother of Learning")))
        assertEquals(VoiceTurn.Say("You have 3 books: A, B and C."), VoiceDialogue.libraryTurn(books("A", "B", "C")))
    }

    @Test fun `more than three name the first three and count the rest`() {
        assertEquals(VoiceTurn.Say("You have 5 books: A, B, C and 2 more."), VoiceDialogue.libraryTurn(books("A", "B", "C", "D", "E")))
        assertEquals(VoiceTurn.Say("You have 4 books: A, B, C and 1 more."), VoiceDialogue.libraryTurn(books("A", "B", "C", "D")))
    }

    @Test fun `a long title is cut`() {
        val t = VoiceDialogue.libraryTurn(books("x".repeat(200))) as VoiceTurn.Say
        assertEquals("You have 1 book: ${"x".repeat(VoiceDialogue.MAX_TITLE_CHARS)}.", t.text)
    }

    @Test fun `a blank title is called an untitled book, not spoken as an empty name`() {
        assertEquals(VoiceTurn.Say("You have 2 books: an untitled book and Worm."), VoiceDialogue.libraryTurn(books("", "Worm")))
        assertEquals(VoiceTurn.Say("You have 1 book: an untitled book."), VoiceDialogue.libraryTurn(books("   ")))
        assertEquals(VoiceTurn.Say("You have 4 books: A, an untitled book, C and 1 more."), VoiceDialogue.libraryTurn(books("A", "\t", "C", "D")))
    }

    private class Hands(val library: List<VoiceBook> = emptyList(), val throwOnLibrary: Boolean = false) : VoiceHands {
        val log = mutableListOf<String>()
        override suspend fun facts() = VoicePlayerFacts("Book", "Ch 1", true)
        override suspend fun perform(command: VoiceCommand): Boolean { log += "do:$command"; return true }
        override suspend fun pauseNarration(): Boolean { log += "pauseNarr"; return true }
        override suspend fun resumeNarration() { log += "resumeNarr" }
        override suspend fun speak(text: String) { log += "say:$text" }
        override suspend fun libraryBooks(): List<VoiceBook> {
            log += "library"
            if (throwOnLibrary) throw IllegalStateException("db")
            return library
        }
    }

    private class Ears(vararg val heard: String?) : VoiceEars {
        private var i = 0
        override suspend fun listenOnce(): String? = heard.getOrNull(i++)
    }

    @Test fun `the loop answers from the library with no yes and resumes the book`() = runBlocking {
        val h = Hands(books("A", "B", "C", "D", "E"))
        VoiceLoop(Ears("what's in my library"), h).runOnce()
        assertEquals(listOf("pauseNarr", "library", "say:You have 5 books: A, B, C and 2 more.", "resumeNarr"), h.log)
    }

    @Test fun `a library that cannot be read says it failed, is reported, and the book resumes`() = runBlocking {
        val h = Hands(throwOnLibrary = true)
        val errors = mutableListOf<Throwable>()
        VoiceLoop(Ears("what's in my library"), h, onActError = { errors += it }).runOnce()
        assertEquals(1, errors.size)
        assertEquals(listOf("pauseNarr", "library", "say:${VoiceDialogue.FAILED}", "resumeNarr"), h.log)
    }

    @Test fun `another command never reads the library`() = runBlocking {
        val h = Hands(books("A"))
        VoiceLoop(Ears("next chapter", "yes"), h).runOnce()
        assertTrue(h.log.none { it == "library" })
    }
}
