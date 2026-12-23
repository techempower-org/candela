package `in`.jphe.storyvox.playback.transcribe

import android.content.Context
import androidx.annotation.VisibleForTesting
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import java.security.MessageDigest
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Issue #1368 — owns the on-device streaming-ASR model that backs the
 * voice-paced teleprompter ([MicCaptureProcessor]). The model is **not**
 * bundled (it would bloat the APK and most users never enable voice-follow),
 * so it's downloaded on first use into `filesDir/asr/<MODEL_ID>/`, mirroring
 * how [`in`.jphe.storyvox.playback.voice.VoiceManager] streams TTS voices.
 *
 * Resolution is filesystem-only: [readyModel] hands [MicCaptureProcessor]
 * absolute file paths, and the sherpa-onnx `OnlineRecognizer` loads them
 * directly (no `AssetManager`). [isReady] is the single gate the reader
 * checks before offering voice-follow; when false it offers [download], and
 * when a download fails the whole feature degrades to the manual-WPM
 * teleprompter rather than erroring.
 *
 * ### Model choice (device-validation, #1368)
 * Defaults to the compact **streaming-zipformer-en-20M** (~20 MB int8) — the
 * smallest English streaming transducer sherpa ships, chosen so first-use
 * download and per-frame inference stay light on a phone. The exact asset
 * filenames + host below are the upstream csukuangfj HuggingFace layout and
 * should be confirmed on-device (latency, accuracy, and whether to repackage
 * onto the project's own release for flat URLs, as the Kitten TTS model was).
 * A wrong URL surfaces as [DownloadProgress.Failed] → graceful fallback, never
 * a crash.
 */
@Singleton
class AsrModelProvider @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    /** Overridable in tests; real network by default (mirrors VoiceManager). */
    @VisibleForTesting
    internal var http: OkHttpClient = OkHttpClient.Builder().build()

    /** Overridable in tests: the assets and their sha256. */
    @VisibleForTesting
    internal var spec: List<Asset> = SPEC

    private val modelDir: File get() = File(context.filesDir, "asr/$MODEL_ID")

    /** Written only after every file's sha256 was checked; [isReady] needs it, so a file from before the check (or a
     *  partly written one) never counts as installed. */
    private val verifiedMarker: File get() = File(modelDir, VERIFIED)

    /** One download at a time: the reader's voice-paced switch and the voice pass share this provider, and two
     *  collectors would write the same `.part` files (candela#1929 review). */
    private val lock = Mutex()

    /** True once every model file is present, non-empty, and was verified by [download]. */
    fun isReady(): Boolean = verifiedMarker.exists() && spec.all { f ->
        val local = File(modelDir, f.localName)
        local.exists() && local.length() > 0L
    }

    /**
     * Check the files already on the phone, with no network: true (and the marker written) when every file is there
     * with its published sha256, so a model fetched before the check existed counts as installed without a download
     * being announced (candela#1929 review). False when any file is missing or wrong; nothing is fetched or deleted
     * here, [download] does that.
     */
    suspend fun verifyInPlace(): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            if (isReady()) return@withLock true
            val files = spec.map { it to File(modelDir, it.localName) }
            // every file present before any is hashed: a missing one answers at once
            val intact = files.all { (_, t) -> t.exists() && t.length() > 0L } &&
                files.all { (f, t) -> sha256(t) == f.sha256 }
            if (intact) verifiedMarker.writeText(MODEL_ID)
            intact
        }
    }

    /**
     * The resolved model's absolute paths, or `null` if not fully downloaded.
     * [MicCaptureProcessor] feeds these straight into the recognizer config.
     */
    fun readyModel(): AsrModel? {
        if (!isReady()) return null
        fun path(name: String) = File(modelDir, name).absolutePath
        return AsrModel(
            encoder = path(ENCODER),
            decoder = path(DECODER),
            joiner = path(JOINER),
            tokens = path(TOKENS),
        )
    }

    /**
     * Stream a download of the model. Emits [DownloadProgress.Resolving],
     * then [Downloading] frames as bytes land across all files, then a single
     * terminal [Done] or [Failed]. Each file streams to a `.part` sibling and
     * is renamed on completion, so an interrupted download never leaves a
     * truncated file that [isReady] would mistake for installed. Idempotent:
     * files already present are skipped.
     */
    fun download(): Flow<DownloadProgress> = flow {
        emit(DownloadProgress.Resolving)
        lock.withLock {
            if (isReady()) {   // read again inside the lock: another collector may have just finished
                emit(DownloadProgress.Done)
                return@flow
            }
            modelDir.mkdirs()
            val totalBytes = spec.sumOf { it.approxBytes }
            var doneBytes = 0L
            try {
                for (f in spec) {
                    val target = File(modelDir, f.localName)
                    // a file already here is kept only when its sha256 is right; a corrupt or foreign one is fetched again
                    if (target.exists() && target.length() > 0L && sha256(target) == f.sha256) {
                        doneBytes += f.approxBytes
                        emit(DownloadProgress.Downloading(doneBytes, totalBytes))
                        continue
                    }
                    target.delete()
                    val base = doneBytes
                    downloadFile(f, target) { readThisFile ->
                        emit(DownloadProgress.Downloading(base + readThisFile, totalBytes))
                    }
                    doneBytes += f.approxBytes
                }
                verifiedMarker.writeText(MODEL_ID)
                emit(DownloadProgress.Done)
            } catch (ce: CancellationException) {
                // User-driven cancel — honour structured concurrency. Completed
                // files survive (no wipe), so a retry resumes file-by-file.
                throw ce
            } catch (t: Throwable) {
                emit(DownloadProgress.Failed(t.message ?: t.javaClass.simpleName))
            }
        }
    }.flowOn(Dispatchers.IO) // blocking HTTP + file IO must stay off the collector's thread (#585)

    /** Stream [asset] to a `.part` file, check its sha256, then rename to [target]; a wrong sum deletes the part. */
    private suspend fun downloadFile(
        asset: Asset,
        target: File,
        onBytes: suspend (readSoFar: Long) -> Unit,
    ) {
        val url = asset.url
        val part = File(target.parentFile, target.name + ".part")
        val call = http.newCall(Request.Builder().url(url).build())
        val digest = MessageDigest.getInstance("SHA-256")
        coroutineScope {
            // A cancelled collector (a voice pass's deadline, the activity gone) cancels the call the moment it is
            // CANCELLING, so a blocked read ends now, not at the socket's timeout or never (a server trickling bytes).
            // A watcher, not invokeOnCompletion: completion waits for the blocked read itself (review round 2). It
            // resumes on its own IO thread, since this one is held by the read.
            val watcher = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { call.cancel() }
            }
            try {
                call.execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code} for $url")
                    val body = resp.body ?: error("Empty body for $url")
                    body.byteStream().use { input ->
                        part.outputStream().use { output ->
                            val buf = ByteArray(64 * 1024)
                            var read = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                output.write(buf, 0, n)
                                digest.update(buf, 0, n)
                                read += n
                                onBytes(read)
                            }
                        }
                    }
                }
            } finally {
                watcher.cancel()
            }
        }
        val got = digest.digest().joinToString("") { "%02x".format(it) }
        if (got != asset.sha256) {
            part.delete()
            error("checksum mismatch for ${asset.localName}")
        }
        if (!part.renameTo(target)) {
            part.copyTo(target, overwrite = true)
            part.delete()
        }
    }

    private fun sha256(file: File): String {
        val d = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                d.update(buf, 0, n)
            }
        }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    /** One model asset: where to fetch it, what to call it locally, rough size, and its sha256 (lowercase hex). */
    internal data class Asset(val url: String, val localName: String, val approxBytes: Long, val sha256: String)

    /** Progress frames for a model [download] — mirrors VoiceManager's shape. */
    sealed interface DownloadProgress {
        data object Resolving : DownloadProgress
        data class Downloading(val bytesRead: Long, val totalBytes: Long) : DownloadProgress
        data object Done : DownloadProgress
        data class Failed(val reason: String) : DownloadProgress
    }

    companion object {
        /** Bumped if the model is swapped — isolates the on-disk cache dir. */
        const val MODEL_ID: String = "streaming-zipformer-en-20m-2023-02-17"

        private const val ENCODER = "encoder.onnx"
        private const val DECODER = "decoder.onnx"
        private const val JOINER = "joiner.onnx"
        private const val TOKENS = "tokens.txt"

        /** Approximate total download, surfaced in the UI before resolving. */
        const val APPROX_TOTAL_MB: Int = 45   // as served (encoder 42.8 MB); it said 22

        private const val VERIFIED = ".verified"

        /**
         * Upstream csukuangfj HuggingFace layout for the 20M int8 streaming
         * zipformer. `resolve/main` gives flat per-file URLs the OkHttp loop
         * can stream (no in-app tar extraction). See the class kdoc — confirm
         * on-device before release.
         */
        private const val HOST =
            "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-en-20M-2023-02-17/resolve/main"

        // sha256 as served on 2026-12-23; the three .onnx sums are Hugging Face's own LFS etags (x-linked-etag)
        private val SPEC: List<Asset> = listOf(
            Asset("$HOST/encoder-epoch-99-avg-1.int8.onnx", ENCODER, 42_845_182L,
                "3810755ce7c3ab26b42a8bcf39d191308fa27fb0f53358823ba46141d03b7eb3"),
            Asset("$HOST/decoder-epoch-99-avg-1.onnx", DECODER, 2_092_272L,
                "45a7f940ecfb53d89fa270ad11b88b961e53a317203eb24b1c8e95ed208b0f30"),
            Asset("$HOST/joiner-epoch-99-avg-1.int8.onnx", JOINER, 259_572L,
                "e085d73b593cf9b0707f370dbd656d58327d3fe36d80d849202ef81df02cb01e"),
            Asset("$HOST/tokens.txt", TOKENS, 5_048L,
                "49e3c2646595fd907228b3c6787069658f67b17377c60aeb8619c4551b2316fb"),
        )
    }
}

/**
 * Absolute filesystem paths to a downloaded streaming-ASR model — the four
 * files sherpa-onnx's transducer recognizer needs. Produced by
 * [AsrModelProvider.readyModel], consumed by [MicCaptureProcessor].
 */
data class AsrModel(
    val encoder: String,
    val decoder: String,
    val joiner: String,
    val tokens: String,
)
