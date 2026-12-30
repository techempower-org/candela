package `in`.jphe.storyvox.feature.voice

import `in`.jphe.storyvox.data.db.entity.Shelf
import `in`.jphe.storyvox.data.repository.ShelfRepository
import `in`.jphe.storyvox.data.source.model.FictionSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1909: what the phone's hands read for "what shelves do I have": the three shelves in their own order, each with its library count. */
class VoiceShelvesHandsTest {
    private class FakeShelves(val counts: Map<Shelf, Int>, val failOn: Shelf? = null) : ShelfRepository {
        val reads = mutableListOf<Shelf>()
        override fun observeByShelf(shelf: Shelf): Flow<List<FictionSummary>> = flow {
            reads += shelf
            if (shelf == failOn) throw IllegalStateException("db")
            emit(List(counts[shelf] ?: 0) { FictionSummary("f$it", "src", "T$it", "A") })
        }
        override fun observeShelvesForFiction(fictionId: String): Flow<Set<Shelf>> = flowOf(emptySet())
        override suspend fun shelvesForFiction(fictionId: String): Set<Shelf> = emptySet()
        override suspend fun add(fictionId: String, shelf: Shelf) = Unit
        override suspend fun remove(fictionId: String, shelf: Shelf) = Unit
        override suspend fun clearForFiction(fictionId: String) = Unit
    }

    @Test fun `the three shelves come in their own order with the library count on each`() = runBlocking {
        val repo = FakeShelves(mapOf(Shelf.Reading to 2, Shelf.Read to 0, Shelf.Wishlist to 1))
        assertEquals(listOf(VoiceShelf("Reading", 2), VoiceShelf("Read", 0), VoiceShelf("Wishlist", 1)), readShelves(repo))
        assertEquals(Shelf.ALL, repo.reads)
    }

    @Test fun `a shelf that cannot be read throws, so the loop says it failed`() = runBlocking {
        val thrown = try { readShelves(FakeShelves(mapOf(Shelf.Reading to 1), failOn = Shelf.Read)); null } catch (e: IllegalStateException) { e }
        assertTrue(thrown != null)
    }
}
