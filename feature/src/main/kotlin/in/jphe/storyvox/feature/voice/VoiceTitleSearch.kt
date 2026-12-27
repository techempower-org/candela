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

    suspend fun search(
        query: String,
        sources: List<VoiceSearchSource>,
        boundMs: Long = BOUND_MS,
    ): List<VoiceResult> = emptyList() // STUB: red first
}
