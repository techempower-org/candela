package `in`.jphe.storyvox.feature.voice

import `in`.jphe.storyvox.data.db.entity.Shelf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1909 (voice-first, shelves): "take this off my wishlist" takes the playing book off that shelf, with a repeat-back, a yes and a read-back. */
class VoiceRemoveFromShelfTest {
    private val playing = VoicePlayerFacts("Mother of Learning", "Ch 1", true, 1f, fictionId = "f1")
    private val offWishlist = VoiceCommand.RemoveFromShelf("f1", "Mother of Learning", Shelf.Wishlist)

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

    @Test fun `with a book playing the answer is a repeat-back that names it and the shelf`() {
        assertEquals(
            VoiceTurn.Confirm("Take Mother of Learning off your Wishlist shelf. Say yes.", offWishlist),
            VoiceDialogue.hear("take this off my wishlist", playing),
        )
    }

    @Test fun `with nothing playing there is nothing to remove`() {
        assertEquals(VoiceTurn.Say("Nothing is playing to remove."), VoiceDialogue.hear("take this off my wishlist", VoicePlayerFacts()))
        assertEquals(VoiceTurn.Say("Nothing is playing to remove."), VoiceDialogue.hear("take this off my wishlist", VoicePlayerFacts("Orphan title", null, false, 1f, fictionId = " ")))
    }

    @Test fun `a book with no known title is called this book and a long title is cut`() {
        for (title in listOf(null, "", "   ")) {
            val t = VoiceDialogue.hear("take this off my wishlist", VoicePlayerFacts(title, null, true, 1f, fictionId = "f1")) as VoiceTurn.Confirm
            assertEquals("title [$title]", "Take this book off your Wishlist shelf. Say yes.", t.text)
        }
        val long = "x".repeat(200)
        val cut = VoiceDialogue.hear("take this off my wishlist", VoicePlayerFacts(long, null, true, 1f, fictionId = "f1")) as VoiceTurn.Confirm
        assertEquals("Take ${"x".repeat(VoiceDialogue.MAX_TITLE_CHARS)} off your Wishlist shelf. Say yes.", cut.text)
    }

    @Test fun `yes does it and says so, anything else drops it`() {
        assertEquals(VoiceTurn.Do(offWishlist, "Took Mother of Learning off your Wishlist shelf."), VoiceDialogue.confirm("yes", offWishlist))
        assertEquals(VoiceTurn.Say(VoiceDialogue.CANCELLED), VoiceDialogue.confirm("no", offWishlist))
        assertEquals("I could not take Mother of Learning off your Wishlist shelf.", VoiceDialogue.failed(offWishlist))
    }

    @Test fun `the failure and done lines cap a long title like the confirm line`() {
        val c = VoiceCommand.RemoveFromShelf("f1", "x".repeat(200), Shelf.Read)
        assertEquals("I could not take ${"x".repeat(VoiceDialogue.MAX_TITLE_CHARS)} off your Read shelf.", VoiceDialogue.failed(c))
        assertEquals(VoiceTurn.Do(c, "Took ${"x".repeat(VoiceDialogue.MAX_TITLE_CHARS)} off your Read shelf."), VoiceDialogue.confirm("yes", c))
    }

    @Test fun `a book on the shelf is taken off and a success only when the row is gone afterwards`() = runBlocking {
        val calls = mutableListOf<String>()
        var there = true
        assertTrue(removeFromShelfChecked("f1", Shelf.Wishlist, { id, s -> calls += "check:$id:$s"; there }, { id, s -> calls += "remove:$id:$s"; there = false }))
        assertEquals(listOf("check:f1:Wishlist", "remove:f1:Wishlist", "check:f1:Wishlist"), calls)
        assertEquals(false, removeFromShelfChecked("f1", Shelf.Wishlist, { _, _ -> true }, { _, _ -> }))
    }

    @Test fun `a book that is not on the shelf is not removed and not reported as removed`() = runBlocking {
        var removed = false
        assertEquals(false, removeFromShelfChecked("f1", Shelf.Read, { _, _ -> false }, { _, _ -> removed = true }))
        assertEquals(false, removed)
    }

    @Test fun `a remove that throws is not swallowed and the row is not read back`() = runBlocking {
        var reads = 0
        val thrown = try { removeFromShelfChecked("f1", Shelf.Read, { _, _ -> reads++; true }, { _, _ -> throw IllegalStateException("db") }); null } catch (e: IllegalStateException) { e }
        assertTrue(thrown != null)
        assertEquals(1, reads)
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

    @Test fun `the loop repeats it back, takes it off on yes, says so and resumes the book`() = runBlocking {
        val h = Hands(playing)
        VoiceLoop(Ears("take this off my wishlist", "yes"), h).runOnce()
        assertEquals(
            listOf(
                "pauseNarr",
                "say:Take Mother of Learning off your Wishlist shelf. Say yes.",
                "do:RemoveFromShelf(fictionId=f1, title=Mother of Learning, shelf=Wishlist)",
                "say:Took Mother of Learning off your Wishlist shelf.",
                "resumeNarr",
            ),
            h.log,
        )
    }

    @Test fun `silence, a no or an unrelated word never reaches the hands`() = runBlocking {
        for (answer in listOf(null, "", "maybe", "no", "nope", "not now")) {
            val h = Hands(playing)
            VoiceLoop(Ears("take this off my wishlist", answer), h).runOnce()
            assertTrue("answer $answer", h.log.none { it.startsWith("do:") })
            assertTrue("answer $answer", h.log.contains("say:${VoiceDialogue.CANCELLED}"))
            assertEquals("answer $answer", "resumeNarr", h.log.last())
        }
    }

    @Test fun `a remove that fails says so and the book still resumes`() = runBlocking {
        val h = Hands(playing, performOk = false)
        VoiceLoop(Ears("take this off my wishlist", "yes"), h).runOnce()
        assertEquals(listOf("say:I could not take Mother of Learning off your Wishlist shelf.", "resumeNarr"), h.log.takeLast(2))
    }

    @Test fun `with nothing playing the loop says so and removes nothing`() = runBlocking {
        val h = Hands(VoicePlayerFacts())
        VoiceLoop(Ears("take this off my wishlist"), h).runOnce()
        assertEquals(listOf("pauseNarr", "say:Nothing is playing to remove.", "resumeNarr"), h.log)
    }
}
