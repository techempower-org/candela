package `in`.jphe.storyvox.playback.transcribe

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext

/** What the capture loop needs of a streaming recogniser (sherpa's OnlineRecognizer + stream in production). */
internal interface AsrStream {
    fun accept(pcm: FloatArray, sampleRate: Int)
    /** Decode everything the recogniser has ready. */
    fun decodeReady()
    fun text(): String
    fun confidence(): Float
    fun isEndpoint(): Boolean
    fun reset()
}

/**
 * The capture loop's per-frame and finalize logic, split from the Android capture (AudioRecord, sherpa) so it can be
 * tested on the JVM (#1920 item 2). [finish] is the flush a stop must run: a word still held back by the endpoint or
 * the VAD gate is emitted once, instead of being lost when the recogniser is released.
 */
internal class CaptureSession(
    private val stream: AsrStream,
    private val gate: SilenceGate,
    private val now: () -> Long,
    /** Called once at the very end of [run], after the flush, so a listener knows it has seen every word. */
    private val onEnded: suspend () -> Unit = {},
    private val emit: suspend (words: List<String>, confidence: Float) -> Unit,
) {
    private val extractor = AsrWordExtractor()
    private var feeding = false

    suspend fun onFrame(frame: ShortArray, n: Int) {
        val open = gate.update(AsrAudio.rms(frame, n), now())
        if (open) {
            feeding = true
            stream.accept(AsrAudio.toFloatPcm(frame, n), SAMPLE_RATE)
            stream.decodeReady()
            val confidence = stream.confidence()
            if (stream.isEndpoint()) {
                emit(extractor.flush(stream.text()), confidence)
                stream.reset()
            } else {
                emit(extractor.newWords(stream.text()), confidence)
            }
        } else if (feeding) {
            // Just crossed into a long pause: finalize the in-flight utterance so its held-back tail word still reaches
            // the aligner, then idle (no decoding) until voice returns.
            flushTail()
        }
    }

    /** Emits the held-back tail of an utterance still in flight, once; a no-op when nothing is in flight. */
    suspend fun finish() {
        if (feeding) flushTail()
    }

    /** [finish] for at most [FLUSH_MS]: a subscriber whose emit stalls must not keep the caller waiting. */
    suspend fun finishWithinBound() {
        withTimeoutOrNull(FLUSH_MS) { finish() }
    }

    private suspend fun flushTail() {
        feeding = false
        emit(extractor.flush(stream.text()), stream.confidence())
        stream.reset()
    }

    /**
     * Reads frames until cancelled, then (even though cancelled) flushes the tail before returning, so the caller can
     * release the recogniser right after.
     */
    suspend fun run(read: suspend (ShortArray) -> Int) {
        val frame = ShortArray(FRAME_SAMPLES)
        try {
            while (coroutineContext.isActive) {
                val n = read(frame)
                if (n <= 0) continue
                onFrame(frame, n)
            }
        } finally {
            // bounded: a subscriber that stalls must not keep the mic open (the caller is waiting in stopAndFlush)
            withContext(NonCancellable) {
                runCatching { finishWithinBound() }
                runCatching { withTimeoutOrNull(FLUSH_MS) { onEnded() } }
            }
        }
    }

    internal companion object {
        const val SAMPLE_RATE = 16_000
        const val FRAME_SAMPLES = 1_600

        /** The most a stop waits for the held-back tail to be emitted. */
        const val FLUSH_MS = 400L
    }
}
