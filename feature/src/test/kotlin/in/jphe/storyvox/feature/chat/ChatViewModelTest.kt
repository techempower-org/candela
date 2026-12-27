package `in`.jphe.storyvox.feature.chat

import androidx.lifecycle.SavedStateHandle
import `in`.jphe.storyvox.data.db.dao.LlmMessageDao
import `in`.jphe.storyvox.data.db.dao.LlmSessionDao
import `in`.jphe.storyvox.data.db.entity.FictionMemoryEntry
import `in`.jphe.storyvox.data.db.entity.LlmSession
import `in`.jphe.storyvox.data.db.entity.LlmStoredMessage
import `in`.jphe.storyvox.data.repository.FictionMemoryRepository
import `in`.jphe.storyvox.feature.api.DownloadMode
import `in`.jphe.storyvox.feature.api.FictionRepositoryUi
import `in`.jphe.storyvox.feature.api.PalaceProbeResult
import `in`.jphe.storyvox.feature.api.PlaybackControllerUi
import `in`.jphe.storyvox.feature.api.SettingsRepositoryUi
import `in`.jphe.storyvox.feature.api.ThemeOverride
import `in`.jphe.storyvox.feature.api.UiAddByUrlResult
import `in`.jphe.storyvox.feature.api.UiAiSettings
import `in`.jphe.storyvox.feature.api.UiChatGrounding
import `in`.jphe.storyvox.feature.api.UiLlmProvider
import `in`.jphe.storyvox.feature.api.UiSettings
import `in`.jphe.storyvox.feature.api.UiChapter
import `in`.jphe.storyvox.feature.api.UiFiction
import `in`.jphe.storyvox.feature.api.UiFollow
import `in`.jphe.storyvox.feature.api.UiPlaybackState
import `in`.jphe.storyvox.feature.api.UiRecapPlaybackState
import `in`.jphe.storyvox.feature.api.UiSpeakOutcome
import `in`.jphe.storyvox.feature.api.UiSleepTimerMode
import `in`.jphe.storyvox.llm.FeatureKind
import `in`.jphe.storyvox.llm.LlmConfig
import `in`.jphe.storyvox.llm.LlmError
import `in`.jphe.storyvox.llm.LlmMessage
import `in`.jphe.storyvox.llm.LlmRepository
import `in`.jphe.storyvox.llm.LlmSessionRepository
import `in`.jphe.storyvox.llm.ProviderId
import `in`.jphe.storyvox.llm.provider.ClaudeApiProvider
import `in`.jphe.storyvox.llm.provider.OllamaProvider
import `in`.jphe.storyvox.llm.provider.OpenAiApiProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() { Dispatchers.setMain(dispatcher) }

    @After
    fun tearDown() { Dispatchers.resetMain() }

    // ── Helpers ────────────────────────────────────────────────────

    private fun makeViewModel(
        fictionId: String = "f1",
        fictionTitle: String? = "Sky Pride",
        playbackState: UiPlaybackState = playbackOf(),
        config: LlmConfig = LlmConfig(provider = ProviderId.Claude),
        session: FakeSessionRepo = FakeSessionRepo(),
        settings: FakeSettingsRepo = FakeSettingsRepo(),
        memory: FakeFictionMemoryRepo = FakeFictionMemoryRepo(),
        fictionRepo: FakeFictionRepo = FakeFictionRepo(fictionId, fictionTitle),
        playback: FakePlayback = FakePlayback(playbackState),
    ): Triple<ChatViewModel, FakeSessionRepo, FakeFictionMemoryRepo> {
        val vm = ChatViewModel(
            sessionRepo = session,
            fictionRepo = fictionRepo,
            playback = playback,
            configFlow = flowOf(config),
            settingsRepo = settings,
            memoryRepo = memory,
            savedState = SavedStateHandle(mapOf("fictionId" to fictionId)),
        )
        return Triple(vm, session, memory)
    }

    /** Subscribe to [vm.uiState] in the test scope so the
     *  WhileSubscribed StateFlow actually starts emitting. Returns
     *  the collector job — caller cancels in the test cleanup. */
    private fun TestScope.collectUiState(vm: ChatViewModel): Job =
        backgroundScope.launch { vm.uiState.collect { /* drain */ } }

    @Test
    fun `empty state when no provider configured`() = runTest(dispatcher) {
        val (vm, _, _) = makeViewModel(config = LlmConfig(provider = null))
        collectUiState(vm)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.noProvider)
        assertTrue(vm.uiState.value.turns.isEmpty())
        assertNull(vm.uiState.value.streaming)
    }

    @Test
    fun `send streams tokens into uiState then finalises into history`() = runTest(dispatcher) {
        val session = FakeSessionRepo(tokens = listOf("Hello, ", "reader."))
        val (vm, _, _) = makeViewModel(session = session)
        collectUiState(vm)

        vm.send("What just happened?")
        advanceUntilIdle()

        // Stream finished — _streaming cleared, history contains both
        // the user turn and the assistant reply.
        assertNull(vm.uiState.value.streaming)
        val turns = vm.uiState.value.turns
        assertEquals(2, turns.size)
        assertEquals(ChatTurn.Role.User, turns[0].role)
        assertEquals("What just happened?", turns[0].text)
        assertEquals(ChatTurn.Role.Assistant, turns[1].role)
        assertEquals("Hello, reader.", turns[1].text)
    }

    // ── Issue #1057: stale-stream completion ownership ──────────────
    //
    // The bug: send() cancels the prior stream cooperatively and
    // immediately launches a replacement. When the cancelled job finally
    // unwinds, its onCompletion wrote `_streaming.value = null`
    // unconditionally — blanking the new in-flight bubble for a frame.
    //
    // The runtime symptom is a sub-frame transient: both the stale null
    // and the new stream's next delta land in the same dispatcher loop,
    // and uiState (a combine()+StateFlow) only surfaces the settled
    // last-writer-wins value — so a settled-state assertion cannot
    // observe the flicker. The fix is therefore pinned two ways:
    //   1. `streamStillOwnsState` — the pure ownership predicate, tested
    //      directly below (its truth table IS the fix);
    //   2. a behavioural test that the cancel-replace path still
    //      finalises cleanly (non-regression for the common flow).

    @Test
    fun `streamStillOwnsState only the current generation may reset streaming (issue 1057)`() {
        // The active stream owns _streaming and may reset it.
        assertTrue(streamStillOwnsState(completionGeneration = 3, currentGeneration = 3))
        // A stale (older) cancelled job has been superseded — must no-op.
        assertFalse(streamStillOwnsState(completionGeneration = 2, currentGeneration = 3))
        assertFalse(streamStillOwnsState(completionGeneration = 0, currentGeneration = 5))
        // Defensive: a future-stamped completion (shouldn't happen) is
        // also not the current owner.
        assertFalse(streamStillOwnsState(completionGeneration = 4, currentGeneration = 3))
        // Canary — fails loudly if a refactor drops the ownership guard.
        assertTrue(chatStreamCompletionGuardsOwnership)
    }

    @Test
    fun `cancel-then-replace send finalises the replacement cleanly (issue 1057)`() =
        runTest(dispatcher) {
            // First send parks mid-flight on its gate; a second send
            // cancels it and streams "B". After everything unwinds, the
            // replacement must be the finalised reply and streaming must
            // be cleared — the cancelled job's late completion must not
            // leave _streaming stuck or drop the new reply.
            val oldGate = kotlinx.coroutines.CompletableDeferred<Unit>()
            val session = FakeSessionRepo(tokens = listOf("A", "A2"), gate = oldGate)
            val (vm, _, _) = makeViewModel(session = session)
            collectUiState(vm)

            vm.send("first")
            advanceUntilIdle() // first stream emits "A", parks on oldGate

            session.tokens = listOf("B")
            session.gate = null // replacement runs to completion
            vm.send("second")
            advanceUntilIdle()

            // Release the cancelled first job so its onCompletion runs.
            oldGate.complete(Unit)
            advanceUntilIdle()

            assertNull(vm.uiState.value.streaming)
            val turns = vm.uiState.value.turns
            // first user turn (partial reply dropped) + second user turn
            // + the "B" assistant reply.
            assertEquals("B", turns.last().text)
            assertEquals(ChatTurn.Role.Assistant, turns.last().role)
            // The partial "A" reply of the cancelled stream is never
            // persisted.
            assertFalse(turns.any { it.text == "A" || it.text == "AA2" })
        }

    @Test
    fun `send creates session on first call and reuses it on second`() = runTest(dispatcher) {
        val session = FakeSessionRepo(tokens = listOf("ok"))
        val (vm, _, _) = makeViewModel(session = session, fictionId = "f1")

        vm.send("first")
        advanceUntilIdle()
        vm.send("second")
        advanceUntilIdle()

        // createSession invoked exactly once, with the deterministic id.
        assertEquals(1, session.createSessionCount)
        assertEquals("chat:f1", session.createdSessionId)
        // chat() called twice on the same session id.
        assertEquals(2, session.chatCalls.size)
        assertTrue(session.chatCalls.all { it.first == "chat:f1" })
    }

    @Test
    fun `send surfaces LlmError as ChatError without crashing`() = runTest(dispatcher) {
        val session = FakeSessionRepo(throwOnChat = LlmError.AuthFailed(ProviderId.Claude, "bad key"))
        val (vm, _, _) = makeViewModel(session = session)
        collectUiState(vm)

        vm.send("hi")
        advanceUntilIdle()

        val err = vm.uiState.value.error
        assertNotNull(err)
        assertTrue(err is ChatError.AuthFailed)
        // streaming cleared even on error.
        assertNull(vm.uiState.value.streaming)
    }

    // ── Slice 6 (Flow 5949d2d0, voice-first): chat replies read aloud automatically ──

    @Test
    fun `read-back text is the trimmed reply, and nothing when off or blank`() {
        assertEquals("Hello, reader.", ChatReadBack.textToSpeak(auto = true, reply = "  Hello, reader.\n"))
        assertNull(ChatReadBack.textToSpeak(auto = false, reply = "Hello, reader."))
        assertNull(ChatReadBack.textToSpeak(auto = true, reply = "   "))
        assertNull(ChatReadBack.textToSpeak(auto = true, reply = ""))
    }

    @Test
    fun `auto read-back speaks the finished reply once`() = runTest(dispatcher) {
        val playback = FakePlayback(playbackOf())
        val (vm, _, _) = makeViewModel(session = FakeSessionRepo(tokens = listOf("Hello, ", "reader.")), playback = playback)
        collectUiState(vm)
        vm.setAutoReadAloud(true)

        vm.send("What just happened?")
        advanceUntilIdle()

        assertEquals(listOf("Hello, reader."), playback.spoken)
    }

    @Test
    fun `auto read-back is off by default and a reply is then not spoken`() = runTest(dispatcher) {
        val playback = FakePlayback(playbackOf())
        val (vm, _, _) = makeViewModel(session = FakeSessionRepo(tokens = listOf("Hello, ", "reader.")), playback = playback)
        collectUiState(vm)

        assertEquals(false, vm.autoReadAloud.value)
        vm.send("What just happened?")
        advanceUntilIdle()

        assertTrue(playback.spoken.isEmpty())
    }

    @Test
    fun `a failed reply is not read aloud`() = runTest(dispatcher) {
        val playback = FakePlayback(playbackOf())
        val session = FakeSessionRepo(throwOnChat = LlmError.AuthFailed(ProviderId.Claude, "bad key"))
        val (vm, _, _) = makeViewModel(session = session, playback = playback)
        collectUiState(vm)
        vm.setAutoReadAloud(true)

        vm.send("hi")
        advanceUntilIdle()

        assertTrue(playback.spoken.isEmpty())
    }

    @Test
    fun `an empty reply is not read aloud`() = runTest(dispatcher) {
        val playback = FakePlayback(playbackOf())
        val (vm, _, _) = makeViewModel(session = FakeSessionRepo(tokens = listOf("  ")), playback = playback)
        collectUiState(vm)
        vm.setAutoReadAloud(true)

        vm.send("hi")
        advanceUntilIdle()

        assertTrue(playback.spoken.isEmpty())
    }

    @Test
    fun `turning auto read-back off stops the reply being read`() = runTest(dispatcher) {
        val playback = FakePlayback(playbackOf())
        val (vm, _, _) = makeViewModel(session = FakeSessionRepo(tokens = listOf("Hello, reader.")), playback = playback)
        collectUiState(vm)
        vm.setAutoReadAloud(true)
        vm.send("hi")
        advanceUntilIdle()

        vm.setAutoReadAloud(false)

        advanceUntilIdle()
        assertEquals(1, playback.stopped)
        assertEquals(false, vm.autoReadAloud.value)
        assertNull(vm.uiState.value.readingText)
    }

    @Test
    fun `switching auto read-back off with nothing being read does not call stop`() = runTest(dispatcher) {
        val playback = FakePlayback(playbackOf())
        val (vm, _, _) = makeViewModel(playback = playback)
        vm.setAutoReadAloud(true)
        vm.setAutoReadAloud(false)
        assertEquals(0, playback.stopped)
    }

    @Test
    fun `chapter audio is paused before an automatic read-back speaks`() = runTest(dispatcher) {
        val playback = FakePlayback(playbackOf())
        val (vm, _, _) = makeViewModel(session = FakeSessionRepo(tokens = listOf("Hello, reader.")), playback = playback)
        collectUiState(vm)
        vm.setAutoReadAloud(true)

        vm.send("hi")
        advanceUntilIdle()

        assertEquals(listOf("pause", "speak:Hello, reader."), playback.log)
    }

    @Test
    fun `switching auto read-back off while the reply is still streaming speaks nothing`() = runTest(dispatcher) {
        val playback = FakePlayback(playbackOf())
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val (vm, _, _) = makeViewModel(session = FakeSessionRepo(tokens = listOf("Hello, ", "reader."), gate = gate), playback = playback)
        collectUiState(vm)
        vm.setAutoReadAloud(true)
        vm.send("hi")
        advanceUntilIdle() // first token out, parked on the gate

        vm.setAutoReadAloud(false)
        gate.complete(Unit)
        advanceUntilIdle()

        assertTrue(playback.log.isEmpty())
    }

    @Test
    fun `a replaced stream does not speak its old reply`() = runTest(dispatcher) {
        val playback = FakePlayback(playbackOf())
        val oldGate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val session = FakeSessionRepo(tokens = listOf("A", "A2"), gate = oldGate)
        val (vm, _, _) = makeViewModel(session = session, playback = playback)
        collectUiState(vm)
        vm.setAutoReadAloud(true)
        vm.send("first")
        advanceUntilIdle() // first stream emits "A", parks on oldGate

        session.tokens = listOf("B")
        session.gate = null
        vm.send("second")
        advanceUntilIdle()
        oldGate.complete(Unit) // the cancelled first job unwinds now
        advanceUntilIdle()

        assertEquals(listOf("B"), playback.spoken)
    }

    // ── CodeRabbit threads on #1935 ──

    @Test
    fun `switching auto read-back off cancels a reply whose voice is still loading`() = runTest(dispatcher) {
        val playback = FakePlayback(playbackOf())
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        playback.speakGate = gate
        val (vm, _, _) = makeViewModel(session = FakeSessionRepo(tokens = listOf("Hello, reader.")), playback = playback)
        collectUiState(vm)
        vm.setAutoReadAloud(true)
        vm.send("hi")
        advanceUntilIdle() // speakText has started and waits for the voice

        vm.setAutoReadAloud(false)
        gate.complete(Unit) // the voice finishes loading
        advanceUntilIdle()

        assertEquals(listOf("pause", "speak:Hello, reader."), playback.log) // no "done:" line: the speech was cancelled
    }

    @Test
    fun `a failed partial reply is not read even if the error banner is dismissed while memory is recorded`() = runTest(dispatcher) {
        val playback = FakePlayback(playbackOf())
        val memory = FakeFictionMemoryRepo()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        memory.recordGate = gate
        val session = FakeSessionRepo(
            tokens = listOf("Vin is a Mistborn who works with the crew."),
            throwAfterTokens = LlmError.Transport(ProviderId.Claude, IllegalStateException("eof")),
        )
        val (vm, _, _) = makeViewModel(session = session, memory = memory, playback = playback)
        collectUiState(vm)
        vm.setAutoReadAloud(true)
        vm.send("Tell me about Vin")
        advanceUntilIdle() // stream failed, banner set, memory recording parked

        vm.dismissError()
        gate.complete(Unit)
        advanceUntilIdle()

        assertTrue(playback.spoken.isEmpty())
    }

    @Test
    fun `the reply being read keeps the stored turn text as its identity so its bubble can show Stop`() = runTest(dispatcher) {
        val playback = FakePlayback(playbackOf())
        val (vm, _, _) = makeViewModel(session = FakeSessionRepo(tokens = listOf("  Hello, reader.\n")), playback = playback)
        collectUiState(vm)
        vm.setAutoReadAloud(true)
        vm.send("hi")
        advanceUntilIdle()

        assertEquals(listOf("Hello, reader."), playback.spoken) // the spoken words are trimmed
        assertEquals(vm.uiState.value.turns.last().text, vm.uiState.value.readingText) // the bubble match is on the stored text
    }

    // ── CodeRabbit round 2 on #1935 ──

    @Test
    fun `an engine Idle for the replaced reply does not let a waiting automatic read speak after the toggle is off`() = runTest(dispatcher) {
        val playback = FakePlayback(playbackOf())
        val session = FakeSessionRepo(tokens = listOf("First reply."))
        val (vm, _, _) = makeViewModel(session = session, playback = playback)
        collectUiState(vm)
        vm.setAutoReadAloud(true)
        vm.send("one")
        advanceUntilIdle()                               // reply A is read
        playback.recap.value = UiRecapPlaybackState.Speaking
        advanceUntilIdle()

        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        playback.speakGate = gate                        // B's voice is still loading
        session.tokens = listOf("Second reply.")
        vm.send("two")
        advanceUntilIdle()                               // B asked to speak and waits
        playback.recap.value = UiRecapPlaybackState.Idle // stopping A reports Idle, which clears the reading text
        advanceUntilIdle()

        vm.setAutoReadAloud(false)
        gate.complete(Unit)
        advanceUntilIdle()

        assertTrue(playback.log.toString(), playback.log.none { it.startsWith("done:") })
    }

    @Test
    fun `switching auto read-back off does not stop a read the user started by hand`() = runTest(dispatcher) {
        val playback = FakePlayback(playbackOf())
        val (vm, _, _) = makeViewModel(playback = playback)
        collectUiState(vm)
        advanceUntilIdle() // the view model's own Idle collector has run, so it cannot clear the text below
        vm.setAutoReadAloud(true)
        vm.readAloud("A bubble the user tapped.")
        advanceUntilIdle()

        vm.setAutoReadAloud(false)
        advanceUntilIdle()

        assertEquals(0, playback.stopped)
        assertEquals("A bubble the user tapped.", vm.uiState.value.readingText)
    }

    // ── #1936: reading identity across the engine's transient Idle ──

    @Test
    fun `an Idle for the replaced reply keeps the waiting reply's reading identity so its bubble offers Stop`() = runTest(dispatcher) {
        val playback = FakePlayback(playbackOf())
        val session = FakeSessionRepo(tokens = listOf("First reply."))
        val (vm, _, _) = makeViewModel(session = session, playback = playback)
        collectUiState(vm)
        advanceUntilIdle()
        vm.setAutoReadAloud(true)
        vm.send("one")
        advanceUntilIdle()                               // reply A is read
        playback.recap.value = UiRecapPlaybackState.Speaking
        advanceUntilIdle()

        playback.speakGate = kotlinx.coroutines.CompletableDeferred<Unit>() // B's voice is still loading
        session.tokens = listOf("Second reply.")
        vm.send("two")
        advanceUntilIdle()                               // B asked to speak and waits
        playback.recap.value = UiRecapPlaybackState.Idle // stopping A reports Idle
        advanceUntilIdle()

        assertEquals("Second reply.", vm.uiState.value.readingText)
    }

    @Test
    fun `a natural end still clears the reading identity once the speech has started`() = runTest(dispatcher) {
        val playback = FakePlayback(playbackOf())
        val (vm, _, _) = makeViewModel(session = FakeSessionRepo(tokens = listOf("Only reply.")), playback = playback)
        collectUiState(vm)
        advanceUntilIdle()
        vm.setAutoReadAloud(true)
        vm.send("one")
        advanceUntilIdle()
        playback.recap.value = UiRecapPlaybackState.Speaking
        advanceUntilIdle()

        playback.recap.value = UiRecapPlaybackState.Idle // the utterance played out
        advanceUntilIdle()

        assertNull(vm.uiState.value.readingText)
    }

    @Test
    fun `switching off after an Idle for the replaced reply still stops the reply that has already started`() = runTest(dispatcher) {
        val playback = FakePlayback(playbackOf())
        val session = FakeSessionRepo(tokens = listOf("First reply."))
        val (vm, _, _) = makeViewModel(session = session, playback = playback)
        collectUiState(vm)
        advanceUntilIdle()
        vm.setAutoReadAloud(true)
        vm.send("one")
        advanceUntilIdle()
        playback.recap.value = UiRecapPlaybackState.Speaking
        advanceUntilIdle()
        session.tokens = listOf("Second reply.")
        vm.send("two")
        advanceUntilIdle()                               // B started (its speak call has returned)
        playback.recap.value = UiRecapPlaybackState.Idle // the late Idle for A: ignored, B's own Speaking was not seen yet
        advanceUntilIdle()

        vm.setAutoReadAloud(false)

        assertEquals(1, playback.stopped)
    }

    @Test
    fun `a waiting reply whose speech never starts does not leave its Stop control behind`() = runTest(dispatcher) {
        val playback = FakePlayback(playbackOf())
        val session = FakeSessionRepo(tokens = listOf("First reply."))
        val (vm, _, _) = makeViewModel(session = session, playback = playback)
        collectUiState(vm)
        advanceUntilIdle()
        vm.setAutoReadAloud(true)
        vm.send("one")
        advanceUntilIdle()                               // reply A is read (the fake reports Speaking)
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        playback.speakGate = gate                        // B's voice is still loading
        playback.speakNoSpeech = true                    // and B will be dropped: no speech, no Speaking
        session.tokens = listOf("Second reply.")
        vm.send("two")
        advanceUntilIdle()
        playback.recap.value = UiRecapPlaybackState.Idle // the Idle for A is held back while B waits
        advanceUntilIdle()

        gate.complete(Unit)                              // B's speakText returns with no speech
        advanceUntilIdle()

        assertNull(vm.uiState.value.readingText)
    }

    @Test
    fun `a reply that started speaking keeps its Stop control even if the state mirror has not caught up`() = runTest(dispatcher) {
        val playback = FakePlayback(playbackOf())
        playback.delayForwarding = true                  // speakText returns Started while the mirror still shows Idle
        val (vm, _, _) = makeViewModel(session = FakeSessionRepo(tokens = listOf("Only reply.")), playback = playback)
        collectUiState(vm)
        advanceUntilIdle()
        vm.setAutoReadAloud(true)
        vm.send("one")
        advanceUntilIdle()

        assertEquals("Only reply.", vm.uiState.value.readingText)
    }

    @Test
    fun `a late Idle for the replaced reply does not clear the identity of a reply that already returned Started`() = runTest(dispatcher) {
        val playback = FakePlayback(playbackOf())
        val session = FakeSessionRepo(tokens = listOf("First reply."))
        val (vm, _, _) = makeViewModel(session = session, playback = playback)
        collectUiState(vm)
        advanceUntilIdle()
        vm.setAutoReadAloud(true)
        vm.send("one")
        advanceUntilIdle()                               // reply A is playing (mirror: Speaking)
        playback.delayForwarding = true                  // reply B's speakText returns Started, mirror not updated yet
        session.tokens = listOf("Second reply.")
        vm.send("two")
        advanceUntilIdle()                               // B's read job has completed
        playback.recap.value = UiRecapPlaybackState.Idle // THEN the mirror delivers A's stop-Idle
        advanceUntilIdle()

        assertEquals("Second reply.", vm.uiState.value.readingText)

        playback.recap.value = UiRecapPlaybackState.Speaking // B's own Speaking arrives
        advanceUntilIdle()
        playback.recap.value = UiRecapPlaybackState.Idle     // and B plays out
        advanceUntilIdle()

        assertNull(vm.uiState.value.readingText)
    }

    @Test
    fun `switching auto read-back off does not stop a recap read started elsewhere after an automatic read ended`() = runTest(dispatcher) {
        val playback = FakePlayback(playbackOf())
        val (vm, _, _) = makeViewModel(session = FakeSessionRepo(tokens = listOf("Only reply.")), playback = playback)
        collectUiState(vm)
        advanceUntilIdle()
        vm.setAutoReadAloud(true)
        vm.send("one")
        advanceUntilIdle()                               // the automatic read plays (mirror: Speaking)
        playback.recap.value = UiRecapPlaybackState.Idle // and ends naturally
        advanceUntilIdle()
        assertNull(vm.uiState.value.readingText)

        playback.recap.value = UiRecapPlaybackState.Speaking // a recap read starts from another screen, not this VM
        advanceUntilIdle()
        vm.setAutoReadAloud(false)

        assertEquals(0, playback.stopped)
    }

    @Test
    fun `dismissError clears the banner`() = runTest(dispatcher) {
        val session = FakeSessionRepo(throwOnChat = LlmError.Transport(ProviderId.Claude, IllegalStateException("eof")))
        val (vm, _, _) = makeViewModel(session = session)
        collectUiState(vm)
        vm.send("hi")
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.error)

        vm.dismissError()
        advanceUntilIdle()
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `whitespace-only send is a no-op`() = runTest(dispatcher) {
        val session = FakeSessionRepo(tokens = listOf("ok"))
        val (vm, _, _) = makeViewModel(session = session)
        collectUiState(vm)

        vm.send("   ")
        advanceUntilIdle()

        assertEquals(0, session.chatCalls.size)
        assertTrue(vm.uiState.value.turns.isEmpty())
    }

    @Test
    fun `system prompt grounds in fiction title and current chapter`() = runTest(dispatcher) {
        val session = FakeSessionRepo(tokens = listOf("ok"))
        val (vm, _, _) = makeViewModel(
            session = session,
            fictionId = "f1",
            fictionTitle = "Sky Pride",
            playbackState = playbackOf(fictionId = "f1", chapterTitle = "Chapter 7"),
        )

        vm.send("ok")
        advanceUntilIdle()

        val sp = session.lastSystemPrompt
        assertNotNull(sp)
        assertTrue(sp!!.contains("Sky Pride"))
        assertTrue(sp.contains("Chapter 7"))
        assertTrue(sp.contains("Don't spoil"))
    }

    @Test
    fun `system prompt omits chapter clause when listening to a different fiction`() = runTest(dispatcher) {
        val session = FakeSessionRepo(tokens = listOf("ok"))
        val (vm, _, _) = makeViewModel(
            session = session,
            fictionId = "f1",
            fictionTitle = "Sky Pride",
            playbackState = playbackOf(fictionId = "other", chapterTitle = "Some other chapter"),
        )

        vm.send("ok")
        advanceUntilIdle()

        val sp = session.lastSystemPrompt!!
        assertTrue(sp.contains("Sky Pride"))
        assertFalse(sp.contains("Some other chapter"))
    }

    // ── Cross-fiction memory (issue #217) ──────────────────────────

    @Test
    fun `cross-fiction block appended when toggle on and another book has matching name`() =
        runTest(dispatcher) {
            // Seed: a prior book "f-prior" has an entry for "Kelsier".
            // Current chat is in "f-current". User asks about Kelsier.
            val memory = FakeFictionMemoryRepo().apply {
                seed("f-prior", "Kelsier", "Mistborn, leader of the crew")
            }
            val session = FakeSessionRepo(tokens = listOf("ok"))
            // The CrossFictionMemoryBlock uses fictionRepo.fictionById
            // to resolve titles for other books. The multi-title fake
            // resolves f-prior → "Mistborn" so the block renders cleanly.
            val fictionRepo = FakeFictionRepoMulti(
                mapOf(
                    "f-current" to "Sky Pride",
                    "f-prior" to "Mistborn",
                ),
            )
            val vm = ChatViewModel(
                sessionRepo = session,
                fictionRepo = fictionRepo,
                playback = FakePlayback(playbackOf()),
                configFlow = flowOf(LlmConfig(provider = ProviderId.Claude)),
                settingsRepo = FakeSettingsRepo(carryMemoryAcrossFictions = true),
                memoryRepo = memory,
                savedState = SavedStateHandle(mapOf("fictionId" to "f-current")),
            )
            backgroundScope.launch { vm.uiState.collect {} }

            vm.send("Who is Kelsier?")
            advanceUntilIdle()

            val sp = session.lastSystemPrompt!!
            assertTrue(
                "cross-fiction block must appear when memory has a match. sp=$sp",
                sp.contains("Cross-fiction context"),
            )
            assertTrue("entity name surfaces in block", sp.contains("Kelsier"))
            assertTrue("source-book title surfaces", sp.contains("Mistborn"))
        }

    @Test
    fun `cross-fiction block omitted when toggle off`() = runTest(dispatcher) {
        val memory = FakeFictionMemoryRepo().apply {
            seed("f-prior", "Kelsier", "Mistborn")
        }
        val session = FakeSessionRepo(tokens = listOf("ok"))
        val (vm, _, _) = makeViewModel(
            session = session,
            memory = memory,
            settings = FakeSettingsRepo(carryMemoryAcrossFictions = false),
        )

        vm.send("Who is Kelsier?")
        advanceUntilIdle()

        val sp = session.lastSystemPrompt!!
        assertFalse(
            "cross-fiction block must NOT appear when toggle is OFF. sp=$sp",
            sp.contains("Cross-fiction context"),
        )
    }

    @Test
    fun `assistant reply extracts entities into memory after send completes`() =
        runTest(dispatcher) {
            // The AI reply contains a defining sentence the regex
            // extractor recognises. Post-completion, the entity should
            // be upserted into the per-fiction memory.
            val session = FakeSessionRepo(
                tokens = listOf("Vin is a Mistborn who works with the crew."),
            )
            val memory = FakeFictionMemoryRepo()
            val (vm, _, _) = makeViewModel(
                fictionId = "f-current",
                session = session,
                memory = memory,
            )
            backgroundScope.launch { vm.uiState.collect {} }

            vm.send("Tell me about Vin")
            advanceUntilIdle()

            val recorded = memory.forFictionOnce("f-current")
            assertEquals(
                "expected exactly one entity from the reply, got: $recorded",
                1, recorded.size,
            )
            assertEquals("Vin", recorded.first().name)
            assertTrue(recorded.first().summary.contains("Mistborn"))
        }

    // Issue #215 — multi-modal image input composer state.

    @Test
    fun `attachImage sets pending image and clearPendingImage removes it`() =
        runTest(dispatcher) {
            val (vm, _, _) = makeViewModel()
            collectUiState(vm)
            advanceUntilIdle()
            assertNull(vm.uiState.value.pendingImage)

            val attachment = ImageAttachment(
                uri = "content://media/picture/123",
                base64 = "Zm9v",
                mimeType = "image/jpeg",
                widthPx = 800,
                heightPx = 600,
            )
            vm.attachImage(attachment)
            advanceUntilIdle()
            assertEquals(attachment, vm.uiState.value.pendingImage)

            vm.clearPendingImage()
            advanceUntilIdle()
            assertNull(vm.uiState.value.pendingImage)
        }

    @Test
    fun `send clears pending image and the next turn carries the URI`() =
        runTest(dispatcher) {
            val session = FakeSessionRepo(tokens = listOf("I see a cat."))
            val (vm, _, _) = makeViewModel(session = session)
            collectUiState(vm)
            advanceUntilIdle()

            val attachment = ImageAttachment(
                uri = "content://media/picture/456",
                base64 = "Zm9v",
                mimeType = "image/jpeg",
                widthPx = 1280,
                heightPx = 720,
            )
            vm.attachImage(attachment)
            vm.send("what's in this photo?")
            advanceUntilIdle()

            // The composer state cleared on send.
            assertNull(vm.uiState.value.pendingImage)

            // The user turn (most-recently appended) picks up the URI
            // via the in-memory keyed-by-text overlay.
            val userTurns = vm.uiState.value.turns.filter {
                it.role == ChatTurn.Role.User
            }
            assertEquals(1, userTurns.size)
            assertEquals("what's in this photo?", userTurns.first().text)
            assertEquals(
                "content://media/picture/456",
                userTurns.first().imageUri,
            )
        }
}

