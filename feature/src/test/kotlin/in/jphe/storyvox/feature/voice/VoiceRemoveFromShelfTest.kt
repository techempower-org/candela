package `in`.jphe.storyvox.feature.voice

import `in`.jphe.storyvox.data.db.entity.Shelf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #1909 (voice-first, shelves; CLAUDE.md: voice never deletes): "take this off my wishlist" is answered, never performed. Taking a book
 * off a shelf is done on the screen, so the loop opens that shelf in the Library, says so, and writes nothing.
 */
class VoiceRemoveFromShelfTest {
    private val playing = VoicePlayerFacts("Mother of Learning", "Ch 1", true, 1f, fictionId = "f1")

    @Test fun `remove from shelf phrases are the RemoveThisFromShelf command for the named shelf`() {
        val cases = mapOf(
            "remove this from my wishlist" to Shelf.Wishlist,
            "take this off my wishlist" to Shelf.Wishlist,
            "delete this from my wish list" to Shelf.Wishlist,
            "please remove this book from my wishlist" to Shelf.Wishlist,
            "remove this from the reading shelf" to Shelf.Reading,
            "take it off the read shelf" to Shelf.Read,
        )
        for ((p, shelf) in cases) assertEquals("heard $p", VoiceCommand.RemoveThisFromShelf(shelf), VoiceCommandParser.parse(p))
    }

    @Test fun `neighbouring phrases are unchanged and a shelf must be named with this or it`() {
        assertEquals(VoiceCommand.Play, VoiceCommandParser.parse("play"))
        assertEquals(VoiceCommand.AddThis, VoiceCommandParser.parse("add this to my library"))
        for (p in listOf("remove this", "take this", "remove this from my shelf", "remove milk from my wishlist", "remove from my wishlist", "take off my wishlist", "remove the book from my wishlist")) {
            assertNull("heard $p", VoiceCommandParser.parse(p))
        }
    }

    @Test fun `the answer is that it is done on the screen, never a repeat-back or a yes`() {
        for (facts in listOf(playing, VoicePlayerFacts())) {
            val t = VoiceDialogue.hear("take this off my wishlist", facts)
            assertEquals(VoiceTurn.Say("Taking a book off a shelf is done on the screen: open your Wishlist shelf in the Library."), t)
        }
        assertEquals("Taking a book off a shelf is done on the screen. Here is your Read shelf.", VoiceDialogue.removeOnScreen(Shelf.Read, opened = true))
    }

    @Test fun `the loop opens the named shelf, says so, never performs and resumes the book`() = runBlocking {
        for ((p, shelf) in listOf("take this off my wishlist" to Shelf.Wishlist, "remove it from the reading shelf" to Shelf.Reading, "delete this from my read shelf" to Shelf.Read)) {
            val h = Hands(playing)
            VoiceLoop(Ears(p, "yes"), h).runOnce()
            assertEquals(p, listOf("pauseNarr", "open:$shelf", "say:Taking a book off a shelf is done on the screen. Here is your ${shelf.displayName} shelf.", "resumeNarr"), h.log)
            assertTrue("no write for $p", h.log.none { it.startsWith("do:") })
        }
    }

    @Test fun `with nothing playing the shelf still opens and nothing is written`() = runBlocking {
        val h = Hands(VoicePlayerFacts())
        VoiceLoop(Ears("take this off my wishlist"), h).runOnce()
        assertEquals(listOf("pauseNarr", "open:Wishlist", "say:Taking a book off a shelf is done on the screen. Here is your Wishlist shelf.", "resumeNarr"), h.log)
        assertTrue(h.log.none { it.startsWith("do:") })
    }

    @Test fun `a shelf that cannot be opened is reported, says where to go, and writes nothing`() = runBlocking {
        val errors = mutableListOf<Throwable>()
        val h = Hands(playing, openThrows = true)
        VoiceLoop(Ears("take this off my wishlist"), h, onActError = { errors += it }).runOnce()
        assertEquals(listOf("pauseNarr", "open:Wishlist", "say:Taking a book off a shelf is done on the screen: open your Wishlist shelf in the Library.", "resumeNarr"), h.log)
        assertEquals(1, errors.size)
        val quiet = Hands(playing, opens = false)
        VoiceLoop(Ears("take this off my wishlist"), quiet).runOnce()
        assertTrue(quiet.log.contains("say:Taking a book off a shelf is done on the screen: open your Wishlist shelf in the Library."))
        assertTrue(quiet.log.none { it.startsWith("do:") })
    }

    @Test fun `the command is never confirmed or performed`() {
        val c = VoiceCommand.RemoveThisFromShelf(Shelf.Wishlist)
        val thrown = try { VoiceDialogue.repeatBack(c); null } catch (e: IllegalStateException) { e }
        assertTrue(thrown != null)
        assertEquals("", VoiceDialogue.done(c))
    }

    private class Hands(val facts: VoicePlayerFacts, val opens: Boolean = true, val openThrows: Boolean = false) : VoiceHands {
        val log = mutableListOf<String>()
        override suspend fun openShelf(shelf: Shelf): Boolean { log += "open:$shelf"; if (openThrows) throw IllegalStateException("no launcher"); return opens }
        override suspend fun facts() = facts
        override suspend fun perform(command: VoiceCommand): Boolean { log += "do:$command"; return true }
        override suspend fun pauseNarration(): Boolean { log += "pauseNarr"; return true }
        override suspend fun resumeNarration() { log += "resumeNarr" }
        override suspend fun speak(text: String) { log += "say:$text" }
    }

    private class Ears(vararg val heard: String?) : VoiceEars {
        private var i = 0
        override suspend fun listenOnce(): String? = heard.getOrNull(i++)
    }
}
