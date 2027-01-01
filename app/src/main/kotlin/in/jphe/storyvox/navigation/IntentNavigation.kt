package `in`.jphe.storyvox.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination

/**
 * A bottom-bar tab switch. Every screen above the Library is popped (with its state saved for when its tab comes back), then [target]
 * is shown; a repeated tap on the active tab adds nothing. The Library is the start destination and stays at the bottom of the back
 * stack, and its retained entry (the one whose ViewModel takes a voice shelf request, #1909) comes back on top itself, never a fresh
 * copy that starts on All: so its saved drill-down screens are not restored over it.
 *
 * The pop names the Library's own registered route. `graph.findStartDestination()` resolves to the graph itself here, because the
 * start is given as the plain route while the destination carries the optional share argument, and popping to the graph dropped the
 * retained Library too (review thread 5117152921).
 */
internal fun NavController.navigateToTab(target: String) {
    navigate(target) {
        popUpTo(StoryvoxRoutes.LIBRARY_PATTERN) { saveState = true }
        launchSingleTop = true
        restoreState = target != StoryvoxRoutes.LIBRARY
    }
}

/**
 * #1909: open [route] from an intent (a notification, a widget, or voice opening a shelf). The Library is opened the way its tab is,
 * so a shelf voice asked for is showing when it comes up; any other route is pushed as before.
 */
internal fun NavController.navigateForIntent(route: String) {
    if (route == StoryvoxRoutes.LIBRARY) navigateToTab(route) else navigate(route)
}

/**
 * #1909 follow-up: the in-screen Browse shortcuts ("Browse the realms", "Browse more", and the TechEmpower home's Browse). Browse is a
 * bottom-bar tab, so a shortcut to it should leave the back stack as the Browse tab does.
 */
internal fun NavController.openBrowse() {
    navigate(StoryvoxRoutes.BROWSE) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
