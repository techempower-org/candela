package `in`.jphe.storyvox.feature.voice

/** What a heard phrase means when the loop has offered a numbered list of search results (#1908 S2, P3). */
sealed interface VoicePick {
    /** The 1-based number [number] of the offered results. */
    data class Choose(val number: Int) : VoicePick
    /** "none", "cancel", "no", or silence: nothing is played. */
    data object None : VoicePick
    /** Speech that is neither: the loop asks once more, then gives up. */
    data object Unknown : VoicePick
}

object VoicePicks {
    /** STUB (red first): the real rules arrive in the next commit. */
    fun parse(heard: String?, offered: Int, lang: VoiceLanguage = VoiceLanguage.English): VoicePick = VoicePick.Unknown
}

/** The sentences of the search dialogue, one place so a test can pin each. */
object VoiceSearchDialogue {
    /** STUB (red first). */
    fun notFound(query: String): String = ""
    fun offer(results: List<VoiceResult>): String = ""
    fun pickConfirm(result: VoiceResult): String = ""
    fun reprompt(offered: Int): String = ""
}
