package `in`.jphe.storyvox.feature.voice

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import dagger.hilt.android.qualifiers.ApplicationContext
import `in`.jphe.storyvox.data.db.entity.Shelf
import `in`.jphe.storyvox.feature.library.ShelfOpenRequests
import javax.inject.Inject
import javax.inject.Singleton

/**
 * #1909: a spoken "take this off my wishlist" opens that shelf in the Library (removing stays a tap). [open] is true only when the
 * Library was asked to open, which happens only while the app is in the foreground; the voice loop then says "Here is your … shelf",
 * and on false it says where to go instead.
 */
@Singleton
class ShelfOpener @Inject constructor(
    @ApplicationContext private val context: Context,
    private val requests: ShelfOpenRequests,
) {
    /** Seams for tests; production reads the process state and the app's own launch intent. */
    internal var foreground: () -> Boolean = ::appInForeground
    internal var launchIntent: () -> Intent? = { context.packageManager.getLaunchIntentForPackage(context.packageName) }

    fun open(shelf: Shelf): Boolean {
        // r3: from the background (a headset press, the screen off) the launch can be blocked without a word, and the loop would say
        // "Here is your … shelf" over nothing; there, nothing is launched or requested and the loop says where to go instead
        if (!foreground()) return false
        val launch = launchIntent() ?: return false
        requests.request(shelf)
        launch.putExtra(ShelfOpenRequests.EXTRA_OPEN_LIBRARY, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        context.startActivity(launch)
        return true
    }

    private fun appInForeground(): Boolean {
        val info = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(info)
        return isForeground(info.importance)
    }
}

/**
 * r4: the process importance that may start an activity: IMPORTANCE_FOREGROUND (a visible, focused window, as while the translucent
 * voice activity runs) or more important. IMPORTANCE_FOREGROUND_SERVICE (audio playing, no window), TOP_SLEEPING (screen off) and
 * everything below it are background here.
 */
internal fun isForeground(importance: Int): Boolean = importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
