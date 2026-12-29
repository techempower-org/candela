package `in`.jphe.storyvox.feature.voice

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #1911 (voice-first, notes): "take a note" / "done" and "search my notes for ...".
 * The recorder is a seam with a no-op default and nothing wires a real one yet, so the pass must never say it is
 * recording unless the recorder took the start. Search is read-only and answers like "read my last note": no yes needed.
 */
class VoiceNoteCommandsTest {
    @Test fun `take a note phrases are the TakeNote command`() {
        for (p in listOf("take a note", "take note", "Make a note", "start a note", "new note", "record a note", "please take a note")) {
            assertEquals("heard $p", VoiceCommand.TakeNote, VoiceCommandParser.parse(p))
        }
    }

    @Test fun `done phrases are the StopNote command`() {
        for (p in listOf("done", "Done", "stop note", "stop the note", "finish note", "save my note", "end note", "stop recording")) {
            assertEquals("heard $p", VoiceCommand.StopNote, VoiceCommandParser.parse(p))
        }
    }

    @Test fun `neighbouring phrases are unchanged`() {
        assertEquals(VoiceCommand.Pause, VoiceCommandParser.parse("stop"))
        assertEquals(VoiceCommand.ReadLastNote, VoiceCommandParser.parse("read my last note"))
        assertEquals(VoiceCommand.Play, VoiceCommandParser.parse("play"))
        assertNull(VoiceCommandParser.parse("note"))
        assertNull(VoiceCommandParser.parse("take a nap"))
        assertNull(VoiceCommandParser.parse("take a note about milk and eggs please"))
    }

    @Test fun `a note search is a query, not a command or a title`() {
        assertEquals("milk", VoiceCommandParser.noteQuery("search my notes for milk"))
        assertEquals("milk and eggs", VoiceCommandParser.noteQuery("find notes about milk and eggs"))
        assertEquals("milk", VoiceCommandParser.noteQuery("Search notes milk"))
        assertNull(VoiceCommandParser.noteQuery("search my notes"))
        assertNull(VoiceCommandParser.noteQuery("play milk"))
        assertNull(VoiceCommandParser.noteQuery("read my last note"))
        assertNull(VoiceCommandParser.noteQuery(null))
        assertNull(VoiceCommandParser.titleQuery("search my notes for milk"))
    }

    @Test fun `the dialogue never claims a recording on its own`() {
        for (c in listOf("take a note", "done")) {
            val t = VoiceDialogue.hear(c, VoiceDialogue.noFacts()) as VoiceTurn.Say
            assertEquals(VoiceDialogue.NOTE_VIA_LOOP_ONLY, t.text)
            assertTrue(t.text, !t.text.contains("Recording"))
        }
    }

    @Test fun `search answers are one sentence about the newest match`() {
        assertEquals("I found no notes about milk.", VoiceDialogue.noteSearchAnswer("milk", emptyList()))
        assertEquals("Your note, Groceries: milk and eggs.", VoiceDialogue.noteSearchAnswer("milk", listOf(VoiceNote("Groceries", "milk and eggs.", false))))
        assertEquals("Your note: milk and eggs.", VoiceDialogue.noteSearchAnswer("milk", listOf(VoiceNote("", "milk and eggs.", false))))
        assertEquals(
            "I found 3 notes. The newest, Groceries: milk and eggs.",
            VoiceDialogue.noteSearchAnswer("milk", listOf(VoiceNote("Groceries", "milk and eggs.", false), VoiceNote("a", "b", false), VoiceNote("c", "d", false))),
        )
        assertEquals("That note has no text yet.", VoiceDialogue.noteSearchAnswer("milk", listOf(VoiceNote("Groceries", null, true))))
        val long = (1..200).joinToString(" ") { "word$it" }
        val s = VoiceDialogue.noteSearchAnswer("word", listOf(VoiceNote("", long, false)))
        assertTrue(s, s.endsWith(" That is the start of it.") && !s.contains("word200"))
    }

    private class Hands(val found: List<VoiceNote> = emptyList(), val throwOnSearch: Boolean = false, val throwOnRecording: Throwable? = null, val speakOk: Boolean = true) : VoiceHands {
        val log = mutableListOf<String>()
        override suspend fun facts() = VoicePlayerFacts("Book", "Ch 1", true)
        override suspend fun perform(command: VoiceCommand): Boolean { log += "do:$command"; return true }
        override suspend fun pauseNarration(): Boolean { log += "pauseNarr"; return true }
        override suspend fun resumeNarration() { log += "resumeNarr" }
        override suspend fun speak(text: String) {
            if (throwOnRecording != null && text == VoiceDialogue.NOTE_RECORDING) throw throwOnRecording
            log += "say:$text"
        }
        override suspend fun speakChecked(text: String): Boolean {
            if (!speakOk && text == VoiceDialogue.NOTE_RECORDING) return false
            speak(text)
            return true
        }
        override suspend fun searchNotes(query: String): List<VoiceNote> {
            log += "search:$query"
            if (throwOnSearch) throw IllegalStateException("db")
            return found
        }
    }

