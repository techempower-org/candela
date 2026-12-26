package `in`.jphe.storyvox.playback

/**
 * Voice-first slice 2 (Flow 5949d2d0): the seam between the headset button ([MediaButtonHandler], in
 * core-playback, which cannot depend on `:app` or `:feature`) and the voice loop (started by `:app`).
 *
 * `:app` installs a [Starter] once at process start; [MediaButtonHandler] calls [request] on a double press
 * when nothing else claims it. [request] answers whether a voice pass was started, so the caller falls back to
 * the old action when it was not (no starter installed, or a pass is already running).
 */
object VoiceWake {
    /** Starts one voice pass. Implemented by `:app` (it launches `VoiceCommandActivity`). */
    fun interface Starter {
        fun startVoicePass()
    }

    @Volatile var starter: Starter? = null

    /** True from the moment a pass starts until it ends; a second double press during it is not a second pass. */
    @Volatile var busy: Boolean = false
        private set

    /** The activity calls this when its pass begins. */
    fun passStarted() { busy = true }

    /** The activity calls this when its pass ends (finish, destroy, permission refused). */
    fun passEnded() { busy = false }

    /** @return true when a pass was started by this call. */
    fun request(): Boolean {
        val s = starter ?: return false
        if (busy) return false
        busy = true
        return try {
            s.startVoicePass()
            true
        } catch (t: Throwable) {
            busy = false
            false
        }
    }

    /** Test seam: put the process-wide state back. */
    internal fun resetForTest() {
        starter = null
        busy = false
    }
}
