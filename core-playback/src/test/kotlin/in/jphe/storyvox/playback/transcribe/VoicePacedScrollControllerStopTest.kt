package `in`.jphe.storyvox.playback.transcribe

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.coroutines.coroutineContext

/** #1939 r4: a stop's flush must never reach into a session started after it. */
@OptIn(ExperimentalCoroutinesApi::class)
class VoicePacedScrollControllerStopTest {
    private class FakeSource : RecognizedWordSource {
        override val words: Flow<RecognizedWord> = MutableSharedFlow()
        var running = false
        var starts = 0
        override fun start() { running = true; starts++ }
        override fun stop() { running = false }
        override suspend fun stopAndFlush() { running = false; delay(100) } // stops at once, then flushes for a moment
    }

    @Test fun `a stop followed at once by a start leaves the new session's capture running`() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val source = FakeSource()
        val c = VoicePacedScrollController(source, scope)
        c.start("hello world")
        c.stop()
        c.start("hello world")
        advanceUntilIdle()
        assertEquals(2, source.starts)
        assertEquals(true, source.running)
        scope.cancel()
    }
}
