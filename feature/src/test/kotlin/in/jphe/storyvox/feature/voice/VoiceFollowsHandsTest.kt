package `in`.jphe.storyvox.feature.voice

import `in`.jphe.storyvox.data.repository.FollowsRepository
import `in`.jphe.storyvox.data.repository.playback.FollowItem
import `in`.jphe.storyvox.data.repository.playback.UnreadChapter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1909: what the phone's hands read for "what am I following": the follows in the repository's own order, as books. */
class VoiceFollowsHandsTest {
    private class FakeFollows(val items: List<FollowItem>, val fail: Boolean = false) : FollowsRepository {
        override suspend fun snapshot(): List<FollowItem> {
            if (fail) throw IllegalStateException("db")
            return items
        }
        override suspend fun unreadChapters(limit: Int): List<UnreadChapter> = emptyList()
    }

    private fun item(id: String, title: String) = FollowItem(id, title, "author", null)

    @Test fun `the follows come in the repository order as books`() = runBlocking {
        val repo = FakeFollows(listOf(item("f2", "Beta"), item("f1", "Alpha"), item("f3", "Gamma")))
        assertEquals(listOf(VoiceBook("f2", "Beta"), VoiceBook("f1", "Alpha"), VoiceBook("f3", "Gamma")), readFollows(repo))
    }

    @Test fun `no follows is an empty list`() = runBlocking {
        assertEquals(emptyList<VoiceBook>(), readFollows(FakeFollows(emptyList())))
    }

    @Test fun `a follows read that throws is not swallowed, so the loop says it failed`() = runBlocking {
        val thrown = try { readFollows(FakeFollows(emptyList(), fail = true)); null } catch (e: IllegalStateException) { e }
        assertTrue(thrown != null)
    }
}
