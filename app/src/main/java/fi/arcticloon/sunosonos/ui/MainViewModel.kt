package fi.arcticloon.sunosonos.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import fi.arcticloon.sunosonos.App
import fi.arcticloon.sunosonos.relay.Relay
import fi.arcticloon.sunosonos.sonos.SonosXml
import fi.arcticloon.sunosonos.capture.CaptureService
import fi.arcticloon.sunosonos.capture.CapturePlayer
import fi.arcticloon.sunosonos.capture.LiveStream
import fi.arcticloon.sunosonos.relay.RelayService
import fi.arcticloon.sunosonos.sonos.NowPlaying
import fi.arcticloon.sunosonos.sonos.Room
import fi.arcticloon.sunosonos.sonos.Sonos
import fi.arcticloon.sunosonos.suno.Collection
import fi.arcticloon.sunosonos.suno.Song
import fi.arcticloon.sunosonos.suno.SunoClient
import fi.arcticloon.sunosonos.suno.resolveSongId
import fi.arcticloon.sunosonos.suno.parseSongId as parseSongIdOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request

data class UiState(
    val rooms: List<Room> = emptyList(),
    val room: Room? = null,
    val discovering: Boolean = false,
    val songs: List<Song> = emptyList(),
    val songsCursor: String? = null,
    val albums: List<Collection> = emptyList(),
    val playlists: List<Collection> = emptyList(),
    val loading: Boolean = false,
    val busy: Boolean = false,
    val nowPlaying: NowPlaying? = null,
    val notice: Notice? = null,
    val signedIn: Boolean = false,
    val signingIn: Boolean = false,
    val theme: String = "system",
    val relayRunning: Boolean = false,
    /** Playlists are opt-in: Suno lists them only for tokens with library:write. */
    val playlistsWanted: Boolean = false,
    val playlistsGranted: Boolean = false,
    /** The user asked for playlists but Suno's sign-in didn't grant it. */
    val playlistsDeclined: Boolean = false,
    // --- capture mode
    val playbackMode: String = "capture",
    val liveUriStyle: String = "mp3radio",
    val captureSource: String = "app",
    val captureOnlySuno: Boolean = true,
    /** The Suno app found on this phone, e.g. "Suno (com.suno.android)"; null if none. */
    val sunoAppLabel: String? = null,
    val captureRunning: Boolean = false,
    val captureLevel: Float = 0f,
    val captureStatus: String? = null,
    /** suno.com is open full-screen in the player's WebView (to sign in). */
    val webOpen: Boolean = false,
)

sealed interface UiEvent {
    /** Ask for record-audio permission and the "start recording or casting" consent. */
    data object RequestCapture : UiEvent
    /** Open a suno.com link in the Suno app (or a browser), not in Sunos itself. */
    data class OpenInSunoApp(val url: String) : UiEvent
}

