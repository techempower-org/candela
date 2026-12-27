package `in`.jphe.storyvox.feature.voice

import org.junit.Assert.assertEquals
import org.junit.Test

/** #1908 S2 P3: the words that pick one of the offered search results, and the sentences of the offer. */
class VoicePickTest {
    private fun pick(heard: String?, n: Int = 3, lang: VoiceLanguage = VoiceLanguage.English) = VoicePicks.parse(heard, n, lang)

    @Test fun `a number, an ordinal or a digit picks that result`() {
        for ((words, n) in listOf(
            listOf("one", "first", "1", "number one", "the first one", "option 1") to 1,
            listOf("two", "second", "2", "number two", "the second one") to 2,
            listOf("three", "third", "3", "the third one") to 3,
        )) for (w in words) assertEquals(w, VoicePick.Choose(n), pick(w))
    }

    @Test fun `a number past what was offered is not a pick`() {
        assertEquals(VoicePick.Unknown, pick("four"))
        assertEquals(VoicePick.Unknown, pick("3", n = 2))
        assertEquals(VoicePick.Choose(2), pick("two", n = 2))
    }

    @Test fun `none, cancel, no, never mind and silence pick nothing`() {
        for (w in listOf("none", "cancel", "no", "nope", "never mind", "neither", "nothing", null, "", "  ")) assertEquals(w, VoicePick.None, pick(w))
    }

    @Test fun `other speech is unknown`() {
        assertEquals(VoicePick.Unknown, pick("banana"))
        assertEquals(VoicePick.Unknown, pick("play dune"))
    }

    @Test fun `Spanish number words pick, with accents ignored`() {
        val es = VoiceLanguage.Spanish
        assertEquals(VoicePick.Choose(1), pick("uno", lang = es))
        assertEquals(VoicePick.Choose(1), pick("el primero", lang = es))
        assertEquals(VoicePick.Choose(2), pick("dos", lang = es))
        assertEquals(VoicePick.Choose(2), pick("el segundo", lang = es))
        assertEquals(VoicePick.Choose(3), pick("tres", lang = es))
        assertEquals(VoicePick.Choose(3), pick("tercero", lang = es))
        assertEquals(VoicePick.None, pick("ninguno", lang = es))
        assertEquals(VoicePick.None, pick("cancela", lang = es))
        assertEquals(VoicePick.Unknown, pick("two", lang = es))
    }

    private val a = VoiceResult("f1", "Dune", "Frank Herbert", "Royal Road")
    private val b = VoiceResult("f2", "Dune Messiah", "Frank Herbert", "Project Gutenberg")
    private val c = VoiceResult("f3", "The Dune Chronicles: A Very Long Title That Is Read In Full", "Someone Else", "Archive")

    @Test fun `one result is offered with a plain question`() {
        assertEquals("I found Dune by Frank Herbert on Royal Road. Play it?", VoiceSearchDialogue.offer(listOf(a)))
    }

    @Test fun `several results are numbered and end with which one`() {
        assertEquals(
            "I found 2: one, Dune by Frank Herbert on Royal Road; two, Dune Messiah by Frank Herbert on Project Gutenberg. Which one?",
            VoiceSearchDialogue.offer(listOf(a, b)),
        )
        assertEquals(
            "I found 3: one, Dune by Frank Herbert on Royal Road; two, Dune Messiah by Frank Herbert on Project Gutenberg; " +
                "three, The Dune Chronicles: A Very Long Title That Is Read In Full by Someone Else on Archive. Which one?",
            VoiceSearchDialogue.offer(listOf(a, b, c)),
        )
    }

    @Test fun `a blank author is left out`() {
        assertEquals("I found Dune on Royal Road. Play it?", VoiceSearchDialogue.offer(listOf(a.copy(author = "  "))))
    }

    @Test fun `the pick is repeated back with its source and needs a yes`() {
        assertEquals("Play Dune Messiah from Project Gutenberg? Say yes.", VoiceSearchDialogue.pickConfirm(b))
    }

    @Test fun `not found and the re-prompt say what to say`() {
        assertEquals("I could not find dune.", VoiceSearchDialogue.notFound("dune"))
        assertEquals("Say one, two or three, or none.", VoiceSearchDialogue.reprompt(3))
        assertEquals("Say one or two, or none.", VoiceSearchDialogue.reprompt(2))
    }
}
