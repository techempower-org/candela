package `in`.jphe.storyvox.feature.voice

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Voice-first slice 3 (Flow 5949d2d0): "play <title>" by voice, library only, the choice spoken back. */
class VoicePlayTitleTest {
    private val mol = VoiceBook("f1", "Mother of Learning")
    private val mist = VoiceBook("f2", "Mistborn: The Final Empire")
    private val mist2 = VoiceBook("f3", "Mistborn: The Well of Ascension")
    private val books = listOf(mol, mist, mist2, VoiceBook("f4", "Worm"))

    @Test fun `play followed by words is a title query, a known command is not`() {
        assertEquals("mother of learning", VoiceCommandParser.titleQuery("Please play Mother of Learning"))
        assertEquals("worm", VoiceCommandParser.titleQuery("read worm"))
        assertEquals("worm", VoiceCommandParser.titleQuery("listen to worm"))
        assertNull("bare play is the Play command", VoiceCommandParser.titleQuery("play"))
        assertNull("play briefing is the briefing command", VoiceCommandParser.titleQuery("play my briefing"))
        assertNull("not a play phrase", VoiceCommandParser.titleQuery("the weather is nice"))
        assertNull(VoiceCommandParser.titleQuery(null))
        assertNull(VoiceCommandParser.titleQuery(""))
    }

    @Test fun `one clear best match is chosen, exact beats prefix beats contains`() {
        assertEquals(TitleChoice.One(mol), VoiceTitles.choose("mother of learning", books))
        assertEquals(TitleChoice.One(mol), VoiceTitles.choose("learning", books))
        assertEquals(TitleChoice.One(mist), VoiceTitles.choose("mistborn the final", books))
        val ex = listOf(VoiceBook("a", "Worm Tales"), VoiceBook("b", "Worm"))
        assertEquals(TitleChoice.One(ex[1]), VoiceTitles.choose("worm", ex))
    }

    @Test fun `no match and several equal matches are told apart`() {
        assertEquals(TitleChoice.None, VoiceTitles.choose("dune", books))
        assertEquals(TitleChoice.None, VoiceTitles.choose("", books))
        assertEquals(TitleChoice.Many(listOf(mist, mist2)), VoiceTitles.choose("mistborn", books))
    }

    @Test fun `a match is repeated back and needs a yes`() {
        assertEquals(
            VoiceTurn.Confirm("Play Mother of Learning. Say yes.", VoiceCommand.PlayTitle("f1", "Mother of Learning")),
            VoiceDialogue.titleTurn("mother of learning", books),
        )
        assertEquals(
            VoiceTurn.Do(VoiceCommand.PlayTitle("f1", "Mother of Learning"), "Playing Mother of Learning."),
            VoiceDialogue.confirm("yes", VoiceCommand.PlayTitle("f1", "Mother of Learning")),
        )
    }

    @Test fun `no match says so, several matches are named, neither does anything`() {
        assertEquals(VoiceTurn.Say("I could not find dune in your library."), VoiceDialogue.titleTurn("dune", books))
        val t = VoiceDialogue.titleTurn("mistborn", books) as VoiceTurn.Say
        assertTrue(t.text, t.text.startsWith("I found 2 books: Mistborn: The Final Empire and Mistborn: The Well of Ascension."))
        assertTrue(t.text.endsWith("Say the full title."))
    }

    @Test fun `a long list names three and counts the rest`() {
        val many = (1..5).map { VoiceBook("x$it", "Saga $it") }
        val t = VoiceDialogue.titleTurn("saga", many) as VoiceTurn.Say
        assertTrue(t.text, t.text.startsWith("I found 5 books: Saga 1, Saga 2, Saga 3 and 2 more."))
    }

    private class Hands(val library: List<VoiceBook>) : VoiceHands {
        val log = mutableListOf<String>()
        override suspend fun facts() = VoicePlayerFacts("Book", "Ch 1", true)
        override suspend fun findBooks(query: String) = library.also { log += "find:$query" }
        override suspend fun perform(command: VoiceCommand): Boolean { log += "do:$command"; return true }
        override suspend fun pauseNarration(): Boolean { log += "pauseNarr"; return true }
        override suspend fun resumeNarration() { log += "resumeNarr" }
        override suspend fun speak(text: String) { log += "say:$text" }
    }
    private class Ears(vararg val heard: String?) : VoiceEars {
        private var i = 0
        override suspend fun listenOnce(): String? = heard.getOrNull(i++)
    }

    @Test fun `the loop looks the title up, repeats it, plays on yes and leaves the new book playing`() = runBlocking {
        val h = Hands(books)
        VoiceLoop(Ears("play mother of learning", "yes"), h).runOnce()
        assertEquals(
            listOf("pauseNarr", "find:mother of learning", "say:Play Mother of Learning. Say yes.",
                "do:PlayTitle(fictionId=f1, title=Mother of Learning)", "say:Playing Mother of Learning."),
            h.log,
        )
    }

    @Test fun `no yes means nothing is played and the old narration resumes`() = runBlocking {
        val h = Hands(books)
        VoiceLoop(Ears("play mother of learning", "no"), h).runOnce()
        assertTrue(h.log.none { it.startsWith("do:") })
        assertEquals("resumeNarr", h.log.last())
    }
}
