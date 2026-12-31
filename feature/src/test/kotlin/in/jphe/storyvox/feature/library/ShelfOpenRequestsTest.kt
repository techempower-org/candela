package `in`.jphe.storyvox.feature.library

import `in`.jphe.storyvox.data.db.entity.Shelf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** #1909: a shelf asked for from outside the Library (voice) is taken once, so the chip is selected once and not again on return. */
class ShelfOpenRequestsTest {
    @Test fun `a request is taken once and the newest request wins`() {
        val r = ShelfOpenRequests()
        assertNull(r.take())
        r.request(Shelf.Read)
        r.request(Shelf.Wishlist)
        assertEquals(Shelf.Wishlist, r.pending.value)
        assertEquals(Shelf.Wishlist, r.take())
        assertNull(r.take())
        assertNull(r.pending.value)
    }
}
