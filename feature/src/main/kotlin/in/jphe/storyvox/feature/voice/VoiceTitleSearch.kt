package `in`.jphe.storyvox.feature.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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
        results.distinctBy { VoiceCommandParser.normalise(it.title) + "|" + VoiceCommandParser.normalise(it.author) }

    suspend fun search(
        query: String,
        sources: List<VoiceSearchSource>,
        boundMs: Long = BOUND_MS,
    ): List<VoiceResult> {
        val q = VoiceCommandParser.normalise(query)
        if (q.isEmpty()) return emptyList()
        val done = ConcurrentHashMap<Int, List<VoiceResult>>()
        coroutineScope {
            val jobs = sources.mapIndexed { i, source ->
                launch {
                    // a source that throws or is offline contributes nothing; a cancellation is not swallowed
                    val hits = try { source.search(query) } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
                    done[i] = hits
                }
            }
            withTimeoutOrNull(boundMs) { jobs.joinAll() }
            jobs.forEach { it.cancel() }   // whatever has not come back by the bound is dropped
        }
        // source order first (the Search screen's), so a duplicate is spoken from the first source that returned it
        val inOrder = sources.indices.flatMap { done[it].orEmpty() }
        val distinct = dedupe(inOrder)
        // sortedByDescending is stable: equal ranks keep the order above
        return distinct.sortedByDescending { VoiceTitles.rank(q, it.title) }.take(MAX_RESULTS)
    }
}