    private class Ears(vararg val heard: String?) : VoiceEars {
        private var i = 0
        override suspend fun listenOnce(): String? = heard.getOrNull(i++)
    }

    private class Recorder(val startOk: Boolean = true, val stopOk: Boolean = true, val throwOnStart: Boolean = false, val saveFails: Boolean = false, var notice: NoteCapNotice? = null, val stillRecordingAfterCancel: Boolean = false) : NoteRecorder {
        val log = mutableListOf<String>()
        override suspend fun start(): Boolean { log += "start"; if (throwOnStart) throw IllegalStateException("mic"); return startOk }
        override suspend fun stop(): Boolean { log += "stop"; if (saveFails) throw NoteSaveFailedException(); return stopOk }
        override suspend fun cancel(): Boolean { log += "cancel"; return stillRecordingAfterCancel }
        override suspend fun capNotice(): NoteCapNotice? = notice.also { notice = null }
    }

    @Test fun `with the default recorder take a note says it could not and never says recording`() = runBlocking {
        val h = Hands()
        VoiceLoop(Ears("take a note"), h).runOnce()
        assertEquals(listOf("pauseNarr", "say:${VoiceDialogue.NOTE_NOT_STARTED}", "resumeNarr"), h.log)
        assertTrue(h.log.none { it.contains("Recording") })
    }

    @Test fun `a recorder that took the start is announced once, no yes needed, and the book stays paused`() = runBlocking {
        val h = Hands()
        val r = Recorder()
        VoiceLoop(Ears("take a note"), h, noteRecorder = r).runOnce()
        assertEquals(listOf("start"), r.log)
        assertEquals(listOf("pauseNarr", "say:${VoiceDialogue.NOTE_RECORDING}"), h.log)
    }

    @Test fun `a recorder that refuses the start is not announced as recording and the narration resumes`() = runBlocking {
        val h = Hands()
        VoiceLoop(Ears("take a note"), h, noteRecorder = Recorder(startOk = false)).runOnce()
        assertEquals(listOf("pauseNarr", "say:${VoiceDialogue.NOTE_NOT_STARTED}", "resumeNarr"), h.log)
    }

    @Test fun `a recorder that throws on start is reported and not announced as recording`() = runBlocking {
        val h = Hands()
        val errors = mutableListOf<Throwable>()
        VoiceLoop(Ears("take a note"), h, onActError = { errors += it }, noteRecorder = Recorder(throwOnStart = true)).runOnce()
        assertEquals(1, errors.size)
        assertEquals(listOf("pauseNarr", "say:${VoiceDialogue.NOTE_NOT_STARTED}", "resumeNarr"), h.log)
    }

    @Test fun `done saves the note when one is being recorded and says nothing is recording when none is`() = runBlocking {
        val h1 = Hands()
        VoiceLoop(Ears("done"), h1, noteRecorder = Recorder()).runOnce()
        assertEquals(listOf("pauseNarr", "say:${VoiceDialogue.NOTE_SAVED}", "resumeNarr"), h1.log)
        val h2 = Hands()
        VoiceLoop(Ears("done"), h2).runOnce()
        assertEquals(listOf("pauseNarr", "say:${VoiceDialogue.NOTE_NONE_ACTIVE}", "resumeNarr"), h2.log)
    }

    @Test fun `the loop answers a note search from the notes and resumes, with no yes`() = runBlocking {
        val h = Hands(found = listOf(VoiceNote("Groceries", "milk and eggs.", false)))
        VoiceLoop(Ears("search my notes for milk"), h).runOnce()
        assertEquals(listOf("pauseNarr", "search:milk", "say:Your note, Groceries: milk and eggs.", "resumeNarr"), h.log)
    }

    @Test fun `a search that throws says it failed, is reported, and resumes`() = runBlocking {
        val h = Hands(throwOnSearch = true)
        val errors = mutableListOf<Throwable>()
        VoiceLoop(Ears("search my notes for milk"), h, onActError = { errors += it }).runOnce()
        assertEquals(1, errors.size)
        assertEquals(listOf("pauseNarr", "search:milk", "say:${VoiceDialogue.FAILED}", "resumeNarr"), h.log)
    }

