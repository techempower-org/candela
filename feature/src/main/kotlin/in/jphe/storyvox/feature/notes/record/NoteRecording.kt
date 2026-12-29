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
    fun start(): Boolean = false

    /** Stops, then stores the take as a note; false when nothing was recording or the take had no usable audio. */
    suspend fun stopAndSave(): Boolean = false

    /** Abandons the take without saving anything. */
    fun discard() {}
}
