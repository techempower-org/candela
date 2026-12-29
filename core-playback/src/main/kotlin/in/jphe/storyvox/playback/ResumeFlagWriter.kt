package `in`.jphe.storyvox.playback

import kotlinx.coroutines.CoroutineScope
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
    fun set(playing: Boolean) {
        // red-first stub: one launch per write, no order
        scope.launch { runCatching { write(playing) } }
    }
}
