package `in`.jphe.storyvox.feature.notes.record

import `in`.jphe.storyvox.feature.voice.AudioNoteRecorder
import `in`.jphe.storyvox.feature.voice.NoteSaveFailedException
import java.io.File
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** #1911: starting, saving and abandoning a note recording by voice, over fakes of the recorder, the service and the store. */
class NoteRecordingTest {
    private val log = mutableListOf<String>()

    private class BoomError : Error("boom")

    private inner class FakeCapture(
        var startResult: Boolean = true,
        var stopResult: Long = 1234L,
        var throwOnStart: Boolean = false,
        var throwOnStop: Boolean = false,
        var errorOnStart: Boolean = false,
        var errorOnStop: Boolean = false,
        var resumeFails: Boolean = false,
    ) : NoteCapture {
        private var recording = false
        private var out: File? = null
        override val isRecording get() = recording
        var paused = false
        override val isPaused get() = paused
        override val currentOutput get() = out
        override val maxAmplitude = 0
        override fun start(outputFile: File): Boolean {
            log += "capture.start:${outputFile.name}"
            if (errorOnStart) throw BoomError()
            if (throwOnStart) throw IllegalStateException("mic")
            if (startResult) { recording = true; out = outputFile }
            return startResult
        }
        /** A take begun from the Record screen: the recorder is opened with no NoteRecording involved. */
        fun startFromScreen(file: File, paused: Boolean = false) { recording = true; out = file; this.paused = paused }
        override fun elapsedMs() = 0L
        override fun pause() = Unit
        override fun resume() { log += "capture.resume"; if (!resumeFails) paused = false }
        override fun stop(): Long {
            log += "capture.stop"
            val file = out
            recording = false
            out = null   // like the real recorder: the output is cleared by stop()
            if (errorOnStop) throw BoomError()
            if (throwOnStop) throw IllegalStateException("stop")
            return if (file != null) stopResult else -1L
        }
        override fun discard() { log += "capture.discard"; recording = false; out = null }
    }

    private inner class FakeForeground(val throwOnStart: Boolean = false) : MicForeground {
        override fun start() { log += "fg.start"; if (throwOnStart) throw IllegalStateException("fgs") }
        override fun stop() { log += "fg.stop" }
    }

