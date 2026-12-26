---
layout: default
title: Talk to Candela, hands free
description: Start Candela listening with a double press of your earbud or headset button, or from a Quick Settings tile, then control playback and your briefing by voice. What it is for, how it works, and what it cannot do yet.
---

# Talk to Candela, hands free

**Talk to Candela** lets you control what is playing by voice, without touching the phone. You start it with a double press of your earbud or headset button, or with a tile in Android's Quick Settings. Then you say one command, Candela repeats it back, you say yes, and it does it.

It is for any time your hands, or your eyes, are busy or a touchscreen is hard to use: cooking, walking, folding laundry, carrying bags, or when small buttons and precise taps are difficult for you. It is part of Candela's accessibility work: the person who listens with their ears should be able to steer with their voice, too.

It arrived in **Candela 1.17.3**. Earlier versions do not have it.

## What you can control

You say a command from a fixed list. Candela does not hold a free conversation; it listens for these:

| Say | What happens |
|---|---|
| "play", "resume", "continue" | Playback starts. |
| "pause", "stop", "hold on" | Playback pauses. |
| "next", "next chapter", "skip" | Next chapter. |
| "previous", "back", "last chapter" | Previous chapter. |
| "skip forward 30 seconds", "skip back 30 seconds" | Moves within the chapter. "Skip back" on its own means 30 seconds. |
| "faster", "slower", "normal speed", "speed 1.5" | Changes the listening speed (0.5 to 3). |
| "sleep in 20 minutes" | Starts the sleep timer (1 to 180 minutes). |
| "sleep at end of chapter" | Sleep timer that stops at the end of this chapter. |
| "cancel sleep" | Turns the sleep timer off. |
| "play my briefing", "stop briefing" | Starts or stops your [Morning Briefing](https://github.com/techempower-org/candela/blob/main/docs/feature-map/briefing-for-you.md). |
| "what is playing" | Candela tells you the book and chapter. It does not ask you to confirm. |
| "help", "what can I say" | Candela reads you the list of things you can say. |

A phrase counts only when the whole phrase is one Candela knows. Noise and half-heard speech do nothing.

## One-time setup

1. Install **Candela 1.17.3 or later**.
2. Add the tile. Open Android's **Quick Settings** edit screen, find **Talk to Candela**, and drag it into your tiles.
3. The first time you use it, Android asks to let Candela use the **microphone**. Say yes.
4. **Download the on-device speech model once.** Neither the tile nor the double press downloads it. On a fresh install Candela cannot hear you until you have done this, and you will only get "I did not hear anything." The model is the one the reader's voice-follow mode uses, so the route is through the reader: open a book, tap the teleprompter button (**Teleprompter rehearsal mode**), then choose the **Voice** mode at the bottom. Choosing it starts the download and asks for microphone permission if needed. If the download has not started, a **Download voice model** button appears in that bar; tap it.

Using the tile: open Quick Settings and tap **Talk to Candela**. Candela starts listening.

## Start talking with a double press

Double press the media button on your earbuds or headset (the play/pause or call button) and Candela starts listening. You do not need to touch the phone.

There is one rule: **it starts listening only when audio is not playing.** The reason is that the microphone must not open over the book that is being read, and while audio plays a double press already means something else:

- **Audio is playing:** a double press still skips forward, as it always did, by your configured skip distance (30 seconds unless you changed it in Settings). To talk, press once to pause, then double press.
- **Audio is not playing:** a double press starts Talk to Candela.

Every other press is unchanged: one press plays or pauses, three presses go to the previous chapter, a long press sets the sleep timer, and the next and previous keys work as before. If Candela is already in the middle of listening, a second double press does not start another round, and it is not ignored either: it skips forward by your skip distance, because that is what a double press does when a round cannot start.

## What happens, step by step

1. **You start it** with the tile or the double press.
2. **Narration pauses** so the microphone does not hear the book and Candela's reply is not talked over.
3. **Candela listens** for one command. It stops listening when you pause for about two seconds, when about six seconds pass with nothing said, or at fifteen seconds.
4. **It repeats the command back**, for example "Next chapter. Say yes."
5. **You say yes** ("yes", "yeah", "sure", "go ahead" and similar). Anything else, or silence, cancels it: "Okay, cancelled." Questions such as "what is playing" are answered straight away, with no confirmation.
6. **It acts and tells you the result** in one short sentence, such as "Paused." or "Sleeping in 20 minutes."
7. **Narration carries on** if it was playing, unless your command was play, pause or a briefing change.

One start is one command. To give another, start it again.

## Your microphone is not always on

The microphone opens only while Talk to Candela is running, from the moment you start it until it has answered. Candela has no always-listening mode. **Listening is on the device:** your words are turned into text on your phone by a speech model that runs locally, and your voice is not sent anywhere. **The spoken reply is separate:** Candela speaks it with the voice you have selected for playback. With a voice that runs on your phone, nothing leaves it. If you have chosen an Azure cloud voice, the reply text is sent to Azure to be turned into speech, and it can include the title of your book and chapter (for example when you ask "what is playing").

## What it cannot do yet

We would rather you know the edges than be surprised by them.

- **The on-device speech model must be downloaded.** Neither entry point downloads it; the route is in the setup steps above. Until it is downloaded Candela cannot hear you and replies "I did not hear anything." The same reply also comes when microphone permission is missing or nothing is said.
- **The command list is fixed.** It is not free chat and it cannot search or open a particular book by name.
- **There is no launcher icon or shortcut for it yet.** The two ways in are the Quick Settings tile and the earbud double press.
- **Android may limit starting from the background.** Some Android versions may refuse to start the listening screen from the background, and we have not confirmed this on every version. If the double press does nothing, try the tile.
- **Not yet tested on every headset.** The earbud double press has not yet been tested on a phone with real earbuds, so how it behaves on your headset is not confirmed. Tell us what you find in the [issue tracker](https://github.com/techempower-org/candela/issues).

## Related

- [Accessibility in Candela](../accessibility.md)
- [Morning Briefing and For you](https://github.com/techempower-org/candela/blob/main/docs/feature-map/briefing-for-you.md)
- [FAQ: How do I start Candela without touching the phone?](https://github.com/techempower-org/candela/blob/main/docs/faq.md)
- Technical notes for contributors: [headset double press](https://github.com/techempower-org/candela/blob/main/docs/voice-first-headset.md) and the [1.17.3 changelog](https://github.com/techempower-org/candela/blob/main/CHANGELOG.md).
