package `in`.jphe.storyvox.playback.tts.source

import `in`.jphe.storyvox.playback.tts.Sentence
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Repeat-run harness for Flow 15c0c90d: EngineStreamingSourceGaplessTest "producedAllSentences is false before any
 * chunk is drained" failed once in CI with no code change. Its premise is a race: a two-sentence chapter fits the
 * queue (capacity 8) and the fake engine answers at once, so the producer thread can reach end-of-list, and set
 * producedAllSentences, before the test thread reads it. This runs that same construct-then-read 20 times with the reader paused 100 ms and counts
 * how often the flag was already true.
 */
class EngineStreamingSourceRaceHarnessTest {
    @Test
    fun `a short chapter with an instant engine is never read as produced-all right after construction`() = runBlocking {
        var alreadyTrue = 0
        repeat(20) {
            val src = EngineStreamingSource(
                sentences = listOf(Sentence(0, 0, 10, "One."), Sentence(1, 11, 20, "Two.")),
                startSentenceIndex = 0,
                engine = HarnessFakeEngine(22050) { ByteArray(100) },
                speed = 1f,
                pitch = 1f,
                engineMutex = Mutex(),
            )
            // the test thread descheduled for a moment, as on a loaded CI runner: 400 straight reads (no pause) never
            // caught it (job 161101039116), so the window is made explicit
            Thread.sleep(100)
            if (src.producedAllSentences) alreadyTrue++
            src.close()
        }
        assertEquals("times producedAllSentences was already true before anything was drained", 0, alreadyTrue)
    }
}

private class HarnessFakeEngine(
    override val sampleRate: Int,
    val pcmFor: (String) -> ByteArray,
) : EngineStreamingSource.VoiceEngineHandle {
    override fun generateAudioPCM(text: String, speed: Float, pitch: Float): ByteArray? = pcmFor(text)
}
