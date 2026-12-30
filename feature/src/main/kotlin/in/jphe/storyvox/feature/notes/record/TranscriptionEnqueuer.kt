package `in`.jphe.storyvox.feature.notes.record

/** Queues the transcription of a saved note; the Record screen's view of the scheduler, so a JVM test can stand in for WorkManager. */
fun interface TranscriptionEnqueuer {
    fun enqueue(noteId: String)
}