// ── Fakes ──────────────────────────────────────────────────────────

/**
 * Stand-in for [LlmSessionRepository]. Overrides all three methods
 * the ViewModel touches — `observeMessages`, `createSession`, `chat`.
 * Backed by an in-memory list so observeMessages reflects what
 * createSession + chat append.
 */
private class FakeSessionRepo(
    var tokens: List<String> = emptyList(),
    var throwOnChat: Throwable? = null,
    /** Thrown after every token was emitted: a stream that fails part-way. */
    var throwAfterTokens: Throwable? = null,
    /** Issue #1057 — when non-null, the stream emits its first token,
     *  then suspends on [gate] before continuing. Lets a test wedge a
     *  second send() in between to reproduce the cancel-replace race
     *  deterministically. The test completes [gate] to release it. */
    var gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null,
) : LlmSessionRepository(
    sessionDao = ThrowingSessionDao,
    messageDao = ThrowingMessageDao,
    llm = unreachableLlmRepository(),
) {
    var createSessionCount: Int = 0
    var createdSessionId: String? = null
    var lastSystemPrompt: String? = null
    val chatCalls: MutableList<Pair<String, String>> = mutableListOf()
    private val messages = MutableStateFlow<List<LlmMessage>>(emptyList())

    override fun observeMessages(sessionId: String): Flow<List<LlmMessage>> =
        messages.asStateFlow()

    override suspend fun createSession(
        name: String,
        provider: ProviderId,
        model: String,
        systemPrompt: String?,
        featureKind: FeatureKind?,
        anchorFictionId: String?,
        anchorChapterId: String?,
        explicitId: String?,
    ): String {
        createSessionCount++
        createdSessionId = explicitId
        lastSystemPrompt = systemPrompt
        return explicitId ?: "fake-session"
    }

    override suspend fun updateSystemPrompt(sessionId: String, systemPrompt: String?) {
        lastSystemPrompt = systemPrompt
    }

    override fun chat(
        sessionId: String,
        userMessage: String,
        userParts: List<`in`.jphe.storyvox.llm.LlmContentBlock>?,
    ): Flow<String> = flow {
        chatCalls += sessionId to userMessage
        // Persist the user turn synchronously, mirroring real repo
        // behaviour ("user msg saved before stream begins").
        messages.update { it + LlmMessage(LlmMessage.Role.user, userMessage) }
        throwOnChat?.let { throw it }
        val buf = StringBuilder()
        tokens.forEachIndexed { index, t ->
            buf.append(t)
            emit(t)
            // Issue #1057 — after the first token, hold the stream open
            // so a test (or, in production, a real cancel) can intervene
            // mid-flight. The flow stays suspended here; if the job is
            // cancelled while awaiting, .await() throws Cancellation and
            // the flow unwinds through onCompletion exactly as the bug
            // requires.
            if (index == 0) gate?.await()
        }
        throwAfterTokens?.let { throw it }
        // On clean completion, the real repo persists the assistant
        // turn — replicate so observeMessages reflects history.
        messages.update { it + LlmMessage(LlmMessage.Role.assistant, buf.toString()) }
    }
}

