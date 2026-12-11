package `in`.jphe.storyvox.playback

import android.view.KeyEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Voice-first slice 2 (Flow 5949d2d0). Pins every action the headset button already had (one test each, so the
 * wake rule cannot swallow them) and the new rule: a double press starts the voice loop only when audio is NOT
 * playing and the bridge says a pass started; otherwise it stays skip-forward-30s.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MediaButtonHandlerTest {

    private class Rec : MediaButtonHandler.Actions {
        val log = mutableListOf<String>()
        override suspend fun nextChapter() { log += "next" }
        override suspend fun previousChapter() { log += "prev" }
        override fun togglePlayPause() { log += "toggle" }
        override fun skipForward30s() { log += "skip30" }
        override fun toggleSleepTimer() { log += "sleep" }
    }

    private val scope = TestScope()
    private val rec = Rec()
    private var playing = false
    private var wakeAnswer = true
    private var wakes = 0
    private var clock = 1_000L

    private fun handler() = MediaButtonHandler(
        scope = scope,
        actions = rec,
        isPlaying = { playing },
        wake = { wakes++; wakeAnswer },
        now = { clock },
    )

    private val hook = KeyEvent.KEYCODE_HEADSETHOOK
    private val playPause = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE

    private fun MediaButtonHandler.taps(n: Int, key: Int = hook) {
        repeat(n) {
            press(key, isLong = false)
            clock += 100
        }
        scope.advanceTimeBy(500)
        scope.runCurrent()
    }

    @After fun reset() { VoiceWake.resetForTest() }

    // --- every pre-existing action keeps working ---

    @Test fun oneTapTogglesPlayPause() {
        handler().taps(1)
        assertEquals(listOf("toggle"), rec.log); assertEquals(0, wakes)
    }

    @Test fun oneTapOnPlayPauseKeyTogglesToo() {
        handler().taps(1, playPause)
        assertEquals(listOf("toggle"), rec.log)
    }

    @Test fun threeTapsPreviousChapter() {
        handler().taps(3)
        assertEquals(listOf("prev"), rec.log); assertEquals(0, wakes)
    }

    @Test fun fourTapsIgnored() {
        handler().taps(4)
        assertEquals(emptyList<String>(), rec.log)
    }

    @Test fun longPressTogglesSleepTimer() {
        val h = handler()
        assertTrue(h.press(hook, isLong = true))
        scope.advanceUntilIdle()
        assertEquals(listOf("sleep"), rec.log)
    }

    @Test fun nextKeyGoesToNextChapter() {
        val h = handler()
        assertTrue(h.press(KeyEvent.KEYCODE_MEDIA_NEXT, isLong = false))
        scope.advanceUntilIdle()
        assertEquals(listOf("next"), rec.log)
    }

    @Test fun previousKeyGoesToPreviousChapter() {
        val h = handler()
        assertTrue(h.press(KeyEvent.KEYCODE_MEDIA_PREVIOUS, isLong = false))
        scope.advanceUntilIdle()
        assertEquals(listOf("prev"), rec.log)
    }

    @Test fun unrelatedKeyIsNotConsumed() {
        assertFalse(handler().press(KeyEvent.KEYCODE_VOLUME_UP, isLong = false))
    }

    // --- the new rule ---

    @Test fun doublePressWhileIdleStartsVoiceLoop() {
        playing = false
        handler().taps(2)
        assertEquals(1, wakes)
        assertEquals("a started pass replaces the skip", emptyList<String>(), rec.log)
    }

    @Test fun doublePressOnPlayPauseKeyAlsoWakes() {
        handler().taps(2, playPause)
        assertEquals(1, wakes); assertEquals(emptyList<String>(), rec.log)
    }

    @Test fun doublePressWhilePlayingStaysSkipForward() {
        playing = true
        handler().taps(2)
        assertEquals(listOf("skip30"), rec.log); assertEquals(0, wakes)
    }

    @Test fun doublePressWhenBridgeDeclinesFallsBackToSkip() {
        wakeAnswer = false
        handler().taps(2)
        assertEquals(1, wakes); assertEquals(listOf("skip30"), rec.log)
    }

    @Test fun singleTapNeverWakes() {
        handler().taps(1)
        assertEquals(0, wakes)
    }

    // --- the bridge ---

    @Test fun bridgeWithoutStarterDeclines() {
        assertFalse(VoiceWake.request())
    }

    @Test fun bridgeStartsOnceThenRefusesWhileBusy() {
        var n = 0
        VoiceWake.starter = VoiceWake.Starter { n++ }
        assertTrue(VoiceWake.request())
        assertFalse("second press during a pass", VoiceWake.request())
        assertEquals(1, n)
        VoiceWake.passEnded()
        assertTrue(VoiceWake.request())
        assertEquals(2, n)
    }

    @Test fun bridgeStarterThrowingLeavesItNotBusy() {
        VoiceWake.starter = VoiceWake.Starter { error("no activity") }
        assertFalse(VoiceWake.request())
        assertFalse(VoiceWake.busy)
    }
}
