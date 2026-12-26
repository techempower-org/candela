package `in`.jphe.storyvox.feature.voice

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Voice-first slice 4 (Flow 5949d2d0, audit rank 3): "play my feed" by voice. */
class VoicePlayFeedTest {
    @Test fun `feed phrases are the PlayFeed command`() {
        for (p in listOf("play my feed", "play feed", "feed", "for you", "play for you", "Please play the feed")) {
            assertEquals("heard $p", VoiceCommand.PlayFeed, VoiceCommandParser.parse(p))
        }
    }

    @Test fun `stopping the feed stops the queue`() {
        assertEquals(VoiceCommand.StopBriefing, VoiceCommandParser.parse("stop feed"))
        assertEquals(VoiceCommand.StopBriefing, VoiceCommandParser.parse("end the feed"))
    }

    @Test fun `neighbouring commands are unchanged`() {
        assertEquals(VoiceCommand.Play, VoiceCommandParser.parse("play"))
        assertEquals(VoiceCommand.PlayBriefing, VoiceCommandParser.parse("play my briefing"))
        assertEquals(null, VoiceCommandParser.parse("play my feelings"))
    }

    @Test fun `the feed is repeated back and needs a yes`() {
        assertEquals(VoiceTurn.Confirm("Play your feed. Say yes.", VoiceCommand.PlayFeed), VoiceDialogue.hear("play my feed", VoicePlayerFacts()))
        assertEquals(VoiceTurn.Do(VoiceCommand.PlayFeed, "Playing your feed."), VoiceDialogue.confirm("yes", VoiceCommand.PlayFeed))
        assertEquals(VoiceTurn.Say(VoiceDialogue.CANCELLED), VoiceDialogue.confirm("no", VoiceCommand.PlayFeed))
    }

    private class Hands : VoiceHands {
        val log = mutableListOf<String>()
        override suspend fun facts() = VoicePlayerFacts("Book", "Ch 1", true)
        override suspend fun perform(command: VoiceCommand): Boolean { log += "do:$command"; return true }
        override suspend fun pauseNarration(): Boolean { log += "pauseNarr"; return true }
        override suspend fun resumeNarration() { log += "resumeNarr" }
        override suspend fun speak(text: String) { log += "say:$text" }
    }
    private class Ears(vararg val heard: String?) : VoiceEars {
        private var i = 0
        override suspend fun listenOnce(): String? = heard.getOrNull(i++)
    }

    @Test fun `yes starts the feed and leaves it playing`() = runBlocking {
        val h = Hands()
        VoiceLoop(Ears("play my feed", "yes"), h).runOnce()
        assertEquals(listOf("pauseNarr", "say:Play your feed. Say yes.", "do:PlayFeed", "say:Playing your feed."), h.log)
    }

    @Test fun `no yes plays nothing and the old narration resumes`() = runBlocking {
        val h = Hands()
        VoiceLoop(Ears("play my feed", "no"), h).runOnce()
        assertTrue(h.log.none { it.startsWith("do:") })
        assertEquals("resumeNarr", h.log.last())
    }
}