private object ThrowingSessionDao : LlmSessionDao {
    override suspend fun upsert(session: LlmSession) = error("not used in fake")
    override fun observeAll(): Flow<List<LlmSession>> = error("not used in fake")
    override suspend fun get(id: String): LlmSession? = error("not used in fake")
    override suspend fun touchLastUsed(id: String, ts: Long) = error("not used in fake")
    override suspend fun updateSystemPrompt(id: String, systemPrompt: String?) =
        error("not used in fake")
    override suspend fun delete(id: String) = error("not used in fake")
    override suspend fun deleteAll() = error("not used in fake")
}

private object ThrowingMessageDao : LlmMessageDao {
    override suspend fun insert(message: LlmStoredMessage): Long = error("not used in fake")
    override fun observeBySession(sessionId: String): Flow<List<LlmStoredMessage>> =
        error("not used in fake")
    override suspend fun getBySession(sessionId: String): List<LlmStoredMessage> =
        error("not used in fake")
    override suspend fun deleteBySession(sessionId: String) = error("not used in fake")
}

/** LlmRepository is non-open — but our [FakeSessionRepo] overrides
 *  every method that would otherwise touch it, so this instance is
 *  never reached. We pass a syntactically-valid one to satisfy the
 *  base ctor. */
private fun unreachableLlmRepository(): LlmRepository {
    val cfg = flowOf(LlmConfig())
    return LlmRepository(
        configFlow = cfg,
        claude = unreachableClaude(),
        openAi = unreachableOpenAi(),
        ollama = unreachableOllama(),
        vertex = unreachableVertex(),
        foundry = unreachableFoundry(),
        bedrock = unreachableBedrock(),
        teams = unreachableTeams(),
    )
}

