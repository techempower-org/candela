package `in`.jphe.storyvox.feature.voice

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1909 (voice-first, shelves): "what shelves do I have" is a spoken answer with the count on each, read-only, no yes needed. */
class VoiceReadShelvesTest {
    @Test fun `shelf question phrases are the ReadShelves command, not a title query`() {
        for (p in listOf("what shelves do I have", "which shelves do I have", "what shelves are there", "list my shelves", "read my shelves", "please list the shelves", "what's on my shelves", "whats on my shelves", "what is on my shelves")) {
            assertEquals("heard $p", VoiceCommand.ReadShelves, VoiceCommandParser.parse(p))
            assertNull("heard $p", VoiceCommandParser.titleQuery(p))
        }
    }

    @Test fun `neighbouring phrases are unchanged`() {
        assertEquals(VoiceCommand.ReadSources, VoiceCommandParser.parse("what sources are on"))
        assertEquals(VoiceCommand.ReadLibrary, VoiceCommandParser.parse("what's in my library"))
        assertNull(VoiceCommandParser.parse("what shelves"))
        assertNull(VoiceCommandParser.parse("shelves"))
        assertNull(VoiceCommandParser.parse("list"))
        assertEquals("worm", VoiceCommandParser.titleQuery("read worm"))
    }

    @Test fun `no shelves says so`() {
        assertEquals(VoiceTurn.Say("You have no shelves."), VoiceDialogue.shelvesTurn(emptyList()))
    }

    @Test fun `each shelf is named with how many books are on it`() {
        assertEquals(
            VoiceTurn.Say("Your shelves: Reading, 2 books; Read, no books; Wishlist, 1 book."),
            VoiceDialogue.shelvesTurn(listOf(VoiceShelf("Reading", 2), VoiceShelf("Read", 0), VoiceShelf("Wishlist", 1))),
        )
        assertEquals(VoiceTurn.Say("Your shelves: Reading, 1 book."), VoiceDialogue.shelvesTurn(listOf(VoiceShelf("Reading", 1))))
    }

    @Test fun `more than four shelves name the first four and count the rest`() {
        val six = listOf("A", "B", "C", "D", "E", "F").map { VoiceShelf(it, 1) }
        assertEquals(VoiceTurn.Say("Your shelves: A, 1 book; B, 1 book; C, 1 book; D, 1 book and 2 more."), VoiceDialogue.shelvesTurn(six))
    }

    @Test fun `a long name is cut and a blank one is called an unnamed shelf`() {
        val t = VoiceDialogue.shelvesTurn(listOf(VoiceShelf("x".repeat(200), 3))) as VoiceTurn.Say
        assertEquals("Your shelves: ${"x".repeat(VoiceDialogue.MAX_TITLE_CHARS)}, 3 books.", t.text)
        assertEquals(VoiceTurn.Say("Your shelves: an unnamed shelf, 1 book; Read, no books."), VoiceDialogue.shelvesTurn(listOf(VoiceShelf("  ", 1), VoiceShelf("Read", 0))))
    }

    @Test fun `a long name with spaces around it is trimmed before it is cut`() {
        val t = VoiceDialogue.shelvesTurn(listOf(VoiceShelf("     " + "x".repeat(200), 3))) as VoiceTurn.Say
        assertEquals("Your shelves: ${"x".repeat(VoiceDialogue.MAX_TITLE_CHARS)}, 3 books.", t.text)
    }

    @Test fun `exactly four shelves are all named and a fifth is counted`() {
        val four = listOf("A", "B", "C", "D").map { VoiceShelf(it, 1) }
        assertEquals(VoiceTurn.Say("Your shelves: A, 1 book; B, 1 book; C, 1 book; D, 1 book."), VoiceDialogue.shelvesTurn(four))
        assertEquals(VoiceTurn.Say("Your shelves: A, 1 book; B, 1 book; C, 1 book; D, 1 book and 1 more."), VoiceDialogue.shelvesTurn(four + VoiceShelf("E", 1)))
    }

    private class Hands(val shelves: List<VoiceShelf> = emptyList(), val throwOnShelves: Boolean = false) : VoiceHands {
        val log = mutableListOf<String>()
        override suspend fun facts() = VoicePlayerFacts("Book", "Ch 1", true)
        override suspend fun perform(command: VoiceCommand): Boolean { log += "do:$command"; return true }
        override suspend fun pauseNarration(): Boolean { log += "pauseNarr"; return true }
        override suspend fun resumeNarration() { log += "resumeNarr" }
        override suspend fun speak(text: String) { log += "say:$text" }
        override suspend fun shelves(): List<VoiceShelf> {
            log += "shelves"
            if (throwOnShelves) throw IllegalStateException("db")
            return shelves
        }
    }

    private class Ears(vararg val heard: String?) : VoiceEars {
        private var i = 0
        override suspend fun listenOnce(): String? = heard.getOrNull(i++)
    }

    @Test fun `the loop answers from the shelves with no yes and resumes the book`() = runBlocking {
        val h = Hands(listOf(VoiceShelf("Reading", 2), VoiceShelf("Read", 0), VoiceShelf("Wishlist", 1)))
        VoiceLoop(Ears("what shelves do I have"), h).runOnce()
        assertEquals(listOf("pauseNarr", "shelves", "say:Your shelves: Reading, 2 books; Read, no books; Wishlist, 1 book.", "resumeNarr"), h.log)
    }

    @Test fun `shelves that cannot be read say it failed, are reported, and the book resumes`() = runBlocking {
        val h = Hands(throwOnShelves = true)
        val errors = mutableListOf<Throwable>()
        VoiceLoop(Ears("what shelves do I have"), h, onActError = { errors += it }).runOnce()
        assertEquals(1, errors.size)
        assertEquals(listOf("pauseNarr", "shelves", "say:${VoiceDialogue.FAILED}", "resumeNarr"), h.log)
    }

    @Test fun `another command never reads the shelves`() = runBlocking {
        val h = Hands(listOf(VoiceShelf("Reading", 1)))
        VoiceLoop(Ears("next chapter", "yes"), h).runOnce()
        assertTrue(h.log.none { it == "shelves" })
    }
}
