package `in`.jphe.storyvox.feature.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.coroutineContext
import java.util.concurrent.ConcurrentHashMap

/** One hit the voice loop may speak: what to say (title, author, source) and what to play ([fictionId]). */
data class VoiceResult(val fictionId: String, val title: String, val author: String, val sourceName: String)

/** One source a spoken title may be searched in; [search] is the same repository call the screens use. */
class VoiceSearchSource(val name: String, val search: suspend (String) -> List<VoiceResult>)

/**
 * Play-by-title beyond the library (#1908 S2): search every given source at once under one bound, keep what has come
 * back by then, rank by [VoiceTitles.rank] (exact, prefix, contains) and then by the order of [sources] (the Search
 * screen's order), speak a title once even when several sources return it, and offer the first [MAX_RESULTS].
 */
object VoiceTitleSearch {
    const val BOUND_MS = 8_000L
    const val MAX_RESULTS = 3

    /** Keeps the first of each title+author (compared on the normalised text). internal for the tests. */
    internal fun dedupe(results: List<VoiceResult>): List<VoiceResult> =
        results.distinctBy {
            val title = VoiceCommandParser.normalise(it.title)
            // a title that reduces to nothing (another script) says nothing about identity: only the same row is a duplicate
            if (title.isEmpty()) "id:" + it.fictionId else title + "|" + VoiceCommandParser.normalise(it.author)
        }

    suspend fun search(
        query: String,
        sources: List<VoiceSearchSource>,
        boundMs: Long = BOUND_MS,
        // Where the sources run. null = the caller's dispatcher (the virtual-time tests). The phone passes Dispatchers.IO:
        // on a caller with one thread, a source that blocks would otherwise hold the caller past the bound too (#1945 r3).
        sourceDispatcher: CoroutineDispatcher? = null,
    ): List<VoiceResult> {
        val q = VoiceCommandParser.normalise(query)
        if (q.isEmpty()) return emptyList()
        val done = ConcurrentHashMap<Int, List<VoiceResult>>()
        // The sources run in a scope of their own that this call never joins: a source that ignores cancellation (or is
        // slow to honour it) is abandoned at the bound instead of holding the pass open, as a coroutineScope would
        // (#1945 r2). Its thread, if it blocks one, is not freed by this; only the caller is. A late result is ignored.
        // Because the scope is not the caller's child, the caller's own cancellation does not reach it: the finally
        // below does (#1945 r3). An Error thrown by a source (out of memory, a broken invariant) is deliberately not
        // caught here. It goes to a CoroutineExceptionHandler in the caller's context if there is one (the voice loop
        // installs one, #1908 P3), else to the thread's uncaught-exception handler (on Android that ends the process). It
        // never reaches the caller as a throw.
        val scope = CoroutineScope(coroutineContext.minusKey(Job) + (sourceDispatcher ?: EmptyCoroutineContext) + SupervisorJob())
        val inOrder = try {
            val jobs = sources.mapIndexed { i, source ->
                scope.launch {
                    // a source that throws or is offline contributes nothing; a cancellation is not swallowed
                    val hits = try { source.search(query) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
                    done[i] = hits
                }
            }
            withTimeoutOrNull(boundMs) { jobs.joinAll() }
            // source order first (the Search screen's), so a duplicate is spoken from the first source that returned
            // it; read now, so nothing that arrives after the bound can change the answer
            sources.indices.flatMap { done[it].orEmpty() }
        } finally {
            scope.cancel()   // whatever has not come back by the bound, or the caller's cancellation: dropped, without waiting
        }
        val distinct = dedupe(inOrder)
        // sortedByDescending is stable: equal ranks keep the order above
        // a hit whose title does not contain what was said is noise to the ear, so rank 0 is dropped (as choose() does)
        return distinct.filter { VoiceTitles.rank(q, it.title) > 0 }.sortedByDescending { VoiceTitles.rank(q, it.title) }.take(MAX_RESULTS)
    }
}
