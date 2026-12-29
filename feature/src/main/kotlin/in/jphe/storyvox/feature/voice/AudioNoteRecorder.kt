package `in`.jphe.storyvox.feature.voice

import `in`.jphe.storyvox.feature.notes.record.NoteRecording

/** The voice loop's [NoteRecorder] over the one [NoteRecording]: true only when a recording really started or was saved. */
class AudioNoteRecorder(private val recording: NoteRecording) : NoteRecorder {
    override suspend fun start(): Boolean = recording.start()
    override suspend fun stop(): Boolean = recording.stopAndSave()
    override suspend fun cancel() = recording.discard()
}
