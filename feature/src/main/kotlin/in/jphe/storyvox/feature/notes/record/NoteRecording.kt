package `in`.jphe.storyvox.feature.notes.record

import java.io.File
import java.util.UUID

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
    fun voiceOwns(): Boolean = false

    fun start(): Boolean {
        if (capture.isRecording) return true
        if (!micGranted()) return false
        val file = File(recordingsDir, "${newId()}.m4a")
        try {
            foreground.start()
        } catch (e: Exception) {
            runCatching { foreground.stop() }
            return false
        }
        val started = try { capture.start(file) } catch (e: Exception) { false }
        if (!started) {
            runCatching { foreground.stop() }
            return false
        }
        return true
    }

    suspend fun stopAndSave(): SaveOutcome {
        if (!capture.isRecording) return SaveOutcome.NothingRecorded
        val file = capture.currentOutput
        val durationMs = try { capture.stop() } catch (e: Exception) { -1L }
        runCatching { foreground.stop() }
        val noteId = file?.nameWithoutExtension
        if (durationMs < 0L || file == null || noteId == null) return SaveOutcome.NothingRecorded
        store.saveRecorded(noteId, file.absolutePath, durationMs)
        return SaveOutcome.Saved
    }

    fun discard() {
        runCatching { capture.discard() }
        runCatching { foreground.stop() }
    }

    fun abandonScreenTake(): Boolean = false
}
