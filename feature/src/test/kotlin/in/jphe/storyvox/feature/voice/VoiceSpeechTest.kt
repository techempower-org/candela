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
        VoiceSpeech.awaitEnd(states, ceiling)
        assertEquals(1_000L, currentTime)
    }

    @Test fun `an Idle left over from before this utterance is not taken for its end`() = runTest {
        val states = MutableStateFlow(UiRecapPlaybackState.Idle) // the previous utterance's Idle is still current
        launch { delay(500); states.value = UiRecapPlaybackState.Speaking; delay(1_000); states.value = UiRecapPlaybackState.Idle }
        VoiceSpeech.awaitEnd(states, ceiling)
        assertEquals(1_500L, currentTime)
    }

    @Test fun `already Speaking when it starts waiting, it ends on the next Idle`() = runTest {
        val states = MutableStateFlow(UiRecapPlaybackState.Speaking)
        launch { delay(700); states.value = UiRecapPlaybackState.Idle }
        VoiceSpeech.awaitEnd(states, ceiling)
        assertEquals(700L, currentTime)
    }

    @Test fun `an utterance whose Speaking is never seen falls back to the ceiling`() = runTest {
        val states = MutableStateFlow(UiRecapPlaybackState.Idle)
        VoiceSpeech.awaitEnd(states, ceiling)
        assertEquals(ceiling, currentTime)
    }

    @Test fun `an utterance that never ends falls back to the ceiling`() = runTest {
        val states = MutableStateFlow(UiRecapPlaybackState.Speaking)
        VoiceSpeech.awaitEnd(states, ceiling)
        assertEquals(ceiling, currentTime)
    }
}
