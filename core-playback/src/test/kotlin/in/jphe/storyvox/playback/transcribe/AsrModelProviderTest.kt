package `in`.jphe.storyvox.playback.transcribe

import android.app.Application
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * candela#1929 review: the speech model the voice pass now downloads must be (1) checked, not just non-empty,
 * (2) fetched once when the reader and the voice pass ask at the same time, and (3) re-fetched when a file already on
 * the phone is wrong. Fake assets through an OkHttp interceptor; Robolectric for filesDir, as in VoiceManagerTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AsrModelProviderTest {
    private lateinit var context: Application
    private val served = ConcurrentHashMap<String, ByteArray>()
    private val requests = ConcurrentHashMap<String, AtomicInteger>()

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private val bytes = mapOf(
        "encoder.onnx" to ByteArray(3000) { 1 }, "decoder.onnx" to ByteArray(2000) { 2 },
        "joiner.onnx" to ByteArray(1000) { 3 }, "tokens.txt" to "a 0\nb 1\n".toByteArray(),
    )

    private fun provider(shaOf: (String) -> String = { sha(bytes.getValue(it)) }) = AsrModelProvider(context).apply {
        spec = bytes.keys.map { AsrModelProvider.Asset("https://test.invalid/$it", it, bytes.getValue(it).size.toLong(), shaOf(it)) }
        http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val name = chain.request().url.pathSegments.last()
            requests.getOrPut(name) { AtomicInteger() }.incrementAndGet()
            Thread.sleep(20)   // long enough for a second collector to arrive while the first downloads
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body((served[name] ?: bytes.getValue(name)).toResponseBody("application/octet-stream".toMediaType())).build()
        }).build()
    }

    private val modelDir get() = File(context.filesDir, "asr/${AsrModelProvider.MODEL_ID}")

    @Before fun setUp() {
        context = RuntimeEnvironment.getApplication()
        File(context.filesDir, "asr").deleteRecursively()
        served.clear(); requests.clear()
    }

    @Test fun `good files are installed and ready`() = runBlocking {
        val p = provider()
        assertEquals(AsrModelProvider.DownloadProgress.Done, p.download().last())
        assertTrue(p.isReady())
    }

    @Test fun `a file with the wrong sha256 fails, is not kept, and is not ready`() = runBlocking {
        served["encoder.onnx"] = ByteArray(3000) { 9 }
        val p = provider()
        assertTrue(p.download().last() is AsrModelProvider.DownloadProgress.Failed)
        assertFalse(p.isReady())
        assertFalse(File(modelDir, "encoder.onnx").exists())
        assertFalse(File(modelDir, "encoder.onnx.part").exists())
    }

    @Test fun `non-empty files with no verification are not ready`() {
        modelDir.mkdirs()
        bytes.forEach { (n, b) -> File(modelDir, n).writeBytes(b) }
        assertFalse(provider().isReady())
    }

    // review: a model fetched before the marker existed is checked where it is, with no request, and then is ready
    @Test fun `right files already on the phone are verified in place with no request`() = runBlocking {
        modelDir.mkdirs()
        bytes.forEach { (n, b) -> File(modelDir, n).writeBytes(b) }
        val p = provider()
        assertTrue(p.verifyInPlace())
        assertTrue(p.isReady())
        assertTrue(requests.isEmpty())
    }

    @Test fun `a wrong or missing file is not verified in place, and nothing is fetched or deleted`() = runBlocking {
        modelDir.mkdirs()
        bytes.forEach { (n, b) -> File(modelDir, n).writeBytes(b) }
        File(modelDir, "joiner.onnx").writeBytes(ByteArray(1000) { 7 })   // wrong
        val p = provider()
        assertFalse(p.verifyInPlace())
        assertFalse(p.isReady())
        assertTrue(File(modelDir, "joiner.onnx").exists())
        File(modelDir, "tokens.txt").delete()                                // and one missing
        File(modelDir, "joiner.onnx").writeBytes(bytes.getValue("joiner.onnx"))
        assertFalse(p.verifyInPlace())
        assertFalse(p.isReady())
        assertTrue(requests.isEmpty())
    }

    @Test fun `a wrong file already on the phone is fetched again, a right one is kept`() = runBlocking {
        modelDir.mkdirs()
        File(modelDir, "encoder.onnx").writeBytes(ByteArray(3000) { 7 })     // corrupt
        File(modelDir, "decoder.onnx").writeBytes(bytes.getValue("decoder.onnx"))   // right
        val p = provider()
        assertEquals(AsrModelProvider.DownloadProgress.Done, p.download().last())
        assertTrue(p.isReady())
        assertEquals(1, requests["encoder.onnx"]?.get())
        assertEquals(null, requests["decoder.onnx"])
        assertTrue(File(modelDir, "encoder.onnx").readBytes().contentEquals(bytes.getValue("encoder.onnx")))
    }

    @Test fun `two collectors at once fetch each file once`() = runBlocking {
        val p = provider()
        val results = listOf(async(Dispatchers.IO) { p.download().last() }, async(Dispatchers.IO) { p.download().last() }).awaitAll()
        assertTrue(results.all { it == AsrModelProvider.DownloadProgress.Done })
        assertTrue(p.isReady())
        bytes.keys.forEach { assertEquals("requests for $it", 1, requests[it]?.get()) }
    }

    /**
     * Review round 2: the deadline must end a BLOCKED read at once. The second file sends 1000 bytes, then nothing for
     * 8 s (inside a 30 s read timeout), so the read itself blocks and no chunk arrives for emit to notice the cancel.
     * The 1.5 s deadline must return well before the next chunk, free the lock for the next collector, and leave the
     * first file, finished before it, kept and unfetched.
     */
    @Test fun `a deadline ends a blocked read at once, frees the lock, and a retry keeps the finished files`() = runBlocking {
        val trickle = AtomicBoolean(true)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val name = request.requestUrl!!.pathSegments.last()
                requests.getOrPut(name) { AtomicInteger() }.incrementAndGet()
                val r = MockResponse().setBody(Buffer().write(bytes.getValue(name)))
                return if (name == "decoder.onnx" && trickle.getAndSet(false)) r.throttleBody(1000, 8, TimeUnit.SECONDS) else r
            }
        }
        server.start()
        try {
            val p = AsrModelProvider(context).apply {
                spec = bytes.keys.map {
                    AsrModelProvider.Asset(server.url("/$it").toString(), it, bytes.getValue(it).size.toLong(), sha(bytes.getValue(it)))
                }
                http = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
            }
            val started = System.nanoTime()
            val first = withTimeoutOrNull(1_500) { p.download().collect { } }
            val tookMs = (System.nanoTime() - started) / 1_000_000
            assertEquals("the deadline, not a finished download", null, first)
            assertTrue("the deadline took $tookMs ms", tookMs < 6_000)
            assertFalse(p.isReady())
            assertEquals(AsrModelProvider.DownloadProgress.Done, withTimeout(15_000) { p.download().last() })
            assertTrue(p.isReady())
            assertEquals("finished before the deadline: kept", 1, requests["encoder.onnx"]?.get())
            assertEquals(2, requests["decoder.onnx"]?.get())
        } finally {
            // the server's writer may still sleep in the 8 s throttle after the client hung up; shutdown waits 5 s for
            // it and then throws, which says nothing about the client under test
            runCatching { server.shutdown() }
        }
    }
}
