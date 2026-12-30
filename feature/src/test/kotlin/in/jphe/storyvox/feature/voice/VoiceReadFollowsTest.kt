package `in`.jphe.storyvox.feature.voice

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1909 (voice-first, follows): "what am I following" is a spoken answer, read-only, no yes needed, and never the library. */
class VoiceReadFollowsTest {
    private fun books(vararg titles: String) = titles.mapIndexed { i, t -> VoiceBook("f$i", t) }

    @Test fun `follow question phrases are the ReadFollows command, not a title query`() {
        for (p in listOf("what am I following", "what do I follow", "which books do I follow", "which fictions do I follow", "list my follows", "read my follows", "what's in my follows", "whats in my follows", "please list the follows")) {
            assertEquals("heard $p", VoiceCommand.ReadFollows, VoiceCommandParser.parse(p))
            assertNull("heard $p", VoiceCommandParser.titleQuery(p))
        }
    }

    @Test fun `neighbouring phrases are unchanged`() {
        assertEquals(VoiceCommand.ReadLibrary, VoiceCommandParser.parse("what books do I have"))
        assertEquals(VoiceCommand.ReadSources, VoiceCommandParser.parse("what sources are on"))
        for (p in listOf("what am I", "what do I", "follows", "list", "follow")) assertNull("heard $p", VoiceCommandParser.parse(p))
        assertEquals("worm", VoiceCommandParser.titleQuery("read worm"))
    }

    @Test fun `no follows says so`() {
        assertEquals(VoiceTurn.Say("You are not following anything."), VoiceDialogue.followsTurn(emptyList()))
    }

    @Test fun `a few follows are all named`() {
        assertEquals(VoiceTurn.Say("You follow 1 book: A."), VoiceDialogue.followsTurn(books("A")))
        assertEquals(VoiceTurn.Say("You follow 2 books: A and B."), VoiceDialogue.followsTurn(books("A", "B")))
        assertEquals(VoiceTurn.Say("You follow 3 books: A, B and C."), VoiceDialogue.followsTurn(books("A", "B", "C")))
    }

    @Test fun `more than three name the first three and count the rest`() {
        assertEquals(VoiceTurn.Say("You follow 4 books: A, B, C and 1 more."), VoiceDialogue.followsTurn(books("A", "B", "C", "D")))
        assertEquals(VoiceTurn.Say("You follow 5 books: A, B, C and 2 more."), VoiceDialogue.followsTurn(books("A", "B", "C", "D", "E")))
    }

    @Test fun `a long name is cut after trimming and a blank one is called an untitled book`() {
        val cut = "x".repeat(VoiceDialogue.MAX_TITLE_CHARS)
        assertEquals(VoiceTurn.Say("You follow 1 book: $cut."), VoiceDialogue.followsTurn(books("x".repeat(200))))
        assertEquals(VoiceTurn.Say("You follow 1 book: $cut."), VoiceDialogue.followsTurn(books("     " + "x".repeat(200))))
        assertEquals(VoiceTurn.Say("You follow 2 books: an untitled book and B."), VoiceDialogue.followsTurn(books("  ", "B")))
    }

    private class Hands(val followed: List<VoiceBook> = emptyList(), val library: List<VoiceBook> = emptyList(), val throwOnFollows: Boolean = false) : VoiceHands {
        val log = mutableListOf<String>()
        override suspend fun facts() = VoicePlayerFacts("Book", "Ch 1", true)
        override suspend fun perform(command: VoiceCommand): Boolean { log += "do:$command"; return true }
        override suspend fun pauseNarration(): Boolean { log += "pauseNarr"; return true }
        override suspend fun resumeNarration() { log += "resumeNarr" }
        override suspend fun speak(text: String) { log += "say:$text" }
        override suspend fun libraryBooks(): List<VoiceBook> { log += "library"; return library }
        override suspend fun followedBooks(): List<VoiceBook> {
            log += "followed"
            if (throwOnFollows) throw IllegalStateException("db")
            return followed
        }
    }

    private class Ears(vararg val heard: String?) : VoiceEars {
        private var i = 0
        override suspend fun listenOnce(): String? = heard.getOrNull(i++)
    }

    @Test fun `the loop answers from the follows with no yes and resumes the book`() = runBlocking {
        val h = Hands(followed = books("A", "B", "C", "D", "E"), library = books("Z"))
        VoiceLoop(Ears("what am I following"), h).runOnce()
        assertEquals(listOf("pauseNarr", "followed", "say:You follow 5 books: A, B, C and 2 more.", "resumeNarr"), h.log)
    }

    @Test fun `follows that cannot be read say it failed, are reported, and the book resumes`() = runBlocking {
        val h = Hands(throwOnFollows = true)
        val errors = mutableListOf<Throwable>()
        VoiceLoop(Ears("what am I following"), h, onActError = { errors += it }).runOnce()
        assertEquals(1, errors.size)
        assertEquals(listOf("pauseNarr", "followed", "say:${VoiceDialogue.FAILED}", "resumeNarr"), h.log)
    }

    @Test fun `another command never reads the follows`() = runBlocking {
        val h = Hands(followed = books("A"))
        VoiceLoop(Ears("next chapter", "yes"), h).runOnce()
        assertTrue(h.log.none { it == "followed" })
    }

    @Test fun `the library question reads the library only, never the follows`() = runBlocking {
        val h = Hands(followed = books("F"), library = books("L"))
        VoiceLoop(Ears("what books do I have"), h).runOnce()
        assertEquals(listOf("pauseNarr", "library", "say:You have 1 book: L.", "resumeNarr"), h.log)
    }
}
