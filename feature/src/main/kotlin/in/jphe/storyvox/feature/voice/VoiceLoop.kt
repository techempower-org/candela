package `in`.jphe.storyvox.feature.voice

import `in`.jphe.storyvox.data.db.entity.Shelf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The loop's ears: listen once and return what was said, or null for silence. */
interface VoiceEars {
    suspend fun listenOnce(): String?
    /** False while the ears cannot hear at all: the on-device speech model is not on the phone yet. */
    fun canHear(): Boolean = true
    /** Check what is already on the phone, with no network; true when the ears can hear afterwards. */
    suspend fun checkInPlace(): Boolean = false
    /** Fetch what the ears need (the speech model); true when they can hear afterwards. */
    suspend fun getReady(): Boolean = true
}

/**
 * Whether a pass may resume the narration it paused (candela#1929 review): not when a sleep timer that was running at
 * the pause has ended since, for the timer stopped the book on purpose (a model download can outlast it). A timer the
 * user set or cancelled by voice in this pass does not count; one cancelled on screen during the pass leaves the book
 * paused too (play is one tap).
 */
internal fun mayResumeNarration(timerAtPauseMs: Long?, timerNowMs: Long?, timerChangedByVoice: Boolean): Boolean =
    timerChangedByVoice || timerAtPauseMs == null || timerNowMs != null

/** The loop's hands and voice: what the player is doing, doing it, and saying one sentence. */
interface VoiceHands {
    suspend fun facts(): VoicePlayerFacts
    /** True when the command took effect; false when it could not (e.g. a briefing with nothing to play). */
    suspend fun perform(command: VoiceCommand): Boolean
    suspend fun speak(text: String)
    /** Like [speak], but false when the speech could not start (no voice, no engine); true by default. */
    suspend fun speakChecked(text: String): Boolean { speak(text); return true }
    /** The newest note, or null when there are none. */
    suspend fun lastNote(): VoiceNote? = null
    /** The books in the library (not the follows), in the library's own order; none by default. */
    suspend fun libraryBooks(): List<VoiceBook> = emptyList()
    /** The fictions the user follows (not the library), in the follows' own order; none by default. */
    suspend fun followedBooks(): List<VoiceBook> = emptyList()
    /** #1909: show [shelf] in the Library (taking a book off it is done there, never by voice); true when the app was opened. */
    suspend fun openShelf(shelf: Shelf): Boolean = false
    /** The shelves with how many books are on each, in the shelves' own order; none by default. */
    suspend fun shelves(): List<VoiceShelf> = emptyList()
    /** The names of the sources that are switched on, in registry order; none by default. */
    suspend fun sourceNames(): List<String> = emptyList()
    /** Notes whose title, body or transcript contains [query], newest first; none by default. */
    suspend fun searchNotes(query: String): List<VoiceNote> = emptyList()
    /** Library books that might match a spoken title; none by default. */
    suspend fun findBooks(query: String): List<VoiceBook> = emptyList()
    /** Results for a title that is not in the library, from the sources the user has switched on; none by default. */
    suspend fun searchTitle(query: String): List<VoiceResult> = emptyList()
    /** The title of the last-played book, or null when it is not known; asked only for the resume repeat-back (#1951). */
    suspend fun lastPlayedTitle(): String? = null
    /** Pause narration so the mic does not hear the book and the reply is not talked over; true if it was playing. */
    suspend fun pauseNarration(): Boolean
    suspend fun resumeNarration()
}

/**
 * One pass of the voice loop (slice 1, Flow 5949d2d0): pause the narration, listen, answer, and for a state change
 * repeat it back and act only on a spoken yes; everything speakable is one short sentence through [VoiceHands.speak].
 * Narration resumes afterwards unless the user's own command was Play, Pause or a briefing change. Pure logic over
 * two seams, so it runs in a JVM test; the phone wires them to the recogniser and the player.
 */