    @Test fun `a pass that cannot announce the recording cancels it and lets the book resume`() = runBlocking {
        val h = Hands(throwOnRecording = IllegalStateException("tts"))
        val r = Recorder()
        val thrown = try { VoiceLoop(Ears("take a note"), h, noteRecorder = r).runOnce(); null } catch (e: IllegalStateException) { e }
        assertTrue(thrown != null)
        assertEquals(listOf("start", "cancel"), r.log)
        assertEquals(listOf("pauseNarr", "resumeNarr"), h.log)
    }

    @Test fun `a pass cancelled while it announces the recording cancels it too`() = runBlocking {
        val h = Hands(throwOnRecording = kotlinx.coroutines.CancellationException("destroyed"))
        val r = Recorder()
        val thrown = try { VoiceLoop(Ears("take a note"), h, noteRecorder = r).runOnce(); null } catch (e: kotlinx.coroutines.CancellationException) { e }
        assertTrue(thrown != null)
        assertEquals(listOf("start", "cancel"), r.log)
        assertEquals(listOf("pauseNarr", "resumeNarr"), h.log)
    }

    @Test fun `a take that was closed but could not be saved says so, not that nothing was recording`() = runBlocking {
        val h = Hands()
        val errors = mutableListOf<Throwable>()
        VoiceLoop(Ears("done"), h, onActError = { errors += it }, noteRecorder = Recorder(saveFails = true)).runOnce()
        assertEquals(1, errors.size)
        assertEquals(listOf("pauseNarr", "say:${VoiceDialogue.NOTE_SAVE_FAILED}", "resumeNarr"), h.log)
    }

    @Test fun `a recording whose announcement could not start is cancelled and the book resumes`() = runBlocking {
        val h = Hands(speakOk = false)
        val r = Recorder()
        VoiceLoop(Ears("take a note"), h, noteRecorder = r).runOnce()
        assertEquals(listOf("start", "cancel"), r.log)
        assertEquals(listOf("pauseNarr", "resumeNarr"), h.log)
    }

    @Test fun `an announcement that could not start leaves the book paused over a screen take that goes on recording, and says so`() = runBlocking {
        val h = Hands(speakOk = false)
        val r = Recorder(stillRecordingAfterCancel = true)
        val errors = mutableListOf<Throwable>()
        VoiceLoop(Ears("take a note"), h, onActError = { errors += it }, noteRecorder = r).runOnce()
        assertEquals(listOf("start", "cancel"), r.log)
        assertEquals(listOf("pauseNarr"), h.log)
        assertEquals(1, errors.size)
        assertTrue(errors[0] is NoteTakeLeftRecordingException)
    }

    @Test fun `an announcement that throws leaves the book paused over a screen take that goes on recording, and says so`() = runBlocking {
        val h = Hands(throwOnRecording = IllegalStateException("tts"))
        val r = Recorder(stillRecordingAfterCancel = true)
        val errors = mutableListOf<Throwable>()
        val thrown = try { VoiceLoop(Ears("take a note"), h, onActError = { errors += it }, noteRecorder = r).runOnce(); null } catch (e: IllegalStateException) { e }
        assertTrue(thrown != null)
        assertEquals(listOf("start", "cancel"), r.log)
        assertEquals(listOf("pauseNarr"), h.log)
        assertEquals(1, errors.size)
        assertTrue(errors[0] is NoteTakeLeftRecordingException)
    }

    @Test fun `a note that stopped at its time limit is said before listening, once`() = runBlocking {
        val r = Recorder(notice = NoteCapNotice.Saved)
        val h1 = Hands()
        VoiceLoop(Ears("search my notes for milk"), h1, noteRecorder = r).runOnce()
        assertEquals(
            listOf("pauseNarr", "say:${VoiceDialogue.NOTE_CAP_SAVED}", "search:milk", "say:I found no notes about milk.", "resumeNarr"),
            h1.log,
        )
        val h2 = Hands()
        VoiceLoop(Ears("search my notes for milk"), h2, noteRecorder = r).runOnce()
        assertEquals(listOf("pauseNarr", "search:milk", "say:I found no notes about milk.", "resumeNarr"), h2.log)
    }

    @Test fun `a note that hit its limit but could not be saved says so`() = runBlocking {
        val h = Hands()
        VoiceLoop(Ears("search my notes for milk"), h, noteRecorder = Recorder(notice = NoteCapNotice.SaveFailed)).runOnce()
        assertEquals("say:${VoiceDialogue.NOTE_CAP_FAILED}", h.log[1])
    }
}