private fun unreachableClaude(): ClaudeApiProvider =
    object : ClaudeApiProvider(
        http = okhttp3.OkHttpClient(),
        store = NullStore,
        configFlow = flowOf(LlmConfig()),
        json = kotlinx.serialization.json.Json,
    ) {
        override fun stream(messages: List<LlmMessage>, systemPrompt: String?, model: String?) =
            error("unreachable")
    }

private fun unreachableOpenAi(): OpenAiApiProvider =
    object : OpenAiApiProvider(
        http = okhttp3.OkHttpClient(),
        store = NullStore,
        configFlow = flowOf(LlmConfig()),
        json = kotlinx.serialization.json.Json,
    ) {
        override fun stream(messages: List<LlmMessage>, systemPrompt: String?, model: String?) =
            error("unreachable")
    }

private fun unreachableOllama(): OllamaProvider =
    object : OllamaProvider(
        http = okhttp3.OkHttpClient(),
        configFlow = flowOf(LlmConfig()),
        json = kotlinx.serialization.json.Json,
    ) {
        override fun stream(messages: List<LlmMessage>, systemPrompt: String?, model: String?) =
            error("unreachable")
    }

private fun unreachableVertex(): `in`.jphe.storyvox.llm.provider.VertexProvider =
    object : `in`.jphe.storyvox.llm.provider.VertexProvider(
        http = okhttp3.OkHttpClient(),
        store = NullStore,
        configFlow = flowOf(LlmConfig()),
        json = kotlinx.serialization.json.Json,
        tokenSource = `in`.jphe.storyvox.llm.auth.GoogleOAuthTokenSource(okhttp3.OkHttpClient()),
    ) {
        override fun stream(messages: List<LlmMessage>, systemPrompt: String?, model: String?) =
            error("unreachable")
    }

