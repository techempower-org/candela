package `in`.jphe.storyvox.playback.briefing

import `in`.jphe.storyvox.data.briefing.BriefingIntroTemplates
import `in`.jphe.storyvox.data.briefing.BriefingItem
import `in`.jphe.storyvox.data.briefing.briefingIntroFor

/**
 * #1847 — what [BriefingQueueController] runs before it starts each item: say the short intro ("Next, from Hacker
 * News: …") and return once it has been said. The controller treats a throw, a cancel that did not come from its own
 * caller (the caller's cancel still propagates) or a [BriefingQueueController.INTRO_TIMEOUT_MS] overrun as "no intro":
 * the item always plays.
 */
fun interface BriefingIntros {
    suspend fun speakBefore(item: BriefingItem, index: Int, total: Int)

    /** Stop an intro that is being spoken (the briefing was stopped). Default: nothing to stop. */
    fun cancelSpeech() {}

    companion object {
        /** No intros (the default, and what tests that are not about intros use). */
        val None = BriefingIntros { _, _, _ -> }
    }
}

/**
 * #1847 — the [BriefingIntros] the app binds, as pure sequencing so it is unit-tested without a service or a device:
 * when the setting is on, build the wording with [briefingIntroFor] and hand it to [speak], which returns when the
 * speech has ended. The app supplies the Android pieces (the setting, the plugin registry's labels, the string
 * resources, the speech engine).
 */
class SpokenBriefingIntros(
    private val enabled: suspend () -> Boolean,
    private val labelOf: (String) -> String?,
    private val templates: () -> BriefingIntroTemplates,
    private val speak: suspend (String) -> Unit,
    private val stopSpeaking: () -> Unit = {},
) : BriefingIntros {
    override fun cancelSpeech() = stopSpeaking()

    override suspend fun speakBefore(item: BriefingItem, index: Int, total: Int) {
        if (!enabled()) return
        speak(briefingIntroFor(item, index, total, labelOf, templates()))
    }
}
