package `in`.jphe.storyvox.feature.voice

import `in`.jphe.storyvox.playback.transcribe.RecognizedWord
import `in`.jphe.storyvox.playback.transcribe.RecognizedWordSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** #1920 item 2: the words held back when capture stops must reach the caller of a listen pass. */
@OptIn(ExperimentalCoroutinesApi::class)
class ListenOnceTest {
    /** A source that emits "sleep in" while listening and holds "twenty" back until it is told to stop. */
    private class TailSource(private val scope: kotlinx.coroutines.CoroutineScope) : RecognizedWordSource {
        private val flow = MutableSharedFlow<RecognizedWord>(extraBufferCapacity = 64)
        override val words: Flow<RecognizedWord> = flow.asSharedFlow()
        var stopped = 0
        override fun start() { scope.launch { delay(200); flow.emit(RecognizedWord("sleep")); delay(100); flow.emit(RecognizedWord("in")) } }
        override fun stop() { stopped++ }
        override suspend fun stopAndFlush() { stop(); flow.emit(RecognizedWord("twenty")) }
    }

    @Test fun `the tail flushed by stop is part of what the pass returns`() = runTest {
        val source = TailSource(backgroundScope)
        val heard = listenOnceFrom(source, backgroundScope) { currentTime }
        assertEquals("sleep in twenty", heard)
    }

    @Test fun `a tail that arrives well after stopAndFlush returned is still part of the answer when the end marker follows it`() = runTest {
        val flow = MutableSharedFlow<RecognizedWord>(extraBufferCapacity = 64)
        val source = object : RecognizedWordSource {
            override val words: Flow<RecognizedWord> = flow.asSharedFlow()
            override fun start() { backgroundScope.launch { delay(200); flow.emit(RecognizedWord("sleep")); delay(100); flow.emit(RecognizedWord("in")) } }
            override fun stop() = Unit
            override suspend fun stopAndFlush() {
                // returns at once; the tail and the end marker are delivered a moment later, as a collector on another thread would see them
                backgroundScope.launch { delay(200); flow.emit(RecognizedWord("twenty")); flow.emit(RecognizedWord.END) }
            }
        }
        assertEquals("sleep in twenty", listenOnceFrom(source, backgroundScope) { currentTime })
    }

    @Test fun `without an end marker the pass still returns, after a bounded wait, with what it heard`() = runTest {
        val flow = MutableSharedFlow<RecognizedWord>(extraBufferCapacity = 64)
        val source = object : RecognizedWordSource {
            override val words: Flow<RecognizedWord> = flow.asSharedFlow()
            override fun start() { backgroundScope.launch { delay(200); flow.emit(RecognizedWord("sleep")) } }
            override fun stop() = Unit
        }
        assertEquals("sleep", listenOnceFrom(source, backgroundScope) { currentTime })
    }

    @Test fun `an end marker left over from an earlier capture does not end this pass's drain`() = runTest {
        // r2 F1: the controller's plain stop() just before can leave its capture flushing; its END reaches this pass's
        // collector while the pass is still listening, and must not count as the end of THIS pass's flush
        val flow = MutableSharedFlow<RecognizedWord>(extraBufferCapacity = 64)
        val source = object : RecognizedWordSource {
            override val words: Flow<RecognizedWord> = flow.asSharedFlow()
            override fun start() {
                backgroundScope.launch { delay(1); flow.emit(RecognizedWord.END) }                  // the stale one
                backgroundScope.launch { delay(200); flow.emit(RecognizedWord("sleep")); delay(100); flow.emit(RecognizedWord("in")) }
            }
            override fun stop() = Unit
            override suspend fun stopAndFlush() {
                backgroundScope.launch { delay(200); flow.emit(RecognizedWord("twenty")); flow.emit(RecognizedWord.END) }
            }
        }
        assertEquals("sleep in twenty", listenOnceFrom(source, backgroundScope) { currentTime })
    }

    @Test fun `with no end marker the pass waits the whole bound after the flush, no less and no more`() = runTest {
        // r2 F3
        val flow = MutableSharedFlow<RecognizedWord>(extraBufferCapacity = 64)
        var flushedAt = -1L
        val source = object : RecognizedWordSource {
            override val words: Flow<RecognizedWord> = flow.asSharedFlow()
            override fun start() { backgroundScope.launch { delay(200); flow.emit(RecognizedWord("sleep")) } }
            override fun stop() = Unit
            override suspend fun stopAndFlush() { flushedAt = currentTime }
        }
        assertEquals("sleep", listenOnceFrom(source, backgroundScope) { currentTime })
        assertEquals(MicWordsEars.DRAIN_MS, currentTime - flushedAt)
    }

    @Test fun `an end marker that arrives during the flush ends the pass at once, not after the bound`() = runTest {
        // r3: the END is emitted inside stopAndFlush itself, as MicCaptureProcessor's does
        val flow = MutableSharedFlow<RecognizedWord>(extraBufferCapacity = 64)
        var flushedAt = -1L
        val source = object : RecognizedWordSource {
            override val words: Flow<RecognizedWord> = flow.asSharedFlow()
            override fun start() { backgroundScope.launch { delay(200); flow.emit(RecognizedWord("sleep")) } }
            override fun stop() = Unit
            override suspend fun stopAndFlush() {
                flushedAt = currentTime
                flow.emit(RecognizedWord("twenty"))
                delay(10)
                flow.emit(RecognizedWord.END)
            }
        }
        assertEquals("sleep twenty", listenOnceFrom(source, backgroundScope) { currentTime })
        assertEquals(10L, currentTime - flushedAt)   // the END's own arrival, nowhere near MicWordsEars.DRAIN_MS
    }

    @Test fun `an end marker a few milliseconds after the flush returned ends the pass then, not after the bound`() = runTest {
        val flow = MutableSharedFlow<RecognizedWord>(extraBufferCapacity = 64)
        var flushedAt = -1L
        val source = object : RecognizedWordSource {
            override val words: Flow<RecognizedWord> = flow.asSharedFlow()
            override fun start() { backgroundScope.launch { delay(200); flow.emit(RecognizedWord("sleep")) } }
            override fun stop() = Unit
            override suspend fun stopAndFlush() {
                flushedAt = currentTime
                backgroundScope.launch { delay(20); flow.emit(RecognizedWord("twenty")); flow.emit(RecognizedWord.END) }
            }
        }
        assertEquals("sleep twenty", listenOnceFrom(source, backgroundScope) { currentTime })
        assertEquals(20L, currentTime - flushedAt)
    }

    @Test fun `a source with nothing to flush returns what it heard`() = runTest {
        val source = object : RecognizedWordSource {
            private val flow = MutableSharedFlow<RecognizedWord>(extraBufferCapacity = 64)
            override val words: Flow<RecognizedWord> = flow.asSharedFlow()
            override fun start() { backgroundScope.launch { delay(200); flow.emit(RecognizedWord("pause")) } }
            override fun stop() = Unit
        }
        assertEquals("pause", listenOnceFrom(source, backgroundScope) { currentTime })
    }

    @Test fun `silence returns null`() = runTest {
        val source = object : RecognizedWordSource {
            override val words: Flow<RecognizedWord> = MutableSharedFlow()
            override fun start() = Unit
            override fun stop() = Unit
        }
        assertEquals(null, listenOnceFrom(source, backgroundScope) { currentTime })
    }
}
