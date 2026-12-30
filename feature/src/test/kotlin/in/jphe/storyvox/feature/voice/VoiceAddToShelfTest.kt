package `in`.jphe.storyvox.feature.voice

import `in`.jphe.storyvox.data.db.entity.Shelf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1909 (voice-first, shelves): "add this to my wishlist" puts the playing book on that shelf, with a repeat-back and a yes. */
class VoiceAddToShelfTest {
    private val playing = VoicePlayerFacts("Mother of Learning", "Ch 1", true, 1f, fictionId = "f1")
    private val onWishlist = VoiceCommand.AddToShelf("f1", "Mother of Learning", Shelf.Wishlist)

    @Test fun `add to shelf phrases are the AddThisToShelf command for the named shelf`() {
        val cases = mapOf(
            "add this to my wishlist" to Shelf.Wishlist,
            "add this to wishlist" to Shelf.Wishlist,
            "put this on my wishlist" to Shelf.Wishlist,
            "save this to my wishlist" to Shelf.Wishlist,
            "please add this book to my wishlist" to Shelf.Wishlist,
            "add this to my reading shelf" to Shelf.Reading,
            "put this on the read shelf" to Shelf.Read,
            "mark this as read" to Shelf.Read,
        )
        for ((p, shelf) in cases) assertEquals("heard $p", VoiceCommand.AddThisToShelf(shelf), VoiceCommandParser.parse(p))
    }

    @Test fun `neighbouring phrases are unchanged`() {
        assertEquals(VoiceCommand.AddThis, VoiceCommandParser.parse("add this to my library"))
        assertEquals(VoiceCommand.Play, VoiceCommandParser.parse("play"))
        assertNull(VoiceCommandParser.parse("add"))
        assertNull(VoiceCommandParser.parse("add this"))
        assertNull(VoiceCommandParser.parse("add this to my shelf"))
        assertNull(VoiceCommandParser.parse("add milk to my wishlist"))
        assertNull(VoiceCommandParser.parse("mark this"))
    }

    @Test fun `with a book playing the answer is a repeat-back that names it and the shelf`() {
        assertEquals(
            VoiceTurn.Confirm("Put Mother of Learning on your Wishlist shelf. Say yes.", onWishlist),
            VoiceDialogue.hear("add this to my wishlist", playing),
        )
    }

    @Test fun `with nothing playing there is nothing to add`() {
        assertEquals(VoiceTurn.Say("Nothing is playing to add."), VoiceDialogue.hear("add this to my wishlist", VoicePlayerFacts()))
        assertEquals(VoiceTurn.Say("Nothing is playing to add."), VoiceDialogue.hear("add this to my wishlist", VoicePlayerFacts("Orphan title", null, false, 1f, fictionId = " ")))
    }

    @Test fun `a book with no known title is called this book and a long title is cut`() {
        val noTitle = VoiceDialogue.hear("add this to my wishlist", VoicePlayerFacts(null, null, true, 1f, fictionId = "f1")) as VoiceTurn.Confirm
        assertEquals("Put this book on your Wishlist shelf. Say yes.", noTitle.text)
        val long = "x".repeat(200)
        val cut = VoiceDialogue.hear("add this to my wishlist", VoicePlayerFacts(long, null, true, 1f, fictionId = "f1")) as VoiceTurn.Confirm
        assertEquals("Put ${"x".repeat(VoiceDialogue.MAX_TITLE_CHARS)} on your Wishlist shelf. Say yes.", cut.text)
    }

    @Test fun `yes does it and says so, anything else drops it`() {
        assertEquals(VoiceTurn.Do(onWishlist, "Put Mother of Learning on your Wishlist shelf."), VoiceDialogue.confirm("yes", onWishlist))
        assertEquals(VoiceTurn.Say(VoiceDialogue.CANCELLED), VoiceDialogue.confirm("no", onWishlist))
        assertEquals("I could not put Mother of Learning on your Wishlist shelf.", VoiceDialogue.failed(onWishlist))
    }

    @Test fun `the failure and done lines cap a long title like the confirm line`() {
        val c = VoiceCommand.AddToShelf("f1", "x".repeat(200), Shelf.Read)
        assertEquals("I could not put ${"x".repeat(VoiceDialogue.MAX_TITLE_CHARS)} on your Read shelf.", VoiceDialogue.failed(c))
        assertEquals(VoiceTurn.Do(c, "Put ${"x".repeat(VoiceDialogue.MAX_TITLE_CHARS)} on your Read shelf."), VoiceDialogue.confirm("yes", c))
    }

