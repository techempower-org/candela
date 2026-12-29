package `in`.jphe.storyvox.feature.voice

/**
 * #1911: what "take a note" and "done" ask of the phone. [start] is true only when a recording is really under way;
 * [stop] is true only when one was running and is now saved. The default does neither, so a loop built without a real
 * recorder can never claim to be recording.
 */
interface NoteRecorder {
    suspend fun start(): Boolean
    /** True when a note was saved, false when none was recording; throws [NoteSaveFailedException] when a take was stopped but not kept. */
    suspend fun stop(): Boolean
    /** Abandons a recording that was started but must not go on (the pass could not tell the user): nothing is saved. */
    suspend fun cancel() {}
    /** A take stopped itself at its time limit since the last call: said once by the next pass; null when none. */
    suspend fun capNotice(): NoteCapNotice? = null

    /** Records nothing. */
    object None : NoteRecorder {
        override suspend fun start(): Boolean = false
        override suspend fun stop(): Boolean = false
    }
}

/** [NoteRecorder.stop]: the take was closed but could not be kept. */
class NoteSaveFailedException : Exception("the note could not be saved")

/** How a take that hit its time limit ended. */
enum class NoteCapNotice { Saved, SaveFailed }
