# Sunos — cast the Suno app to Sonos (Android)

Plays what the **Suno app** plays on your **Sonos** speaker (built for an Arc Gen 1, works with any S2 player). No sign-in, no downloads, no download credits.

## How it works

```
Suno app ──sound──► Android playback capture (only the Suno app) ──► AAC encoder
                                                                        │
Sonos speaker ◄──── http://<phone>:8787/live.aac (live stream, like a radio station)
      ▲
      └── Sunos tells the speaker to play that stream (UPnP, local network)
```

1. Tap **[ Start casting ]**. Android asks once for the record-audio permission and then shows *"Start recording or casting"*. If you get a choice, pick the Suno app or the entire screen.
2. Sunos records **only the Suno app's sound** (Android playback capture with an app filter), encodes it to AAC at 256 kbps, and serves it from a small relay on the phone.
3. The speaker plays the stream. You use the Suno app as usual: pick songs, skip, make playlists.
4. Volume and pause work from Sunos, or from the Sonos app.

Why it works this way: Suno doesn't let other apps stream suno.com songs (its API answers *"This app can't stream suno.com songs. Play the song at its song_url."*), and downloads cost credits. Casting the sound of Suno's own player needs neither.

## Use

* **Start:** open Sunos, check the speaker under *speaker*, then tap **[ Start casting ]**. Sunos opens the Suno app for you. In the Suno app you can also use **Share → Cast to Sonos**.
* **Capture meter:** `capture ▮▮▮▯▯` moves when sound is captured. If it stays empty while the Suno app plays, the Suno app (or your phone) doesn't allow recording.
* **Stop:** tap **[ Stop ]** in Sunos, or *Stop* in the notification.
* Keep the phone on the same Wi-Fi as the speaker. Expect a few seconds of delay.

## Settings

* **Only the Suno app** (on): records just the Suno app. Turn it off to cast any app that allows recording.
* **Mute the phone while casting** (on): Sunos mutes the phone's media volume while casting and restores it afterwards, and the phone's volume buttons change the speaker's volume. The first time sound plays, Sunos checks that the cast still has sound with the phone muted (on some phones the recording follows the phone's volume). If it doesn't, Sunos restores the volume and remembers that this phone keeps playing. *Test again* repeats the check.
* **Stream address style:** `aac://` by default. If the speaker won't play the stream, try `x-rincon-mp3radio://` or plain `http://`.
* **Relay:** port (default 8787) and a log of requests. Lines from the speaker's address mean it's playing.
* **Theme:** follows the system, or pin `phosphor` / `daylight`.

## Build

Push to GitHub: the *Build APK* workflow runs the tests and uploads `app-debug.apk` (Actions → latest run → Artifacts). Or open the folder in Android Studio and press Run, or use `./gradlew assembleDebug`.

## Look

[Segoy design system](https://github.com/tharna/segoy/tree/main/design-system): JetBrains Mono, `[ bracket ]` buttons, glyph rows and one colour per meaning. `SegoyTokens.kt` is vendored unchanged from segoy@a46ec1b. JetBrains Mono is bundled under the SIL Open Font License (`licenses/`).

## Layout

```
app/src/main/java/fi/arcticloon/sunosonos/
  capture/  CaptureService.kt (playback capture + AAC), LiveStream.kt (ADTS/ICY broadcaster), SunoApp.kt
  relay/    Relay.kt (/live.aac), RelayService.kt (foreground service), RelayLog.kt
  sonos/    Sonos.kt (discovery + UPnP control), SonosXml.kt
  ui/       MainViewModel.kt, Screens.kt; ui/segoy/ (Segoy theme and components)
segoy/tokens/SegoyTokens.kt   vendored design tokens (don't edit)
```
