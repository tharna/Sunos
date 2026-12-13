# Sunos — Suno → Sonos (Android)

Browse your Suno songs, albums and playlists on your phone and play them directly on a Sonos speaker (built for an Arc Gen 1). No downloads and no Sonos music-service registration.

## Look

The app follows the [Segoy design system](https://github.com/tharna/segoy/tree/main/design-system): a terminal you can use with one thumb. It uses JetBrains Mono, `[ bracket ]` buttons, glyph rows (`›` `▸` `✓` `✗` `※`), docked text tabs and bottom sheets, with one colour per meaning. The theme follows the system (`phosphor` when dark, `daylight` when light), and you can pin either in settings. `SegoyTokens.kt` is vendored unchanged from segoy@a46ec1b in `app/src/main/java/segoy/tokens/`. JetBrains Mono is bundled under the SIL Open Font License (`licenses/`).

## Features

* **Library:** Songs (newest first, load more), Albums and Playlists, with cover art. Tap to play from that song onward, use the queue button to add a song to the queue, or use Play all / Shuffle.
* **Share to play:** in the Suno app or a browser, tap **Share → Play on Sonos**, or open a `suno.com/song/…` or `suno.com/s/…` link, and it starts on the Arc.
* **Now playing bar:** title, art, play/pause, next/previous and volume, updated from the speaker every 3 s. The Sonos app stays in sync because it's a normal Sonos queue.
* **Speaker picker:** finds your speakers on the Wi-Fi (SSDP plus Sonos zone topology). It skips the sub and surrounds, and commands go to the group coordinator.
* **Two relay modes:**
  * *Built-in* (default): the phone runs the relay as a foreground service with a notification. The phone must stay on the same Wi-Fi while music plays.
  * *External*: point the app at the always-on `suno-sonos` Docker relay (from the Python project). Then the phone is just a remote, and playback continues if you leave home.

## Capture mode (default)

Suno doesn't let other apps stream suno.com songs (its API answers *"This app can't stream suno.com songs. Play the song at its song_url."*), so Sunos sends the sound of Suno's own players to the speaker instead. The sound can come from:

* **The Suno app** (default): tapping a song in Sunos opens it in the Suno app, where you're already signed in, and Sunos sends what the Suno app plays. You can also play anything in the Suno app and tap *Cast*. This only works if the Suno app allows other apps to record its sound; the capture meter shows whether it does.
* **The built-in player**, described below. It needs a suno.com sign-in inside Sunos, and Google sign-in doesn't work in embedded browsers.

The built-in player works like this:

1. Suno's player plays the song page (`suno.com/song/<id>`) in a hidden WebView. Sunos only presses play/pause and moves to the next song when one ends; it never reads or downloads the audio file.
2. Android's playback capture records **only this app's** sound. You approve it once with the record-audio permission and Android's "start recording or casting" prompt.
3. The phone encodes the sound to AAC (256 kbps). The relay serves it at `/live.aac` like an internet radio station, with ICY titles so the speaker shows the current song.
4. The speaker plays that stream. Queue, next/previous and pause go through Suno's player; volume goes to the speaker.

Notes:
* **Private songs** need this app signed in to suno.com as well (*settings → playback → Sign in to suno.com*). Public songs play without it.
* **The phone does the playing:** keep Sunos open on the same Wi-Fi as the speaker (the screen can turn off). Expect a few seconds of delay; seeking isn't available.
* **Stream address style:** if the speaker won't play the stream, try *aac://* or *plain http://* under *settings → playback*.

"Direct" mode (streaming song files) is still there, for songs Suno lets apps stream.

## How it works

```
Phone ──UPnP/SOAP (LAN)──► Arc: queue of http://<relay>/stream/<id>.mp3 + DIDL metadata
Arc ──GET /stream/<id>.mp3──► relay ──Bearer token──► Suno API /v0/audio/{id}/stream
                                 └──fallback──► Suno CDN (public songs)
```

Sonos speakers can't send an auth header, so the relay adds your Suno token. It also forwards Range requests (so seeking works) and streams audio straight through.

## Build

**From GitHub (no Android Studio needed):** push this folder to a GitHub repo. The *Build APK* workflow runs the unit tests and uploads `app-debug.apk` as an artifact (Actions tab → latest run → Artifacts). If you push a tag like `v0.1.0`, it also attaches the APK to a release.

**Locally:** open the folder in Android Studio (Ladybug or newer) and press Run, or use `./gradlew assembleDebug`.

Install the APK on the phone and allow installs from that source.

## Sign in with Suno

Suno has no self-serve API keys, so the app signs in the same way MCP clients like Claude's Suno connector do:

1. It reads the sign-in details that Suno's MCP server (`https://api.suno.com/mcp`) publishes (RFC 9728 / RFC 8414).
2. It registers itself with Suno's sign-in server through dynamic client registration (RFC 7591).
3. It opens your browser to Suno's sign-in page (authorization code + PKCE), asking only for library scopes.
4. Suno redirects to a one-off server inside the app at `http://127.0.0.1:8788/callback`, and the app trades the code for tokens. Tokens refresh automatically.

Library data then comes from Suno's own MCP tools: `library-list`, `albums-list`, `albums-list-clips`, `playlists-list`, `playlists-list-clips` and `audio-retrieve`.

If Suno's sign-in server refuses to register new apps, the app says so. You can still paste a token by hand under *settings → show advanced*.

## First run

1. Settings → **[ Sign in with Suno ]** and finish in the browser. Share-to-play works without signing in.
2. Tap **speaker** at the top and pick the Arc.

## Before trusting it

* **Audio stream:** the relay tries `GET /v0/audio/{id}/stream` with your sign-in token first, then falls back to Suno's public CDN.
* **Token storage:** sign-in tokens are kept in app-private SharedPreferences. Move it to the Android Keystore before giving the app to anyone else.
* **Signing:** CI builds a debug-signed APK. Add your own keystore for a real release.
* **Battery:** the built-in relay holds Wi-Fi and wake locks while it runs. Stop it from the notification, or use the external relay.

## Layout

```
app/src/main/java/fi/arcticloon/sunosonos/
  suno/    SunoAuth.kt + OAuthLogic.kt (sign-in), SunoClient.kt + McpLogic.kt (Suno MCP tools),
           Models.kt (Song, link parsing), ShareLinks.kt (short-link resolving)
  sonos/   Sonos.kt (discovery + SOAP control), SonosXml.kt (DIDL, SOAP, topology parsing)
  relay/   Relay.kt (NanoHTTPD stream proxy), RelayService.kt (foreground service)
  ui/      MainViewModel.kt, Screens.kt; ui/segoy/ (Segoy theme and components)
segoy/tokens/SegoyTokens.kt   vendored design tokens (don't edit)
```