private fun unreachableFoundry(): `in`.jphe.storyvox.llm.provider.AzureFoundryProvider =
    object : `in`.jphe.storyvox.llm.provider.AzureFoundryProvider(
        http = okhttp3.OkHttpClient(),
        store = NullStore,
        configFlow = flowOf(LlmConfig()),
        json = kotlinx.serialization.json.Json,
    ) {
        override fun stream(messages: List<LlmMessage>, systemPrompt: String?, model: String?) =
            error("unreachable")
    }

private fun unreachableBedrock(): `in`.jphe.storyvox.llm.provider.BedrockProvider =
    object : `in`.jphe.storyvox.llm.provider.BedrockProvider(
        http = okhttp3.OkHttpClient(),
        store = NullStore,
        configFlow = flowOf(LlmConfig()),
        json = kotlinx.serialization.json.Json,
    ) {
        override fun stream(messages: List<LlmMessage>, systemPrompt: String?, model: String?) =
            error("unreachable")
    }

private fun unreachableTeams(): `in`.jphe.storyvox.llm.provider.AnthropicTeamsProvider =
    object : `in`.jphe.storyvox.llm.provider.AnthropicTeamsProvider(
        http = okhttp3.OkHttpClient(),
        store = NullStore,
        configFlow = flowOf(LlmConfig()),
        authApi = `in`.jphe.storyvox.llm.auth.AnthropicTeamsAuthApi(okhttp3.OkHttpClient()),
        authRepo = `in`.jphe.storyvox.llm.auth.AnthropicTeamsAuthRepository(NullStore),
        json = kotlinx.serialization.json.Json,
    ) {
        override fun stream(messages: List<LlmMessage>, systemPrompt: String?, model: String?) =
            error("unreachable")
    }