class VoiceLoop(
    private val ears: VoiceEars,
    private val hands: VoiceHands,
    /** Told of anything a search source throws that is not an Exception (an Error): it never reaches the pass itself. */
    private val onSourceError: (Throwable) -> Unit = {},
    /** Told of every Exception a command's [VoiceHands.perform] threw (the pass then says the command failed); never a cancel. */
    private val onActError: (Throwable) -> Unit = {},
    /** Records a note on "take a note" (#1911). The default records nothing and says so. */
    private val noteRecorder: NoteRecorder = NoteRecorder.None,
) {
    /** A preparation that throws is a failed one, said as such; a cancel stays a cancel. */
    private suspend fun quietly(step: suspend () -> Boolean): Boolean = try {
        step()
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        false
    }

    /**
     * The results for a title that is not in the library, never more than the bound (plus a second for the call to
     * return): a search that throws, hangs or finds nothing is an empty list. The handler installed here is where an
     * Error from a source goes ([onSourceError]); without it the Error would end the process.
     * Any CancellationException is read as the pass being cancelled and rethrown: a withTimeout added inside a source
     * would end the pass as a cancel, not as an empty result.
     */
    private suspend fun searchBounded(query: String): List<VoiceResult> = try {
        withTimeoutOrNull(VoiceTitleSearch.BOUND_MS + SEARCH_GRACE_MS) {
            withContext(CoroutineExceptionHandler { _, t -> onSourceError(t) }) { hands.searchTitle(query) }
        } ?: emptyList()
    } catch (ce: CancellationException) {
        throw ce
    } catch (e: Exception) {
        emptyList()
    }

    /** A recorder step that throws did not take effect (reported, never the end of the pass); a cancel stays a cancel. */
    private suspend fun recorderStep(step: suspend () -> Boolean): Boolean = try {
        step()
    } catch (ce: CancellationException) {
        throw ce
    } catch (e: Exception) {
        onActError(e)
        false
    }

    /** The last-played title for the repeat-back; a lookup that throws is no title, a cancel stays a cancel. */
    private suspend fun lastTitle(): String? = try {
        hands.lastPlayedTitle()
    } catch (ce: CancellationException) {
        throw ce
    } catch (e: Exception) {
        onActError(e)
        null
    }

    suspend fun runOnce() {
        var wasPlaying = false
        var leaveAlone = false
        // a take the pass could not announce is dropped; a screen take it had only claimed goes on recording, so the book
        // stays paused over it (a book resumed there would be recorded) and the pass says so (#1911)
        suspend fun dropTake(): Boolean = withContext(NonCancellable) {
            val stillOn = try { noteRecorder.cancel() } catch (e: Exception) { onActError(e); false }
            if (stillOn) onActError(NoteTakeLeftRecordingException())
            stillOn
        }
        suspend fun act(c: VoiceCommand, say: String) {
            // a hands that throws (a database error in a lookup) is a command that did not take effect, never the end of the pass
            val ok = try { hands.perform(c) } catch (ce: CancellationException) { throw ce } catch (e: Exception) { onActError(e); false }
            // the narration is left alone only when the command took effect: a play that failed (a book with no chapters,
            // offline) must not leave the old narration paused with nothing playing (#1947 r1)
            if (ok && (c is VoiceCommand.Play || c is VoiceCommand.Pause || c is VoiceCommand.PlayBriefing || c is VoiceCommand.StopBriefing || c is VoiceCommand.PlayTitle || c is VoiceCommand.PlayFeed || c is VoiceCommand.ResumeLast)) leaveAlone = true
            hands.speak(if (ok) say else VoiceDialogue.failed(c))
        }
        try {
            // the pause runs whole and sets wasPlaying from inside: a cancel while it suspends still leaves the
            // finally knowing narration was paused (review round 2)
            withContext(NonCancellable) { wasPlaying = hands.pauseNarration() }
            currentCoroutineContext().ensureActive()   // a pass cancelled during the pause goes no further
            // a model on the phone from before the checksum marker is checked quietly first: no download is announced
            // for files already here, and the pass goes on to listen (candela#1929 review)
            if (!ears.canHear() && !quietly { ears.checkInPlace() }) {   // no speech model: say why, fetch it, say the outcome; never listen deaf
                hands.speak(VoiceDialogue.NO_MODEL)
                val ready = quietly { ears.getReady() }
                hands.speak(if (ready) VoiceDialogue.MODEL_READY else VoiceDialogue.MODEL_FAILED)
                return
            }
            // a take that stopped itself at its time limit is told once, before the mic opens (#1911)
            val capNotice = try { noteRecorder.capNotice() } catch (ce: CancellationException) { throw ce } catch (e: Exception) { onActError(e); null }
            if (capNotice != null) hands.speak(VoiceDialogue.capNoticeLine(capNotice))
            val heard = ears.listenOnce()
            // #1911: a note is recorded or saved only through the recorder, and the pass says so only after it took effect
            val noteCmd = if (heard != null) VoiceCommandParser.parse(heard) else null
            if (noteCmd == VoiceCommand.TakeNote) {
                if (recorderStep { noteRecorder.start() }) {
                    leaveAlone = true   // a book playing over a recording would be recorded: the narration stays paused
                    var announced = false
                    try {
                        announced = hands.speakChecked(VoiceDialogue.NOTE_RECORDING)
                    } catch (t: Throwable) {
                        // a recording the user was never told about must not run on: drop it, let the book resume, and fail as it did
                        leaveAlone = dropTake()
                        throw t
                    }
                    if (!announced) {
                        // speech could not start (no voice, no engine) and returned normally: the user was not told either
                        leaveAlone = dropTake()
                    }
                } else hands.speak(VoiceDialogue.NOTE_NOT_STARTED)
                return
            }
            if (noteCmd == VoiceCommand.StopNote) {
                val line = try {
                    if (noteRecorder.stop()) VoiceDialogue.NOTE_SAVED else VoiceDialogue.NOTE_NONE_ACTIVE
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: NoteSaveFailedException) {
                    onActError(e)
                    VoiceDialogue.NOTE_SAVE_FAILED
                } catch (e: Exception) {
                    onActError(e)
                    VoiceDialogue.NOTE_NONE_ACTIVE
                }
                hands.speak(line)
                return
            }
            val noteQ = VoiceCommandParser.noteQuery(heard)
            if (noteQ != null) {
                val found = try { hands.searchNotes(noteQ) } catch (ce: CancellationException) { throw ce } catch (e: Exception) { onActError(e); null }
                hands.speak(if (found == null) VoiceDialogue.FAILED else VoiceDialogue.noteSearchAnswer(noteQ, found))
                return
            }
            val titleQ = VoiceCommandParser.titleQuery(heard)
            val books = if (titleQ != null) hands.findBooks(titleQ) else emptyList()
            if (titleQ != null && VoiceTitles.choose(titleQ, books) == TitleChoice.None) {
                // not in the library: search the switched-on sources, offer, take a pick, confirm, play (#1908 S2, P3)
                val results = searchBounded(titleQ)
                if (results.isEmpty()) { hands.speak(VoiceSearchDialogue.notFound(titleQ)); return }
                hands.speak(VoiceSearchDialogue.offer(results))
                val chosen: VoiceResult = if (results.size == 1) results[0] else {
                    var pick = VoicePicks.parse(ears.listenOnce(), results.size)
                    if (pick == VoicePick.Unknown) {   // one more try, then give up
                        hands.speak(VoiceSearchDialogue.reprompt(results.size))
                        pick = VoicePicks.parse(ears.listenOnce(), results.size)
                    }
                    if (pick !is VoicePick.Choose) { hands.speak(VoiceDialogue.CANCELLED); return }
                    results[pick.number - 1].also { hands.speak(VoiceSearchDialogue.pickConfirm(it)) }
                }
                val cmd = VoiceCommand.PlayTitle(chosen.fictionId, chosen.title)
                when (val answer = VoiceDialogue.confirm(ears.listenOnce(), cmd)) {
                    is VoiceTurn.Do -> act(answer.command, answer.text)
                    is VoiceTurn.Say -> hands.speak(answer.text)
                    is VoiceTurn.Confirm -> error("a confirmation is never confirmed again")
                }
                return
            }
            if (heard != null && VoiceCommandParser.parse(heard) == VoiceCommand.ReadLibrary) {
                // a question about the library: answered from it, no yes (#1909)
                val library = try { hands.libraryBooks() } catch (ce: CancellationException) { throw ce } catch (e: Exception) { onActError(e); null }
                hands.speak(if (library == null) VoiceDialogue.FAILED else (VoiceDialogue.libraryTurn(library) as VoiceTurn.Say).text)
                return
            }
            if (heard != null && VoiceCommandParser.parse(heard) == VoiceCommand.ReadFollows) {
                // a question about the follows (not the library): answered from them, no yes (#1909)
                val followed = try { hands.followedBooks() } catch (ce: CancellationException) { throw ce } catch (e: Exception) { onActError(e); null }
                hands.speak(if (followed == null) VoiceDialogue.FAILED else (VoiceDialogue.followsTurn(followed) as VoiceTurn.Say).text)
                return
            }
            val offShelf = heard?.let { VoiceCommandParser.parse(it) } as? VoiceCommand.RemoveThisFromShelf
            if (offShelf != null) {
                // taking a book off a shelf is done on the screen: voice never deletes (CLAUDE.md, #1909). Open the shelf, say so, write nothing.
                val opened = try { hands.openShelf(offShelf.shelf) } catch (ce: CancellationException) { throw ce } catch (e: Exception) { onActError(e); false }
                hands.speak(VoiceDialogue.removeOnScreen(offShelf.shelf, opened))
                return
            }
            if (heard != null && VoiceCommandParser.parse(heard) == VoiceCommand.ReadShelves) {
                // a question about the shelves: answered from the library's shelves, no yes (#1909)
                val shelves = try { hands.shelves() } catch (ce: CancellationException) { throw ce } catch (e: Exception) { onActError(e); null }
                hands.speak(if (shelves == null) VoiceDialogue.FAILED else (VoiceDialogue.shelvesTurn(shelves) as VoiceTurn.Say).text)
                return
            }
            if (heard != null && VoiceCommandParser.parse(heard) == VoiceCommand.ReadSources) {
                // a question about the sources: answered from the settings, no yes (#1909)
                val names = try { hands.sourceNames() } catch (ce: CancellationException) { throw ce } catch (e: Exception) { onActError(e); null }
                hands.speak(if (names == null) VoiceDialogue.FAILED else (VoiceDialogue.sourcesTurn(names) as VoiceTurn.Say).text)
                return
            }
            val first = if (heard != null && VoiceCommandParser.parse(heard) == VoiceCommand.ReadLastNote) VoiceDialogue.noteTurn(hands.lastNote())
                else if (titleQ != null) VoiceDialogue.titleTurn(titleQ, books) else VoiceDialogue.hear(heard, hands.facts())
            when (val turn = first) {
                is VoiceTurn.Say -> hands.speak(turn.text)
                is VoiceTurn.Do -> act(turn.command, turn.text)
                is VoiceTurn.Confirm -> {
                    val said = if (turn.command == VoiceCommand.ResumeLast) VoiceDialogue.resumeRepeatBack(lastTitle()) else turn.text
                    hands.speak(said)
                    when (val answer = VoiceDialogue.confirm(ears.listenOnce(), turn.command)) {
                        is VoiceTurn.Do -> act(answer.command, answer.text)
                        is VoiceTurn.Say -> hands.speak(answer.text)
                        is VoiceTurn.Confirm -> error("a confirmation is never confirmed again")
                    }
                }
            }
        } finally {
            // the pass can end by cancellation (the activity destroyed during a download): resume all the same
            if (wasPlaying && !leaveAlone) withContext(NonCancellable) { hands.resumeNarration() }
        }
    }

    private companion object {
        const val SEARCH_GRACE_MS = 1_000L
    }
}
