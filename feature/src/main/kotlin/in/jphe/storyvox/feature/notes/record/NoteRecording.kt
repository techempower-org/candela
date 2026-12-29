package `in`.jphe.storyvox.feature.notes.record

import java.io.File
import java.util.UUID
import kotlinx.coroutines.NonCancellable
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
) {
    @Volatile private var voiceFile: File? = null

    /** True when the voice side holds the take that is recording now (it started it, or claimed one already under way). */
    fun voiceOwns(): Boolean {
        val mine = voiceFile ?: return false
        return capture.isRecording && capture.currentOutput == mine
    }

    /** True when a recording is under way afterwards (already one counts, and the voice side then holds it). */
    fun start(): Boolean {
        if (capture.isRecording) {
            voiceFile = capture.currentOutput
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
        if (opened) voiceFile = file
        return opened
    }

    /**
     * Stops, then stores the take as a note. The service is stopped on every path. The store runs to the end even if
     * the caller is cancelled (the take is already closed), and a store that fails is [SaveOutcome.Failed].
     */
    suspend fun stopAndSave(): SaveOutcome {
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

    /** Abandons the take without saving anything. */
    fun discard() {
        voiceFile = null
        runCatching { capture.discard() }
        runCatching { foreground.stop() }
    }

    /** Drops the take (the earlier behaviour). */
    fun cancelVoiceTake() { discard() }

    /**
     * The Record screen was torn down: drops a take that is recording and was NOT started or claimed by voice (a screen
     * take with no screen is a mic service running with no UI); leaves a voice take alone. True when it dropped one.
     */
    fun abandonScreenTake(): Boolean {
        if (!capture.isRecording || voiceOwns()) return false
        discard()
        return true
    }
}

/** The store over the two steps (the earlier behaviour: the job failing fails the whole save). */
fun noteStoreOf(
    upsert: suspend (noteId: String, audioPath: String, durationMs: Long) -> Unit,
    enqueue: (noteId: String) -> Unit,
    onEnqueueFailed: (Exception) -> Unit = {},
): NoteStore = NoteStore { noteId, audioPath, durationMs ->
    upsert(noteId, audioPath, durationMs)
    enqueue(noteId)
}
