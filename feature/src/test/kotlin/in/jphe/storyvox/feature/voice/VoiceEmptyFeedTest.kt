package `in`.jphe.storyvox.feature.voice

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** Voice-first slice 4 follow-up (Flow 5949d2d0): what is SAID when the feed has nothing to play. */
class VoiceEmptyFeedTest {
    /** A pass whose action cannot be done (perform returns false), as an empty feed or no briefing does. */
    private class Hands : VoiceHands {
        val said = mutableListOf<String>()
        override suspend fun facts() = VoicePlayerFacts()
        override suspend fun perform(command: VoiceCommand) = false
        override suspend fun pauseNarration() = false
        override suspend fun resumeNarration() {}
        override suspend fun speak(text: String) { said += text }
    }
    private class Ears(vararg val heard: String?) : VoiceEars {
        private var i = 0
        override suspend fun listenOnce(): String? = heard.getOrNull(i++)
    }

    @Test fun `an empty feed says so`() = runBlocking {
        val h = Hands()
        VoiceLoop(Ears("play my feed", "yes"), h).runOnce()
        assertEquals(listOf("Play your feed. Say yes.", "Your feed is empty."), h.said)
    }

    @Test fun `any other command that cannot be done keeps the generic answer`() = runBlocking {
        val h = Hands()
        VoiceLoop(Ears("next chapter", "yes"), h).runOnce()
        assertEquals(listOf("Next chapter. Say yes.", VoiceDialogue.FAILED), h.said)
    }
}
