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

/**
 * Starts, saves and abandons ONE note recording (#1911): the logic the voice command needs, over seams, so a JVM test
 * can run it. Not recording without the microphone permission; the foreground service always follows the recorder
 * (started first, stopped whenever the take ends or fails to begin).
 */
class NoteRecording(
    private val capture: NoteCapture,
    private val foreground: MicForeground,
    private val store: NoteStore,
    private val recordingsDir: File,
    private val micGranted: () -> Boolean,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    /** True when a recording is under way afterwards (already one counts). */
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

    /** Stops, then stores the take as a note; false when nothing was recording or the take had no usable audio. */
    suspend fun stopAndSave(): Boolean {
        if (!capture.isRecording) return false
        // the file is read BEFORE stop(), which clears it; the note id is its name, so it survives a lost instance
        val file = capture.currentOutput
        val durationMs = try { capture.stop() } catch (e: Exception) { -1L }
        runCatching { foreground.stop() }
        val noteId = file?.nameWithoutExtension
        if (durationMs < 0L || file == null || noteId == null) return false
        store.saveRecorded(noteId, file.absolutePath, durationMs)
        return true
    }

    /** Abandons the take without saving anything. */
    fun discard() {
        runCatching { capture.discard() }
        runCatching { foreground.stop() }
    }
}
