package `in`.jphe.storyvox.feature.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** The loop's ears: listen once and return what was said, or null for silence. */
interface VoiceEars {
    suspend fun listenOnce(): String?
    /** False while the ears cannot hear at all: the on-device speech model is not on the phone yet. */
    fun canHear(): Boolean = true
    /** Fetch what the ears need (the speech model); true when they can hear afterwards. */
    suspend fun getReady(): Boolean = true
}

/** The loop's hands and voice: what the player is doing, doing it, and saying one sentence. */
interface VoiceHands {
    suspend fun facts(): VoicePlayerFacts
    /** True when the command took effect; false when it could not (e.g. a briefing with nothing to play). */
    suspend fun perform(command: VoiceCommand): Boolean
    suspend fun speak(text: String)
    /** Pause narration so the mic does not hear the book and the reply is not talked over; true if it was playing. */
    suspend fun pauseNarration(): Boolean
    suspend fun resumeNarration()
}

/**
 * One pass of the voice loop (slice 1, Flow 5949d2d0): pause the narration, listen, answer, and for a state change
 * repeat it back and act only on a spoken yes; everything speakable is one short sentence through [VoiceHands.speak].
 * Narration resumes afterwards unless the user's own command was Play, Pause or a briefing change. Pure logic over
 * two seams, so it runs in a JVM test; the phone wires them to the recogniser and the player.
 */
class VoiceLoop(private val ears: VoiceEars, private val hands: VoiceHands) {
    suspend fun runOnce() {
        var wasPlaying = false
        var leaveAlone = false
        suspend fun act(c: VoiceCommand, say: String) {
            if (c is VoiceCommand.Play || c is VoiceCommand.Pause || c is VoiceCommand.PlayBriefing || c is VoiceCommand.StopBriefing) leaveAlone = true
            val ok = hands.perform(c)
            hands.speak(if (ok) say else VoiceDialogue.FAILED)
        }
        try {
            // the pause runs whole and sets wasPlaying from inside: a cancel while it suspends still leaves the
            // finally knowing narration was paused (review round 2)
            withContext(NonCancellable) { wasPlaying = hands.pauseNarration() }
            currentCoroutineContext().ensureActive()   // a pass cancelled during the pause goes no further
            if (!ears.canHear()) {   // no speech model: say why, fetch it with no taps, say the outcome; never listen deaf
                hands.speak(VoiceDialogue.NO_MODEL)
                val ready = try {
                    ears.getReady()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {   // a preparation that throws is a failed one, said as such
                    false
                }
                hands.speak(if (ready) VoiceDialogue.MODEL_READY else VoiceDialogue.MODEL_FAILED)
                return
            }
            when (val turn = VoiceDialogue.hear(ears.listenOnce(), hands.facts())) {
                is VoiceTurn.Say -> hands.speak(turn.text)
                is VoiceTurn.Do -> act(turn.command, turn.text)
                is VoiceTurn.Confirm -> {
                    hands.speak(turn.text)
                    when (val answer = VoiceDialogue.confirm(ears.listenOnce(), turn.command)) {
                        is VoiceTurn.Do -> act(answer.command, answer.text)
                        is VoiceTurn.Say -> hands.speak(answer.text)
                        is VoiceTurn.Confirm -> error("a confirmation is never confirmed again")
                    }
                }
            }
        } finally {
            // the pass can end by cancellation (the activity destroyed during a download): resume all the same
            if (wasPlaying && !leaveAlone) withContext(NonCancellable) { hands.resumeNarration() }
        }
    }
}
