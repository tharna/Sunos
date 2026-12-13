package fi.arcticloon.sunosonos.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import fi.arcticloon.sunosonos.App
import fi.arcticloon.sunosonos.relay.Relay
import fi.arcticloon.sunosonos.relay.RelayService
import fi.arcticloon.sunosonos.sonos.NowPlaying
import fi.arcticloon.sunosonos.sonos.Room
import fi.arcticloon.sunosonos.sonos.Sonos
import fi.arcticloon.sunosonos.suno.Collection
import fi.arcticloon.sunosonos.suno.Song
import fi.arcticloon.sunosonos.suno.SunoClient
import fi.arcticloon.sunosonos.suno.resolveSongId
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
    val message: String? = null,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = (app as App).settings
    private val suno = SunoClient(settings)
    private val sonos = Sonos(app)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    val hasToken get() = suno.hasToken

    init {
        refreshRooms()
        if (suno.hasToken) loadSongs()
        pollNowPlaying()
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
            if (rooms.isEmpty()) toast("No Sonos speakers found. Is the phone on the same Wi-Fi?")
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
    fun loadPlaylists() = launchSafe { _state.update { it.copy(playlists = suno.playlists()) } }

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
        playNow(suno.playlistSongs(pl).let { if (shuffle) it.shuffled() else it })
    }

    fun addToQueue(song: Song) = launchSafe {
        val (room, base) = prepare()
        sonos.playSongs(room, listOf(song), { "$base/stream/${it.id}.mp3" }, append = true)
        toast("Added “${song.title}”")
    }

    /** Text shared from the Suno app / a suno.com link. */
    fun playShared(text: String) = launchSafe {
        val id = resolveSongId(text) ?: return@launchSafe toast("Couldn't find a Suno song in: ${text.take(80)}")
        val song = if (suno.hasToken) runCatching { suno.song(id) }.getOrElse { Song.bare(id) } else Song.bare(id)
        if (_state.value.room == null) {
            // Discovery may still be running right after launch.
            repeat(20) { if (_state.value.room == null) delay(250) }
        }
        playNow(listOf(song))
    }

    private suspend fun playNow(songs: List<Song>) {
        if (songs.isEmpty()) return toast("Nothing to play")
        _state.update { it.copy(busy = true) }
        try {
            val (room, base) = prepare()
            sonos.playSongs(room, songs, { "$base/stream/${it.id}.mp3" })
            toast("Playing ${songs.size} song${if (songs.size == 1) "" else "s"} on ${room.name}")
            refreshNowPlaying()
        } finally {
            _state.update { it.copy(busy = false) }
        }
    }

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
        val room = _state.value.room ?: return@launchSafe
        if (_state.value.nowPlaying?.playing == true) sonos.pause(room) else sonos.play(room)
        refreshNowPlaying()
    }

    fun next() = launchSafe { _state.value.room?.let { sonos.next(it); refreshNowPlaying() } }
    fun previous() = launchSafe { _state.value.room?.let { sonos.previous(it); refreshNowPlaying() } }
    fun setVolume(v: Int) = launchSafe { _state.value.room?.let { sonos.setVolume(it, v) } }

    fun stopRelay() = RelayService.stop(getApplication())

    private fun pollNowPlaying() = viewModelScope.launch {
        while (isActive) {
            runCatching { refreshNowPlaying() }
            delay(3000)
        }
    }

    private suspend fun refreshNowPlaying() {
        val room = _state.value.room ?: return
        val np = sonos.nowPlaying(room)
        _state.update { it.copy(nowPlaying = np) }
    }

    // --- settings / messages -----------------------------------------------
    fun settingsChanged() {
        if (suno.hasToken && _state.value.songs.isEmpty()) loadSongs()
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }
    private fun toast(msg: String) = _state.update { it.copy(message = msg) }

    private fun launchSafe(block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            toast(e.message ?: e.javaClass.simpleName)
        }
    }
}
