package `in`.jphe.storyvox.feature.voice

import `in`.jphe.storyvox.feature.api.UiRecapPlaybackState
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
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
     * Suspends until [states] shows this utterance's Speaking and then Idle, or [ceilingMs] has passed. Call it
     * subscribed BEFORE the speech is requested ([speakAndAwait]): a Speaking that is the first state seen belongs to
     * speech being replaced, and stopping that speech reports an Idle, so it takes Idle, Speaking, Idle to end.
     * Untimed by itself: [speakAndAwait] applies the ceiling once the speech has started.
     */
    suspend fun awaitEnd(states: Flow<UiRecapPlaybackState>) {
        var first = true
        var needIdleFirst = false
        var speaking = false
        states.firstOrNull { state ->
            if (first) { first = false; needIdleFirst = state == UiRecapPlaybackState.Speaking }
            else if (needIdleFirst) { if (state == UiRecapPlaybackState.Idle) needIdleFirst = false }
            else if (state == UiRecapPlaybackState.Speaking) speaking = true
            !needIdleFirst && speaking && state == UiRecapPlaybackState.Idle
        }
    }

    /**
     * Subscribes to [states] first, then runs [speak] (true when speech started), then waits for the end, at most
     * [ceilingMs] after [speak] has returned: the ceiling must not count the engine bind or the voice load, which a
     * cold start spends inside [speak]. When [speak] says the speech did not start (no voice, no engine, cancelled)
     * there is nothing to wait for.
     *
     * Residual: if the state mirror still shows Idle while another source has already started speaking, that Speaking
     * is not seen by this wait; only a per-utterance completion from the engine itself (#1920) closes that.
     */
    suspend fun speakAndAwait(states: Flow<UiRecapPlaybackState>, ceilingMs: Long, speak: suspend () -> Boolean) {
        coroutineScope {
            val ended = async(start = CoroutineStart.UNDISPATCHED) { awaitEnd(states) }
            if (speak()) withTimeoutOrNull(ceilingMs) { ended.await() }
            ended.cancel()
        }
    }
}
