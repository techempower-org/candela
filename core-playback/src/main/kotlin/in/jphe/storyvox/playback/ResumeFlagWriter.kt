package `in`.jphe.storyvox.playback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * #90 / #1847 — the saved "was playing" flag has to land in the order the controller set it: a pause (false) followed
 * at once by a play (true) must leave true. Two separate launches on a multi-thread dispatcher can finish in either
 * order, so the writes go through one queue and one consumer.
 */
internal class ResumeFlagWriter(
    private val scope: CoroutineScope,
    private val write: suspend (Boolean) -> Unit,
) {
    private val queue = Channel<Boolean>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (playing in queue) {
                try {
                    write(playing)
                } catch (ce: CancellationException) {
                    // Only the scope's own cancel ends the queue; one raised inside a single write is that write's failure.
                    currentCoroutineContext().ensureActive()
                } catch (e: Exception) {
                    // best effort, as before
                }
            }
        }
    }

    fun set(playing: Boolean) {
        queue.trySend(playing)
    }
}
