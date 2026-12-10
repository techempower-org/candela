package `in`.jphe.storyvox.feature.voice

/** The loop's ears: listen once and return what was said, or null for silence. */
interface VoiceEars {
    suspend fun listenOnce(): String?
}

/** The loop's hands and voice: what the player is doing, doing it, and saying one sentence. */
interface VoiceHands {
    suspend fun facts(): VoicePlayerFacts
    suspend fun perform(command: VoiceCommand)
    suspend fun speak(text: String)
}

/**
 * One pass of the voice loop (slice 1, Flow 5949d2d0): listen, answer, and for a state change repeat it back and
 * act only on a spoken yes. Everything speakable goes through [VoiceHands.speak] as one short sentence. Pure
 * logic over two seams, so it runs in a JVM test; the phone wires [VoiceEars] to the on-device recogniser.
 */
class VoiceLoop(private val ears: VoiceEars, private val hands: VoiceHands) {
    suspend fun runOnce() {
        when (val turn = VoiceDialogue.hear(ears.listenOnce(), hands.facts())) {
            is VoiceTurn.Say -> hands.speak(turn.text)
            is VoiceTurn.Do -> { hands.perform(turn.command); hands.speak(turn.text) }
            is VoiceTurn.Confirm -> {
                hands.speak(turn.text)
                when (val answer = VoiceDialogue.confirm(ears.listenOnce(), turn.command)) {
                    is VoiceTurn.Do -> { hands.perform(answer.command); hands.speak(answer.text) }
                    is VoiceTurn.Say -> hands.speak(answer.text)
                    is VoiceTurn.Confirm -> error("a confirmation is never confirmed again")
                }
            }
        }
    }
}
