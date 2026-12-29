package `in`.jphe.storyvox.feature.briefing

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import `in`.jphe.storyvox.data.briefing.BriefingIntroTemplates
import `in`.jphe.storyvox.data.source.plugin.SourcePluginRegistry
import `in`.jphe.storyvox.feature.R
import `in`.jphe.storyvox.feature.api.PlaybackControllerUi
import `in`.jphe.storyvox.feature.api.UiSpeakOutcome
import `in`.jphe.storyvox.feature.voice.VoiceSpeech
import `in`.jphe.storyvox.playback.briefing.BriefingIntros
import `in`.jphe.storyvox.playback.briefing.BriefingSettingsStore
import `in`.jphe.storyvox.playback.briefing.SpokenBriefingIntros
import javax.inject.Provider
import javax.inject.Singleton

/**
 * #1847 — binds the spoken briefing intros: the setting from [BriefingSettingsStore], source labels from the plugin
 * registry, the wording from string resources (values + values-es), and the speech through the same engine path as the
 * voice loop (start, then wait for the engine's Speaking and Idle). The controller never lets a failure here hold an
 * item back. [PlaybackControllerUi] is asked lazily so this module adds no edge to the graph at construction.
 */
@Module
@InstallIn(SingletonComponent::class)
object BriefingIntrosModule {

    @Provides
    @Singleton
    fun provideBriefingIntros(
        @ApplicationContext context: Context,
        settings: BriefingSettingsStore,
        registry: SourcePluginRegistry,
        playback: Provider<PlaybackControllerUi>,
    ): BriefingIntros = SpokenBriefingIntros(
        enabled = { settings.current().spokenIntros },
        labelOf = { registry.byId(it)?.displayName },
        templates = {
            BriefingIntroTemplates(
                first = context.getString(R.string.briefing_intro_first),
                next = context.getString(R.string.briefing_intro_next),
                last = context.getString(R.string.briefing_intro_last),
            )
        },
        speak = { text ->
            val ui = playback.get()
            VoiceSpeech.speakAndAwait(ui.recapPlayback, VoiceSpeech.ceilingMs(text)) {
                ui.speakTextForOutcome(text) == UiSpeakOutcome.Started
            }
        },
        stopSpeaking = { playback.get().stopSpeaking() },
    )
}
