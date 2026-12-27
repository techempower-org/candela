package `in`.jphe.storyvox.playback.transcribe

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.coroutines.coroutineContext

/** #1920 item 2: the last word of a command must not be dropped when capture stops. */
@OptIn(ExperimentalCoroutinesApi::class)
class CaptureSessionTest {
    /** Holds back the last word of "sleep in twenty" until it is flushed, like a recogniser's endpoint/VAD hold. */
    private class FakeStream : AsrStream {
        var text = ""
        var endpoint = false
        var resets = 0
        var clearOnReset = true
        override fun accept(pcm: FloatArray, sampleRate: Int) = Unit
        override fun decodeReady() = Unit
        override fun text() = text
        override fun confidence() = 1f
        override fun isEndpoint() = endpoint
        override fun reset() { resets++; if (clearOnReset) text = "" }
    }

    private val loud = ShortArray(1_600) { 20_000 }
    private val quiet = ShortArray(1_600)
    private val emitted = mutableListOf<String>()
    private var clock = 0L

    private fun session(stream: FakeStream) = CaptureSession(
        stream = stream,
        gate = SilenceGate(rmsThreshold = 0.1f, silenceToCloseMs = 1_000L),
        now = { clock },
        emit = { words, _ -> emitted += words },
    )

    @Test fun `a cancel while an utterance is in flight emits its held-back last word exactly once`() = runTest {
        val stream = FakeStream()
        val s = session(stream)
        val job = launch {
            var first = true
            s.run { buf ->
                if (first) { first = false; stream.text = "sleep in twenty"; loud.copyInto(buf); loud.size } else awaitCancellation()
            }
        }
        advanceUntilIdle()
        assertEquals(listOf("sleep", "in"), emitted)      // the last word is still held back

        job.cancel()
        advanceUntilIdle()

        assertEquals(listOf("sleep", "in", "twenty"), emitted)
    }

    @Test fun `finish called twice emits the tail once`() = runTest {
        val stream = FakeStream()
        val s = session(stream)
        stream.text = "sleep in twenty"
        s.onFrame(loud, loud.size)
        s.finish(); s.finish()
        assertEquals(listOf("sleep", "in", "twenty"), emitted)
    }

    @Test fun `a pause flushes the tail once and a later stop does not flush it again`() = runTest {
        val stream = FakeStream()
        stream.clearOnReset = false                      // so only the in-flight guard keeps a stop from flushing the old text again
        val s = session(stream)
        stream.text = "sleep in twenty"
        s.onFrame(loud, loud.size)
        clock += 100
        s.onFrame(quiet, quiet.size)                     // the quiet timer starts
        clock += 1_500
        s.onFrame(quiet, quiet.size)                     // long pause: the gate closes and the tail is flushed
        assertEquals(listOf("sleep", "in", "twenty"), emitted)

        s.finish()                                       // stop after the pause: nothing in flight

        assertEquals(listOf("sleep", "in", "twenty"), emitted)
    }

    @Test fun `pause then resume then stop emits each utterance's tail once`() = runTest {
        val stream = FakeStream()
        val s = session(stream)
        stream.text = "sleep in twenty"
        s.onFrame(loud, loud.size)
        clock += 100; s.onFrame(quiet, quiet.size)
        clock += 1_500; s.onFrame(quiet, quiet.size)     // pause: "twenty" flushed
        stream.text = "go now please"                    // speech resumes
        s.onFrame(loud, loud.size)
        s.finish()                                       // stop: "please" flushed
        assertEquals(listOf("sleep", "in", "twenty", "go", "now", "please"), emitted)
    }

    @Test fun `the cancel flush of run is bounded, so a stalled subscriber cannot keep the capture job alive`() = runTest {
        val stream = FakeStream()
        val never = kotlinx.coroutines.CompletableDeferred<Unit>()
        var reachedTail = false
        val s = CaptureSession(stream, SilenceGate(rmsThreshold = 0.1f, silenceToCloseMs = 1_000L), { clock }) { words, _ ->
            if (words.contains("twenty")) { reachedTail = true; never.await() } // the tail's emit suspends forever
            emitted += words
        }
        // its own scope: a capture stuck in an unbounded flush must fail the row, not hang the test's cleanup
        val scope = kotlinx.coroutines.CoroutineScope(coroutineContext + kotlinx.coroutines.SupervisorJob())
        val job = scope.launch {
            var first = true
            s.run { buf -> if (first) { first = false; stream.text = "sleep in twenty"; loud.copyInto(buf); loud.size } else awaitCancellation() }
        }
        advanceUntilIdle()
        assertEquals("the capture is running with its tail held back", listOf("sleep", "in"), emitted)
        job.cancel()
        advanceTimeBy(CaptureSession.FLUSH_MS + 100)
        runCurrent()
        assertEquals("the flush was under way", true, reachedTail)
        assertEquals("and the stalled emit did not keep the job alive", true, job.isCompleted)
    }

    @Test fun `the cancel flush of run survives the cancellation, so an emit that suspends still records the tail`() = runTest {
        val stream = FakeStream()
        val s = CaptureSession(stream, SilenceGate(rmsThreshold = 0.1f, silenceToCloseMs = 1_000L), { clock }) { words, _ ->
            kotlinx.coroutines.yield()                   // a real subscriber suspends; without NonCancellable the cancel ends it here
            emitted += words
        }
        val job = launch {
            var first = true
            s.run { buf -> if (first) { first = false; stream.text = "sleep in twenty"; loud.copyInto(buf); loud.size } else awaitCancellation() }
        }
        advanceUntilIdle()
        job.cancel()
        advanceUntilIdle()
        assertEquals(listOf("sleep", "in", "twenty"), emitted)
    }

    @Test fun `run reports the end once, after the flushed tail`() = runTest {
        val stream = FakeStream()
        val s = CaptureSession(stream, SilenceGate(rmsThreshold = 0.1f, silenceToCloseMs = 1_000L), { clock }, { emitted += "END" }) { words, _ -> emitted += words }
        val job = launch {
            var first = true
            s.run { buf -> if (first) { first = false; stream.text = "sleep in twenty"; loud.copyInto(buf); loud.size } else awaitCancellation() }
        }
        advanceUntilIdle()
        job.cancel()
        advanceUntilIdle()
        assertEquals(listOf("sleep", "in", "twenty", "END"), emitted)
    }

    @Test fun `stopping with nothing said emits nothing`() = runTest {
        val s = session(FakeStream())
        s.finish()
        assertEquals(emptyList<String>(), emitted)
    }
}