private object NullStore : `in`.jphe.storyvox.llm.LlmCredentialsStore() {
    override fun claudeApiKey(): String? = null
    override fun openAiApiKey(): String? = null
}

// ── Feature-API fakes ──────────────────────────────────────────────

private fun playbackOf(
    fictionId: String? = null,
    chapterId: String? = null,
    chapterTitle: String = "",
    fictionTitle: String = "",
): UiPlaybackState = UiPlaybackState(
    fictionId = fictionId,
    chapterId = chapterId,
    chapterTitle = chapterTitle,
    fictionTitle = fictionTitle,
    coverUrl = null,
    isPlaying = false,
    positionMs = 0L,
    durationMs = 0L,
    sentenceStart = 0,
    sentenceEnd = 0,
    speed = 1f,
    pitch = 1f,
    voiceId = null,
    voiceLabel = "",
)

private class FakeFictionRepo(
    private val fictionId: String,
    private val title: String?,
) : FictionRepositoryUi {
    override val library: Flow<List<UiFiction>> = flowOf(emptyList())
    override val follows: Flow<List<UiFollow>> = flowOf(emptyList())
    override fun fictionById(id: String): Flow<UiFiction?> =
        flowOf(if (id == fictionId && title != null) uiFictionOf(id, title) else null)
    override fun fictionLoadError(id: String): Flow<String?> = flowOf(null)
    override fun chaptersFor(fictionId: String): Flow<List<UiChapter>> = flowOf(emptyList())
    override fun observeIsInLibrary(fictionId: String): Flow<Boolean> = flowOf(false)
    override suspend fun chapterTextById(chapterId: String): String? = null
    override suspend fun setDownloadMode(fictionId: String, mode: DownloadMode) = Unit
    override suspend fun follow(fictionId: String, follow: Boolean) = Unit
    override suspend fun setFollowedRemote(
        fictionId: String,
        followed: Boolean,
    ): `in`.jphe.storyvox.feature.api.SetFollowedRemoteResult =
        `in`.jphe.storyvox.feature.api.SetFollowedRemoteResult.Success
    override suspend fun markAllCaughtUp() = 0
    override suspend fun refreshFollows() = Unit
    override suspend fun addByUrl(url: String, preferredSourceId: String?): UiAddByUrlResult = UiAddByUrlResult.UnrecognizedUrl
    override fun previewUrl(url: String) = emptyList<`in`.jphe.storyvox.feature.api.UiRouteCandidate>()
}

/**
 * Issue #217 — variant that resolves multiple fiction ids to titles.
 * Needed by the cross-fiction-memory tests, where the prompt-builder
 * resolves OTHER books' titles for the rendered block.
 */
