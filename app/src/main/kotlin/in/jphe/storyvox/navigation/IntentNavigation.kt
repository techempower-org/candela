package `in`.jphe.storyvox.navigation

import androidx.navigation.NavController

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
 * bottom-bar tab, so a shortcut to it leaves the back stack as the Browse tab does: the retained Library stays under it. These used
 * to pop to `graph.findStartDestination()`, which is the graph itself here (see [navigateToTab]) and dropped the Library too.
 *
 * When Browse is already on the back stack (Library → Browse tab → a book → "Browse more"), the shortcut pops back to it. A tab switch
 * there would save [Browse, …] under Browse and restore that same stack, leaving the screen unchanged (review thread 5119085929).
 */
internal fun NavController.openBrowse() {
    if (!popBackStack(StoryvoxRoutes.BROWSE, inclusive = false)) navigateToTab(StoryvoxRoutes.BROWSE)
}
