package `in`.jphe.storyvox.navigation

import android.app.Application
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.composable
import androidx.navigation.createGraph
import androidx.navigation.navArgument
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * #1909, review thread 5117152921: the Library is the start destination and stays at the bottom of the back stack with its ViewModel
 * alive, and that retained entry is the one that takes a voice shelf request. Opening the Library from an intent while another screen
 * is on top must go back to it, as the bottom bar does, never push a second Library that starts on All.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class IntentNavigationTest {
    // the Library is registered as in StoryvoxNavHost: an optional shared-url argument, and the start destination by its plain route
    private val libraryPattern = StoryvoxRoutes.LIBRARY_PATTERN

    private fun nav(): NavHostController = NavHostController(RuntimeEnvironment.getApplication()).apply {
        navigatorProvider.addNavigator(ComposeNavigator())
        graph = createGraph(startDestination = StoryvoxRoutes.LIBRARY) {
            composable(libraryPattern, arguments = listOf(navArgument(DeepLinkResolver.ARG_SHARED_URL) {
                type = NavType.StringType; nullable = true; defaultValue = null
            })) {}
            composable(StoryvoxRoutes.PLAYING) {}
            composable(StoryvoxRoutes.NOTES) {}
            composable(StoryvoxRoutes.BROWSE) {}
            composable("detail") {}   // a drill-down screen opened from the Library
        }
    }

    private fun NavHostController.libraries() = currentBackStack.value.filter { it.destination.route == libraryPattern }

    @Test fun `opening the Library over another screen returns to the retained Library entry`() {
        val nav = nav()
        val retained = nav.libraries().single().id
        nav.navigate(StoryvoxRoutes.PLAYING)
        nav.navigateForIntent(StoryvoxRoutes.LIBRARY)
        assertEquals(nav.currentBackStack.value.map { it.destination.route }.toString(), 1, nav.libraries().size)
        assertEquals(retained, nav.libraries().single().id)
        assertEquals(libraryPattern, nav.currentDestination?.route)
    }

    @Test fun `a Library tab tap over another tab brings back the retained Library entry`() {
        val nav = nav()
        val retained = nav.libraries().single().id
        nav.navigateToTab(StoryvoxRoutes.PLAYING)
        nav.navigateToTab(StoryvoxRoutes.LIBRARY)
        assertEquals(nav.currentBackStack.value.map { it.destination.route }.toString(), 1, nav.libraries().size)
        assertEquals(retained, nav.libraries().single().id)
        assertEquals(libraryPattern, nav.currentDestination?.route)
    }

    @Test fun `a Library tab tap over a drill-down screen pops it and keeps the retained entry`() {
        val nav = nav()
        val retained = nav.libraries().single().id
        nav.navigate("detail")
        nav.navigateToTab(StoryvoxRoutes.LIBRARY)
        assertEquals(listOf(null, libraryPattern), nav.currentBackStack.value.map { it.destination.route })
        assertEquals(retained, nav.libraries().single().id)
    }

    @Test fun `tab switches do not pile up, and the Library stays at the bottom`() {
        val nav = nav()
        val retained = nav.libraries().single().id
        nav.navigateToTab(StoryvoxRoutes.PLAYING)
        nav.navigateToTab(StoryvoxRoutes.NOTES)
        assertEquals(listOf(null, libraryPattern, StoryvoxRoutes.NOTES), nav.currentBackStack.value.map { it.destination.route })
        assertEquals(retained, nav.libraries().single().id)
    }

    @Test fun `opening the Library while it is on top adds nothing, and other routes still push`() {
        val nav = nav()
        nav.navigateForIntent(StoryvoxRoutes.LIBRARY)
        assertEquals(1, nav.libraries().size)
        nav.navigateForIntent(StoryvoxRoutes.PLAYING)
        assertEquals(StoryvoxRoutes.PLAYING, nav.currentDestination?.route)
        assertEquals(1, nav.libraries().size)
    }

    @Test fun `a Browse shortcut keeps the retained Library under it, and the next Library tap returns to it`() {
        val nav = nav()
        val retained = nav.libraries().single().id
        nav.navigate(StoryvoxRoutes.PLAYING)
        nav.openBrowse()
        assertEquals(listOf(null, libraryPattern, StoryvoxRoutes.BROWSE), nav.currentBackStack.value.map { it.destination.route })
        nav.navigateToTab(StoryvoxRoutes.LIBRARY)
        assertEquals(listOf(null, libraryPattern), nav.currentBackStack.value.map { it.destination.route })
        assertEquals(retained, nav.libraries().single().id)
    }

    @Test fun `a Browse shortcut from a drill-down screen pops it, and Browse is not buried by the next tab`() {
        val nav = nav()
        val retained = nav.libraries().single().id
        nav.navigate("detail")
        nav.openBrowse()
        assertEquals(listOf(null, libraryPattern, StoryvoxRoutes.BROWSE), nav.currentBackStack.value.map { it.destination.route })
        nav.navigateToTab(StoryvoxRoutes.NOTES)
        assertEquals(listOf(null, libraryPattern, StoryvoxRoutes.NOTES), nav.currentBackStack.value.map { it.destination.route })
        assertEquals(retained, nav.libraries().single().id)
    }

    // review thread 5119085929: Library → Browse tab → a book under Browse, then a Browse shortcut. Browse is already on the stack, so
    // the shortcut must go back to it, not save [Browse, detail] and restore that same stack (which would leave the screen unchanged).
    @Test fun `a Browse shortcut with Browse already under the current screen goes back to Browse`() {
        val nav = nav()
        val retained = nav.libraries().single().id
        nav.navigateToTab(StoryvoxRoutes.BROWSE)
        nav.navigate("detail")
        assertEquals(listOf(null, libraryPattern, StoryvoxRoutes.BROWSE, "detail"), nav.currentBackStack.value.map { it.destination.route })
        nav.openBrowse()
        assertEquals(listOf(null, libraryPattern, StoryvoxRoutes.BROWSE), nav.currentBackStack.value.map { it.destination.route })
        assertEquals(retained, nav.libraries().single().id)
    }
}
