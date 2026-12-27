package `in`.jphe.storyvox.feature.voice

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceLoopTest {
    private class Ears(vararg val heard: String?) : VoiceEars {
        private var i = 0
        var listened = 0
        var fetched = 0
        override suspend fun listenOnce(): String? { listened++; return heard.getOrNull(i++) }
        override suspend fun getReady(): Boolean { fetched++; return true }
    }
    /** Ears with no speech model on the phone; [fetches] says whether the download works. */
    private class DeafEars(val fetches: Boolean, val intact: Boolean = false) : VoiceEars {
        var listened = 0
        var fetched = 0
        var checked = 0
        override suspend fun listenOnce(): String? { listened++; return null }
        override fun canHear() = false
        override suspend fun checkInPlace(): Boolean { checked++; return intact }
        override suspend fun getReady(): Boolean { fetched++; return fetches }
    }
    /** Ears with no model whose preparation is driven by the test: [gate] completes it, [boom] makes it throw,
     *  [hang] makes it wait until cancelled. */
    private class SlowEars(val boom: Boolean = false, val hang: Boolean = false) : VoiceEars {
        val gate = CompletableDeferred<Boolean>()
        var listened = 0
        override suspend fun listenOnce(): String? { listened++; return null }
        override fun canHear() = false
        override suspend fun getReady(): Boolean {
            if (boom) error("disk full")
            if (hang) awaitCancellation()
            return gate.await()
        }
    }
    private class Hands(val f: VoicePlayerFacts = VoicePlayerFacts("Book", "Ch 1", true)) : VoiceHands {
        val log = mutableListOf<String>()
        override suspend fun facts() = f
        var ok = true
        override suspend fun perform(command: VoiceCommand): Boolean { log += "do:$command"; return ok }
        override suspend fun pauseNarration(): Boolean { log += "pauseNarr"; return f.isPlaying }
        /** A resume that suspends, as the real one may: under a cancelled pass it only completes if non-cancellable. */
        var resumeSuspends = false
        override suspend fun resumeNarration() { if (resumeSuspends) delay(1); log += "resumeNarr" }
        override suspend fun speak(text: String) { log += "say:$text" }
    }
    /** Review round 2: a pause that suspends after pausing (the cancel lands inside it) still gets its resume. */
    @Test fun `a pass cancelled while it pauses still resumes`() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val h = object : VoiceHands {
            val log = mutableListOf<String>()
            override suspend fun facts() = VoicePlayerFacts("Book", "Ch 1", true)
            override suspend fun perform(command: VoiceCommand) = true
            override suspend fun pauseNarration(): Boolean { log += "pauseNarr"; entered.complete(Unit); gate.await(); return true }
            override suspend fun resumeNarration() { log += "resumeNarr" }
            override suspend fun speak(text: String) { log += "say:$text" }
        }
        val pass = launch { VoiceLoop(Ears("what is playing"), h).runOnce() }
        entered.await()
        pass.cancel()
        gate.complete(Unit)
        pass.join()
        assertEquals(listOf("pauseNarr", "resumeNarr"), h.log)
    }

    /** Review (PR 1929): narration resumes after the download, and a double press while audio plays skips forward,
     *  so a retry line must name the tile, or the double press with its condition. */
    @Test fun `the retry lines name a gesture that starts a pass while narration plays`() {
        for (line in listOf(VoiceDialogue.MODEL_READY, VoiceDialogue.MODEL_FAILED)) {
            assertTrue(line, "Talk to Candela tile" in line)
            assertTrue(line, "double-press while nothing is playing" in line)
        }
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
        assertEquals(1, e.checked)
        assertEquals(1, e.fetched)
        assertEquals(0, e.listened)
    }

    // review: a model fetched before the checksum marker existed is checked where it is, and no download is announced
    @Test fun `a model already on the phone is checked quietly and the pass listens`() {
        val h = Hands(); val e = DeafEars(fetches = true, intact = true)
        runBlocking { VoiceLoop(e, h).runOnce() }
        assertEquals(listOf("pauseNarr", "say:I did not hear anything.", "resumeNarr"), h.log)   // it listened: no download line
        assertEquals(1, e.checked)
        assertEquals(0, e.fetched)
        assertEquals(1, e.listened)
    }

    // review: a sleep timer that ends the book during the pass (a download can outlast it) keeps the book stopped
    @Test fun `narration is not resumed after a sleep timer ended it during the pass`() {
        assertEquals(false, mayResumeNarration(timerAtPauseMs = 60_000L, timerNowMs = null, timerChangedByVoice = false))
        assertEquals(true, mayResumeNarration(timerAtPauseMs = 60_000L, timerNowMs = 1_000L, timerChangedByVoice = false))
        assertEquals(true, mayResumeNarration(timerAtPauseMs = null, timerNowMs = null, timerChangedByVoice = false))
        assertEquals(true, mayResumeNarration(timerAtPauseMs = 60_000L, timerNowMs = null, timerChangedByVoice = true))
    }

    @Test fun `no speech model and the download fails - says so, never listens`() {
        val h = Hands(); val e = DeafEars(fetches = false)
        runBlocking { VoiceLoop(e, h).runOnce() }
        assertEquals(listOf("pauseNarr", "say:${VoiceDialogue.NO_MODEL}", "say:${VoiceDialogue.MODEL_FAILED}", "resumeNarr"), h.log)
        assertEquals(1, e.fetched)
        assertEquals(0, e.listened)
    }

    @Test fun `no outcome is said before the download ends`() {
        val h = Hands(); val e = SlowEars()
        runBlocking {
            val pass = launch { VoiceLoop(e, h).runOnce() }
            repeat(5) { yield() }
            assertEquals(listOf("pauseNarr", "say:${VoiceDialogue.NO_MODEL}"), h.log.toList())
            e.gate.complete(true)
            pass.join()
        }
        assertEquals(listOf("pauseNarr", "say:${VoiceDialogue.NO_MODEL}", "say:${VoiceDialogue.MODEL_READY}", "resumeNarr"), h.log)
        assertEquals(0, e.listened)
    }

    @Test fun `a preparation that throws is said as failed and narration resumes`() {
        val h = Hands(); val e = SlowEars(boom = true)
        runBlocking { VoiceLoop(e, h).runOnce() }
        assertEquals(listOf("pauseNarr", "say:${VoiceDialogue.NO_MODEL}", "say:${VoiceDialogue.MODEL_FAILED}", "resumeNarr"), h.log)
    }

    @Test fun `a pass cancelled during the download still resumes narration`() {
        val h = Hands().also { it.resumeSuspends = true }; val e = SlowEars(hang = true)
        runBlocking {
            val pass = launch { VoiceLoop(e, h).runOnce() }
            repeat(5) { yield() }
            pass.cancelAndJoin()
        }
        assertEquals(listOf("pauseNarr", "say:${VoiceDialogue.NO_MODEL}", "resumeNarr"), h.log)
    }

    @Test fun `ears that can hear are not asked to fetch anything (control)`() {
        val h = Hands(); val e = Ears("what is playing")
        runBlocking { VoiceLoop(e, h).runOnce() }
        assertEquals(listOf("pauseNarr", "say:Playing Book, Ch 1.", "resumeNarr"), h.log)
        assertEquals(1, e.listened)
        assertEquals(0, e.fetched)
    }

    @Test fun `a command that did not take effect says so, not its success line`() {
        val h = Hands().also { it.ok = false }
        runBlocking { VoiceLoop(Ears("play briefing", "yes"), h).runOnce() }
        // nothing started, so the narration the pass paused comes back (#1947 r1: it used to stay paused with nothing playing)
        assertEquals(listOf("pauseNarr", "say:Play your briefing. Say yes.", "do:PlayBriefing", "say:${VoiceDialogue.FAILED}", "resumeNarr"), h.log)
    }

    @Test fun `narration resumes after a seek but is left alone after the user's own Pause`() {
        assertEquals("resumeNarr", run("skip back thirty seconds", "yes").last())
        assertEquals("say:Paused.", run("pause", "yes").last())
    }
}