enum class NoticeKind { Ok, Err, Info }
data class Notice(val text: String, val kind: NoticeKind)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = (app as App).settings
    private val auth = (app as App).auth
    private val suno = SunoClient(settings, auth)
    private val sonos = Sonos(app)

    /** Songs this app has queued, so now-playing can show their real title and cover. */
    private val known = java.util.concurrent.ConcurrentHashMap<String, Song>()

    private val _events = kotlinx.coroutines.flow.MutableSharedFlow<UiEvent>(extraBufferCapacity = 4)
    val events: kotlinx.coroutines.flow.SharedFlow<UiEvent> = _events

    /** Songs waiting for the capture consent before they can start. */
    private var pendingCapture: List<Song>? = null

    private val _state = MutableStateFlow(UiState(
        playbackMode = settings.playbackMode, liveUriStyle = settings.liveUriStyle, captureSource = settings.captureSource,
        captureOnlySuno = settings.captureOnlySuno,
        sunoAppLabel = fi.arcticloon.sunosonos.capture.SunoApp.find(app)?.let { "${it.label} (${it.packageName})" },
        signedIn = settings.signedIn, theme = settings.theme,
        playlistsWanted = settings.playlistsWanted, playlistsGranted = settings.playlistsGranted,
    ))

    private fun syncAuthState() = _state.update {
        it.copy(signedIn = settings.signedIn, playlistsWanted = settings.playlistsWanted,
            playlistsGranted = settings.playlistsGranted)
    }
    val state: StateFlow<UiState> = _state

    val hasToken get() = suno.hasToken

    init {
        refreshRooms()
        if (suno.hasToken) loadSongs()
        pollNowPlaying()
        viewModelScope.launch { RelayService.running.collect { r -> _state.update { it.copy(relayRunning = r) } } }
        viewModelScope.launch {
            CaptureService.state.collect { c ->
                _state.update { it.copy(captureRunning = c.running, captureLevel = c.level) }
                c.error?.let { e -> notify("Capture stopped: $e", NoticeKind.Err) }
            }
        }
        viewModelScope.launch {
            CapturePlayer.state.collect { p ->
                if (fromApp) return@collect
                _state.update { it.copy(captureStatus = p.status) }
                if (capturing) p.current?.let { song ->
                    _state.update { st ->
                        st.copy(nowPlaying = NowPlaying(trackUri = null, title = song.title, artist = song.artist,
                            artUrl = song.coverUrl, playing = p.playing, volume = st.nowPlaying?.volume))
                    }
                }
            }
        }
    }

    // --- Suno sign-in --------------------------------------------------------------
    fun signIn() = launchSafe {
        _state.update { it.copy(signingIn = true) }
        try {
            auth.signIn(extraScope = suno.neededScope)
            syncAuthState()
            notify("Signed in to Suno", NoticeKind.Ok)
            loadSongs()
        } finally {
            _state.update { it.copy(signingIn = false) }
        }
    }

    fun signOut() {
        settings.signOut()
        syncAuthState()
        _state.update { it.copy(songs = emptyList(), albums = emptyList(), playlists = emptyList()) }
        notify("Signed out of Suno", NoticeKind.Info)
    }

    /** A token pasted by hand (advanced). */
    fun useManualToken(token: String) {
        settings.accessToken = token
        settings.refreshToken = ""
        settings.tokenExpiresAt = 0
        syncAuthState()
    }

    fun setTheme(theme: String) {
        settings.theme = theme
        _state.update { it.copy(theme = theme) }
    }

    // --- speakers ----------------------------------------------------------
    fun refreshRooms() = launchSafe {
        _state.update { it.copy(discovering = true) }
        try {
            val rooms = sonos.discoverRooms()
            val chosen = rooms.firstOrNull { it.name == settings.speakerRoom }
                ?: rooms.firstOrNull { it.name.contains("arc", ignoreCase = true) }
                ?: rooms.singleOrNull()
            _state.update { it.copy(rooms = rooms, room = chosen) }
            if (rooms.isEmpty()) notify("No Sonos speakers found. Is the phone on the same Wi-Fi?", NoticeKind.Err)
        } finally {
            _state.update { it.copy(discovering = false) }
        }
    }

    fun selectRoom(room: Room) {
        settings.speakerRoom = room.name
        _state.update { it.copy(room = room) }
    }

    // --- library -----------------------------------------------------------
    fun loadSongs(more: Boolean = false) = launchSafe {
        _state.update { it.copy(loading = true) }
        try {
            val page = suno.library(cursor = if (more) _state.value.songsCursor else null)
            _state.update { s ->
                s.copy(songs = if (more) s.songs + page.items else page.items, songsCursor = page.nextCursor)
            }
        } finally {
            _state.update { it.copy(loading = false) }
        }
    }

    fun loadAlbums() = launchSafe { _state.update { it.copy(albums = suno.albums()) } }
    fun loadPlaylists() = launchSafe {
        if (!settings.playlistsGranted) return@launchSafe
        try {
            _state.update { it.copy(playlists = suno.playlists()) }
        } catch (e: fi.arcticloon.sunosonos.suno.MissingScopeException) {
            // The token no longer carries the permission (e.g. revoked on Suno's side).
            settings.grantedScope = settings.grantedScope.split(' ').filter { it != e.scope }.joinToString(" ")
            syncAuthState()
        }
    }

    /**
     * Turn playlists on or off. On: sign in again asking for library:write, and remember it
     * once Suno grants it. Off: sign in again without it, so Suno drops the permission.
     */
    fun setPlaylists(on: Boolean) = launchSafe {
        settings.playlistsWanted = on
        _state.update { it.copy(signingIn = true, playlistsDeclined = false) }
        try {
            auth.signIn(extraScope = suno.neededScope)
            if (on && !settings.playlistsGranted) {
                settings.playlistsWanted = false
                _state.update { it.copy(playlistsDeclined = true, playlists = emptyList()) }
                notify("Suno didn't grant playlist access", NoticeKind.Err)
            } else if (on) {
                notify("Playlists on", NoticeKind.Ok)
                loadPlaylists()
            } else {
                _state.update { it.copy(playlists = emptyList()) }
                notify("Playlists off: Suno's library:write permission dropped", NoticeKind.Info)
            }
        } catch (e: Exception) {
            if (on) settings.playlistsWanted = false
            throw e
        } finally {
            syncAuthState()
            _state.update { it.copy(signingIn = false) }
        }
    }

    // --- playback ----------------------------------------------------------
    /** Play [songs] starting at [start]; the rest of the list follows in the queue. */
    fun playList(songs: List<Song>, start: Int = 0, shuffle: Boolean = false) = launchSafe {
        val ordered = if (shuffle) songs.shuffled() else songs.drop(start)
        playNow(ordered)
    }

    fun playAlbum(album: Collection, shuffle: Boolean = false) = launchSafe {
        playNow(suno.albumSongs(album).let { if (shuffle) it.shuffled() else it })
    }

    fun playPlaylist(pl: Collection, shuffle: Boolean = false) = launchSafe {
        if (settings.playbackMode == "capture" && fromApp) {
            openedInApp = Song(id = pl.id, title = pl.name, artist = "playlist", durationSec = null, coverUrl = pl.coverUrl)
            LiveStream.title = pl.name
            _events.emit(UiEvent.OpenInSunoApp("https://suno.com/playlist/${pl.id}"))
            if (!CaptureService.state.value.running) {
                pendingCapture = emptyList(); _events.emit(UiEvent.RequestCapture)
            } else startOnSpeaker(emptyList())
            return@launchSafe
        }
        playNow(suno.playlistSongs(pl).let { if (shuffle) it.shuffled() else it })
    }

    fun addToQueue(song: Song) = launchSafe {
        if (capturing && fromApp) return@launchSafe notify("Queue songs in the Suno app", NoticeKind.Info)
        if (capturing) {
            CapturePlayer.enqueue(song)
            return@launchSafe notify("Added “${song.title}” to the queue", NoticeKind.Ok)
        }
        val (room, base) = prepare()
        known[song.id] = song
        sonos.playSongs(room, listOf(song), { fi.arcticloon.sunosonos.relay.StreamUrl.of(base, it) }, append = true)
        notify("Added “${song.title}” to the queue", NoticeKind.Ok)
    }

    /** Text shared from the Suno app / a suno.com link. */
    fun playShared(text: String) = launchSafe {
        val id = resolveSongId(text) ?: return@launchSafe notify("Couldn't find a Suno song in: ${text.take(80)}", NoticeKind.Err)
        if (settings.playbackMode == "capture" && fromApp) {
            openedInApp = if (suno.hasToken) runCatching { suno.song(id) }.getOrNull() else null
            if (_state.value.room == null) repeat(20) { if (_state.value.room == null) delay(250) }
            if (CaptureService.state.value.running) startOnSpeaker(emptyList())
            else { pendingCapture = emptyList(); _events.emit(UiEvent.RequestCapture) }
            return@launchSafe
        }
        val song = if (suno.hasToken) runCatching { suno.song(id) }.getOrElse { Song.bare(id) } else Song.bare(id)
        if (_state.value.room == null) {
            // Discovery may still be running right after launch.
            repeat(20) { if (_state.value.room == null) delay(250) }
        }
        playNow(listOf(song))
    }

    private suspend fun playNow(songs: List<Song>) {
        songs.forEach { known[it.id] = it }
        if (songs.isEmpty()) return notify("Nothing to play", NoticeKind.Err)
        if (settings.playbackMode == "capture") return playCaptured(songs)
        _state.update { it.copy(busy = true) }
        try {
            val (room, base) = prepare()
            sonos.playSongs(room, songs, { fi.arcticloon.sunosonos.relay.StreamUrl.of(base, it) })
            notify("Playing ${songs.size} song${if (songs.size == 1) "" else "s"} on ${room.name}", NoticeKind.Ok)
            refreshNowPlaying()
        } finally {
            _state.update { it.copy(busy = false) }
        }
    }

    // --- capture mode ------------------------------------------------------------------
    /** True while capture mode is sending Suno's player to the speaker. */
    private val capturing: Boolean get() = settings.playbackMode == "capture" && CaptureService.state.value.running

    private val fromApp: Boolean get() = settings.captureSource == "app"

    /** In "Suno app" mode: the song we last opened there, for the now-playing panel. */
    private var openedInApp: Song? = null

    private suspend fun playCaptured(songs: List<Song>) {
        if (fromApp) {
            openedInApp = songs.first()
            LiveStream.title = "${songs.first().artist} - ${songs.first().title}"
            _events.emit(UiEvent.OpenInSunoApp("https://suno.com/song/${songs.first().id}"))
        }
        if (!CaptureService.state.value.running) {
            pendingCapture = songs
            _events.emit(UiEvent.RequestCapture)
            return
        }
        startOnSpeaker(songs)
    }

    /** Start sending whatever the Suno app plays, without picking a song here. */
    fun startCasting() = launchSafe {
        if (settings.playbackMode != "capture") setPlaybackMode("capture")
        if (!fromApp) { settings.captureSource = "app"; _state.update { it.copy(captureSource = "app") } }
        if (CaptureService.state.value.running) return@launchSafe startOnSpeaker(emptyList())
        pendingCapture = emptyList()
        _events.emit(UiEvent.RequestCapture)
    }

    fun setCaptureOnlySuno(on: Boolean) {
        if (CaptureService.state.value.running) stopCapture()
        settings.captureOnlySuno = on
        _state.update { it.copy(captureOnlySuno = on) }
    }

    fun setCaptureSource(source: String) {
        if (CaptureService.state.value.running) stopCapture()
        settings.captureSource = source
        _state.update { it.copy(captureSource = source) }
    }

    /** The activity got the consent: start capturing, then play what was waiting. */
    fun onCaptureGranted(resultCode: Int, data: android.content.Intent) = launchSafe {
        val sunoApp = if (fromApp && settings.captureOnlySuno) fi.arcticloon.sunosonos.capture.SunoApp.find(getApplication()) else null
        if (fromApp && settings.captureOnlySuno && sunoApp == null) {
            notify("Couldn't find the Suno app, so recording any app's music. Install the Suno app, or turn off 'only the Suno app'.", NoticeKind.Info)
        }
        CaptureService.start(getApplication(), resultCode, data, anyApp = fromApp, onlyUid = sunoApp?.uid ?: -1)
        repeat(50) {
            if (CaptureService.state.value.running || CaptureService.state.value.error != null) return@repeat
            delay(100)
        }
        if (!CaptureService.state.value.running) error(CaptureService.state.value.error ?: "Capture didn't start")
        pendingCapture?.let { startOnSpeaker(it) }
        pendingCapture = null
    }

    fun onCaptureDenied(what: String) {
        pendingCapture = null
        notify("Capture mode needs $what. Nothing was sent to the speaker.", NoticeKind.Err)
    }

    private suspend fun startOnSpeaker(songs: List<Song>) {
        _state.update { it.copy(busy = true) }
        try {
            val (room, base) = prepare()
            if (!fromApp && songs.isNotEmpty()) CapturePlayer.play(songs)
            val uri = SonosXml.liveUri("$base/live.aac", settings.liveUriStyle)
            val current = runCatching { sonos.currentUri(room) }.getOrNull()
            if (current != uri) sonos.playStream(room, uri, "Sunos") else sonos.play(room)
            if (fromApp) {
                _state.update { st ->
                    st.copy(nowPlaying = NowPlaying(trackUri = null, title = openedInApp?.title ?: "Suno app",
                        artist = openedInApp?.artist ?: "whatever plays in the Suno app", artUrl = openedInApp?.coverUrl,
                        playing = true, volume = st.nowPlaying?.volume))
                }
                notify("Sending the Suno app's sound to ${room.name}. Press play in the Suno app if it hasn't started.", NoticeKind.Ok)
            } else {
                notify("Playing ${songs.size} song${if (songs.size == 1) "" else "s"} through Suno's player on ${room.name}", NoticeKind.Ok)
            }
        } finally {
            _state.update { it.copy(busy = false) }
        }
    }

    fun stopCapture() = launchSafe {
        CapturePlayer.stop()
        CaptureService.stop(getApplication())
        _state.value.room?.let { runCatching { sonos.stopPlayback(it) } }
        _state.update { it.copy(nowPlaying = null) }
        notify("Stopped sending to the speaker", NoticeKind.Info)
    }

    fun setPlaybackMode(mode: String) {
        if (mode != "capture" && CaptureService.state.value.running) stopCapture()
        settings.playbackMode = mode
        _state.update { it.copy(playbackMode = mode) }
    }

    fun setLiveUriStyle(style: String) {
        settings.liveUriStyle = style
        _state.update { it.copy(liveUriStyle = style) }
    }

    fun openSunoWeb() {
        CapturePlayer.openSignIn()
        _state.update { it.copy(webOpen = true) }
    }

    fun closeSunoWeb() = _state.update { it.copy(webOpen = false) }

    /** Pick the room and make sure the relay is up. Returns the room and relay base URL. */
    private suspend fun prepare(): Pair<Room, String> {
        val room = _state.value.room ?: error("Choose a Sonos speaker first")
        val ctx = getApplication<App>()
        val base = Relay.baseUrl(ctx, settings)
            ?: error(if (settings.builtInRelay) "Not on Wi-Fi: the Arc can't reach this phone" else "Set the relay URL in Settings")
        if (settings.builtInRelay) RelayService.start(ctx, room.name)
        waitForRelay(base)
        return room to base
    }

    private suspend fun waitForRelay(base: String) = withContext(Dispatchers.IO) {
        repeat(20) {
            val ok = runCatching {
                App.http.newCall(Request.Builder().url("$base/health").build()).execute().use { it.isSuccessful }
            }.getOrDefault(false)
            if (ok) return@withContext
            delay(200)
        }
        error("Relay not reachable at $base")
    }

    fun togglePlay() = launchSafe {
        if (capturing && fromApp) {
            val room = _state.value.room ?: return@launchSafe
            val playing = _state.value.nowPlaying?.playing == true
            if (playing) sonos.pause(room) else sonos.play(room)
            _state.update { st -> st.copy(nowPlaying = st.nowPlaying?.copy(playing = !playing)) }
            return@launchSafe
        }
        if (capturing) {
            if (CapturePlayer.state.value.playing) CapturePlayer.pause() else CapturePlayer.resume()
            return@launchSafe
        }
        val room = _state.value.room ?: return@launchSafe
        if (_state.value.nowPlaying?.playing == true) sonos.pause(room) else sonos.play(room)
        refreshNowPlaying()
    }

    fun next() = launchSafe {
        if (capturing && fromApp) return@launchSafe notify("Skip songs in the Suno app", NoticeKind.Info)
        if (capturing) CapturePlayer.next() else _state.value.room?.let { sonos.next(it); refreshNowPlaying() }
    }
    fun previous() = launchSafe {
        if (capturing && fromApp) return@launchSafe notify("Go back in the Suno app", NoticeKind.Info)
        if (capturing) CapturePlayer.previous() else _state.value.room?.let { sonos.previous(it); refreshNowPlaying() }
    }
    fun setVolume(v: Int) = launchSafe { _state.value.room?.let { sonos.setVolume(it, v) } }

    fun stopRelay() = RelayService.stop(getApplication())

    /**
     * Fetch the first KB of a song through the relay, the way the speaker would, and report
     * what came back: proves the relay is reachable on the Wi-Fi address and Suno serves audio.
     */
    fun testRelay() = launchSafe {
        val song = _state.value.songs.firstOrNull() ?: known.values.firstOrNull()
            ?: return@launchSafe notify("Load your songs first, then test", NoticeKind.Err)
        val room = _state.value.room
        val ctx = getApplication<App>()
        val base = Relay.baseUrl(ctx, settings) ?: return@launchSafe notify("No Wi-Fi address for the relay", NoticeKind.Err)
        if (settings.builtInRelay) RelayService.start(ctx, room?.name ?: "Sonos")
        waitForRelay(base)
        val url = fi.arcticloon.sunosonos.relay.StreamUrl.of(base, song)
        val result = withContext(Dispatchers.IO) {
            App.http.newCall(Request.Builder().url(url).header("Range", "bytes=0-1023").build()).execute().use { r ->
                val bytes = r.body?.bytes() ?: ByteArray(0)
                val head = String(bytes.take(3).toByteArray(), Charsets.ISO_8859_1)
                Triple(r.code, r.header("Content-Type"), if (head == "ID3") "ID3 tag ok" else "starts '${head.filter { it.isLetterOrDigit() }}'")
            }
        }
        val (code, type, head) = result
        val ok = code == 206 || code == 200
        notify("Relay test via $base: HTTP $code, ${type ?: "no type"}, $head", if (ok) NoticeKind.Ok else NoticeKind.Err)
    }

    private fun pollNowPlaying() = viewModelScope.launch {
        while (isActive) {
            runCatching { refreshNowPlaying() }
            delay(3000)
        }
    }

    private suspend fun refreshNowPlaying() {
        val room = _state.value.room ?: return
        val raw = sonos.nowPlaying(room)
        if (capturing) {
            // Title and cover come from Suno's player; only the volume comes from the speaker.
            _state.update { st -> st.copy(nowPlaying = st.nowPlaying?.copy(volume = raw.volume)) }
            return
        }
        val id = raw.trackUri?.let(::parseSongIdOrNull)
        val song = id?.let { known[it] ?: _state.value.songs.firstOrNull { s -> s.id == it } }
        val np = if (song != null) raw.copy(title = song.title, artist = song.artist, artUrl = song.coverUrl ?: raw.artUrl)
        else raw
        _state.update { it.copy(nowPlaying = np) }
    }

    // --- settings / messages -----------------------------------------------
    fun settingsChanged() {
        syncAuthState()
        if (suno.hasToken && _state.value.songs.isEmpty()) loadSongs()
    }

    fun dismissNotice() = _state.update { it.copy(notice = null) }
    private fun notify(msg: String, kind: NoticeKind) = _state.update { it.copy(notice = Notice(msg, kind)) }

    private fun launchSafe(block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            notify(e.message ?: e.javaClass.simpleName, NoticeKind.Err)
        }
    }
}
