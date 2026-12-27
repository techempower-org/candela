package `in`.jphe.storyvox.playback.transcribe

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import kotlin.coroutines.coroutineContext

/** #1942 r2 F2: the capture's end marker is not a spoken word, whatever text it carries. */
@OptIn(ExperimentalCoroutinesApi::class)
class VoicePacedScrollControllerEndTest {
    private class FlowSource : RecognizedWordSource {
        val flow = MutableSharedFlow<RecognizedWord>(extraBufferCapacity = 16)
        override val words: Flow<RecognizedWord> = flow
        override fun start() = Unit
        override fun stop() = Unit
    }

    @Test fun `a word flagged as the end marker does not move the scroll position, the same word unflagged does`() = runTest {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val source = FlowSource()
        val c = VoicePacedScrollController(source, scope)
        c.start("the quick brown fox jumps over the lazy dog")
        advanceUntilIdle()
        source.flow.emit(RecognizedWord(text = "brown", end = true))
        advanceUntilIdle()
        assertEquals(0, c.positionChar.value)
        source.flow.emit(RecognizedWord(text = "brown"))   // control: the same text as a spoken word moves it
        advanceUntilIdle()
        assertNotEquals(0, c.positionChar.value)
        scope.cancel()
    }
}
