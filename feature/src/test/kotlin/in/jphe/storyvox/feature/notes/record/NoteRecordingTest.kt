package `in`.jphe.storyvox.feature.notes.record

import `in`.jphe.storyvox.feature.voice.AudioNoteRecorder
import `in`.jphe.storyvox.feature.voice.NoteCapNotice
import `in`.jphe.storyvox.feature.voice.NoteSaveFailedException
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.coroutines.ContinuationInterceptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** #1911: starting, saving and abandoning a note recording by voice, over fakes of the recorder, the service and the store. */
@OptIn(ExperimentalCoroutinesApi::class)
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
            if (startResult) { recording = true; out = outputFile; startedAt = clock(); pausedAccum = 0L }
            return startResult
        }
        /** A take begun from the Record screen: the recorder is opened with no NoteRecording involved. */
        fun startFromScreen(file: File, paused: Boolean = false) {
            recording = true; out = file; this.paused = paused
            startedAt = clock(); pausedAccum = 0L; pausedAt = startedAt
        }
        /** Virtual time of the test's scheduler (set by [rec] when it is given a test scope); the recorder's own clock runs on it. */
        var clock: () -> Long = { 0L }
        private var startedAt = 0L
        private var pausedAt = 0L
        private var pausedAccum = 0L
        /** Recorded time, paused spans excluded, like the real recorder's. */
        var elapsedReads = 0
        override fun elapsedMs(): Long = if (!recording.also { elapsedReads++ }) 0L else (if (paused) pausedAt else clock()) - startedAt - pausedAccum
        override fun pause() { if (recording && !paused) { paused = true; pausedAt = clock() } }
        override fun resume() {
            log += "capture.resume"
            if (!resumeFails) { if (paused) pausedAccum += clock() - pausedAt; paused = false }
        }
        /** Runs inside stop(), while the recorder still reports recording: a stop takes real time. */
        var onStop: (() -> Unit)? = null
        override fun stop(): Long {
            log += "capture.stop"
            onStop?.invoke()
            val file = out
            recording = false
            out = null   // like the real recorder: the output is cleared by stop()
            if (errorOnStop) throw BoomError()
            if (throwOnStop) throw IllegalStateException("stop")
            return if (file != null) stopResult else -1L
        }
        var onDiscard: (() -> Unit)? = null
        override fun discard() { onDiscard?.invoke(); log += "capture.discard"; recording = false; out = null }
    }

    private inner class FakeForeground(val throwOnStart: Boolean = false) : MicForeground {
        override fun start() { log += "fg.start"; if (throwOnStart) throw IllegalStateException("fgs") }
        override fun stop() { log += "fg.stop" }
    }

    private inner class FakeStore(val throwOnSave: Boolean = false, val yieldFirst: Boolean = false, val delayMs: Long = 0L) : NoteStore {
        val saved = mutableListOf<Triple<String, String, Long>>()
        override suspend fun saveRecorded(noteId: String, audioPath: String, durationMs: Long) {
            log += "store"
            if (yieldFirst) yield()
            if (delayMs > 0L) delay(delayMs)
            if (throwOnSave) throw IllegalStateException("db")
            saved += Triple(noteId, audioPath, durationMs)
        }
    }

    private fun rec(
        capture: NoteCapture = FakeCapture(),
        fg: MicForeground = FakeForeground(),
        store: NoteStore = FakeStore(),
        granted: Boolean = true,
        scope: CoroutineScope? = null,
        capMs: Long = 1_000L,
    ): NoteRecording {
        (capture as? FakeCapture)?.clock = {
            val ctx = scope?.coroutineContext
            (ctx?.get(TestCoroutineScheduler) ?: (ctx?.get(ContinuationInterceptor) as? TestDispatcher)?.scheduler)?.currentTime ?: 0L
        }
        return NoteRecording(capture, fg, store, File("/rec"), { granted }, { "n1" }, scope, capMs)
    }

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

    @Test fun `cancelling a take the voice side started drops it`() = runBlocking {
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

    @Test fun `a voice take with no done is stopped and saved at the limit, the service stopped, a notice kept once`() = runTest {
        val store = FakeStore()
        val r = rec(store = store, scope = backgroundScope, capMs = 1_000L)
        r.start()
        log.clear()
        advanceTimeBy(999)
        runCurrent()
        assertEquals(emptyList<String>(), log)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("capture.stop", "fg.stop", "store"), log)
        assertEquals(1, store.saved.size)
        assertEquals(SaveOutcome.Saved, r.takeCapNotice())
        assertNull(r.takeCapNotice())
        assertFalse(r.voiceOwns())
    }

    @Test fun `done before the limit means the limit never fires`() = runTest {
        val store = FakeStore()
        val r = rec(store = store, scope = backgroundScope, capMs = 1_000L)
        r.start()
        advanceTimeBy(500)
        assertEquals(SaveOutcome.Saved, r.stopAndSave())
        log.clear()
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(emptyList<String>(), log)
        assertEquals(1, store.saved.size)
        assertNull(r.takeCapNotice())
    }

    @Test fun `a take the screen started has no limit`() = runTest {
        val capture = FakeCapture()
        val r = rec(capture = capture, scope = backgroundScope, capMs = 1_000L)
        capture.startFromScreen(File("/rec/screen.m4a"))
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(emptyList<String>(), log)
        assertTrue(capture.isRecording)
    }

    @Test fun `a screen take claimed after a done gets its own limit, not the finished take's old deadline`() = runTest {
        val capture = FakeCapture()
        val store = FakeStore()
        val r = rec(capture = capture, store = store, scope = backgroundScope, capMs = 1_000L)
        r.start()
        advanceTimeBy(600)
        assertEquals(SaveOutcome.Saved, r.stopAndSave())
        capture.startFromScreen(File("/rec/screen.m4a"))
        assertTrue(r.start())            // claimed at 600 ms: its limit is 1600 ms
        log.clear()
        advanceTimeBy(400)               // 1000 ms, the finished take's old deadline
        runCurrent()
        assertEquals(emptyList<String>(), log)
        assertTrue(capture.isRecording)
        advanceTimeBy(599)               // 1599 ms
        runCurrent()
        assertEquals(emptyList<String>(), log)
        advanceTimeBy(1)                 // 1600 ms: claim time + cap
        runCurrent()
        assertEquals(listOf("capture.stop", "fg.stop", "store"), log)
        assertEquals(2, store.saved.size)
    }

    @Test fun `a discard that arrives while the take is being stored does not touch the recorder or the save`() = runTest {
        val store = FakeStore(delayMs = 5_000L)
        val r = rec(store = store)
        r.start()
        var outcome: SaveOutcome? = null
        val job = launch(start = CoroutineStart.UNDISPATCHED) { outcome = r.stopAndSave() }   // runs to the store's delay
        log.clear()
        r.discard()
        assertEquals(emptyList<String>(), log)
        advanceTimeBy(5_000)
        job.join()
        assertEquals(SaveOutcome.Saved, outcome)
        assertEquals(1, store.saved.size)
    }

    @Test fun `a save that starts while a discard is under way waits and finds nothing, so no note is saved without its audio`() = runTest {
        val capture = FakeCapture()
        val store = FakeStore()
        val r = rec(capture = capture, store = store)
        r.start()
        var outcome: SaveOutcome? = null
        var job: Job? = null
        // the interleaving: a save (the limit's, or a "done") begins inside discard(), after discard() looked at the lock
        capture.onDiscard = { job = launch(start = CoroutineStart.UNDISPATCHED) { outcome = r.stopAndSave() } }
        r.discard()
        job!!.join()
        assertEquals(SaveOutcome.NothingRecorded, outcome)
        assertEquals(0, store.saved.size)
        assertFalse(log.contains("store"))
    }

    @Test fun `closing the screen on a voice take discards it, stops the service and the limit never fires`() = runTest {
        val r = rec(scope = backgroundScope, capMs = 1_000L)
        r.start()
        log.clear()
        assertTrue(r.closeScreen())
        assertEquals(listOf("capture.discard", "fg.stop"), log)
        assertFalse(r.voiceOwns())
        log.clear()
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(emptyList<String>(), log)
        assertEquals(SaveOutcome.NothingRecorded, r.stopAndSave())
        assertNull(r.takeCapNotice())
    }

    @Test fun `closing the screen on a take the screen started discards it too`() {
        val capture = FakeCapture()
        val r = rec(capture = capture)
        capture.startFromScreen(File("/rec/screen.m4a"))
        assertTrue(r.closeScreen())
        assertEquals(listOf("capture.discard", "fg.stop"), log)
        assertFalse(capture.isRecording)
    }

    @Test fun `closing the screen with nothing recording does nothing`() {
        assertFalse(rec().closeScreen())
        assertEquals(emptyList<String>(), log)
    }

    @Test fun `closing the screen while the take is being stored leaves the save alone`() = runTest {
        val store = FakeStore(delayMs = 5_000L)
        val r = rec(store = store)
        r.start()
        var outcome: SaveOutcome? = null
        val job = launch(start = CoroutineStart.UNDISPATCHED) { outcome = r.stopAndSave() }
        log.clear()
        assertFalse(r.closeScreen())
        assertEquals(emptyList<String>(), log)
        advanceTimeBy(5_000)
        job.join()
        assertEquals(SaveOutcome.Saved, outcome)
    }

    @Test fun `cancelling a voice take reports that a claimed screen take goes on recording`() = runBlocking {
        val capture = FakeCapture()
        val r = rec(capture = capture)
        capture.startFromScreen(File("/rec/screen.m4a"))
        assertTrue(r.start())
        assertTrue(r.cancelVoiceTake())
        assertTrue(capture.isRecording)
    }

    @Test fun `a cancel that arrives while a done-save is stopping the recorder waits for it and reports nothing still recording`() = runTest {
        val capture = FakeCapture()
        val store = FakeStore()
        val r = rec(capture = capture, store = store)
        assertTrue(r.start())
        var answer: Boolean? = null
        var cancelJob: Job? = null
        // the interleaving: the loop's cancel comes in while the save holds the lock and the recorder is still stopping
        capture.onStop = { cancelJob = launch(start = CoroutineStart.UNDISPATCHED) { answer = r.cancelVoiceTake() } }
        assertEquals(SaveOutcome.Saved, r.stopAndSave())
        cancelJob!!.join()
        assertEquals(false, answer)
        assertEquals(1, store.saved.size)
        assertFalse(log.contains("capture.discard"))
    }

    @Test fun `a cancel that arrives while the time limit is stopping the take waits for it and reports nothing still recording`() = runTest {
        val capture = FakeCapture()
        val store = FakeStore()
        val r = rec(capture = capture, store = store, scope = backgroundScope, capMs = 1_000L)
        assertTrue(r.start())
        var answer: Boolean? = null
        var cancelJob: Job? = null
        capture.onStop = { cancelJob = launch(start = CoroutineStart.UNDISPATCHED) { answer = r.cancelVoiceTake() } }
        advanceTimeBy(1_001)
        runCurrent()
        cancelJob!!.join()
        assertEquals(false, answer)
        assertEquals(1, store.saved.size)
        assertEquals(SaveOutcome.Saved, r.takeCapNotice())
    }

    @Test fun `cancelling a take voice started drops it and reports nothing still recording`() = runBlocking {
        val capture = FakeCapture()
        val r = rec(capture = capture)
        assertTrue(r.start())
        assertFalse(r.cancelVoiceTake())
        assertFalse(capture.isRecording)
    }

    @Test fun `cancelling with nothing recording reports nothing`() = runBlocking {
        assertFalse(rec().cancelVoiceTake())
    }

    @Test fun `the voice recorder passes the still-recording answer on`() = runBlocking {
        val capture = FakeCapture()
        val r = rec(capture = capture)
        capture.startFromScreen(File("/rec/screen.m4a"))
        r.start()
        assertTrue(AudioNoteRecorder(r).cancel())
    }

    @Test fun `a screen take the voice side claimed gets the limit`() = runTest {
        val capture = FakeCapture()
        val store = FakeStore()
        val r = rec(capture = capture, store = store, scope = backgroundScope, capMs = 1_000L)
        capture.startFromScreen(File("/rec/screen.m4a"))
        assertTrue(r.start())
        log.clear()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf("capture.stop", "fg.stop", "store"), log)
    }

    @Test fun `a limit stop whose save fails leaves a failed notice`() = runTest {
        val r = rec(store = FakeStore(throwOnSave = true), scope = backgroundScope, capMs = 1_000L)
        r.start()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(SaveOutcome.Failed, r.takeCapNotice())
    }

    @Test fun `a limit reached while done is already saving does not save twice`() = runTest {
        val store = FakeStore(delayMs = 5_000L)
        val r = rec(store = store, scope = backgroundScope, capMs = 1_000L)
        r.start()
        var outcome: SaveOutcome? = null
        val job = launch(start = CoroutineStart.UNDISPATCHED) { outcome = r.stopAndSave() }   // runs to the store's wait
        advanceTimeBy(10_000)
        runCurrent()
        job.join()
        assertEquals(SaveOutcome.Saved, outcome)
        assertEquals(1, store.saved.size)
        assertEquals(1, log.count { it == "capture.stop" })
        assertNull(r.takeCapNotice())
    }

    @Test fun `done arriving while the limit is already saving waits and does not save twice`() = runTest {
        val store = FakeStore(delayMs = 5_000L)
        val r = rec(store = store, scope = backgroundScope, capMs = 1_000L)
        r.start()
        advanceTimeBy(1_000)
        runCurrent()   // the limit fires and is waiting in the store
        var second: SaveOutcome? = null
        val job = launch { second = r.stopAndSave() }
        advanceTimeBy(10_000)
        runCurrent()
        job.join()
        assertEquals(SaveOutcome.NothingRecorded, second)
        assertEquals(1, store.saved.size)
        assertEquals(1, log.count { it == "capture.stop" })
        assertEquals(SaveOutcome.Saved, r.takeCapNotice())
    }

    @Test fun `the limit counts recorded time, so a paused take is not stopped at the wall-clock limit`() = runTest {
        val capture = FakeCapture()
        val store = FakeStore()
        val r = rec(capture = capture, store = store, scope = backgroundScope, capMs = 1_000L)
        assertTrue(r.start())
        advanceTimeBy(400)
        runCurrent()
        capture.pause()                      // 400 ms recorded
        advanceTimeBy(500)
        runCurrent()
        capture.resume()                     // paused 500 ms, now t = 900
        advanceTimeBy(200)
        runCurrent()                         // t = 1100, only 600 ms recorded
        assertTrue(capture.isRecording)
        assertEquals(0, store.saved.size)
        advanceTimeBy(500)
        runCurrent()                         // t = 1600, 1100 ms recorded: stopped at 1000 recorded
        assertFalse(capture.isRecording)
        assertEquals(1, store.saved.size)
        assertEquals(SaveOutcome.Saved, r.takeCapNotice())
    }

    @Test fun `a take paused near the limit is not polled in a tight loop, and still ends at the limit once resumed`() = runTest {
        val capture = FakeCapture()
        val r = rec(capture = capture, store = FakeStore(), scope = backgroundScope, capMs = 1_000L)
        assertTrue(r.start())
        advanceTimeBy(990)
        runCurrent()
        capture.pause()                      // 990 ms recorded, 10 ms left
        val before = capture.elapsedReads
        advanceTimeBy(400)
        runCurrent()                         // t = 1390: a 10 ms poll would have read the clock about forty times
        assertTrue("clock reads while paused: ${capture.elapsedReads - before}", capture.elapsedReads - before <= 2)
        capture.resume()
        advanceTimeBy(300)
        runCurrent()
        assertFalse(capture.isRecording)
    }

    @Test fun `a claimed take is limited from its own start, not from the claim`() = runTest {
        val capture = FakeCapture()
        val store = FakeStore()
        capture.startFromScreen(File("/rec/screen.m4a"))
        val r = rec(capture = capture, store = store, scope = backgroundScope, capMs = 1_000L)
        advanceTimeBy(800)
        runCurrent()
        assertTrue(r.start())                // claimed at t = 800, 800 ms already recorded
        advanceTimeBy(300)
        runCurrent()                         // t = 1100
        assertFalse(capture.isRecording)
        assertEquals(1, store.saved.size)
        assertEquals(SaveOutcome.Saved, r.takeCapNotice())
    }

    @Test fun `cancelling the voice take cancels its limit`() = runTest {
        val r = rec(scope = backgroundScope, capMs = 1_000L)
        r.start()
        r.cancelVoiceTake()
        log.clear()
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(emptyList<String>(), log)
        assertNull(r.takeCapNotice())
    }

    @Test fun `the voice recorder hands the limit notice on, once`() = runTest {
        val r = rec(scope = backgroundScope, capMs = 1_000L)
        r.start()
        advanceTimeBy(1_000)
        runCurrent()
        val v = AudioNoteRecorder(r)
        assertEquals(NoteCapNotice.Saved, v.capNotice())
        assertNull(v.capNotice())
    }
}
