package `in`.jphe.storyvox.playback.transcribe

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The start/stop bookkeeping of a capture: one [body] at a time. A stop cancels the running body, which may still be
 * flushing its tail; a start right after it waits for that old body to end before the new one begins, so two captures
 * never share the microphone (#1920 item 2).
 */
internal class CaptureJobs(private val scope: CoroutineScope, private val body: suspend () -> Unit) {
    @Volatile private var job: Job? = null
    /** The body a stop has cancelled and that may still be flushing. */
    @Volatile private var stopping: Job? = null

    internal companion object {
        /** The most a start waits for a stopped capture's flush before it goes ahead anyway (a flush that never ends must not block the mic for good). */
        const val MAX_START_WAIT_MS = 1_500L
    }

    val isRunning: Boolean get() = job?.isActive == true

    /** False when one is already running. */
    fun start(): Boolean {
        if (isRunning) return false
        val previous = stopping
        job = scope.launch {
            previous?.join() // a stop's flush may still hold the microphone
            body()
        }
        return true
    }

    fun stop() {
        val j = job ?: return
        job = null
        stopping = j
        j.cancel()
    }

    /** [stop], then wait up to [boundMs] for the stopped body (and its flush) to end. */
    suspend fun stopAndFlush(boundMs: Long) {
        val j = job ?: stopping
        stop()
        withTimeoutOrNull(boundMs) { j?.join() }
    }
}
