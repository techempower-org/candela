package `in`.jphe.storyvox

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Choreographer
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat
import androidx.navigation.compose.rememberNavController
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.lifecycle.lifecycleScope
import dagger.Lazy
import `in`.jphe.storyvox.auth.notion.NotionOAuthManager
import dagger.hilt.android.AndroidEntryPoint
import `in`.jphe.storyvox.feature.api.CoverStyle
import `in`.jphe.storyvox.feature.api.ImportFileResult
import `in`.jphe.storyvox.feature.api.PlaybackControllerUi
import `in`.jphe.storyvox.feature.api.ReadingDirection
import `in`.jphe.storyvox.feature.api.SettingsRepositoryUi
import `in`.jphe.storyvox.feature.api.SpeakChapterMode
import `in`.jphe.storyvox.feature.api.ThemeOverride
import `in`.jphe.storyvox.feature.api.UiBrassPulseLevel
import `in`.jphe.storyvox.feature.api.UiParticleIntensity
import `in`.jphe.storyvox.feature.api.UiSkeletonStyle
import `in`.jphe.storyvox.ui.theme.BrassPulseLevel
import `in`.jphe.storyvox.ui.theme.LocalBrassPulseRange
import `in`.jphe.storyvox.ui.theme.LocalParticleIntensity
import `in`.jphe.storyvox.ui.theme.LocalSkeletonStyle
import `in`.jphe.storyvox.ui.theme.ParticleIntensity
import `in`.jphe.storyvox.ui.theme.SkeletonStyle
import `in`.jphe.storyvox.feature.settings.AccessibilityState
import `in`.jphe.storyvox.feature.settings.AppLanguageController
import `in`.jphe.storyvox.feature.settings.AccessibilityStateBridge
import `in`.jphe.storyvox.ui.a11y.A11ySpeakChapterMode
import `in`.jphe.storyvox.ui.a11y.LocalA11ySpeakChapterMode
import `in`.jphe.storyvox.ui.a11y.LocalAccessibleTouchTargets
import `in`.jphe.storyvox.ui.a11y.LocalIsTalkBackActive
import `in`.jphe.storyvox.ui.component.CoverStyleLocal
import `in`.jphe.storyvox.ui.component.LocalCoverStyle
import `in`.jphe.storyvox.ui.theme.LibraryNocturneTheme
import `in`.jphe.storyvox.data.DocumentImporterUiImpl
import `in`.jphe.storyvox.navigation.DeepLinkResolver
import `in`.jphe.storyvox.navigation.StoryvoxNavHost
import `in`.jphe.storyvox.navigation.StoryvoxRoutes
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    /**
     * Hot stream of incoming intents. Cold-start intent is seeded in
     * [onCreate]; subsequent intents (e.g. notification taps via
     * `MediaSession.setSessionActivity`) update via [onNewIntent].
     * The Compose layer collects this and runs the deep-link resolver.
     */
    private val intentFlow = MutableStateFlow<Intent?>(null)

    /**
     * Issue #412 — the user's [ThemeOverride] preference (System / Dark /
     * Light) must reach [LibraryNocturneTheme] so the renderer honors the
     * Settings → Reading → Theme picker. Before this Hilt injection the
     * theme wrapper defaulted to `isSystemInDarkTheme()` and the saved
     * preference was purely cosmetic (showed checked in Settings, never
     * applied).
     *
     * Issue #409 — wrapped in [Lazy] so the 20-arg [SettingsRepositoryUi]
     * graph isn't materialised inside `@AndroidEntryPoint` activity
     * injection (which runs on the main thread during `super.onCreate`).
     * We resolve it inside [setContent]'s lambda, which Compose already
     * runs after the first measure pass and on a frame that's allowed
     * to take its time. On the Helio P22T tablet that lift was a
     * material chunk of cold-launch wall-clock.
     */
    @Inject lateinit var settingsRepo: Lazy<SettingsRepositoryUi>

    /**
     * Accessibility scaffold (Phase 2, #486) — live snapshot of the
     * assistive services Android reports as active for this process.
     * Folded into the theme decision so TalkBack-active users land on
     * the high-contrast variant automatically (unless they've toggled
     * it off), Switch-Access-active users land with widened tap
     * targets, and OS-level "Remove animations" reaches the same
     * [LocalReducedMotion] CompositionLocal as the per-app pref.
     *
     * Issue #409 — wrapped in [Lazy] so Hilt doesn't materialise the
     * bridge during activity injection (which runs synchronously on
     * the main thread inside `super.onCreate`). The bridge's
     * `getSystemService(ACCESSIBILITY_SERVICE)` plus the
     * `getEnabledAccessibilityServiceList` binder hop inside the
     * eager `stateIn(SharingStarted.Eagerly)` is ~250 ms on the
     * Helio P22T; deferring it to the [setContent] resolution path
     * means it overlaps with the Compose first-frame budget rather
     * than blocking pre-setContent main-thread work.
     */
    @Inject lateinit var accessibilityStateBridge: Lazy<AccessibilityStateBridge>

    /**
     * Issue #1000 / #1228 — single-file document import. The shared
     * [DocumentImporterUiImpl] owns the resolve → classify → persist-grant
     * → register sequence; this "Open With" / share path and the in-app
     * "Import a file…" picker both route through it (a single inbound
     * EPUB / TXT / PDF file becomes a standalone fiction). Wrapped in
     * [Lazy] for the same cold-launch reason as the other injects (#409):
     * the DataStore-backed graph isn't materialised during activity
     * injection, only when an import intent actually arrives.
     */
    @Inject lateinit var documentImporter: Lazy<DocumentImporterUiImpl>

    /**
     * Issue #1455 — the new-chapter notification deep-links a brand-new
     * chapter the PlaybackController has never loaded; the reader is a passive
     * view of the controller, so the tap must `startListening` before
     * navigating or the reader hangs on "loading chapter". [Lazy] for the same
     * cold-launch reason as the other injects (#409): only resolved when a
     * preload-carrying intent actually arrives, so a normal cold start never
     * materialises the playback graph during activity injection.
     */
    @Inject lateinit var playback: Lazy<PlaybackControllerUi>

    /**
     * Issue #1507 — handles the `candela://oauth/notion` redirect: verify
     * the CSRF nonce, exchange the code for tokens, persist the session,
     * auto-enable the Notion source. [Lazy] for the same cold-launch reason
     * as the other injects (#409) — only resolved when an OAuth redirect
     * actually arrives, never during normal activity injection.
     */
    @Inject lateinit var notionOAuth: Lazy<NotionOAuthManager>

    /** Issue #1496 — Google Drive OAuth redirect handler. [Lazy] for the same
     *  cold-launch reason as [notionOAuth]; only resolved when a
     *  `candela://oauth/googledrive` redirect actually arrives. */
    @Inject lateinit var googleDriveOAuth: Lazy<`in`.jphe.storyvox.auth.googledrive.GoogleDriveOAuthManager>
    /** Issue #1677 — told when the Google Picker page returns, so Browse
     *  re-lists the newly granted Drive files. */
    @Inject lateinit var googleDriveConnector: Lazy<`in`.jphe.storyvox.auth.googledrive.GoogleDriveConnectorImpl>

    /** Issue #1469 — foreground poll of the push-to-Candela inbox. [Lazy] and
     *  resolved on IO (never during activity injection) — see [onStart]. */
    @Inject lateinit var syncCoordinator: Lazy<`in`.jphe.storyvox.sync.coordinator.SyncCoordinator>

    // testTagsAsResourceId is experimental Compose UI API. We opt in at
    // the function holding setContent {} because that's where the flag is
    // applied to the content root.
    /**
     * #1585 — in-app language override on API 26–32. AppCompat's backport
     * can't reach a ComponentActivity, so [AppLanguageController.wrap]
     * overlays the stored locale here; on 33+ it returns [newBase]
     * unchanged and the platform LocaleManager does the work.
     */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguageController.wrap(newBase))
    }

    @OptIn(ExperimentalComposeUiApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Android 15+ forces edge-to-edge by default for apps targeting
        // API 35; the legacy windowOptOutEdgeToEdgeEnforcement escape
        // hatch is gone for API 36. Opting in deliberately (#145) so
        // status/nav bar transparency is consistent across versions
        // and Compose draws under both bars. Per-screen content uses
        // Modifier.systemBarsPadding() (or Scaffold's default insets)
        // to keep transport/FAB/headers off the bars.
        enableEdgeToEdge()
        intentFlow.value = intent
        // Issue #409 — schedule the VoxSherpa engine-bridge seeds for
        // the next vsync AFTER the first frame is drawn. Choreographer
        // posts the callback for the *next* frame; the second
        // post-frame chains it once more so we land squarely on
        // post-first-frame. The actual seed work runs on Dispatchers.IO
        // inside [StoryvoxApp.seedVoiceEngineFromSettings] — what the
        // callback wins us is not having the .so dlopen contend for
        // CPU/IO with the Compose first-composition pass on the
        // Helio P22T.
        Choreographer.getInstance().postFrameCallback {
            Choreographer.getInstance().postFrameCallback {
                (application as? StoryvoxApp)?.seedVoiceEngineFromSettings()
            }
        }
        setContent {
            // #412 — collect the user's theme preference + map it to
            // the explicit darkTheme boolean LibraryNocturneTheme reads.
            // System falls back to isSystemInDarkTheme(); Dark and Light
            // force the corresponding palette regardless of device
            // setting. Without this, the Settings → Reading → Theme
            // picker was cosmetic-only.
            //
            // #409 — wrap the [Lazy] resolution in a flow so the actual
            // graph construction happens once, lazily, off the
            // composition-creation hot path. The initial `null` keeps
            // first-frame rendering on the system-theme fallback while
            // the real preference loads.
            val settingsFlow = remember {
                flow { emitAll(settingsRepo.get().settings) }
            }
            val settings by settingsFlow.collectAsState(initial = null)
            // #486 Phase 2 — live accessibility-service state. Folded
            // with the user's explicit pref so the effective flag is
            // `pref || detected`. The bridge defaults to all-false
            // before its first emission, so the first frame on cold
            // start matches the stored-pref-only state.
            //
            // Issue #409 — the bridge now exposes a hot StateFlow
            // (built off-main inside the bridge with
            // SharingStarted.Eagerly), so collecting it is a
            // synchronous read of the cached value — no per-collect
            // binder hop, no per-collect callbackFlow registration.
            // Previously this site wrapped `bridge.state` in a fresh
            // `flow { emitAll(...) }`, which re-subscribed (and re-
            // ran `getEnabledAccessibilityServiceList`) on every
            // first composition.
            val a11yState by accessibilityStateBridge.get().state.collectAsState(
                initial = AccessibilityState(),
            )
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (settings?.themeOverride ?: ThemeOverride.System) {
                ThemeOverride.System -> systemDark
                ThemeOverride.Dark -> true
                ThemeOverride.Light -> false
            }

            // #486 — effective accessibility-adapt flags. Each is
            // `user explicit pref OR detected service state`. Users
            // who have explicitly turned a toggle off can still pull
            // their TalkBack pref to false, but the bridge will flip
            // it back ON the next time TalkBack lights up; that's
            // the design call ("auto-on when assistive service
            // detected" — the prefs are the user's explicit intent,
            // the detected state lives alongside, and the adapter
            // uses the OR fold).
            val useHighContrast = (settings?.a11yHighContrast ?: false) ||
                a11yState.isTalkBackActive
            val effectiveReducedMotion = (settings?.a11yReducedMotion ?: false) ||
                a11yState.isReduceMotionRequested
            val effectiveLargerTouchTargets = (settings?.a11yLargerTouchTargets ?: false) ||
                a11yState.isSwitchAccessActive
            val effectiveFontScale = settings?.a11yFontScaleOverride ?: 1.0f
            val readingDirection = settings?.a11yReadingDirection ?: ReadingDirection.FollowSystem

            // Issue #589 — propagate the user's animation-speed pref
            // through LocalAnimationSpeedScale. Default 1.0× when
            // settings haven't hydrated yet so the splash mounts at
            // native cadence; the recomposition on hydration is
            // graceful (every tween site reads `LocalAnimationSpeedScale`
            // each frame).
            val effectiveAnimationSpeedScale = settings?.animationSpeedScale ?: 1.0f

            LibraryNocturneTheme(
                darkTheme = darkTheme,
                useHighContrast = useHighContrast,
                reducedMotion = effectiveReducedMotion,
                fontScale = effectiveFontScale,
                animationSpeedScale = effectiveAnimationSpeedScale,
            ) {
                val navController = rememberNavController()
                val pending by intentFlow.collectAsState()

                val notificationPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission(),
                ) { /* No-op: the user's choice persists; we'll just lack a notification if denied. */ }

                LaunchedEffect(Unit) {
                    maybeRequestNotificationPermission(notificationPermissionLauncher::launch)
                }

                LaunchedEffect(pending) {
                    pending?.let { i ->
                        // Wait until StoryvoxNavHost has attached its graph + pushed
                        // the start destination — otherwise navigate() throws
                        // "Navigation graph has not been set". This is a race on
                        // cold-start from a notification tap, where the LaunchedEffect
                        // body runs before NavHost finishes composing.
                        snapshotFlow { navController.currentBackStackEntry }
                            .first { it != null }
                        // Issue #1507 — Notion OAuth redirect. The Custom Tab
                        // returns candela://oauth/notion?code=…&state=… (or
                        // ?error=access_denied). This is NOT a navigation
                        // target — verify + exchange on the lifecycle scope
                        // (survives this LaunchedEffect being torn down while
                        // the network call is in flight) and stop; don't fall
                        // through to the import / resolve path below. The
                        // NotionConfig state flow re-emits on success, so the
                        // Browse manage sheet updates reactively (Toast is the
                        // only imperative feedback).
                        val oauthCallback = DeepLinkResolver.notionOAuthCallback(i)
                        if (oauthCallback != null) {
                            this@MainActivity.lifecycleScope.launch {
                                val outcome = notionOAuth.get().handleCallback(
                                    code = oauthCallback.code,
                                    state = oauthCallback.state,
                                    error = oauthCallback.error,
                                )
                                val msg = when (outcome) {
                                    is NotionOAuthManager.Outcome.Connected ->
                                        if (outcome.workspaceName.isBlank()) "Notion connected"
                                        else "Connected to ${outcome.workspaceName}"
                                    is NotionOAuthManager.Outcome.ExchangeFailed ->
                                        "Notion connect failed: ${outcome.message}"
                                    NotionOAuthManager.Outcome.Cancelled -> null
                                    NotionOAuthManager.Outcome.InvalidCallback -> null
                                }
                                if (msg != null) {
                                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                                }
                            }
                            intentFlow.value = null
                            return@let
                        }
                        // Issue #1496 — Google Drive OAuth redirect. Same
                        // verify-and-stop shape as the Notion branch above:
                        // exchange on the lifecycle scope, then return — never
                        // fall through to import / resolve. The
                        // GoogleDriveConfig state flow re-emits on success, so
                        // any observing UI updates reactively.
                        // Issue #1677 — back from the Google Picker page:
                        // the picks already granted access server-side, so
                        // just nudge Browse to re-list and stop.
                        if (DeepLinkResolver.isGoogleDrivePickerReturn(i)) {
                            googleDriveConnector.get().onPickerReturned()
                            intentFlow.value = null
                            return@let
                        }
                        val driveCallback = DeepLinkResolver.googleDriveOAuthCallback(i)
                        if (driveCallback != null) {
                            this@MainActivity.lifecycleScope.launch {
                                val outcome = googleDriveOAuth.get().handleCallback(
                                    code = driveCallback.code,
                                    state = driveCallback.state,
                                    error = driveCallback.error,
                                )
                                val msg = when (outcome) {
                                    is `in`.jphe.storyvox.auth.googledrive.GoogleDriveOAuthManager.Outcome.Connected ->
                                        if (outcome.accountLabel.isBlank()) "Google Drive connected"
                                        else "Connected to ${outcome.accountLabel}"
                                    is `in`.jphe.storyvox.auth.googledrive.GoogleDriveOAuthManager.Outcome.ExchangeFailed ->
                                        "Google Drive connect failed: ${outcome.message}"
                                    `in`.jphe.storyvox.auth.googledrive.GoogleDriveOAuthManager.Outcome.Cancelled -> null
                                    `in`.jphe.storyvox.auth.googledrive.GoogleDriveOAuthManager.Outcome.InvalidCallback -> null
                                }
                                if (msg != null) {
                                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                                }
                            }
                            intentFlow.value = null
                            return@let
                        }
                        // Debug-only deterministic seed: an ACTION_VIEW with
                        // the [EXTRA_LOAD_SAMPLE] flag imports the bundled
                        // plaintext fixture (no network, no SAF picker, known
                        // character offsets) and routes to its detail. Gated
                        // to debug builds so it can never fire in release.
                        // Used by the adb seed command + instrumented tests
                        // (see SEED.md). Checked before the #1000 import path
                        // because the sample intent carries no document Uri.
                        val sampleRoute = if (BuildConfig.DEBUG &&
                            i.getBooleanExtra(EXTRA_LOAD_SAMPLE, false)
                        ) {
                            loadDebugSample()
                        } else {
                            null
                        }
                        // Issue #1000 — "Open With" file-import intents take
                        // precedence: an ACTION_VIEW/ACTION_SEND carrying a
                        // document Uri imports the file and routes to its
                        // fiction detail. Non-import intents fall through to
                        // the URL / notification resolver.
                        val importRoute = sampleRoute
                            ?: DeepLinkResolver.documentImportUri(i)
                                // #1265 — pass THIS intent's MIME, not the
                                // mutable Activity `intent` field (onNewIntent
                                // could swap it before importDocument reads it).
                                ?.let { uri -> importDocument(uri, i.type) }
                        val route = importRoute ?: DeepLinkResolver.resolve(i)
                        // Issue #1455 — the new-chapter notification deep-links
                        // a brand-new chapter the PlaybackController has never
                        // loaded. The reader is a passive view of the
                        // controller, so navigating alone leaves it stuck on
                        // "loading chapter" (then the 30s timeout) — the same
                        // navigate-without-load bug fixed for the inbox (#1343)
                        // and history (#1350) paths. Load it here BEFORE
                        // navigating, mirroring those fixes. autoPlay=false: a
                        // notification tap is a browse action, not "play now".
                        // runCatching so a startForegroundService hiccup can't
                        // swallow the navigation below. Only the new-chapter
                        // notifier sets the preload extra — the playback
                        // notification and now-playing widget carry the same
                        // open_reader ids but point at the already-playing
                        // chapter, so [readerPreload] returns null for them and
                        // they stay navigate-only.
                        DeepLinkResolver.readerPreload(i)?.let { preload ->
                            runCatching {
                                playback.get().startListening(
                                    fictionId = preload.fictionId,
                                    chapterId = preload.chapterId,
                                    autoPlay = false,
                                )
                            }
                        }
                        route?.let {
                            // #1909 — the Library is a bottom-bar root: opening it again (voice opened a shelf) must not stack a second copy
                            if (it == StoryvoxRoutes.LIBRARY) navController.navigate(it) { launchSingleTop = true } else navController.navigate(it)
                        }
                        intentFlow.value = null
                    }
                }

                // #486 Phase 2 — RTL/LTR override + widened-targets
                // CompositionLocal. The override only kicks in when
                // the user has explicitly chosen a non-FollowSystem
                // direction; otherwise Compose's parent-provided
                // layout direction (from locale config) wins.
                val forcedDirection: LayoutDirection? = when (readingDirection) {
                    ReadingDirection.FollowSystem -> null
                    ReadingDirection.ForceLtr -> LayoutDirection.Ltr
                    ReadingDirection.ForceRtl -> LayoutDirection.Rtl
                }
                // #486 — chapter-header readout pref + TalkBack-active
                // flag mirrored into `:core-ui` CompositionLocals so
                // [ChapterCard] (and any other widget that builds a
                // long-form content-description for TalkBack) can
                // branch without depending on `:feature`.
                val speakChapterMode = when (settings?.a11ySpeakChapterMode ?: SpeakChapterMode.Both) {
                    SpeakChapterMode.Both -> A11ySpeakChapterMode.Both
                    SpeakChapterMode.NumbersOnly -> A11ySpeakChapterMode.NumbersOnly
                    SpeakChapterMode.TitlesOnly -> A11ySpeakChapterMode.TitlesOnly
                }
                // v0.5.59 — book-cover fallback style mirror, sourced
                // from `pref_cover_style` and pushed into `:core-ui`
                // via [LocalCoverStyle] so [FictionCoverThumb] can
                // branch without depending on `:feature/api`. Default
                // Monogram (the JP-preferred classic minimalist tile,
                // and the visual revert from the v0.5.51
                // BrandedCoverTile experiment).
                val coverStyle = when (settings?.coverStyle ?: CoverStyle.Monogram) {
                    CoverStyle.Monogram -> CoverStyleLocal.Monogram
                    CoverStyle.Branded -> CoverStyleLocal.Branded
                    CoverStyle.CoverOnly -> CoverStyleLocal.CoverOnly
                }
                // v1 Settings polish bundle — propagate the new
                // animation / particle / pulse / shimmer prefs to
                // :core-ui via the matching CompositionLocals. Each
                // mapping mirrors the [coverStyle] shape: project the
                // feature/api enum to its :core-ui flavour, then push
                // the CompositionLocal value at the NavHost root.
                // Defaults preserve pre-PR behavior on fresh installs.
                val particleIntensity = when (settings?.particleIntensity ?: UiParticleIntensity.Subtle) {
                    UiParticleIntensity.None -> ParticleIntensity.None
                    UiParticleIntensity.Subtle -> ParticleIntensity.Subtle
                    UiParticleIntensity.Lush -> ParticleIntensity.Lush
                }
                val skeletonStyle = when (settings?.skeletonStyle ?: UiSkeletonStyle.Sigil) {
                    UiSkeletonStyle.Off -> SkeletonStyle.Off
                    UiSkeletonStyle.Pulse -> SkeletonStyle.Pulse
                    UiSkeletonStyle.Sigil -> SkeletonStyle.Sigil
                }
                val brassPulseRange = when (settings?.brassPulseLevel ?: UiBrassPulseLevel.Standard) {
                    UiBrassPulseLevel.Subtle -> BrassPulseLevel.Subtle.range
                    UiBrassPulseLevel.Standard -> BrassPulseLevel.Standard.range
                    UiBrassPulseLevel.Bold -> BrassPulseLevel.Bold.range
                }
                val providers = buildList {
                    add(LocalAccessibleTouchTargets provides effectiveLargerTouchTargets)
                    add(LocalA11ySpeakChapterMode provides speakChapterMode)
                    add(LocalIsTalkBackActive provides a11yState.isTalkBackActive)
                    add(LocalCoverStyle provides coverStyle)
                    add(LocalParticleIntensity provides particleIntensity)
                    add(LocalSkeletonStyle provides skeletonStyle)
                    add(LocalBrassPulseRange provides brassPulseRange)
                    if (forcedDirection != null) {
                        add(LocalLayoutDirection provides forcedDirection)
                    }
                }.toTypedArray()
                CompositionLocalProvider(values = providers) {
                    // testTagsAsResourceId = true on the content root flips
                    // every Modifier.testTag(...) below it into an Android
                    // resource-id in the view hierarchy. Compose does NOT
                    // expose testTags as resource-ids by default, so without
                    // this the Layer-0 tags are invisible to Maestro and
                    // uiautomator (both match by `id`) — which is why an
                    // earlier `maestro hierarchy` dump came back empty. The
                    // flag inherits down the semantics tree, so setting it
                    // once at the NavHost root covers the whole app. The
                    // modifier reaches StoryvoxNavHost's full-size Scaffold
                    // root (it passes `modifier` straight through), so this
                    // is non-functional — purely a semantics annotation.
                    StoryvoxNavHost(
                        navController = navController,
                        modifier = Modifier.semantics { testTagsAsResourceId = true },
                    )
                }
            }
        }
    }

    /**
     * On Android 13+ (API 33+), POST_NOTIFICATIONS is a runtime permission. We ask
     * once on first launch; the system handles the "don't ask again" state.
     *
     * Denial does NOT hide the playback transport: Media3's MediaStyle
     * notification is tied to a MediaSession, and media-session notifications
     * are exempt from POST_NOTIFICATIONS (verified on a Galaxy Tab A7 Lite,
     * Android 14 — controls stay in the shade + lock screen with the permission
     * revoked). The grant still matters for Candela's other notifications
     * (new-chapter alerts etc.). What DOES hide the transport is the user
     * setting the `playback` channel to "none" — see PlaybackNotificationsBanner.
     */
    private fun maybeRequestNotificationPermission(launch: (String) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    /**
     * Issue #1469 — each time Candela comes to the foreground, pull the
     * push-to-Candela inbox so an item sent from the desktop is waiting in
     * the Library. Throttled process-wide ([InboxLogic.shouldPoll]); the very
     * first start is skipped because the cold-start `initialize()` pull in
     * StoryvoxApp already covers the inbox.
     */
    override fun onStart() {
        super.onStart()
        val now = android.os.SystemClock.elapsedRealtime()
        val last = lastInboxPollAt
        if (last == 0L) {
            lastInboxPollAt = now
            return
        }
        if (!`in`.jphe.storyvox.sync.domain.InboxLogic.shouldPoll(last, now)) return
        lastInboxPollAt = now
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                syncCoordinator.get().requestPull(`in`.jphe.storyvox.sync.domain.InboxSyncer.DOMAIN)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intentFlow.value = intent
    }

    /**
     * Issue #1000 / #1228 — ingest a document Uri received via "Open With"
     * (ACTION_VIEW) or "Share → Candela" (ACTION_SEND with EXTRA_STREAM)
     * and return the fiction-detail route to navigate to, or null when there's
     * nowhere to go: an unsupported type (silent), or a failed import — in which
     * case we Toast the importer's user-facing reason first (#1264) so the
     * external-intent path never silently no-ops.
     *
     * The resolve → classify → persist-grant → register work lives in
     * [DocumentImporterUiImpl] (#1228) so this path and the in-app
     * "Import a file…" picker share one implementation. The inbound
     * intent's `type` is passed as the mime hint — a file manager's SEND
     * intent often carries a better mime than `ContentResolver.getType`.
     */
    private suspend fun importDocument(uri: Uri, mimeHint: String?): String? =
        when (val result = documentImporter.get().importLocalFile(uri.toString(), mimeHint)) {
            is ImportFileResult.Success -> StoryvoxRoutes.fictionDetail(result.fictionId)
            // #1264 — surface the importer's user-facing reason. Without this the
            // "Open With" / Share path silently no-ops on a failed import: the
            // user shares a file, the app opens to its default screen, and
            // nothing explains why nothing happened. runOnUiThread guards the
            // Toast because importDocument is a suspend fun — its internal IO hop
            // can return on a non-main thread, and Toast must post from the UI thread.
            is ImportFileResult.Error -> {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, result.message, Toast.LENGTH_LONG).show()
                }
                null
            }
            // Unsupported stays a silent, non-navigating fallback (issue #1264):
            // a shared file of a type Candela doesn't handle shouldn't nag.
            ImportFileResult.Unsupported -> null
        }

    /**
     * Debug-only deterministic reader seed (Layer 1 of the UI-test
     * stack). Copies the bundled plaintext fixture
     * ([SAMPLE_ASSET_PATH]) out of `assets/` into a private cache file
     * the app can read back, then runs it through the same #1000 import
     * path a real "Open With" TXT would take — producing a fiction with
     * a single, fixed chapter whose displayed text (and therefore every
     * character offset the highlight layer keys on) is known ahead of
     * time. No network, no SAF picker, no Uri-permission dance: the file
     * is the app's own, so [importDocument] reads it without a grant.
     *
     * Returns the fiction-detail route to navigate to, or null if the
     * asset copy fails (logged, never crashes a debug build). Reuses
     * [importDocument] verbatim so the seed exercises the production
     * ingest, not a parallel one.
     */
    private suspend fun loadDebugSample(): String? {
        val cached: java.io.File = withContext(Dispatchers.IO) {
            runCatching {
                val out = java.io.File(cacheDir, SAMPLE_CACHE_NAME)
                assets.open(SAMPLE_ASSET_PATH).use { input ->
                    out.outputStream().use { input.copyTo(it) }
                }
                out
            }.getOrElse {
                Log.w(TAG, "Could not stage debug sample from assets", it)
                null
            }
        } ?: return null
        // file:// to our own cacheDir — the importer reads it directly
        // (we own the file), and the takePersistableUriPermission call
        // no-ops on a file Uri.
        // #1265 — the seed fixture is plaintext; pass its MIME explicitly now
        // that importDocument no longer reads the Activity intent field.
        return importDocument(Uri.fromFile(cached), "text/plain")
    }

    private companion object {
        private const val TAG = "MainActivity"

        /** Issue #1469 — elapsedRealtime of the last inbox poll (0 = none
         *  yet this process). Process-wide so a rotation doesn't re-poll. */
        @Volatile
        private var lastInboxPollAt: Long = 0L

        /** Debug-only ACTION_VIEW boolean extra that triggers
         *  [loadDebugSample]. Fully-qualified to avoid collision with
         *  any real intent extra. */
        private const val EXTRA_LOAD_SAMPLE = "in.jphe.storyvox.debug.LOAD_SAMPLE"

        /** Bundled plaintext fixture (assets path) with fixed, known
         *  content — see SEED.md for the exact displayed text and the
         *  character offsets the highlight tests rely on. */
        private const val SAMPLE_ASSET_PATH = "sample/candela-reader-sample.txt"

        /** Filename the fixture is staged under in cacheDir. Drives the
         *  imported fiction's display title (sans ".txt"). */
        private const val SAMPLE_CACHE_NAME = "candela-reader-sample.txt"
    }
}
