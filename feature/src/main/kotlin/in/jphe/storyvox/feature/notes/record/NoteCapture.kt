package `in`.jphe.storyvox.feature.notes.record

import java.io.File

/**
 * What a note recording needs from the microphone recorder (#1911). [AudioRecorder] is the one implementation; the
 * interface exists so the code that starts and saves a take can run in a JVM test against a fake.
 */
interface NoteCapture {
    val isRecording: Boolean
    val isPaused: Boolean
    /** The file being written, or null when not recording; read it BEFORE [stop], which clears it. */
    val currentOutput: File?
    val maxAmplitude: Int
    fun start(outputFile: File): Boolean
    fun elapsedMs(): Long
    fun pause()
    fun resume()
    /** Stops and finalises; the duration in ms, or -1 when there is no usable audio. */
    fun stop(): Long
    fun discard()
}
