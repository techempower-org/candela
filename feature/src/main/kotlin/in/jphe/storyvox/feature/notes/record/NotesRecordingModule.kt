package `in`.jphe.storyvox.feature.notes.record

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import `in`.jphe.storyvox.data.notes.NoteEntity
import `in`.jphe.storyvox.data.notes.NotesRepository
import `in`.jphe.storyvox.data.notes.TranscriptionStatus
import `in`.jphe.storyvox.feature.voice.AudioNoteRecorder
import `in`.jphe.storyvox.feature.voice.NoteRecorder
import `in`.jphe.storyvox.playback.transcribe.offline.TranscriptionScheduler
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Named
import javax.inject.Singleton

/**
 * #1911 — the voice loop's note recorder: the same [AudioRecorder] singleton and the same mic foreground service the
 * Record screen uses, so a take started by voice shows on that screen and the other way round. Saving mirrors the
 * Record screen: a PENDING note row, then the transcription job (KEEP-unique, so a retry is a no-op).
 */
@Module
@InstallIn(SingletonComponent::class)
object NotesRecordingModule {

    @Provides
    @Singleton
    fun provideNoteRecording(
        @ApplicationContext context: Context,
        capture: AudioRecorder,
        notes: NotesRepository,
        scheduler: TranscriptionScheduler,
        @Named(NotesRepository.RECORDINGS_DIR_QUALIFIER) recordingsDir: File,
    ): NoteRecording = NoteRecording(
        capture = capture,
        foreground = ServiceMicForeground(context),
        store = noteStoreOf(
            upsert = { noteId, audioPath, durationMs ->
                val now = System.currentTimeMillis()
                notes.upsert(
                    NoteEntity(
                        id = noteId,
                        title = "",
                        createdAt = now,
                        updatedAt = now,
                        audioPath = audioPath,
                        durationMs = durationMs,
                        transcriptionStatus = TranscriptionStatus.PENDING,
                    ),
                )
            },
            enqueue = { noteId -> scheduler.enqueue(noteId) },
            onEnqueueFailed = { Log.w("NotesRecording", "transcription job not queued: ${it::class.java.simpleName}") },
        ),
        recordingsDir = recordingsDir,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        micGranted = {
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        },
    )

    @Provides
    @Singleton
    fun provideNoteRecorder(recording: NoteRecording): NoteRecorder = AudioNoteRecorder(recording)

    /** The Record screen's view of the recorder: the same singleton, as the interface its view model needs. */
    @Provides
    @Singleton
    fun provideNoteCapture(recorder: AudioRecorder): NoteCapture = recorder

    @Provides
    @Singleton
    fun provideMicForeground(@ApplicationContext context: Context): MicForeground = ServiceMicForeground(context)

    @Provides
    @Singleton
    fun provideTranscriptionEnqueuer(scheduler: TranscriptionScheduler): TranscriptionEnqueuer = TranscriptionEnqueuer { scheduler.enqueue(it) }
}

/** [RecordingService] as the take's foreground service; a start the OS refuses is the recorder's to find out (it fails to open). */
internal class ServiceMicForeground(private val context: Context) : MicForeground {
    override fun start() {
        val intent = Intent(context, RecordingService::class.java).apply { action = RecordingService.ACTION_START }
        runCatching { ContextCompat.startForegroundService(context, intent) }
    }

    override fun stop() {
        val intent = Intent(context, RecordingService::class.java).apply { action = RecordingService.ACTION_STOP }
        runCatching { context.startService(intent) }
    }
}
