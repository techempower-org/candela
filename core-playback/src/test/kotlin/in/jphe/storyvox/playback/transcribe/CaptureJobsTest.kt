package `in`.jphe.storyvox.playback.transcribe

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.coroutines.coroutineContext

/** #1920 item 2: a restart right after a stop must not start a second capture while the old one still flushes. */
@OptIn(ExperimentalCoroutinesApi::class)
class CaptureJobsTest {
    private val log = mutableListOf<String>()
    private var clock: () -> Long = { 0L }
    /** Virtual time at which each capture body began (by its number). */
    private val startedAt = mutableMapOf<Int, Long>()

    private fun jobs(scope: CoroutineScope): CaptureJobs {
        var n = 0
        return CaptureJobs(scope) {
            val me = ++n
            log += "start$me"
            startedAt[me] = clock()
            try { awaitCancellation() } finally {
                withContext(NonCancellable) { delay(100); log += "end$me" } // the flush takes a moment
            }
        }
    }

    @Test fun `a quick restart waits for the old capture to end before the new one begins`() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        clock = { currentTime }
        val c = jobs(scope)
        c.start(); advanceUntilIdle()
        val stoppedAt = currentTime
        c.stop(); c.start()
        advanceUntilIdle()
        assertEquals(listOf("start1", "end1", "start2"), log)
        // the new capture began when the old flush ended (100 ms), not when the start's wait bound ran out: the lock is released
        assertEquals(stoppedAt + 100, startedAt[2])
        scope.cancel()
    }

    @Test fun `two quick restarts still never overlap the first capture's flush`() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val c = jobs(scope)
        c.start(); advanceUntilIdle()                    // capture 1 runs
        c.stop()                                         // capture 1 is flushing (100 ms)
        c.start()                                        // capture 2 waits for it
        c.stop()                                         // ... and is cancelled while waiting, so its body never runs
        c.start()                                        // capture 3 must still wait for capture 1's flush
        advanceUntilIdle()
        assertEquals(listOf("start1", "end1", "start2"), log) // "start2" is the third start: the second never ran
        scope.cancel()
    }

    @Test fun `a flush that never ends does not block the next start for good`() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val never = kotlinx.coroutines.CompletableDeferred<Unit>()
        var n = 0
        val c = CaptureJobs(scope) {
            val me = ++n
            log += "start$me"
            try { awaitCancellation() } finally { withContext(NonCancellable) { if (me == 1) never.await() } }
        }
        c.start(); advanceUntilIdle()
        c.stop(); c.start()
        advanceTimeBy(CaptureJobs.MAX_START_WAIT_MS + 100)
        assertEquals(listOf("start1", "start2"), log)
        scope.cancel()
    }

    @Test fun `start while one is running does nothing`() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val c = jobs(scope)
        assertEquals(true, c.start()); advanceUntilIdle()
        assertEquals(false, c.start()); advanceUntilIdle()
        assertEquals(listOf("start1"), log)
        scope.cancel()
    }

    @Test fun `stopAndFlush returns once the old capture has ended`() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val c = jobs(scope)
        c.start(); advanceUntilIdle()
        c.stopAndFlush(boundMs = 800)
        assertEquals(listOf("start1", "end1"), log)
        scope.cancel()
    }
}