    @Test fun `a book in the library is shelved and a success only when the row is there afterwards`() = runBlocking {
        val calls = mutableListOf<String>()
        assertTrue(addToShelfChecked("f1", Shelf.Wishlist, { calls += "lib:$it"; true }, { id, s -> calls += "add:$id:$s" }, { id, s -> calls += "check:$id:$s"; true }))
        assertEquals(listOf("lib:f1", "add:f1:Wishlist", "check:f1:Wishlist"), calls)
        assertEquals(false, addToShelfChecked("f1", Shelf.Wishlist, { true }, { _, _ -> }, { _, _ -> false }))
    }

    @Test fun `a book that is not in the library is not shelved, for its shelf row would never show`() = runBlocking {
        var added = false
        assertEquals(false, addToShelfChecked("f1", Shelf.Read, { false }, { _, _ -> added = true }, { _, _ -> true }))
        assertEquals(false, added)
    }

    @Test fun `a shelf add that throws is not swallowed and the row is not checked`() = runBlocking {
        var checked = false
        val thrown = try { addToShelfChecked("f1", Shelf.Read, { true }, { _, _ -> throw IllegalStateException("db") }, { _, _ -> checked = true; true }); null } catch (e: IllegalStateException) { e }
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

    @Test fun `the loop repeats it back, shelves on yes, says so and resumes the book`() = runBlocking {
        val h = Hands(playing)
        VoiceLoop(Ears("add this to my wishlist", "yes"), h).runOnce()
        assertEquals(
            listOf(
                "pauseNarr",
                "say:Put Mother of Learning on your Wishlist shelf. Say yes.",
                "do:AddToShelf(fictionId=f1, title=Mother of Learning, shelf=Wishlist)",
                "say:Put Mother of Learning on your Wishlist shelf.",
                "resumeNarr",
            ),
            h.log,
        )
    }

    @Test fun `a no shelves nothing`() = runBlocking {
        val h = Hands(playing)
        VoiceLoop(Ears("add this to my wishlist", "no"), h).runOnce()
        assertTrue(h.log.none { it.startsWith("do:") })
        assertEquals("resumeNarr", h.log.last())
    }

    @Test fun `a shelf add that fails says so and the book still resumes`() = runBlocking {
        val h = Hands(playing, performOk = false)
        VoiceLoop(Ears("add this to my wishlist", "yes"), h).runOnce()
        assertEquals(listOf("say:I could not put Mother of Learning on your Wishlist shelf.", "resumeNarr"), h.log.takeLast(2))
    }

    @Test fun `with nothing playing the loop says so and shelves nothing`() = runBlocking {
        val h = Hands(VoicePlayerFacts())
        VoiceLoop(Ears("add this to my wishlist"), h).runOnce()
        assertEquals(listOf("pauseNarr", "say:Nothing is playing to add.", "resumeNarr"), h.log)
    }

    @Test fun `silence, a no or an unrelated word never reaches the hands`() = runBlocking {
        for (answer in listOf(null, "", "maybe", "no", "nope", "not now")) {
            val h = Hands(playing)
            VoiceLoop(Ears("add this to my wishlist", answer), h).runOnce()
            assertTrue("answer $answer", h.log.none { it.startsWith("do:") })
            assertTrue("answer $answer", h.log.contains("say:${VoiceDialogue.CANCELLED}"))
            assertEquals("answer $answer", "resumeNarr", h.log.last())
        }
    }

    @Test fun `an empty or all-space title is called this book`() {
        for (title in listOf("", "   ")) {
            val t = VoiceDialogue.hear("add this to my wishlist", VoicePlayerFacts(title, null, true, 1f, fictionId = "f1")) as VoiceTurn.Confirm
            assertEquals("title [$title]", "Put this book on your Wishlist shelf. Say yes.", t.text)
            assertEquals("title [$title]", VoiceCommand.AddToShelf("f1", "this book", Shelf.Wishlist), t.command)
        }
    }

    @Test fun `wish list as two words is the wishlist shelf`() {
        for (p in listOf("add this to my wish list", "put this on my wish list", "save this to my wish list", "add this to my wish list shelf")) {
            assertEquals("heard $p", VoiceCommand.AddThisToShelf(Shelf.Wishlist), VoiceCommandParser.parse(p))
        }
    }

    @Test fun `a shelf with no this or it is not a command, by design: a bare shelf word could be anything`() {
        for (p in listOf("add to wishlist", "add the book to my wishlist", "add wishlist", "put on my wishlist", "add to read")) {
            assertNull("heard $p", VoiceCommandParser.parse(p))
        }
    }
}
