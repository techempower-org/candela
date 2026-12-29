package `in`.jphe.storyvox.feature.notes.record

import `in`.jphe.storyvox.feature.voice.AudioNoteRecorder
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1911: starting, saving and abandoning a note recording by voice, over fakes of the recorder, the service and the store. */
class NoteRecordingTest {
    private val log = mutableListOf<String>()

    private inner class FakeCapture(
        var startResult: Boolean = true,
        var stopResult: Long = 1234L,
        var throwOnStart: Boolean = false,
        var throwOnStop: Boolean = false,
    ) : NoteCapture {
        private var recording = false
        private var out: File? = null
        override val isRecording get() = recording
        override val isPaused = false
        override val currentOutput get() = out
        override val maxAmplitude = 0
        override fun start(outputFile: File): Boolean {
            log += "capture.start:${outputFile.name}"
            if (throwOnStart) throw IllegalStateException("mic")
            if (startResult) { recording = true; out = outputFile }
            return startResult
        }
        override fun elapsedMs() = 0L
        override fun pause() = Unit
        override fun resume() = Unit
        override fun stop(): Long {
            log += "capture.stop"
            val file = out
            recording = false
            out = null   // like the real recorder: the output is cleared by stop()
            if (throwOnStop) throw IllegalStateException("stop")
            return if (file != null) stopResult else -1L
        }
        override fun discard() { log += "capture.discard"; recording = false; out = null }
    }

    private inner class FakeForeground(val throwOnStart: Boolean = false) : MicForeground {
        override fun start() { log += "fg.start"; if (throwOnStart) throw IllegalStateException("fgs") }
        override fun stop() { log += "fg.stop" }
    }

    private inner class FakeStore : NoteStore {
        val saved = mutableListOf<Triple<String, String, Long>>()
        override suspend fun saveRecorded(noteId: String, audioPath: String, durationMs: Long) {
            log += "store"
            saved += Triple(noteId, audioPath, durationMs)
        }
    }

    private fun rec(
        capture: NoteCapture = FakeCapture(),
        fg: MicForeground = FakeForeground(),
        store: NoteStore = FakeStore(),
        granted: Boolean = true,
    ) = NoteRecording(capture, fg, store, File("/rec"), { granted }, { "n1" })

    @Test fun `with the permission a recording starts, service first, into the recordings dir`() {
        assertTrue(rec().start())
        assertEquals(listOf("fg.start", "capture.start:n1.m4a"), log)
    }

    @Test fun `without the microphone permission nothing is started`() {
        assertFalse(rec(granted = false).start())
        assertEquals(emptyList<String>(), log)
    }

    @Test fun `a recorder that does not open is not a recording and the service is stopped again`() {
        assertFalse(rec(capture = FakeCapture(startResult = false)).start())
        assertEquals(listOf("fg.start", "capture.start:n1.m4a", "fg.stop"), log)
    }

    @Test fun `a recorder that throws on open is not a recording and the service is stopped again`() {
        assertFalse(rec(capture = FakeCapture(throwOnStart = true)).start())
        assertEquals(listOf("fg.start", "capture.start:n1.m4a", "fg.stop"), log)
    }

    @Test fun `a service that cannot start means no recording and the recorder is never opened`() {
        assertFalse(rec(fg = FakeForeground(throwOnStart = true)).start())
        assertEquals(listOf("fg.start", "fg.stop"), log)
    }

    @Test fun `starting while one is recording is still a recording and opens nothing twice`() {
        val r = rec()
        assertTrue(r.start())
        log.clear()
        assertTrue(r.start())
        assertEquals(emptyList<String>(), log)
    }

    @Test fun `done stores the take under its file name, stops the recorder then the service`() = runBlocking {
        val store = FakeStore()
        val r = rec(store = store)
        r.start()
        log.clear()
        assertTrue(r.stopAndSave())
        assertEquals(listOf("capture.stop", "fg.stop", "store"), log)
        assertEquals(listOf(Triple("n1", "/rec/n1.m4a", 1234L)), store.saved)
    }

    @Test fun `done with nothing recording stores nothing and touches nothing`() = runBlocking {
        val store = FakeStore()
        assertFalse(rec(store = store).stopAndSave())
        assertEquals(emptyList<String>(), log)
        assertTrue(store.saved.isEmpty())
    }

    @Test fun `a take with no usable audio is not stored but the service is stopped`() = runBlocking {
        val store = FakeStore()
        val r = rec(capture = FakeCapture(stopResult = -1L), store = store)
        r.start()
        log.clear()
        assertFalse(r.stopAndSave())
        assertEquals(listOf("capture.stop", "fg.stop"), log)
        assertTrue(store.saved.isEmpty())
    }

    @Test fun `a recorder that throws on stop still stops the service and stores nothing`() = runBlocking {
        val store = FakeStore()
        val r = rec(capture = FakeCapture(throwOnStop = true), store = store)
        r.start()
        log.clear()
        assertFalse(r.stopAndSave())
        assertEquals(listOf("capture.stop", "fg.stop"), log)
        assertTrue(store.saved.isEmpty())
    }

    @Test fun `discard drops the take and stops the service`() {
        val r = rec()
        r.start()
        log.clear()
        r.discard()
        assertEquals(listOf("capture.discard", "fg.stop"), log)
    }

    @Test fun `the voice recorder is true only for a recording that really started or was saved, and cancel discards`() = runBlocking {
        val v = AudioNoteRecorder(rec(granted = false))
        assertFalse(v.start())
        assertFalse(v.stop())
        log.clear()
        val ok = AudioNoteRecorder(rec())
        assertTrue(ok.start())
        ok.cancel()
        assertEquals(listOf("fg.start", "capture.start:n1.m4a", "capture.discard", "fg.stop"), log)
    }
}
