package `in`.jphe.storyvox.voice

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import `in`.jphe.storyvox.feature.voice.MicWordsEars
import `in`.jphe.storyvox.feature.voice.PlayerVoiceHands
import `in`.jphe.storyvox.feature.voice.NoteRecorder
import `in`.jphe.storyvox.feature.voice.VoiceLoop
import `in`.jphe.storyvox.playback.VoiceWake
import javax.inject.Inject
import kotlinx.coroutines.launch

/**
 * Voice-first slice 1: the screen-less entry to the voice loop (Flow 5949d2d0). Started by the Quick Settings tile
 * ([VoiceCommandTileService]); transparent, no content; runs ONE pass of [VoiceLoop] (listen, answer, confirm,
 * act, one-sentence reply) and finishes. No always-on mic: the mic is open only while this runs.
 */
@AndroidEntryPoint
class VoiceCommandActivity : ComponentActivity() {
    @Inject lateinit var ears: MicWordsEars
    @Inject lateinit var hands: PlayerVoiceHands
    @Inject lateinit var noteRecorder: NoteRecorder

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) runLoop() else finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VoiceWake.passStarted()
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) runLoop() else askMic.launch(Manifest.permission.RECORD_AUDIO)
    }

    override fun onDestroy() {
        VoiceWake.passEnded()
        super.onDestroy()
    }

    private fun runLoop() {
        lifecycleScope.launch {
            try {
                VoiceLoop(
                    ears,
                    hands,
                    onSourceError = { android.util.Log.w("VoiceLoop", "a search source failed: ${it::class.java.simpleName}") },
                    onActError = { android.util.Log.w("VoiceLoop", "a command failed: ${it::class.java.simpleName}") },
                    noteRecorder = noteRecorder,
                ).runOnce()
            } finally {
                finish()
            }
        }
    }
}
