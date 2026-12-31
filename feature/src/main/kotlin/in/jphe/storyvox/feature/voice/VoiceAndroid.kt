package `in`.jphe.storyvox.feature.voice

import android.content.Context
import android.content.Intent
import dagger.hilt.android.qualifiers.ApplicationContext
import `in`.jphe.storyvox.data.briefing.BriefingPlanner
import `in`.jphe.storyvox.data.notes.NoteEntity
import `in`.jphe.storyvox.data.notes.NotesRepository
import `in`.jphe.storyvox.data.notes.TranscriptionStatus
import `in`.jphe.storyvox.data.repository.FictionRepository
import `in`.jphe.storyvox.data.repository.FollowsRepository
import `in`.jphe.storyvox.data.source.model.FictionResult
import `in`.jphe.storyvox.data.source.model.SearchQuery
import `in`.jphe.storyvox.feature.api.SettingsRepositoryUi
import `in`.jphe.storyvox.feature.library.ShelfOpenRequests
import `in`.jphe.storyvox.feature.sources.SearchableSources
import `in`.jphe.storyvox.data.source.FictionSourceIdResolver
import `in`.jphe.storyvox.data.source.plugin.SourcePluginRegistry
import `in`.jphe.storyvox.feature.feed.FeedLogic
import `in`.jphe.storyvox.data.db.entity.Shelf
import `in`.jphe.storyvox.data.repository.LibraryRepository
import `in`.jphe.storyvox.data.repository.ShelfRepository
import `in`.jphe.storyvox.feature.api.UiSpeakOutcome
import `in`.jphe.storyvox.feature.api.PlaybackControllerUi
import `in`.jphe.storyvox.feature.api.UiSleepTimerMode
import `in`.jphe.storyvox.playback.auto.AutoPlaybackResolver
import `in`.jphe.storyvox.playback.briefing.BriefingQueueController
import `in`.jphe.storyvox.playback.briefing.BriefingSettingsStore
import `in`.jphe.storyvox.playback.transcribe.AsrModelProvider
import `in`.jphe.storyvox.playback.transcribe.MicCaptureProcessor
import `in`.jphe.storyvox.playback.transcribe.RecognizedWordSource
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The phone's ears: the existing on-device streaming recogniser ([MicCaptureProcessor], sherpa-onnx), used for one
 * utterance. Ends when words stop arriving for [GAP_MS], when nothing is said for [FIRST_WORD_MS], or at [MAX_MS].
 * Returns null when nothing was heard, which is also what a missing RECORD_AUDIO grant or an undownloaded model
 * looks like (the recogniser stays silent then; see its KDoc). Behaviour on a handset is NOT validated yet (needs
 * the ASR model and a device: the install card for 1.17.2).
 */
@Singleton
class MicWordsEars @Inject constructor(
    private val mic: MicCaptureProcessor,
    private val model: AsrModelProvider,
) : VoiceEars {
    /** The recogniser stays silent without its model (MicCaptureProcessor.start), so no model means no ears. */
    override fun canHear(): Boolean = model.isReady()

    /** A model fetched before the checksum marker existed: its files checked where they are, no network. */
    override suspend fun checkInPlace(): Boolean = model.verifyInPlace()

    /** The same download the reader's voice-paced switch runs; it ends in Done or Failed. */
    override suspend fun getReady(): Boolean {
        // bounded: a slow or stalled server ends the pass with "did not download" instead of holding it (and the
        // paused narration) open; finished files survive for the next double press
        withTimeoutOrNull(PREPARE_MS) { model.download().collect { } }
        return model.isReady()
    }

    override suspend fun listenOnce(): String? = listenOnceFrom(mic, CoroutineScope(Dispatchers.Default))

    internal companion object {
        const val POLL_MS = 100L
        const val FIRST_WORD_MS = 6_000L
        const val GAP_MS = 2_000L
        const val MAX_MS = 15_000L
        const val DRAIN_MS = 500L         // the most the pass waits for the end marker after the flush
        const val PREPARE_MS = 300_000L   // 45 MB in five minutes is about 150 kB/s
    }
}

