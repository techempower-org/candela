package `in`.jphe.storyvox.playback.transcribe

import android.app.Application
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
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
}
