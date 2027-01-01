package `in`.jphe.storyvox.voice

import android.app.Application
import android.content.ComponentName
import `in`.jphe.storyvox.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * #1909, review thread 5117152922: MainActivity is singleTask, so starting it into a task that holds activities above it finishes
 * them. The voice activity must live in a task of its own, or opening a shelf in the app would finish it, and cancel its reply, mid-word.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class VoiceCommandTaskTest {
    @Test fun `the voice activity has a task of its own, apart from the app's`() {
        val app = RuntimeEnvironment.getApplication()
        val pm = app.packageManager
        val voice = pm.getActivityInfo(ComponentName(app, VoiceCommandActivity::class.java), 0)
        val main = pm.getActivityInfo(ComponentName(app, MainActivity::class.java), 0)
        assertEquals(app.packageName, main.taskAffinity)   // the app's own task, as before
        assertNotEquals(main.taskAffinity, voice.taskAffinity)
    }
}
