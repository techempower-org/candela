package `in`.jphe.storyvox.feature.voice

import `in`.jphe.storyvox.feature.notes.record.NoteRecording
import `in`.jphe.storyvox.feature.notes.record.SaveOutcome

/** The voice loop's [NoteRecorder] over the one [NoteRecording]: true only when a recording really started or was saved. */
class AudioNoteRecorder(private val recording: NoteRecording) : NoteRecorder {
    override suspend fun start(): Boolean = recording.start()

    override suspend fun stop(): Boolean = when (recording.stopAndSave()) {
        SaveOutcome.Saved -> true
        SaveOutcome.NothingRecorded -> false
        SaveOutcome.Failed -> throw NoteSaveFailedException()
    }

    override suspend fun cancel(): Boolean = recording.cancelVoiceTake()

    override suspend fun capNotice(): NoteCapNotice? = when (recording.takeCapNotice()) {
        SaveOutcome.Saved -> NoteCapNotice.Saved
        SaveOutcome.Failed -> NoteCapNotice.SaveFailed
        else -> null
    }
}
