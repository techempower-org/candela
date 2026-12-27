package `in`.jphe.storyvox.playback.tts.source

import `in`.jphe.storyvox.playback.tts.Sentence
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineStreamingSourceRepeat100Test {
    private class Eng(override val sampleRate: Int, val pcmFor: (String) -> ByteArray) : EngineStreamingSource.VoiceEngineHandle {
        override fun generateAudioPCM(text: String, speed: Float, pitch: Float): ByteArray? = pcmFor(text)
    }

    @Test fun `the held row 100 times`() = runBlocking {
        repeat(100) {
            val hold = CountDownLatch(1)
            val reached = CountDownLatch(1)
            val src = EngineStreamingSource(
                sentences = listOf(Sentence(0, 0, 10, "One."), Sentence(1, 11, 20, "Two.")),
                startSentenceIndex = 0,
                engine = Eng(22050) { reached.countDown(); hold.await(10, TimeUnit.SECONDS); ByteArray(100) },
                speed = 1f, pitch = 1f, engineMutex = Mutex(),
            )
            try {
                assertTrue(reached.await(10, TimeUnit.SECONDS))
                assertFalse("run $it", src.producedAllSentences)
            } finally { hold.countDown(); src.close() }
        }
    }
}
