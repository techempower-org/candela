package `in`.jphe.storyvox.voice

import android.content.Context
import android.content.Intent
import `in`.jphe.storyvox.playback.VoiceWake

/**
 * Voice-first slice 2 (Flow 5949d2d0): the `:app` half of the headset-wake bridge. Installed once from
 * `StoryvoxApp.onCreate`; [`in`.jphe.storyvox.playback.MediaButtonHandler] calls it through [VoiceWake] on a
 * double press while audio is not playing. Starts the same [VoiceCommandActivity] the Quick Settings tile starts.
 */
class VoiceWakeStarter(private val context: Context) : VoiceWake.Starter {
    override fun startVoicePass() {
        context.startActivity(
            Intent(context, VoiceCommandActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    companion object {
        fun install(context: Context) {
            VoiceWake.starter = VoiceWakeStarter(context.applicationContext)
        }
    }
}
