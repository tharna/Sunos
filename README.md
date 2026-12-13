# Sunos — Suno → Sonos (Android)

Browse your Suno songs, albums and playlists on your phone and play them directly on a Sonos speaker (built for an Arc Gen 1). No downloads and no Sonos music-service registration.

## Features

* **Library:** Songs (newest first, load more), Albums and Playlists, with cover art. Tap to play from that song onward, use the queue button to add a song to the queue, or use Play all / Shuffle.
* **Share to play:** in the Suno app or a browser, tap **Share → Play on Sonos** (or open a `suno.com/song/…` link) and it starts on the Arc.
* **Now playing bar:** title, art, play/pause, next/previous and volume, updated from the speaker every 3 s. The Sonos app stays in sync because it's a normal Sonos queue.
* **Speaker picker:** finds your speakers on the Wi-Fi (SSDP plus Sonos zone topology). It skips the sub and surrounds, and commands go to the group coordinator.
* **Two relay modes:**
  * *Built-in* (default): the phone runs the relay as a foreground service with a notification. The phone must stay on the same Wi-Fi while music plays.
  * *External*: point the app at the always-on `suno-sonos` Docker relay (from the Python project). Then the phone is just a remote, and playback continues if you leave home.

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

## First run

1. Settings → paste your **Suno token** (a user token with `library:read`). Without it, share-to-play still works for songs on the public CDN.
2. Check the **Suno API base URL** against Suno's API docs.
3. Pick the Arc from the speaker chip at the top.

## Before trusting it

* **Endpoints:** only `GET /v0/audio/{id}/stream` is confirmed. The library, album and playlist paths in `suno/SunoClient.kt → Endpoints` are guesses that follow the same pattern, so fix them there.
* **Token storage:** the token is kept in app-private SharedPreferences. Move it to the Android Keystore before giving the app to anyone else.
* **Signing:** CI builds a debug-signed APK. Add your own keystore for a real release.
* **Battery:** the built-in relay holds Wi-Fi and wake locks while it runs. Stop it from the notification, or use the external relay.

## Layout

```
app/src/main/java/fi/arcticloon/sunosonos/
  suno/    SunoClient.kt (API), Models.kt (Song, parseSongId)
  sonos/   Sonos.kt (discovery + SOAP control), SonosXml.kt (DIDL, SOAP, topology parsing)
  relay/   Relay.kt (NanoHTTPD stream proxy), RelayService.kt (foreground service)
  ui/      MainViewModel.kt, Screens.kt (Compose)
```
