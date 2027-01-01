package `in`.jphe.storyvox.feature.voice

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import `in`.jphe.storyvox.data.db.entity.Shelf
import `in`.jphe.storyvox.feature.library.ShelfOpenRequests
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** #1909 r3: a launch from the background (headset press, screen off) can be blocked silently, so the shelf is opened only in the foreground. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ShelfOpenerTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private fun opener(fg: Boolean, requests: ShelfOpenRequests) = ShelfOpener(app as Context, requests).apply {
        foreground = { fg }
        launchIntent = { Intent(Intent.ACTION_MAIN).setPackage(app.packageName) }
    }

    @Test fun `the foreground line is IMPORTANCE_FOREGROUND, and audio with no window or the screen off is background`() {
        assertTrue(isForeground(ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND))          // 100: the voice activity is up
        assertFalse(isForeground(ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE)) // 125: audio playing, no window
        assertFalse(isForeground(ActivityManager.RunningAppProcessInfo.IMPORTANCE_TOP_SLEEPING))       // 325: the screen off
        assertFalse(isForeground(ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED))             // 400
    }

    @Test fun `in the background nothing is launched or requested, and the loop is told it did not open`() {
        val requests = ShelfOpenRequests()
        assertFalse(opener(fg = false, requests).open(Shelf.Wishlist))
        assertNull(shadowOf(app).nextStartedActivity)
        assertNull(requests.pending.value)
    }

    @Test fun `in the foreground the Library is launched on the shelf`() {
        val requests = ShelfOpenRequests()
        assertTrue(opener(fg = true, requests).open(Shelf.Wishlist))
        val started = shadowOf(app).nextStartedActivity
        assertTrue(started.getBooleanExtra(ShelfOpenRequests.EXTRA_OPEN_LIBRARY, false))
        assertEquals(Shelf.Wishlist, requests.pending.value)
    }
}
