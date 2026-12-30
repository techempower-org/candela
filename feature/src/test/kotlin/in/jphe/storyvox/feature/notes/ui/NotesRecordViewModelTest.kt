package `in`.jphe.storyvox.feature.notes.ui

import `in`.jphe.storyvox.data.notes.NoteDao
import `in`.jphe.storyvox.data.notes.NoteEntity
import `in`.jphe.storyvox.data.notes.NotesRepository
import `in`.jphe.storyvox.feature.notes.record.MicForeground
import `in`.jphe.storyvox.feature.notes.record.NoteCapture
import `in`.jphe.storyvox.feature.notes.record.NoteRecording
import `in`.jphe.storyvox.feature.notes.record.NoteStore
import `in`.jphe.storyvox.feature.notes.record.SaveOutcome
import `in`.jphe.storyvox.feature.notes.record.TranscriptionEnqueuer
import java.io.File
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.time.Duration.Companion.seconds

/**
 * #1911: the Record screen's view model over fakes of the recorder, the mic service and the transcription queue, with
 * the real [NotesRepository] over an in-memory dao. A take the voice side starts or ends shows on the screen, and Back
 * and Close treat a voice take differently.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NotesRecordViewModelTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val log = mutableListOf<String>()

    private class FakeCapture : NoteCapture {
        var recording = false
        private var out: File? = null
        override val isRecording get() = recording
        override val isPaused = false
        override val currentOutput get() = out
        override val maxAmplitude get() = 8000
        override fun start(outputFile: File): Boolean { recording = true; out = outputFile; return true }
        override fun elapsedMs() = 0L
        override fun pause() = Unit
        override fun resume() = Unit
        override fun stop(): Long {
            val f = out
            recording = false
            out = null
            return if (f != null) 1234L else -1L
        }
        override fun discard() { recording = false; out = null }
    }

    private class Harness(
        val vm: NotesRecordViewModel,
        val recording: NoteRecording,
        val capture: FakeCapture,
        val dao: FakeNoteDao,
        /** Completed at once unless the harness was built gated: a gated store waits for it. */
        val gate: CompletableDeferred<Unit>,
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun harness(capture: FakeCapture = FakeCapture(), gated: Boolean = false): Harness {
        val foreground = object : MicForeground {
            override fun start() { log += "fg.start" }
            override fun stop() { log += "fg.stop" }
        }
        val dao = FakeNoteDao()
        val gate = CompletableDeferred<Unit>()
        if (!gated) gate.complete(Unit)
        val gatedDao = object : NoteDao by dao {
            override suspend fun upsert(note: NoteEntity) {
                gate.await()
                dao.upsert(note)
            }
        }
        val recording = NoteRecording(
            capture = capture,
            foreground = foreground,
            store = NoteStore { _, _, _ ->
                gate.await()
                log += "store"
            },
            recordingsDir = tmp.root,
            micGranted = { true },
            newId = { "n1" },
        )
        val vm = NotesRecordViewModel(
            capture,
            NotesRepository(gatedDao, tmp.root),
            TranscriptionEnqueuer { log += "enqueue:$it" },
            tmp.root,
            recording,
            foreground,
        )
        return Harness(vm, recording, capture, dao, gate)
    }

    /**
     * The screen's ticker runs for the view model's whole life, so a test cancels the view model's scope at its end:
     * runTest otherwise runs the shared scheduler until it is idle, which an endless ticker never lets it be.
     */
    private fun vmTest(capture: FakeCapture = FakeCapture(), gated: Boolean = false, body: suspend TestScope.(Harness) -> Unit) = runTest(timeout = 30.seconds) {
        val h = harness(capture, gated)
        try {
            body(h)
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    @Test fun `a take the voice side starts while the screen is open shows on the screen`() = vmTest { h ->
        advanceTimeBy(300)
        runCurrent()
        assertFalse(h.vm.uiState.value.isRecording)
        assertTrue(h.recording.start())
        advanceTimeBy(300)
        runCurrent()
        assertTrue(h.vm.uiState.value.isRecording)
    }

    @Test fun `a take that ends elsewhere clears the screen`() = vmTest { h ->
        assertTrue(h.recording.start())
        advanceTimeBy(300)
        runCurrent()
        assertTrue(h.vm.uiState.value.isRecording)
        assertEquals(SaveOutcome.Saved, h.recording.stopAndSave())
        advanceTimeBy(300)
        runCurrent()
        assertFalse(h.vm.uiState.value.isRecording)
    }

    @Test fun `a screen opened during a take attaches to it at once`() {
        val capture = FakeCapture()
        capture.start(File(tmp.root, "x.m4a"))
        runTest {
            val h = harness(capture)
            try {
                assertTrue(h.vm.uiState.value.isRecording)
            } finally {
                h.vm.viewModelScope.cancel()
            }
        }
    }

    @Test fun `Back leaves a voice take recording, Close drops it`() = vmTest { h ->
        assertTrue(h.recording.start())
        advanceTimeBy(300)
        runCurrent()
        h.vm.cancel()
        assertTrue(h.capture.recording)
        assertFalse(h.vm.uiState.value.isRecording)
        log.clear()
        h.vm.close()
        assertFalse(h.capture.recording)
        assertTrue(log.contains("fg.stop"))
    }

    @Test fun `the screen's own take still starts and saves a note with its transcription queued`() = vmTest { h ->
        h.vm.start()
        assertTrue(h.capture.recording)
        advanceTimeBy(300)
        runCurrent()
        assertTrue(h.vm.uiState.value.isRecording)
        h.vm.stopAndSave()
        advanceTimeBy(300)
        runCurrent()
        assertEquals(1, h.dao.all().size)
        assertTrue(log.any { it.startsWith("enqueue:") })
        assertFalse(h.vm.uiState.value.isRecording)
        assertFalse(h.vm.uiState.value.isSaving)
    }

    @Test fun `a take replaced within one tick starts the waveform again`() = vmTest { h ->
        assertTrue(h.recording.start())
        advanceTimeBy(300)
        runCurrent()
        assertTrue(h.vm.uiState.value.amplitudes.size >= 2)
        // the voice side drops one take and opens another between two ticks: the screen never saw it stop
        h.capture.discard()
        h.capture.start(File(tmp.root, "other.m4a"))
        advanceTimeBy(100)
        runCurrent()
        assertEquals(1, h.vm.uiState.value.amplitudes.size)
    }

    @Test fun `the ticker leaves the saving state alone while another take runs`() = vmTest(gated = true) { h ->
        h.vm.start()
        advanceTimeBy(300)
        runCurrent()
        h.vm.stopAndSave()
        runCurrent()
        assertTrue(h.vm.uiState.value.isSaving)
        // a voice take opens while the note is still being stored
        assertTrue(h.recording.start())
        advanceTimeBy(300)
        runCurrent()
        assertTrue(h.vm.uiState.value.isSaving)
        assertFalse(h.vm.uiState.value.isRecording)
        h.gate.complete(Unit)
        advanceTimeBy(100)
        runCurrent()
        assertFalse(h.vm.uiState.value.isSaving)
    }

    @Test fun `Start is refused while a voice save is under way, so Close leaves nothing recording`() = vmTest(gated = true) { h ->
        assertTrue(h.recording.start())
        val save = launch { h.recording.stopAndSave() }
        runCurrent()                       // the save holds its lock and waits at the store
        advanceTimeBy(300)
        runCurrent()                       // the ticker has cleared the screen, so Start shows again
        assertFalse(h.vm.uiState.value.isRecording)
        try {
            h.vm.start()
            // a refused Start is not silent: the screen shows its saving state, which disables the record button
            assertTrue(h.vm.uiState.value.isSaving)
            h.vm.close()
            assertFalse(h.capture.recording)
        } finally {
            // a failed assertion must not leave the parked save behind: runTest would wait for it for ever
            h.gate.complete(Unit)
            advanceTimeBy(100)
            runCurrent()
            save.join()
        }
        assertFalse(h.capture.recording)
    }

    @Test fun `Close on the screen's own take, with no save under way, still stops it`() = vmTest { h ->
        h.vm.start()
        assertTrue(h.capture.recording)
        h.vm.close()
        assertFalse(h.capture.recording)
        assertFalse(h.vm.uiState.value.isRecording)
    }

    @Test fun `a refused Start leaves the saving state once the voice save is done, and Start works again`() = vmTest(gated = true) { h ->
        assertTrue(h.recording.start())
        val save = launch { h.recording.stopAndSave() }
        runCurrent()
        advanceTimeBy(300)
        runCurrent()
        try {
            h.vm.start()
        } finally {
            h.gate.complete(Unit)
            advanceTimeBy(300)
            runCurrent()
            save.join()
        }
        assertFalse(h.vm.uiState.value.isSaving)
        assertFalse(h.capture.recording)
        h.vm.start()
        assertTrue(h.capture.recording)
        assertTrue(h.vm.uiState.value.isRecording)
    }
}
