package `in`.jphe.storyvox.feature.voice

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceLoopTest {
    private class Ears(vararg val heard: String?) : VoiceEars {
        private var i = 0
        var listened = 0
        override suspend fun listenOnce(): String? { listened++; return heard.getOrNull(i++) }
    }
    /** Ears with no speech model on the phone; [fetches] says whether the download works. */
    private class DeafEars(val fetches: Boolean) : VoiceEars {
        var listened = 0
        var fetched = 0
        override suspend fun listenOnce(): String? { listened++; return null }
        override fun canHear() = false
        override suspend fun getReady(): Boolean { fetched++; return fetches }
    }
    private class Hands(val f: VoicePlayerFacts = VoicePlayerFacts("Book", "Ch 1", true)) : VoiceHands {
        val log = mutableListOf<String>()
        override suspend fun facts() = f
        var ok = true
        override suspend fun perform(command: VoiceCommand): Boolean { log += "do:$command"; return ok }
        override suspend fun pauseNarration(): Boolean { log += "pauseNarr"; return f.isPlaying }
        override suspend fun resumeNarration() { log += "resumeNarr" }
        override suspend fun speak(text: String) { log += "say:$text" }
    }
    private fun run(vararg heard: String?): List<String> {
        val h = Hands(); runBlocking { VoiceLoop(Ears(*heard), h).runOnce() }; return h.log
    }

    @Test fun `a question is answered with nothing done`() =
        assertEquals(listOf("pauseNarr", "say:Playing Book, Ch 1.", "resumeNarr"), run("what is playing"))

    @Test fun `a state change is repeated back, then done only after yes`() =
        assertEquals(listOf("pauseNarr", "say:Pause. Say yes.", "do:Pause", "say:Paused."), run("pause", "yes"))

    @Test fun `no, noise or silence after the repeat-back does nothing`() {
        for (a in listOf("no", "banana", null)) {
            assertEquals(listOf("pauseNarr", "say:Pause. Say yes.", "say:${VoiceDialogue.CANCELLED}", "resumeNarr"), run("pause", a))
        }
    }

    @Test fun `silence at the start and unknown speech do nothing`() {
        assertEquals(listOf("pauseNarr", "say:I did not hear anything.", "resumeNarr"), run(null))
        assertEquals(listOf("pauseNarr", "say:${VoiceDialogue.DIDNT_UNDERSTAND}", "resumeNarr"), run("banana"))
    }

    // JP's 1.17.3 test (12-12): the double press "didn't hear anything" because the speech model was never on the
    // phone (only the reader's voice-paced switch downloaded it). With no model the loop says why, fetches it with no
    // taps, says the outcome, and never listens in silence.
    @Test fun `no speech model - says why, fetches it, says ready, never listens`() {
        val h = Hands(); val e = DeafEars(fetches = true)
        runBlocking { VoiceLoop(e, h).runOnce() }
        assertEquals(listOf("pauseNarr", "say:${VoiceDialogue.NO_MODEL}", "say:${VoiceDialogue.MODEL_READY}", "resumeNarr"), h.log)
        assertEquals(1, e.fetched)
        assertEquals(0, e.listened)
    }

    @Test fun `no speech model and the download fails - says so, never listens`() {
        val h = Hands(); val e = DeafEars(fetches = false)
        runBlocking { VoiceLoop(e, h).runOnce() }
        assertEquals(listOf("pauseNarr", "say:${VoiceDialogue.NO_MODEL}", "say:${VoiceDialogue.MODEL_FAILED}", "resumeNarr"), h.log)
        assertEquals(0, e.listened)
    }

    @Test fun `ears that can hear are not asked to fetch anything (control)`() {
        val h = Hands(); val e = Ears("what is playing")
        runBlocking { VoiceLoop(e, h).runOnce() }
        assertEquals(listOf("pauseNarr", "say:Playing Book, Ch 1.", "resumeNarr"), h.log)
        assertEquals(1, e.listened)
    }

    @Test fun `a command that did not take effect says so, not its success line`() {
        val h = Hands().also { it.ok = false }
        runBlocking { VoiceLoop(Ears("play briefing", "yes"), h).runOnce() }
        assertEquals(listOf("pauseNarr", "say:Play your briefing. Say yes.", "do:PlayBriefing", "say:${VoiceDialogue.FAILED}"), h.log)
    }

    @Test fun `narration resumes after a seek but is left alone after the user's own Pause`() {
        assertEquals("resumeNarr", run("skip back thirty seconds", "yes").last())
        assertEquals("say:Paused.", run("pause", "yes").last())
    }
}
