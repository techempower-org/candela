package `in`.jphe.storyvox.feature.notes.record

import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The mic foreground service around a take: [start] before the recorder opens, [stop] once it is closed or failed. */
interface MicForeground {
    fun start()
    fun stop()
}

/** Where a finished take goes: a note row and its transcription job. */
fun interface NoteStore {
    suspend fun saveRecorded(noteId: String, audioPath: String, durationMs: Long)
}

/** How [NoteRecording.stopAndSave] ended. */
enum class SaveOutcome {
    /** The take is a note now. */
    Saved,
    /** Nothing was being recorded. */
    NothingRecorded,
    /** A take was stopped but not kept: no usable audio, the recorder failed, or the note could not be stored. */
    Failed,
}

/**
 * Starts, saves and abandons ONE note recording (#1911): the logic the voice command needs, over seams, so a JVM test
 * can run it. Not recording without the microphone permission; the foreground service always follows the recorder
 * (started first, stopped whenever the take ends or fails to begin, whatever the failure).
 *
 * The recorder is one shared singleton, so a take can also be started from the Record screen. [voiceOwns] says whether
 * the voice side holds the current one: the screen must not discard it when the user merely leaves the screen.
 */
class NoteRecording(
    private val capture: NoteCapture,
    private val foreground: MicForeground,
    private val store: NoteStore,
    private val recordingsDir: File,
    private val micGranted: () -> Boolean,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /** Runs the time limit of a voice-held take; null means no limit (the Record screen's own takes never have one). */
    private val scope: CoroutineScope? = null,
    /** How long a voice-held take may run with no "done" before it is stopped and saved. */
    private val capMs: Long = DEFAULT_CAP_MS,
) {
    @Volatile private var voiceFile: File? = null
    /** The take THIS side opened (not one it claimed from the screen): the only one a voice cancel may delete. */
    @Volatile private var voiceStartedFile: File? = null
    @Volatile private var capJob: Job? = null
    private val stopLock = Mutex()
    @Volatile private var capNotice: SaveOutcome? = null
    /** True while a limit stop is under way: cancelling the timer then must not cut it short. */
    @Volatile private var capRunning = false

    /** True when the voice side holds the take that is recording now (it started it, or claimed one already under way). */
    fun voiceOwns(): Boolean {
        val mine = voiceFile ?: return false
        return capture.isRecording && capture.currentOutput == mine
    }

    /** True when a recording is under way afterwards (already one counts, and the voice side then holds it). */
    fun start(): Boolean {
        if (capture.isRecording) {
            if (capture.isPaused) {
                // a paused screen take records nothing: resume it, or it is not a recording to announce
                runCatching { capture.resume() }
                if (capture.isPaused) return false
            }
            voiceFile = capture.currentOutput
            if (capJob?.isActive != true) scheduleCap()
            return true
        }
        if (!micGranted()) return false
        val file = File(recordingsDir, "${newId()}.m4a")
        var opened = false
        try {
            foreground.start()
            opened = try { capture.start(file) } catch (e: Exception) { false }
        } catch (e: Exception) {
            opened = false
        } finally {
            // whatever happened, an Error included: a service with no recorder behind it is stopped again
            if (!opened) runCatching { foreground.stop() }
        }
        if (opened) {
            voiceFile = file
            voiceStartedFile = file
            scheduleCap()
        }
        return opened
    }

    /**
     * Stops, then stores the take as a note. The service is stopped on every path. The store runs to the end even if
     * the caller is cancelled (the take is already closed), and a store that fails is [SaveOutcome.Failed].
     */
    suspend fun stopAndSave(): SaveOutcome {
        // from here the take is being closed by hand: the limit must not fire into it (a limit already running is waited for)
        cancelCap()
        return stopLock.withLock { stopAndSaveLocked() }
    }

    /** The notice of a limit stop for the next voice pass to say, once: null when none happened since the last call. */
    fun takeCapNotice(): SaveOutcome? {
        val n = capNotice
        capNotice = null
        return n
    }

    private fun scheduleCap() {
        val s = scope ?: return
        capJob?.cancel()
        capJob = s.launch {
            // The limit is on RECORDED time, by the recorder's own clock (paused spans excluded): a paused take is not
            // stopped early, and a take claimed after it had begun is limited from its own start, not from the claim.
            while (capture.isRecording) {
                val left = capMs - (runCatching { capture.elapsedMs() }.getOrDefault(0L))
                if (left <= 0L) break
                // a paused take records nothing, so its remaining time does not shrink: look again at a calm pace, not every few ms
                delay(if (capture.isPaused) maxOf(left, PAUSED_POLL_MS) else left)
            }
            capStop()
        }
    }

    private fun cancelCap() {
        if (!capRunning) capJob?.cancel()
        capJob = null
    }

    /** The limit was reached with no "done": stop and save the take, and keep a notice for the next pass. */
    private suspend fun capStop() {
        capRunning = true
        try {
            val outcome = stopLock.withLock {
                // only a take the voice side still holds; one that ended or was handed back to the screen is left alone
                if (!capture.isRecording || !voiceOwns()) SaveOutcome.NothingRecorded else stopAndSaveLocked()
            }
            if (outcome != SaveOutcome.NothingRecorded) capNotice = outcome
        } finally {
            capRunning = false
        }
    }

    private suspend fun stopAndSaveLocked(): SaveOutcome {
        if (!capture.isRecording) {
            runCatching { foreground.stop() }
            return SaveOutcome.NothingRecorded
        }
        // the file is read BEFORE stop(), which clears it; the note id is its name, so it survives a lost instance
        val file = capture.currentOutput
        val durationMs = try {
            capture.stop()
        } catch (e: Exception) {
            -1L
        } finally {
            runCatching { foreground.stop() }
        }
        voiceFile = null
        voiceStartedFile = null
        val noteId = file?.nameWithoutExtension
        if (durationMs < 0L || file == null || noteId == null) return SaveOutcome.Failed
        return withContext(NonCancellable) {
            try {
                store.saveRecorded(noteId, file.absolutePath, durationMs)
                SaveOutcome.Saved
            } catch (e: Exception) {
                SaveOutcome.Failed
            }
        }
    }

    /**
     * The Close button of the Record screen: the user drops what the screen shows, a take the voice side holds included
     * (leaving the screen by Back does not, see [abandonScreenTake]). True when a take was dropped; a take that is
     * already being stored is not dropped.
     */
    fun closeScreen(): Boolean {
        if (!capture.isRecording) return false
        return tryDiscard()
    }

    /**
     * Opens a take for the Record screen only when no save is under way, and holds the save lock while it does: a take
     * opened beside a save would be one that Close cannot drop (its drop skips while a save holds the lock). False when a
     * save is under way (null: nothing was opened, the caller shows that it is busy) or when [open] says it did not open
     * one (false). [open] runs under the lock and is the plain, non-suspending start (service, then recorder), so a save
     * never waits on anything slower than that start.
     */
    fun tryOpenScreenTake(open: () -> Boolean): Boolean? {
        if (!stopLock.tryLock()) return null
        try {
            return open()
        } finally {
            stopLock.unlock()
        }
    }

    /** True while a voice save is storing a note. For display only: it decides nothing about a take (a peek can be stale). */
    fun saveInProgress(): Boolean = stopLock.isLocked

    /** Abandons the take without saving anything. A take that is already closed and being stored is not the caller's to abandon. */
    fun discard() {
        tryDiscard()
    }

    /**
     * [discard], reporting whether it ran. It takes the save lock itself for the whole drop: a save that is under way
     * (the limit's or a "done") holds it, so the drop is skipped; one that starts meanwhile waits and then finds nothing
     * recording, so a note is never saved while its file is being deleted.
     */
    private fun tryDiscard(): Boolean {
        if (!stopLock.tryLock()) return false
        try {
            discardLocked()
        } finally {
            stopLock.unlock()
        }
        return true
    }

    /** The drop itself: the caller holds [stopLock] (it is not reentrant, so nothing in here may take it). */
    private fun discardLocked() {
        cancelCap()
        voiceFile = null
        voiceStartedFile = null
        runCatching { capture.discard() }
        runCatching { foreground.stop() }
    }

    /**
     * The voice pass cannot go on with its take (it could not tell the user): drops a take THIS side started, and only
     * releases the claim on one it took over from the Record screen, which goes on recording there.
     */
    suspend fun cancelVoiceTake(): Boolean {
        cancelCap()
        // Under the save lock: a "done" or limit save that is under way finishes first and leaves nothing recording, so the
        // caller resumes its book; the answer is what is still recording after this call's own work, never a peek taken
        // beside a save (one that has stopped the recorder but not yet stored the note would otherwise read "recording").
        return stopLock.withLock {
            val started = voiceStartedFile
            voiceFile = null
            voiceStartedFile = null
            if (started != null && capture.isRecording && capture.currentOutput == started) discardLocked()
            // still recording: a screen take that was only claimed is released here, not dropped
            capture.isRecording
        }
    }

    /**
     * The Record screen was torn down: drops a take that is recording and was NOT started or claimed by voice (a screen
     * take with no screen is a mic service running with no UI); leaves a voice take alone. True when it dropped one.
     */
    fun abandonScreenTake(): Boolean {
        if (!capture.isRecording || voiceOwns()) return false
        return tryDiscard()
    }
}

/** How often the limit timer looks again at a take that is paused (it records nothing meanwhile). */
private const val PAUSED_POLL_MS: Long = 500L

/** How long a voice-held take may run with no "done" (10 minutes); a later setting replaces this value. */
const val DEFAULT_CAP_MS: Long = 10 * 60 * 1000L

/**
 * The [NoteStore] over the two real steps: the note row, then its transcription job. The row is the note: a job that
 * cannot be queued (WorkManager not ready) leaves a PENDING note the transcription prompt can pick up, so it is
 * reported through [onEnqueueFailed] and the take still counts as saved.
 */
fun noteStoreOf(
    upsert: suspend (noteId: String, audioPath: String, durationMs: Long) -> Unit,
    enqueue: (noteId: String) -> Unit,
    onEnqueueFailed: (Exception) -> Unit = {},
): NoteStore = NoteStore { noteId, audioPath, durationMs ->
    upsert(noteId, audioPath, durationMs)
    try {
        enqueue(noteId)
    } catch (e: Exception) {
        onEnqueueFailed(e)
    }
}
