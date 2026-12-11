# Candela FAQ

## How do I start Candela without touching the phone?

**Double press your earbud or headset button when nothing is playing.** Candela starts listening; say a command such as "play", "next chapter" or "sleep in twenty minutes", Candela repeats it back, and you say "yes" to confirm. This needs Candela 1.17.3 or later. You can also start it from the **Talk to Candela** tile in Android's Quick Settings (add it from the Quick Settings edit screen).

While audio is playing, a double press still skips forward 30 seconds, so press once to pause first. The microphone is not always on: it opens only while Candela is listening. The commands are a fixed list, not free chat; the speech model must be downloaded on the device; and the earbud path has not yet been tested with real earbuds on a phone. Full steps and limits: [Talk to Candela, hands free](https://candela.techempower.org/feature-map/voice-hands-free/#start-talking-with-a-double-press).

## Does Candela read files from Google Drive?

**Yes — two ways, and the first needs zero setup.**

1. **Open any single file with the system picker (works today, no account
   connect).** Candela reads EPUB / PDF / TXT / ODT through Android's
   **Storage Access Framework**, and the system document picker exposes Google
   Drive (and Dropbox, OneDrive, etc.) as a *documents provider*. So "Open
   with → Candela" on a Drive file, or picking one from Candela's import
   picker, already imports it into your library — the file streams down
   through the OS, Candela never talks to Google. This is the simplest path
   and covers the everyday "read this book off my Drive" case.

2. **Connect Google Drive as a Browse source
   ([#1496](https://github.com/techempower-org/candela/issues/1496),
   [#1677](https://github.com/techempower-org/candela/issues/1677)).** For a
   *browsable* library, connect your Google account from the Google Drive
   chip in Browse, then tap **Choose from Google Drive** and pick Google
   Docs, PDFs, EPUBs or text files in Google's own picker. **Google Docs are
   read natively**, which the system picker can't do (a native Doc has no
   downloadable file, only an export). EPUBs and PDFs get real chapters.
   Candela uses the narrow **`drive.file`** scope, so it only sees the files
   you pick, never the rest of your Drive. Setup and the scope rationale are
   in **docs/google-drive-setup.md**.

## What about Google Keep?

**Not supported (`wontfix`).** Keep's official API is Workspace-enterprise
only (service account + domain-wide delegation); there is no consumer OAuth
scope, and the unofficial reverse-engineered routes are fragile and risk
account-security flags. Instead, share a Keep note into Candela with the
Android **share sheet** (Keep → Share → Candela, `text/plain`), or use the
first-class Notion / Outline / MemPalace sources.
