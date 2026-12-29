package `in`.jphe.storyvox.playback

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** #90 / #1847 — the resume flag is written in the order it was set, even when an earlier write is slow. */
class ResumeFlagWriterTest {

    private fun settled(log: List<Boolean>, size: Int) = runBlocking {
        repeat(100) { if (log.size < size) delay(20) }
    }

    @Test fun `a slow pause followed at once by a play leaves the flag true`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val log = CopyOnWriteArrayList<Boolean>()
        val writer = ResumeFlagWriter(scope) { playing -> if (!playing) delay(200); log += playing }
        writer.set(false)
        writer.set(true)
        settled(log, 2)
        scope.cancel()
        assertEquals(listOf(false, true), log.toList())
    }

    @Test fun `a cancel raised inside one write, not the scope's own, does not end the queue`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val log = CopyOnWriteArrayList<Boolean>()
        var first = true
        val writer = ResumeFlagWriter(scope) { playing ->
            if (first) { first = false; throw CancellationException("store edit cancelled") }
            log += playing
        }
        writer.set(false)
        writer.set(true)
        settled(log, 1)
        scope.cancel()
        assertEquals(listOf(true), log.toList())
    }

    @Test fun `a failing write does not stop the later ones`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val log = CopyOnWriteArrayList<Boolean>()
        var first = true
        val writer = ResumeFlagWriter(scope) { playing ->
            if (first) { first = false; throw IllegalStateException("store busy") }
            log += playing
        }
        writer.set(false)
        writer.set(true)
        settled(log, 1)
        scope.cancel()
        assertEquals(listOf(true), log.toList())
    }
}