private class FakeFictionRepoMulti(
    private val titlesById: Map<String, String>,
) : FictionRepositoryUi {
    override val library: Flow<List<UiFiction>> = flowOf(emptyList())
    override val follows: Flow<List<UiFollow>> = flowOf(emptyList())
    override fun fictionById(id: String): Flow<UiFiction?> =
        flowOf(titlesById[id]?.let { uiFictionOf(id, it) })
    override fun fictionLoadError(id: String): Flow<String?> = flowOf(null)
    override fun chaptersFor(fictionId: String): Flow<List<UiChapter>> = flowOf(emptyList())
    override fun observeIsInLibrary(fictionId: String): Flow<Boolean> = flowOf(false)
    override suspend fun chapterTextById(chapterId: String): String? = null
    override suspend fun setDownloadMode(fictionId: String, mode: DownloadMode) = Unit
    override suspend fun follow(fictionId: String, follow: Boolean) = Unit
    override suspend fun setFollowedRemote(
        fictionId: String,
        followed: Boolean,
    ): `in`.jphe.storyvox.feature.api.SetFollowedRemoteResult =
        `in`.jphe.storyvox.feature.api.SetFollowedRemoteResult.Success
    override suspend fun markAllCaughtUp() = 0
    override suspend fun refreshFollows() = Unit
    override suspend fun addByUrl(url: String, preferredSourceId: String?): UiAddByUrlResult = UiAddByUrlResult.UnrecognizedUrl
    override fun previewUrl(url: String) = emptyList<`in`.jphe.storyvox.feature.api.UiRouteCandidate>()
}

private fun uiFictionOf(id: String, title: String) = UiFiction(
    id = id,
    title = title,
    author = "",
    coverUrl = null,
    rating = 0f,
    chapterCount = 0,
    isOngoing = true,
    synopsis = "",
)

private class FakePlayback(initial: UiPlaybackState) : PlaybackControllerUi {
    override val state: StateFlow<UiPlaybackState> = MutableStateFlow(initial).asStateFlow()
    override val chapterText: Flow<String> = flowOf("")
    /** The engine's recap state; a test drives it to Speaking and back to Idle like the real engine does. */
    val recap = MutableStateFlow(UiRecapPlaybackState.Idle)
    override val recapPlayback: Flow<UiRecapPlaybackState> = recap
    override fun play() = Unit
    val log: MutableList<String> = mutableListOf()
    override fun pause() { log += "pause" }
    override fun seekTo(ms: Long) = Unit
    override fun seekToChar(charOffset: Int) = Unit
    override fun skipForward() = Unit
    override fun skipBack() = Unit
    override fun nextSentence() = Unit
    override fun previousSentence() = Unit
    override fun nextParagraph() = Unit
    override fun previousParagraph() = Unit
    override fun nextChapter() = Unit
    override fun previousChapter() = Unit
    override fun setSpeed(speed: Float) = Unit
    override fun setPitch(pitch: Float) = Unit
    override fun setPunctuationPauseMultiplier(multiplier: Float) = Unit
    override fun startListening(
        fictionId: String,
        chapterId: String,
        charOffset: Int,
        autoPlay: Boolean,
    ) = Unit
    override fun startSleepTimer(mode: UiSleepTimerMode) = Unit
    override fun cancelSleepTimer() = Unit
    val spoken: MutableList<String> = mutableListOf()
    var stopped: Int = 0
    /** When set, speakText parks here after starting, like a voice that is still loading. */
    var speakGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    override suspend fun speakText(text: String) {
        spoken += text; log += "speak:$text"
        speakGate?.let { it.await(); log += "done:$text" }
        // the real engine reports Speaking once an utterance has started; a dropped one (engine unavailable) never does
        if (!speakNoSpeech && !delayForwarding) recap.value = UiRecapPlaybackState.Speaking
    }
    override suspend fun speakTextForOutcome(text: String): UiSpeakOutcome {
        speakText(text)
        return if (speakNoSpeech) UiSpeakOutcome.Unavailable else UiSpeakOutcome.Started
    }
    /** When true the engine's Speaking is not mirrored yet when speakText returns (the real controller forwards it through a separate collector). */
    var delayForwarding: Boolean = false
    /** When true, speakText returns without any speech, like a dropped utterance (no engine bound). */
    var speakNoSpeech: Boolean = false
    override fun stopSpeaking() { stopped++ }
    override fun bookmarkHere() = Unit
    override fun clearBookmark() = Unit
    override fun jumpToBookmark() = Unit
}

/** Minimal settings stub — only the [settings] flow is read by
 *  ChatViewModel, but [SettingsRepositoryUi] is a wide interface so
 *  every method must be implemented; setters are no-ops. */
