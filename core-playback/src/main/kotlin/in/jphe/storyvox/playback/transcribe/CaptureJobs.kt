package `in`.jphe.storyvox.playback.transcribe

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The start/stop bookkeeping of a capture: one [body] at a time. A stop cancels the running body, which may still be
 * flushing its tail; a start right after it waits for that old body to end before the new one begins, so two captures
 * never share the microphone (#1920 item 2).
 *
 * How the order is kept: bodies run inside one fair [Mutex], so they begin in start order, and a start that is cancelled
 * while it queues (a quick stop) never holds the lock and cannot let a later one jump ahead. The wait is bounded by
 * [MAX_START_WAIT_MS] (see there for what going ahead then means). [stop] returns the body it cancelled and a caller
 * that wants the flush waits on that handle: the controller launches its wait UNDISPATCHED so the stop happens before
 * any later start can run.
 */
internal class CaptureJobs(private val scope: CoroutineScope, private val body: suspend () -> Unit) {
    private val gate = Mutex()
    @Volatile private var job: Job? = null
    /** The body a stop has cancelled and that may still be flushing. */
    @Volatile private var stopping: Job? = null

    internal companion object {
        /**
         * The most a start waits for a stopped capture's flush. "Goes ahead anyway" means this: after the bound its body
         * runs WITHOUT the lock, so it can overlap a flush that is still running (a wedged one). A later start queues on
         * the lock the stuck body still holds, so the second and third captures can overlap each other for up to a
         * normal flush. Real microphone overlap needs more than that: the capture releases the mic first thing in its
         * finally, so only a wedged read or release keeps it.
         */
        const val MAX_START_WAIT_MS = 1_500L
    }

    val isRunning: Boolean get() = job?.isActive == true

    /** False when one is already running. */
    fun start(): Boolean {
        if (isRunning) return false
        job = scope.launch {
            // A stop's flush may still hold the microphone: bodies run one at a time, in start order (a Mutex queues
            // fairly and a waiter that is cancelled never holds it, so a start cancelled in the queue cannot let a later
            // one jump ahead). The wait is bounded: a flush that never ends must not block the next start for good.
            val locked = withTimeoutOrNull(MAX_START_WAIT_MS) { gate.lock(); true } ?: false
            try { body() } finally { if (locked) gate.unlock() }
        }
        return true
    }

    /** Cancels the running body; returns it (so a caller can wait for exactly that one), or null when none runs. */
    fun stop(): Job? {
        val j = job ?: return null
        job = null
        stopping = j
        j.cancel()
        return j
    }

    /** [stop], then wait up to [boundMs] for the stopped body (and its flush) to end. */
    suspend fun stopAndFlush(boundMs: Long) {
        val j = stop() ?: stopping
        withTimeoutOrNull(boundMs) { j?.join() }
    }
}
