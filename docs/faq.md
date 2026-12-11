# Candela FAQ

## How do I start Candela without touching the phone?

**Double press your earbud or headset button when nothing is playing.** This needs Candela 1.17.3 or later. Candela starts listening; say a command, Candela repeats it back, and you say "yes" to confirm. You can also start it from the **Talk to Candela** tile in Android's Quick Settings (add it from the Quick Settings edit screen).

- **Commands** are a fixed list, not free chat: play, pause, next, previous, skip forward or back some seconds, faster, slower, normal speed, set the speed, sleep in some minutes, sleep at the end of the chapter, cancel the sleep timer, play or stop your briefing, "what is playing", and "help".
- **One-time step: download the speech model.** Neither the tile nor the double press does it. Open a book, tap the teleprompter button, and choose the **Voice** mode; that starts the download (a **Download voice model** button appears if it has not). Until then Candela cannot hear you and says "I did not hear anything."
- **While audio is playing**, a double press skips forward by your skip distance (30 seconds unless you changed it) instead, so press once to pause first. A second double press during a listening round also skips forward.
- **Privacy:** the microphone opens only while Candela is listening, and speech recognition happens on the phone. The spoken reply uses your selected playback voice; if that is an Azure cloud voice, the reply text (which can include the book and chapter title) is sent to Azure to be spoken.
- The earbud path has not yet been tested with real earbuds on a phone.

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
