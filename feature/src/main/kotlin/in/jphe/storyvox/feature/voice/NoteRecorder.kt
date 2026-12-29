package `in`.jphe.storyvox.feature.voice

/**
 * #1911: what "take a note" and "done" ask of the phone. [start] is true only when a recording is really under way;
 * [stop] is true only when one was running and is now saved. The default does neither, so a loop built without a real
 * recorder can never claim to be recording.
 */
interface NoteRecorder {
    suspend fun start(): Boolean
    suspend fun stop(): Boolean

    /** Records nothing. */
    object None : NoteRecorder {
        override suspend fun start(): Boolean = false
        override suspend fun stop(): Boolean = false
    }
}
