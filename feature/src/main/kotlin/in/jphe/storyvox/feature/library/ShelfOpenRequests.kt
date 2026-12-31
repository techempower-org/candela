package `in`.jphe.storyvox.feature.library

import `in`.jphe.storyvox.data.db.entity.Shelf
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate

/**
 * #1909 — a request, from outside the Library screen, to show one shelf there. Voice uses it when asked to take a book off a shelf:
 * that is done on the screen (voice never deletes), so the answer opens the shelf. The Library view model takes the request and
 * selects the shelf's chip; [EXTRA_OPEN_LIBRARY] on the launch intent makes the app open the Library route.
 */
@Singleton
class ShelfOpenRequests @Inject constructor() {
    private val _pending = MutableStateFlow<Shelf?>(null)
    val pending: StateFlow<Shelf?> = _pending.asStateFlow()

    fun request(shelf: Shelf) { _pending.value = shelf }

    /** The pending shelf, once: a second take returns null until the next [request]. */
    fun take(): Shelf? = _pending.getAndUpdate { null }

    companion object {
        /** Boolean launch-intent extra: open the Library route (the app's deep-link resolver reads it). */
        const val EXTRA_OPEN_LIBRARY = "in.jphe.storyvox.OPEN_LIBRARY"
    }
}

