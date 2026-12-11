# Voice-first: headset double press (slice 2)

Flow 5949d2d0. A double press of a headset or earbud media button (KEYCODE_HEADSETHOOK or KEYCODE_MEDIA_PLAY_PAUSE) starts "Talk to Candela", the same one-pass voice loop as the Quick Settings tile.

- **Rule:** a double press starts the loop only when audio is NOT playing. While audio plays it stays skip forward 30 s (an existing gesture, and the mic must not open over speech). To talk mid-chapter: one press to pause, then a double press.
- **Declined presses fall back:** with no starter installed, or a pass already running, the double press is skip forward as before.
- **Unchanged:** one press play/pause, three presses previous chapter, long press sleep timer, next/previous keys.
- **Seam:** `MediaButtonHandler` (core-playback) cannot see `:app`, so it calls `VoiceWake.request()` (core-playback). `:app` installs `VoiceWakeStarter` in `StoryvoxApp.onCreate`, which starts `VoiceCommandActivity`. `VoiceCommandActivity` marks the bridge busy from `onCreate` to `onDestroy`.
- **Tests:** `core-playback/.../MediaButtonHandlerTest.kt`, one test per existing action plus the wake rule and the bridge.
- **Not verified:** a real headset path on a device (needs R83W80CAFZB or R5CRB0W66MK and earbuds), and whether Android lets the session callback start an activity from the background on every OS version.
