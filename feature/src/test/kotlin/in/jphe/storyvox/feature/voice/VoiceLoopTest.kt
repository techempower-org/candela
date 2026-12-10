package `in`.jphe.storyvox.feature.voice

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceLoopTest {
    private class Ears(vararg val heard: String?) : VoiceEars {
        private var i = 0
        override suspend fun listenOnce(): String? = heard.getOrNull(i++)
    }
    private class Hands(val f: VoicePlayerFacts = VoicePlayerFacts("Book", "Ch 1", true)) : VoiceHands {
        val log = mutableListOf<String>()
        override suspend fun facts() = f
        override suspend fun perform(command: VoiceCommand) { log += "do:$command" }
        override suspend fun speak(text: String) { log += "say:$text" }
    }
    private fun run(vararg heard: String?): List<String> {
        val h = Hands(); runBlocking { VoiceLoop(Ears(*heard), h).runOnce() }; return h.log
    }

    @Test fun `a question is answered with nothing done`() =
        assertEquals(listOf("say:Playing Book, Ch 1."), run("what is playing"))

    @Test fun `a state change is repeated back, then done only after yes`() =
        assertEquals(listOf("say:Pause. Say yes.", "do:Pause", "say:Paused."), run("pause", "yes"))

    @Test fun `no, noise or silence after the repeat-back does nothing`() {
        for (a in listOf("no", "banana", null)) {
            assertEquals(listOf("say:Pause. Say yes.", "say:${VoiceDialogue.CANCELLED}"), run("pause", a))
        }
    }

    @Test fun `silence at the start and unknown speech do nothing`() {
        assertEquals(listOf("say:I did not hear anything."), run(null))
        assertEquals(listOf("say:${VoiceDialogue.DIDNT_UNDERSTAND}"), run("banana"))
    }
}
