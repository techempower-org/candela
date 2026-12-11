package `in`.jphe.storyvox.playback

import android.os.SystemClock
import android.view.KeyEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Bluetooth multi-tap mapper:
 * - 1 tap   → play/pause
 * - 2 taps  → start the "Talk to Candela" voice loop when audio is NOT playing and the voice bridge
 *             ([VoiceWake]) starts a pass (voice-first slice 2, Flow 5949d2d0); otherwise skip forward 30s
 * - 3 taps  → previous chapter
 * - long press → toggle sleep timer (15min)
 *
 * The double-press rule: while audio IS playing, a double press stays "skip forward 30s" (it is the gesture a
 * listener already uses mid-chapter, and the mic must not open over speech). Pause with one tap, then double
 * press to talk. When the bridge declines (no starter installed, or a pass is already running) the double press
 * falls back to skip-forward as before, so nothing a headset did before is lost.
 *
 * `next` / `previous` button keycodes (3-button headphones) bypass the multi-tap layer
 * and map directly to chapter navigation.
 *
 * 400ms multi-tap window — single-tap play/pause has a 400ms latency. Acceptable cost
 * for reliable multi-tap detection.
 */
class MediaButtonHandler internal constructor(
    private val scope: CoroutineScope,
    private val actions: Actions,
    private val isPlaying: () -> Boolean,
    private val wake: () -> Boolean,
    private val now: () -> Long,
) {
    /** The player actions a button can trigger; an interface so a test needs no 40-member controller fake. */
    internal interface Actions {
        suspend fun nextChapter()
        suspend fun previousChapter()
        fun togglePlayPause()
        fun skipForward30s()
        fun toggleSleepTimer()
    }

    constructor(controller: PlaybackController, scope: CoroutineScope) : this(
        scope = scope,
        actions = object : Actions {
            override suspend fun nextChapter() = controller.nextChapter()
            override suspend fun previousChapter() = controller.previousChapter()
            override fun togglePlayPause() = controller.togglePlayPause()
            override fun skipForward30s() = controller.skipForward30s()
            override fun toggleSleepTimer() = controller.toggleSleepTimer()
        },
        isPlaying = { controller.state.value.isPlaying },
        wake = { VoiceWake.request() },
        now = { SystemClock.uptimeMillis() },
    )

    private var tapCount = 0
    private var lastTapAt = 0L
    private var pendingDispatch: Job? = null

    fun handle(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        val isLong = event.isLongPress ||
            (event.eventTime - event.downTime) > LONG_PRESS_MS
        return press(event.keyCode, isLong)
    }

    /** The key logic, free of [KeyEvent] so a JVM test can drive it. */
    internal fun press(keyCode: Int, isLong: Boolean): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                scope.launch { actions.nextChapter() }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                scope.launch { actions.previousChapter() }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_HEADSETHOOK -> {
                handleMultiTap(isLong)
                return true
            }
        }
        return false
    }

    private fun handleMultiTap(isLong: Boolean) {
        if (isLong) {
            actions.toggleSleepTimer()
            tapCount = 0
            pendingDispatch?.cancel()
            return
        }

        val t = now()
        if (t - lastTapAt > MULTI_TAP_WINDOW_MS) tapCount = 0
        lastTapAt = t
        tapCount += 1

        pendingDispatch?.cancel()
        pendingDispatch = scope.launch {
            delay(MULTI_TAP_WINDOW_MS)
            when (tapCount) {
                1 -> actions.togglePlayPause()
                2 -> if (isPlaying() || !wake()) actions.skipForward30s()
                3 -> actions.previousChapter()
                else -> { /* 4+ ignored */ }
            }
            tapCount = 0
        }
    }

    companion object {
        private const val MULTI_TAP_WINDOW_MS = 400L
        private const val LONG_PRESS_MS = 600L
    }
}
