package `in`.jphe.storyvox.feature.voice

import `in`.jphe.storyvox.feature.api.UiRecapPlaybackState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * #1920 item 1: `speakText` returns when an utterance STARTS, so the voice loop must wait for it to END before the mic
 * opens (or the mic hears the reply). The engine reports it as Speaking, then Idle ([UiRecapPlaybackState]). The old
 * wait was a length guess; it is now only the ceiling, so a state that is never seen, or an utterance that fails, never
 * hangs the loop.
 */
internal object VoiceSpeech {
    /** Twice the old length estimate (400 ms + 70 ms per character) plus two seconds: long enough for real speech. */
    fun ceilingMs(text: String): Long = 2 * (400L + text.length * 70L) + 2_000L

    /**
     * Suspends until [states] shows Speaking and then Idle, or [ceilingMs] has passed. An Idle that was already current
     * (the previous utterance's) is not the end of this one: Speaking has to be seen first.
     */
    suspend fun awaitEnd(states: Flow<UiRecapPlaybackState>, ceilingMs: Long) {
        withTimeoutOrNull(ceilingMs) {
            var speaking = false
            states.first { state ->
                if (state == UiRecapPlaybackState.Speaking) speaking = true
                speaking && state == UiRecapPlaybackState.Idle
            }
        }
    }

    // STUB (red proof)
    suspend fun speakAndAwait(states: Flow<UiRecapPlaybackState>, ceilingMs: Long, speak: suspend () -> Boolean) { speak() }
}