/** The phone's hands and voice: the real player, briefing queue and TTS. */
@Singleton
class PlayerVoiceHands @Inject constructor(
    private val playback: PlaybackControllerUi,
    private val briefingQueue: BriefingQueueController,
    private val briefingStore: BriefingSettingsStore,
    private val follows: FollowsRepository,
    private val registry: SourcePluginRegistry,
    private val resolver: AutoPlaybackResolver,
    private val libraryRepo: LibraryRepository,
    private val shelfRepo: ShelfRepository,
    private val notes: NotesRepository,
    private val fictions: FictionRepository,
    private val settings: SettingsRepositoryUi,
    @ApplicationContext private val appContext: Context,
    private val shelfOpen: ShelfOpenRequests,
) : VoiceHands {
    // one pass at a time: the sleep timer as the pass found it, and whether the pass itself set or cancelled one
    @Volatile private var timerAtPauseMs: Long? = null
    @Volatile private var timerChangedByVoice = false

    /** #1909: ask the Library for [shelf] and bring the app up on the Library route; false (request withdrawn) when the app has no launch intent. */
    override suspend fun openShelf(shelf: Shelf): Boolean {
        val launch = appContext.packageManager.getLaunchIntentForPackage(appContext.packageName) ?: return false
        shelfOpen.request(shelf)
        launch.putExtra(ShelfOpenRequests.EXTRA_OPEN_LIBRARY, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        withContext(Dispatchers.Main) { appContext.startActivity(launch) }
        return true
    }

    override suspend fun facts(): VoicePlayerFacts {
        val s = playback.state.first() ?: return VoicePlayerFacts()
        return VoicePlayerFacts(
            fictionTitle = s.fictionTitle.ifBlank { null },
            chapterTitle = s.chapterTitle.ifBlank { null },
            isPlaying = s.isPlaying,
            speed = s.speed,
            fictionId = s.fictionId,
        )
    }

    /** The library and the follows, as one list by id (slice 3: library only, no network). */
    override suspend fun findBooks(query: String): List<VoiceBook> {
        val library = runCatching { libraryRepo.snapshot() }.getOrDefault(emptyList()).map { VoiceBook(it.id, it.title) }
        val followed = runCatching { follows.snapshot() }.getOrDefault(emptyList()).map { VoiceBook(it.id, it.title) }
        return (library + followed).distinctBy { it.id }
    }

    /**
     * A title that is not in the library: the sources the user has switched on that search ([SearchableSources], the
     * chat tool's rule), each through the repository call the Search screen uses (which caches its hits as rows, so a
     * pick can be played), in registry order, on Dispatchers.IO so a source that blocks cannot hold the pass (#1945 r3).
     */
    override suspend fun searchTitle(query: String): List<VoiceResult> {
        val enabled = runCatching { settings.settings.first().sourcePluginsEnabled }.getOrDefault(emptyMap())
        val sources = SearchableSources.filter(registry.all, enabled).map { d ->
            VoiceSearchSource(d.displayName) { term ->
                (fictions.search(SearchQuery(term = term), d.id) as? FictionResult.Success)?.value?.items.orEmpty()
                    .map { VoiceResult(it.id, it.title, it.author, d.displayName) }
            }
        }
        return VoiceTitleSearch.search(query, sources, sourceDispatcher = Dispatchers.IO)
    }

    /** The library only (the follows are not read here); a failed read throws and the loop says so. */
    override suspend fun libraryBooks(): List<VoiceBook> = libraryRepo.snapshot().map { VoiceBook(it.id, it.title) }
    /** The follows only (the library is not read here); a failed read throws and the loop says so. */
    override suspend fun followedBooks(): List<VoiceBook> = readFollows(follows)
    /** The three shelves in their own order, each with the library books on it; a failed read throws and the loop says so. */
    override suspend fun shelves(): List<VoiceShelf> = readShelves(shelfRepo)
    /** The sources switched on (an explicit setting wins, else the plugin default), in registry order; a failed read throws and the loop says so. */
    override suspend fun sourceNames(): List<String> =
        SearchableSources.enabledOnly(registry.all, settings.settings.first().sourcePluginsEnabled).map { it.displayName }

    /** The newest note (the list is ordered by updatedAt, newest first); its words are the body, else the transcript. */
    override suspend fun lastNote(): VoiceNote? {
        val n = runCatching { notes.observeAll().first().firstOrNull() }.getOrNull() ?: return null
        return toVoiceNote(n)
    }

    /** #1911: the notes whose title, body or transcript contains [query], newest first (the DAO orders them). */
    override suspend fun searchNotes(query: String): List<VoiceNote> = notes.search(query).first().map { toVoiceNote(it) }

    private fun toVoiceNote(n: NoteEntity): VoiceNote {
        val text = n.body?.takeIf { it.isNotBlank() } ?: n.transcript
        val pending = n.transcriptionStatus == TranscriptionStatus.PENDING || n.transcriptionStatus == TranscriptionStatus.RUNNING
        return VoiceNote(title = n.title, text = text, transcribing = pending)
    }

    override suspend fun perform(command: VoiceCommand): Boolean {
        var ok = true
        when (command) {
            VoiceCommand.Play -> playback.play()
            VoiceCommand.Pause -> playback.pause()
            VoiceCommand.Next -> playback.nextChapter()
            VoiceCommand.Previous -> playback.previousChapter()
            is VoiceCommand.Seek -> playback.state.first()?.let { s ->
                playback.seekTo((s.positionMs + command.seconds * 1000L).coerceIn(0L, maxOf(0L, s.durationMs)))
            }
            is VoiceCommand.SetSpeed -> playback.setSpeed(command.speed)
            is VoiceCommand.SpeedStep -> playback.state.first()?.let { s ->
                playback.setSpeed((s.speed + if (command.faster) STEP else -STEP).coerceIn(0.5f, 3f))
            }
            is VoiceCommand.SleepIn -> { timerChangedByVoice = true; playback.startSleepTimer(UiSleepTimerMode.Duration(command.minutes)) }
            VoiceCommand.SleepEndOfChapter -> { timerChangedByVoice = true; playback.startSleepTimer(UiSleepTimerMode.EndOfChapter) }
            VoiceCommand.CancelSleep -> { timerChangedByVoice = true; playback.cancelSleepTimer() }
            VoiceCommand.PlayBriefing -> {
                val current = briefingStore.current()
                val day = BriefingPlanner.epochDay(System.currentTimeMillis(), ZoneId.systemDefault())
                val prebuilt = BriefingPlanner.freshPrebuilt(briefingStore.currentPrebuilt(), current.config, day)
                ok = if (prebuilt != null) briefingQueue.startWith(prebuilt, advanceOnChapterDone = true) else briefingQueue.start(current.config)
            }
            VoiceCommand.StopBriefing -> { briefingQueue.stop(); playback.pause() }   // stop() clears the queue only, not the player
            VoiceCommand.PlayFeed -> {
                // the same list and queue as FeedViewModel.playFrom(0)
                val labels = registry.all.associate { it.id to it.displayName }
                val rows = runCatching {
                    FeedLogic.rows(
                        unread = follows.unreadChapters(FeedLogic.FEED_LIMIT),
                        sourceIdOf = FictionSourceIdResolver::resolveByShape,
                        labelOf = labels::get,
                    )
                }.getOrDefault(emptyList())
                ok = briefingQueue.startWith(items = FeedLogic.queue(rows), startIndex = 0, advanceOnChapterDone = true)
            }
            VoiceCommand.AddThis -> ok = false   // hear() turns it into AddToLibrary; never performed as is
            is VoiceCommand.RemoveThisFromShelf -> ok = false   // answered by the loop, which opens the shelf; never performed: voice never deletes (CLAUDE.md, #1909)
            is VoiceCommand.AddThisToShelf -> ok = false   // hear() turns it into AddToShelf; never performed as is
            is VoiceCommand.AddToShelf -> ok = addToShelfChecked(
                command.fictionId, command.shelf,
                { id -> libraryRepo.snapshot().any { it.id == id } },
                { id, s -> shelfRepo.add(id, s) },
                { id, s -> s in shelfRepo.shelvesForFiction(id) },
            )
            is VoiceCommand.AddToLibrary -> ok = addToLibraryChecked(command.fictionId, { fictions.addToLibrary(it) }, { id -> libraryRepo.snapshot().any { it.id == id } })
            is VoiceCommand.PlayTitle -> {
                var t = resolver.targetForBook(command.fictionId)
                // a book found by search has a row but no chapters yet: fetch its detail once, then ask again
                if (t == null) { runCatching { fictions.refreshDetail(command.fictionId) }; t = resolver.targetForBook(command.fictionId) }
                if (t != null) playback.startListening(t.fictionId, t.chapterId, t.charOffset, autoPlay = true) else ok = false
            }
            VoiceCommand.ResumeLast -> {
                // the last-played record (the same one Android Auto's "resume" uses); none yet = nothing to continue
                val t = try { resolver.mostRecent() } catch (ce: CancellationException) { throw ce } catch (e: Exception) { null }
                if (t != null) playback.startListening(t.fictionId, t.chapterId, t.charOffset, autoPlay = true) else ok = false
            }
            VoiceCommand.TakeNote, VoiceCommand.StopNote -> ok = false   // the loop takes these through its NoteRecorder, never here
            VoiceCommand.NowPlaying, VoiceCommand.Help, VoiceCommand.ReadLastNote, VoiceCommand.ReadLibrary, VoiceCommand.ReadSources, VoiceCommand.ReadShelves, VoiceCommand.ReadFollows -> Unit   // answered, never performed
        }
        return ok
    }

    override suspend fun lastPlayedTitle(): String? {
        val t = resolver.mostRecent() ?: return null
        return findBooks("").firstOrNull { it.id == t.fictionId }?.title
    }

    override suspend fun speak(text: String) {
        speakChecked(text)
    }

    override suspend fun speakChecked(text: String): Boolean {
        var started = false
        // speakText returns when speech STARTS (EnginePlayer.speak): subscribe first, speak, and wait for the engine's
        // Speaking then Idle before the mic opens; the old length estimate is only the ceiling (#1920 item 1)
        VoiceSpeech.speakAndAwait(playback.recapPlayback, VoiceSpeech.ceilingMs(text)) {
            (playback.speakTextForOutcome(text) == UiSpeakOutcome.Started).also { started = it }
        }
        return started
    }

    override suspend fun pauseNarration(): Boolean {
        val s = playback.state.first()
        timerAtPauseMs = s?.sleepTimerRemainingMs
        timerChangedByVoice = false
        val playing = s?.isPlaying == true
        if (playing) playback.pause()
        return playing
    }

    /** Not after a sleep timer ended the book during the pass (a model download can outlast it): candela#1929 review. */
    override suspend fun resumeNarration() {
        val now = playback.state.first()?.sleepTimerRemainingMs
        if (mayResumeNarration(timerAtPauseMs, now, timerChangedByVoice)) playback.play()
    }

    private companion object { const val STEP = 0.25f }
}

/** The listen pass over a word source (MicWordsEars' body, with the source, scope and clock as seams for tests). */
internal suspend fun listenOnceFrom(
    mic: RecognizedWordSource,
    scope: CoroutineScope,
    now: () -> Long = System::currentTimeMillis,
): String? {
    val words = mutableListOf<String>()
    var lastWordAt = 0L
    val ended = kotlinx.coroutines.CompletableDeferred<Unit>()
    // an END counts only once THIS pass has asked its capture to stop: one from an earlier capture still flushing (the
    // reader's plain stop() just before) can reach this collector while the pass is listening, and must not end the
    // drain with this pass's tail still to come (#1942 r2). Residual, by design (no capture ids): an earlier capture's
    // END can still count if it lands AFTER the flag is set, which needs that capture to be cancelled within about a
    // second of this pass's stop or to be wedged past CaptureJobs' 1.5 s wait. By then the earlier capture has
    // stopped feeding the flow, so at worst it ends the wait for this pass's own tail early (that tail is at most
    // FLUSH_MS long and is normally in the flow already); it adds no word.
    val flushing = java.util.concurrent.atomic.AtomicBoolean(false)
    val collector = scope.launch {
        mic.words.collect {
            if (it.end) { if (flushing.get()) ended.complete(Unit) } else { synchronized(words) { words += it.text }; lastWordAt = now() }
        }
    }
    val started = now()
    mic.start()
    try {
        while (true) {
            delay(MicWordsEars.POLL_MS)
            val t = now()
            val n = synchronized(words) { words.size }
            if (t - started > MicWordsEars.MAX_MS) break
            if (n == 0 && t - started > MicWordsEars.FIRST_WORD_MS) break
            if (n > 0 && t - lastWordAt > MicWordsEars.GAP_MS) break
        }
    } finally {
        // stop capture and wait (bounded) for its held-back last word, let the collector take it, then stop collecting
        withContext(NonCancellable) {
            flushing.set(true)
            mic.stopAndFlush()
            // the source says when it has emitted its last word (RecognizedWord.END); the wait is only a bound for a
            // source that never does. With no permission or no model the capture never runs and sends none, so that
            // pass pays the whole bound: 500 ms on top of the 6 s of silence it has already waited (FIRST_WORD_MS), and
            // it hears nothing either way
            withTimeoutOrNull(MicWordsEars.DRAIN_MS) { ended.await() }
            collector.cancel()
        }
    }
    return synchronized(words) { words.joinToString(" ") }.ifBlank { null }
}

/** #1909: add the book, then say it worked only if its row is in the library (addToLibrary itself returns nothing, and updates no row when the book is unknown). */
internal suspend fun addToLibraryChecked(id: String, add: suspend (String) -> Unit, isInLibrary: suspend (String) -> Boolean): Boolean {
    add(id)
    return isInLibrary(id)
}

/** #1909: shelve the book, but only a book that is in the library (a shelf row of any other would never show), and say it worked only if the row is there afterwards. */
internal suspend fun addToShelfChecked(
    id: String,
    shelf: Shelf,
    inLibrary: suspend (String) -> Boolean,
    add: suspend (String, Shelf) -> Unit,
    onShelf: suspend (String, Shelf) -> Boolean,
): Boolean {
    if (!inLibrary(id)) return false
    add(id, shelf)
    return onShelf(id, shelf)
}

/** #1909: the three shelves in their own order, each with the library books on it; a failed read throws. */
internal suspend fun readShelves(repo: ShelfRepository): List<VoiceShelf> =
    Shelf.ALL.map { VoiceShelf(it.displayName, repo.observeByShelf(it).first().size) }