    private inner class FakeStore(val throwOnSave: Boolean = false, val yieldFirst: Boolean = false) : NoteStore {
        val saved = mutableListOf<Triple<String, String, Long>>()
        override suspend fun saveRecorded(noteId: String, audioPath: String, durationMs: Long) {
            log += "store"
            if (yieldFirst) yield()
            if (throwOnSave) throw IllegalStateException("db")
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

    @Test fun `an Error from the recorder on open still stops the service before it propagates`() {
        try {
            rec(capture = FakeCapture(errorOnStart = true)).start()
            fail("the Error was swallowed")
        } catch (e: BoomError) {
            // expected
        }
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
        assertEquals(SaveOutcome.Saved, r.stopAndSave())
        assertEquals(listOf("capture.stop", "fg.stop", "store"), log)
        assertEquals(listOf(Triple("n1", "/rec/n1.m4a", 1234L)), store.saved)
    }

    @Test fun `done with nothing recording stores nothing but still stops the service`() = runBlocking {
        val store = FakeStore()
        assertEquals(SaveOutcome.NothingRecorded, rec(store = store).stopAndSave())
        assertEquals(listOf("fg.stop"), log)
        assertTrue(store.saved.isEmpty())
    }

    @Test fun `a take with no usable audio is a failed save, not stored, the service stopped`() = runBlocking {
        val store = FakeStore()
        val r = rec(capture = FakeCapture(stopResult = -1L), store = store)
        r.start()
        log.clear()
        assertEquals(SaveOutcome.Failed, r.stopAndSave())
        assertEquals(listOf("capture.stop", "fg.stop"), log)
        assertTrue(store.saved.isEmpty())
    }

    @Test fun `a recorder that throws on stop is a failed save and still stops the service`() = runBlocking {
        val store = FakeStore()
        val r = rec(capture = FakeCapture(throwOnStop = true), store = store)
        r.start()
        log.clear()
        assertEquals(SaveOutcome.Failed, r.stopAndSave())
        assertEquals(listOf("capture.stop", "fg.stop"), log)
        assertTrue(store.saved.isEmpty())
    }

    @Test fun `an Error from the recorder on stop still stops the service before it propagates`() = runBlocking {
        val r = rec(capture = FakeCapture(errorOnStop = true))
        r.start()
        log.clear()
        try {
            r.stopAndSave()
            fail("the Error was swallowed")
        } catch (e: BoomError) {
            // expected
        }
        assertEquals(listOf("capture.stop", "fg.stop"), log)
    }

    @Test fun `a store that fails is a failed save and the recorder and service are already closed`() = runBlocking {
        val r = rec(store = FakeStore(throwOnSave = true))
        r.start()
        log.clear()
        assertEquals(SaveOutcome.Failed, r.stopAndSave())
        assertEquals(listOf("capture.stop", "fg.stop", "store"), log)
    }

    @Test fun `a caller cancelled while the note is being stored still gets it stored`() = runBlocking {
        val store = FakeStore(yieldFirst = true)
        val r = rec(store = store)
        r.start()
        var outcome: SaveOutcome? = null
        val job = launch(start = CoroutineStart.UNDISPATCHED) { outcome = r.stopAndSave() }   // runs to the store's yield
        job.cancel()
        job.join()
        assertEquals(SaveOutcome.Saved, outcome)
        assertEquals(listOf(Triple("n1", "/rec/n1.m4a", 1234L)), store.saved)
    }

    @Test fun `discard drops the take and stops the service`() {
        val r = rec()
        r.start()
        log.clear()
        r.discard()
        assertEquals(listOf("capture.discard", "fg.stop"), log)
    }

    @Test fun `leaving the Record screen keeps a take the voice side started`() {
        val r = rec()
        r.start()
        log.clear()
        assertTrue(r.voiceOwns())
        assertFalse(r.abandonScreenTake())
        assertEquals(emptyList<String>(), log)
        runBlocking { assertEquals(SaveOutcome.Saved, r.stopAndSave()) }   // and a later "done" still reaches it
    }

    @Test fun `leaving the Record screen drops a take the screen started`() {
        val capture = FakeCapture()
        val r = rec(capture = capture)
        capture.startFromScreen(File("/rec/screen.m4a"))
        assertFalse(r.voiceOwns())
        assertTrue(r.abandonScreenTake())
        assertEquals(listOf("capture.discard", "fg.stop"), log)
    }

    @Test fun `a screen take the voice side claimed with take a note is kept when the screen goes`() {
        val capture = FakeCapture()
        val r = rec(capture = capture)
        capture.startFromScreen(File("/rec/screen.m4a"))
        assertTrue(r.start())
        log.clear()
        assertTrue(r.voiceOwns())
        assertFalse(r.abandonScreenTake())
        assertEquals(emptyList<String>(), log)
    }

    @Test fun `a voice take that was saved is no longer the voice side's, so a new screen take is the screen's`() = runBlocking {
        val capture = FakeCapture()
        val r = rec(capture = capture)
        r.start()
        r.stopAndSave()
        capture.startFromScreen(File("/rec/screen2.m4a"))
        log.clear()
        assertFalse(r.voiceOwns())
        assertTrue(r.abandonScreenTake())
    }

    @Test fun `with nothing recording leaving the screen touches nothing`() {
        assertFalse(rec().abandonScreenTake())
        assertEquals(emptyList<String>(), log)
    }

    @Test fun `the voice recorder is true only for a recording that really started or was saved, cancel discards, a failed save throws`() = runBlocking {
        val v = AudioNoteRecorder(rec(granted = false))
        assertFalse(v.start())
        assertFalse(v.stop())
        log.clear()
        val ok = AudioNoteRecorder(rec())
        assertTrue(ok.start())
        ok.cancel()
        assertEquals(listOf("fg.start", "capture.start:n1.m4a", "capture.discard", "fg.stop"), log)
        val failing = AudioNoteRecorder(rec(store = FakeStore(throwOnSave = true)))
        failing.start()
        try {
            failing.stop()
            fail("a failed save was reported as none recording or as saved")
        } catch (e: NoteSaveFailedException) {
            // expected
        }
    }

    @Test fun `taking a note over a paused screen take resumes it before it counts as recording`() {
        val capture = FakeCapture()
        val r = rec(capture = capture)
        capture.startFromScreen(File("/rec/screen.m4a"), paused = true)
        assertTrue(r.start())
        assertEquals(listOf("capture.resume"), log)
        assertFalse(capture.isPaused)
        assertTrue(r.voiceOwns())
    }

    @Test fun `a paused screen take that will not resume is not a recording and is not claimed`() {
        val capture = FakeCapture(resumeFails = true)
        val r = rec(capture = capture)
        capture.startFromScreen(File("/rec/screen.m4a"), paused = true)
        assertFalse(r.start())
        assertEquals(listOf("capture.resume"), log)
        assertFalse(r.voiceOwns())
    }

    @Test fun `cancelling after claiming a screen take releases the claim and keeps the take`() = runBlocking {
        val capture = FakeCapture()
        val r = rec(capture = capture)
        capture.startFromScreen(File("/rec/screen.m4a"))
        assertTrue(r.start())
        log.clear()
        AudioNoteRecorder(r).cancel()
        assertEquals(emptyList<String>(), log)
        assertTrue(capture.isRecording)
        assertFalse(r.voiceOwns())
        assertTrue(r.abandonScreenTake())   // it is the screen's again
    }

    @Test fun `cancelling a take the voice side started drops it`() {
        val r = rec()
        r.start()
        log.clear()
        r.cancelVoiceTake()
        assertEquals(listOf("capture.discard", "fg.stop"), log)
    }

    @Test fun `a note whose job cannot be queued is still saved, and the failure is reported`() = runBlocking {
        val calls = mutableListOf<String>()
        val failures = mutableListOf<Exception>()
        val store = noteStoreOf(
            upsert = { id, _, _ -> calls += "upsert:$id" },
            enqueue = { calls += "enqueue:$it"; throw IllegalStateException("workmanager") },
            onEnqueueFailed = { failures += it },
        )
        store.saveRecorded("n1", "/rec/n1.m4a", 5L)
        assertEquals(listOf("upsert:n1", "enqueue:n1"), calls)
        assertEquals(1, failures.size)
    }

    @Test fun `a note whose row cannot be written is a failed save`() = runBlocking {
        val store = noteStoreOf(upsert = { _, _, _ -> throw IllegalStateException("db") }, enqueue = { log += "enqueue" })
        val r = rec(store = store)
        r.start()
        assertEquals(SaveOutcome.Failed, r.stopAndSave())
        assertFalse(log.contains("enqueue"))
    }
}
