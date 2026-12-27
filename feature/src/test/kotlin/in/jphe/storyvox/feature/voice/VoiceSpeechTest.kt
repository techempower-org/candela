package `in`.jphe.storyvox.feature.voice

import `in`.jphe.storyvox.feature.api.UiRecapPlaybackState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** #1920 item 1: the voice loop waits for the reply to END (the engine's Speaking, then Idle), not for a length guess. */
@OptIn(ExperimentalCoroutinesApi::class)
class VoiceSpeechTest {
    private val ceiling = 5_000L

    @Test fun `the ceiling is twice the old length estimate plus two seconds`() {
        assertEquals(2 * (400L + 10 * 70L) + 2_000L, VoiceSpeech.ceilingMs("0123456789"))
    }

    @Test fun `it returns when the engine goes Speaking then Idle, before the ceiling`() = runTest {
        val states = MutableStateFlow(UiRecapPlaybackState.Idle)
        launch { delay(100); states.value = UiRecapPlaybackState.Speaking; delay(900); states.value = UiRecapPlaybackState.Idle }
        VoiceSpeech.speakAndAwait(states, ceiling) { true }
        assertEquals(1_000L, currentTime)
    }

    @Test fun `an Idle left over from before this utterance is not taken for its end`() = runTest {
        val states = MutableStateFlow(UiRecapPlaybackState.Idle) // the previous utterance's Idle is still current
        launch { delay(500); states.value = UiRecapPlaybackState.Speaking; delay(1_000); states.value = UiRecapPlaybackState.Idle }
        VoiceSpeech.speakAndAwait(states, ceiling) { true }
        assertEquals(1_500L, currentTime)
    }

    @Test fun `a Speaking that was current before this utterance is stale, so it needs Idle then Speaking then Idle`() = runTest {
        val states = MutableStateFlow(UiRecapPlaybackState.Speaking) // the replaced speech
        launch {
            delay(10); states.value = UiRecapPlaybackState.Idle      // stopRecapPipeline for the replaced speech
            delay(10); states.value = UiRecapPlaybackState.Speaking  // this utterance starts
            delay(880); states.value = UiRecapPlaybackState.Idle
        }
        VoiceSpeech.speakAndAwait(states, ceiling) { true }
        assertEquals(900L, currentTime)
    }

    @Test fun `a stale Speaking with no later Idle falls back to the ceiling`() = runTest {
        val states = MutableStateFlow(UiRecapPlaybackState.Speaking)
        VoiceSpeech.speakAndAwait(states, ceiling) { true }
        assertEquals(ceiling, currentTime)
    }

    @Test fun `speakAndAwait subscribes before it speaks, so an Idle that follows at once is seen`() = runTest {
        val states = MutableStateFlow(UiRecapPlaybackState.Idle)
        VoiceSpeech.speakAndAwait(states, ceiling) {
            states.value = UiRecapPlaybackState.Speaking; delay(1); states.value = UiRecapPlaybackState.Idle
            true
        }
        assertEquals(1L, currentTime)
    }

    @Test fun `the ceiling counts from when the speech has started, not from when the wait began`() = runTest {
        val states = MutableStateFlow(UiRecapPlaybackState.Idle)
        VoiceSpeech.speakAndAwait(states, ceiling) {
            delay(ceiling + 1_000)                       // cold start: engine bind and voice load take longer than the ceiling
            states.value = UiRecapPlaybackState.Speaking
            launch { delay(900); states.value = UiRecapPlaybackState.Idle }
            true
        }
        assertEquals(ceiling + 1_900, currentTime)
    }

    @Test fun `speakAndAwait ends on the Idle that follows this utterance's Speaking`() = runTest {
        val states = MutableStateFlow(UiRecapPlaybackState.Idle)
        VoiceSpeech.speakAndAwait(states, ceiling) {
            launch { delay(1); states.value = UiRecapPlaybackState.Speaking; delay(899); states.value = UiRecapPlaybackState.Idle }
            true
        }
        assertEquals(900L, currentTime)
    }

    @Test fun `speakAndAwait does not wait when the speech did not start`() = runTest {
        val states = MutableStateFlow(UiRecapPlaybackState.Idle)
        VoiceSpeech.speakAndAwait(states, ceiling) { false }
        assertEquals(0L, currentTime)
    }

    @Test fun `an utterance whose Speaking is never seen falls back to the ceiling`() = runTest {
        val states = MutableStateFlow(UiRecapPlaybackState.Idle)
        VoiceSpeech.speakAndAwait(states, ceiling) { true }
        assertEquals(ceiling, currentTime)
    }

    @Test fun `an utterance that never ends falls back to the ceiling`() = runTest {
        val states = MutableStateFlow(UiRecapPlaybackState.Speaking)
        VoiceSpeech.speakAndAwait(states, ceiling) { true }
        assertEquals(ceiling, currentTime)
    }
}
