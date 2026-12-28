package `in`.jphe.storyvox.playback.briefing

import `in`.jphe.storyvox.data.briefing.BriefingIntroTemplates
import `in`.jphe.storyvox.data.briefing.BriefingItem
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** #1847 — the pure sequencing behind the spoken briefing intros. */
class SpokenBriefingIntrosTest {

    private val templates = BriefingIntroTemplates(
        first = "From %1\$s: %2\$s.",
        next = "Next, from %1\$s: %2\$s.",
        last = "Finally, from %1\$s: %2\$s.",
    )

    private fun item(n: Int, source: String = "hackernews") = BriefingItem("f$n", "c$n", source, "Item $n")

    private class Harness(
        on: Boolean = true,
        labels: Map<String, String> = mapOf("hackernews" to "Hacker News"),
        templates: BriefingIntroTemplates,
        val throwOnSpeak: Boolean = false,
    ) {
        val said = mutableListOf<String>()
        val stops = mutableListOf<String>()
        val intros = SpokenBriefingIntros(
            enabled = { on },
            labelOf = { labels[it] },
            templates = { templates },
            speak = { if (throwOnSpeak) throw IllegalStateException("engine gone"); said += it },
            stopSpeaking = { stops += "stop" },
        )
    }

    @Test fun `the first, a middle and the last item get their own wording`() = runTest {
        val h = Harness(templates = templates)
        h.intros.speakBefore(item(1), 0, 3)
        h.intros.speakBefore(item(2), 1, 3)
        h.intros.speakBefore(item(3), 2, 3)
        assertEquals(
            listOf("From Hacker News: Item 1.", "Next, from Hacker News: Item 2.", "Finally, from Hacker News: Item 3."),
            h.said,
        )
    }

    @Test fun `with the setting off nothing is spoken`() = runTest {
        val h = Harness(on = false, templates = templates)
        h.intros.speakBefore(item(1), 0, 2)
        assertEquals(emptyList<String>(), h.said)
    }

    @Test fun `a source with no label is introduced by its id`() = runTest {
        val h = Harness(templates = templates)
        h.intros.speakBefore(item(1, source = "rss-7"), 0, 1)
        assertEquals(listOf("From rss-7: Item 1."), h.said)
    }

    @Test fun `cancelling an intro stops the speech`() {
        val h = Harness(templates = templates)
        h.intros.cancelSpeech()
        assertEquals(listOf("stop"), h.stops)
    }

    @Test fun `a failing speech is the caller's to handle`() = runTest {
        val h = Harness(templates = templates, throwOnSpeak = true)
        val result = runCatching { h.intros.speakBefore(item(1), 0, 1) }
        assertEquals("engine gone", result.exceptionOrNull()?.message)
    }
}