private class FakeSettingsRepo(
    chatGrounding: UiChatGrounding = UiChatGrounding(),
    carryMemoryAcrossFictions: Boolean = true,
) : SettingsRepositoryUi {
    private val ai = UiAiSettings(
        chatGrounding = chatGrounding,
        carryMemoryAcrossFictions = carryMemoryAcrossFictions,
    )
    override val settings: Flow<UiSettings> = flowOf(
        UiSettings(
            ttsEngine = "VoxSherpa",
            defaultVoiceId = null,
            defaultSpeed = 1f,
            defaultPitch = 1f,
            themeOverride = ThemeOverride.System,
            downloadOnWifiOnly = true,
            pollIntervalHours = 6,
            isSignedIn = false,
            ai = ai,
        ),
    )
    override suspend fun setTheme(override: ThemeOverride) = Unit
    override suspend fun setDefaultSpeed(speed: Float) = Unit
    override suspend fun setDefaultPitch(pitch: Float) = Unit
    override suspend fun setDefaultVoice(voiceId: String?) = Unit
    override suspend fun setDownloadOnWifiOnly(enabled: Boolean) = Unit
    override suspend fun setPollIntervalHours(hours: Int) = Unit
    override suspend fun setPunctuationPauseMultiplier(multiplier: Float) = Unit
        override suspend fun setPitchInterpolationHighQuality(enabled: Boolean) = Unit
    override suspend fun setVoiceLexicon(voiceId: String, path: String?) = Unit
    override suspend fun setVoicePhonemizerLang(voiceId: String, langCode: String?) = Unit
    override suspend fun setPlaybackBufferChunks(chunks: Int) = Unit
    override suspend fun setWarmupWait(enabled: Boolean) = Unit
    override suspend fun setCatchupPause(enabled: Boolean) = Unit
    override suspend fun setFullPrerender(enabled: Boolean) = Unit
    override suspend fun setCacheQuotaBytes(bytes: Long) = Unit
    override suspend fun clearCache(): Long = 0L
    override suspend fun setVoiceSteady(enabled: Boolean) = Unit
    override suspend fun signIn() = Unit
    override suspend fun signOut() = Unit
    override suspend fun setPalaceHost(host: String) = Unit
    override suspend fun setPalaceApiKey(apiKey: String) = Unit
    override suspend fun clearPalaceConfig() = Unit
    override suspend fun testPalaceConnection(): PalaceProbeResult = PalaceProbeResult.NotConfigured
    override suspend fun setAiProvider(provider: UiLlmProvider?) = Unit
    override suspend fun setClaudeApiKey(key: String?) = Unit
    override suspend fun setClaudeModel(model: String) = Unit
    override suspend fun setOpenAiApiKey(key: String?) = Unit
    override suspend fun setOpenAiModel(model: String) = Unit
    override suspend fun setOllamaBaseUrl(url: String) = Unit
    override suspend fun setOllamaModel(model: String) = Unit
    override suspend fun setVertexApiKey(key: String?) = Unit
    override suspend fun setVertexModel(model: String) = Unit
    override suspend fun setVertexServiceAccountJson(json: String?) = Unit
    override suspend fun setFoundryApiKey(key: String?) = Unit
    override suspend fun setFoundryEndpoint(url: String) = Unit
    override suspend fun setFoundryDeployment(deployment: String) = Unit
    override suspend fun setFoundryServerless(serverless: Boolean) = Unit
    override suspend fun setBedrockAccessKey(key: String?) = Unit
    override suspend fun setBedrockSecretKey(key: String?) = Unit
    override suspend fun setBedrockRegion(region: String) = Unit
    override suspend fun setBedrockModel(model: String) = Unit
    override suspend fun setSendChapterTextEnabled(enabled: Boolean) = Unit
    override suspend fun setChatGroundChapterTitle(enabled: Boolean) = Unit
    override suspend fun setChatGroundCurrentSentence(enabled: Boolean) = Unit
    override suspend fun setChatGroundEntireChapter(enabled: Boolean) = Unit
    override suspend fun setChatGroundEntireBookSoFar(enabled: Boolean) = Unit
    override suspend fun setCarryMemoryAcrossFictions(enabled: Boolean) = Unit
    override suspend fun setAiActionsEnabled(enabled: Boolean) = Unit
    override suspend fun acknowledgeAiPrivacy() = Unit
    override suspend fun resetAiSettings() = Unit
    override suspend fun signOutGitHub() = Unit
    override suspend fun setGitHubPrivateReposEnabled(enabled: Boolean) = Unit
        override suspend fun addRssFeed(url: String) = Unit
        override suspend fun removeRssFeed(fictionId: String) = Unit
        override suspend fun removeRssFeedByUrl(url: String) = Unit
        override val rssSubscriptions: kotlinx.coroutines.flow.Flow<List<String>> = kotlinx.coroutines.flow.flowOf(emptyList())
        override val epubFolderUri: kotlinx.coroutines.flow.Flow<String?> = kotlinx.coroutines.flow.flowOf(null)
        override suspend fun setEpubFolderUri(uri: String) = Unit
        override suspend fun clearEpubFolder() = Unit
        override val pdfFolderUri: kotlinx.coroutines.flow.Flow<String?> = kotlinx.coroutines.flow.flowOf(null)
        override suspend fun setPdfFolderUri(uri: String) = Unit
        override suspend fun clearPdfFolder() = Unit
        override suspend fun setWikipediaLanguageCode(code: String) = Unit
        override suspend fun setDiscordApiToken(token: String?) = Unit
        override suspend fun setDiscordServer(serverId: String, serverName: String) = Unit
        override suspend fun setDiscordCoalesceMinutes(minutes: Int) = Unit
        override suspend fun fetchDiscordGuilds(): List<Pair<String, String>> = emptyList()
        override suspend fun setTelegramApiToken(token: String?) = Unit
        override suspend fun probeTelegramBot(): String? = null
        override suspend fun fetchTelegramChannels(): List<Pair<String, String>> = emptyList()
        override suspend fun setSourcePluginEnabled(id: String, enabled: Boolean) = Unit
        override suspend fun setSourceFavorite(id: String, favorite: Boolean) = Unit
        override suspend fun setSourceDisplayOrder(order: List<String>) = Unit
        override suspend fun setVoiceFamilyEnabled(id: String, enabled: Boolean) = Unit
        override suspend fun setNotionDatabaseId(id: String) = Unit
        override suspend fun setNotionApiToken(token: String?) = Unit
        override val outlineHost: kotlinx.coroutines.flow.Flow<String> = kotlinx.coroutines.flow.flowOf("")
        override suspend fun setOutlineHost(host: String) = Unit
        override suspend fun setOutlineApiKey(apiKey: String) = Unit
        override suspend fun clearOutlineConfig() = Unit
        override val suggestedRssFeeds: kotlinx.coroutines.flow.Flow<List<`in`.jphe.storyvox.feature.api.SuggestedFeed>> = kotlinx.coroutines.flow.flowOf(emptyList())
        override suspend fun setSleepShakeToExtendEnabled(enabled: Boolean) = Unit
        override suspend fun setAzureKey(key: String?) = Unit
        override suspend fun setAzureRegion(regionId: String) = Unit
        override suspend fun clearAzureCredentials() = Unit
        override suspend fun setParallelSynthInstances(count: Int) = Unit
        override suspend fun setSynthThreadsPerInstance(count: Int) = Unit
        override suspend fun setAzureFallbackEnabled(enabled: Boolean) = Unit
        override suspend fun setAzureFallbackVoiceId(voiceId: String?) = Unit
        override suspend fun testAzureConnection(): `in`.jphe.storyvox.feature.api.AzureProbeResult =
            `in`.jphe.storyvox.feature.api.AzureProbeResult.NotConfigured
    override suspend fun signOutTeams() = Unit
}

/**
 * Issue #217 — in-memory fake for [FictionMemoryRepository]. Mirrors
 * the production upsert + cross-fiction lookup semantics so the
 * ChatViewModel's prompt-builder and extractor paths can be exercised
 * on plain JVM. Composite key (fictionId, name) — last write wins for
 * non-user-edited entries; user-edited entries are protected from
 * AI-overwrite (mirrors the impl behaviour).
 */
private class FakeFictionMemoryRepo : FictionMemoryRepository {
    val entries: MutableMap<Pair<String, String>, FictionMemoryEntry> = mutableMapOf()
    val flows: MutableMap<String, MutableStateFlow<List<FictionMemoryEntry>>> = mutableMapOf()

    /** Synchronous seeding helper for tests — avoids needing a
     *  CoroutineScope to pre-populate the fake before the VM runs. */
    fun seed(
        fictionId: String,
        name: String,
        summary: String,
        entityType: FictionMemoryEntry.Kind = FictionMemoryEntry.Kind.CHARACTER,
    ) {
        entries[fictionId to name] = FictionMemoryEntry(
            fictionId = fictionId,
            entityType = entityType.name,
            name = name,
            summary = summary,
            firstSeenChapterIndex = null,
            lastUpdated = System.currentTimeMillis(),
            userEdited = false,
        )
    }

    /** When set, recordEntity parks here (memory recording still pending). */
    var recordGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    override suspend fun recordEntity(
        fictionId: String,
        entityType: FictionMemoryEntry.Kind,
        name: String,
        summary: String,
        firstSeenChapterIndex: Int?,
        userEdited: Boolean,
    ) {
        recordGate?.await()
        val key = fictionId to name.trim()
        if (!userEdited) {
            val existing = entries[key]
            if (existing?.userEdited == true) return
        }
        entries[key] = FictionMemoryEntry(
            fictionId = fictionId,
            entityType = entityType.name,
            name = name.trim(),
            summary = summary.trim().take(FictionMemoryRepository.SUMMARY_MAX_CHARS),
            firstSeenChapterIndex = firstSeenChapterIndex,
            lastUpdated = System.currentTimeMillis(),
            userEdited = userEdited,
        )
        flows[fictionId]?.update { entries.values.filter { it.fictionId == fictionId } }
    }

    override suspend fun findEntityAcrossFictions(
        name: String,
        excludeFictionId: String?,
    ): List<FictionMemoryEntry> = entries.values
        .filter { it.name == name.trim() && it.fictionId != excludeFictionId }
        .sortedByDescending { it.lastUpdated }

    override fun entitiesForFiction(fictionId: String) =
        flows.getOrPut(fictionId) {
            MutableStateFlow(entries.values.filter { it.fictionId == fictionId })
        }.asStateFlow()

    override suspend fun forFictionOnce(fictionId: String): List<FictionMemoryEntry> =
        entries.values.filter { it.fictionId == fictionId }

    override suspend fun deleteEntry(fictionId: String, name: String) {
        entries.remove(fictionId to name.trim())
        flows[fictionId]?.update { entries.values.filter { it.fictionId == fictionId } }
    }
}
