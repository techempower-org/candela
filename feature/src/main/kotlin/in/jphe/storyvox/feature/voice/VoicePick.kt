package `in`.jphe.storyvox.feature.voice

/** What a heard phrase means when the loop has offered a numbered list of search results (#1908 S2, P3). */
sealed interface VoicePick {
    /** The 1-based number [number] of the offered results. */
    data class Choose(val number: Int) : VoicePick
    /** "none", "cancel", "no", or silence: nothing is played. */
    object None : VoicePick
    /** Speech that is neither: the loop asks once more, then gives up. */
    object Unknown : VoicePick
}

object VoicePicks {
    private val EN_NUMBERS = mapOf(
        "one" to 1, "first" to 1, "1" to 1, "1st" to 1, "two" to 2, "second" to 2, "2" to 2, "2nd" to 2,
        "three" to 3, "third" to 3, "3" to 3, "3rd" to 3,
    )
    private val EN_NONE = setOf("none", "cancel", "no", "nope", "never mind", "neither", "nothing", "stop")
    private val EN_NOISE = setOf("number", "option", "the", "please")
    private val ES_NUMBERS = mapOf(
        "uno" to 1, "primero" to 1, "primera" to 1, "1" to 1, "dos" to 2, "segundo" to 2, "segunda" to 2, "2" to 2,
        "tres" to 3, "tercero" to 3, "tercera" to 3, "3" to 3,
    )
    private val ES_NONE = setOf("ninguno", "ninguna", "cancela", "cancelar", "no", "nada", "olvidalo")
    private val ES_NOISE = setOf("el", "la", "numero", "opcion", "por", "favor")

    /**
     * [heard] as a pick among [offered] results (1..3), in [lang]. Silence or a word for "none" picks nothing; a number
     * past [offered] is unknown, not a pick. "the second one" is "second": a trailing "one" or "uno" after another
     * word is dropped, so "one" alone is still the first.
     */
    fun parse(heard: String?, offered: Int, lang: VoiceLanguage = VoiceLanguage.English): VoicePick {
        if (heard.isNullOrBlank()) return VoicePick.Unknown
        val es = lang == VoiceLanguage.Spanish
        val words = (if (es) VoiceCommandParser.normaliseEs(heard) else VoiceCommandParser.normalise(heard))
            .split(' ').filter { it.isNotEmpty() && it !in (if (es) ES_NOISE else EN_NOISE) }.toMutableList()
        if (words.isEmpty()) return VoicePick.None
        val tail = if (es) "uno" else "one"
        if (words.size > 1 && words.last() == tail) words.removeAt(words.lastIndex)
        val phrase = words.joinToString(" ")
        if (phrase in (if (es) ES_NONE else EN_NONE)) return VoicePick.None
        val n = (if (es) ES_NUMBERS else EN_NUMBERS)[phrase] ?: return VoicePick.Unknown
        return if (n in 1..offered) VoicePick.Choose(n) else VoicePick.Unknown
    }
}

/** The sentences of the search dialogue, one place so a test can pin each. */
object VoiceSearchDialogue {
    private val NUMBER_WORDS = listOf("one", "two", "three")

    fun notFound(query: String): String = "I could not find $query."

    private fun line(r: VoiceResult): String {
        val by = r.author.trim().takeIf { it.isNotEmpty() }?.let { " by $it" } ?: ""
        return "${r.title}$by on ${r.sourceName}"
    }

    /** One result: a plain question. Several: numbered, read in full, ending with which one. */
    fun offer(results: List<VoiceResult>): String =
        if (results.size == 1) "I found ${line(results[0])}. Play it?"
        else "I found ${results.size}: " + results.mapIndexed { i, r -> "${NUMBER_WORDS[i]}, ${line(r)}" }.joinToString("; ") + ". Which one?"

    fun pickConfirm(result: VoiceResult): String = "Play ${result.title} from ${result.sourceName}? Say yes."

    fun reprompt(offered: Int): String = if (offered == 2) "Say one or two, or none." else "Say one, two or three, or none."
}
