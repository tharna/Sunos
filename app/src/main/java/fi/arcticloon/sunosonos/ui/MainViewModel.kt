package fi.arcticloon.sunosonos.ui

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import fi.arcticloon.sunosonos.App
import fi.arcticloon.sunosonos.capture.CaptureService
import fi.arcticloon.sunosonos.capture.CastTarget
import fi.arcticloon.sunosonos.capture.LiveStream
import fi.arcticloon.sunosonos.capture.SunoApp
import fi.arcticloon.sunosonos.relay.Relay
import fi.arcticloon.sunosonos.relay.RelayService
import fi.arcticloon.sunosonos.sonos.NowPlaying
import fi.arcticloon.sunosonos.sonos.Room
import fi.arcticloon.sunosonos.sonos.Sonos
import fi.arcticloon.sunosonos.sonos.SonosXml
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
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
    val busy: Boolean = false,
    val casting: Boolean = false,
    val captureLevel: Float = 0f,
    val speaker: NowPlaying? = null,
    val relayRunning: Boolean = false,
    val captureOnlySuno: Boolean = true,
    /** The Suno app found on this phone, e.g. "Suno (com.suno.android)"; null if none. */
    val sunoAppLabel: String? = null,
    val liveUriStyle: String = "aac",
    val autoMute: Boolean = true,
    val muteWorks: String = "unknown",
    val muteStatus: String? = null,
    val theme: String = "system",
    val notice: Notice? = null,
)

enum class NoticeKind { Ok, Err, Info }
data class Notice(val text: String, val kind: NoticeKind)

sealed interface UiEvent {
    /** Ask for record-audio permission and Android's "start recording or casting" consent. */
    data object RequestCapture : UiEvent
    data object OpenSunoApp : UiEvent
}

/**
 * Sunos, cast-only: records the Suno app's sound, serves it from the relay on this phone and
 * tells the chosen Sonos speaker to play that stream like a radio station.
 */
class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = (app as App).settings
    private val sonos = Sonos(app)

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<UiEvent> = _events

    private val _state = MutableStateFlow(UiState(
        captureOnlySuno = settings.captureOnlySuno,
        sunoAppLabel = SunoApp.find(app)?.let { "${it.label} (${it.packageName})" },
        liveUriStyle = settings.liveUriStyle,
        autoMute = settings.autoMute,
        muteWorks = settings.muteWorks,
        theme = settings.theme,
    ))
    val state: StateFlow<UiState> = _state

    init {
        refreshRooms()
        pollSpeaker()
        viewModelScope.launch { RelayService.running.collect { r -> _state.update { it.copy(relayRunning = r) } } }
        viewModelScope.launch {
            CaptureService.state.collect { c ->
                _state.update { it.copy(casting = c.running, captureLevel = c.level, muteStatus = c.mute,
                    muteWorks = settings.muteWorks) }
                c.error?.let { e -> notify("Capture stopped: $e", NoticeKind.Err) }
            }
        }
    }

    // --- speakers ----------------------------------------------------------------------
    fun refreshRooms() = launchSafe {
        _state.update { it.copy(discovering = true) }
        try {
            val rooms = sonos.discoverRooms()
            val chosen = rooms.firstOrNull { it.name == settings.speakerRoom }
                ?: rooms.firstOrNull { it.name.contains("arc", ignoreCase = true) }
                ?: rooms.singleOrNull()
            _state.update { it.copy(rooms = rooms, room = chosen) }
            CastTarget.room = chosen
            if (rooms.isEmpty()) notify("No Sonos speakers found. Is the phone on the same Wi-Fi?", NoticeKind.Err)
        } finally {
            _state.update { it.copy(discovering = false) }
        }
    }

    fun selectRoom(room: Room) {
        settings.speakerRoom = room.name
        CastTarget.room = room
        _state.update { it.copy(room = room) }
        if (_state.value.casting) launchSafe { sendToSpeaker() }
    }

    // --- casting -------------------------------------------------------------------------
    /** Start casting: ask for consent if needed, then point the speaker at the live stream. */
    fun startCasting() = launchSafe {
        // Right after launch (e.g. from Share) discovery may still be running.
        for (i in 0 until 30) { if (_state.value.room != null || !_state.value.discovering) break; delay(200) }
        if (_state.value.room == null) error("Choose a speaker first")
        if (CaptureService.state.value.running) sendToSpeaker() else _events.emit(UiEvent.RequestCapture)
    }

    /** The activity got the consent: start capturing, then send to the speaker. */
    fun onCaptureGranted(resultCode: Int, data: Intent) = launchSafe {
        val suno = if (settings.captureOnlySuno) SunoApp.find(getApplication()) else null
        if (settings.captureOnlySuno && suno == null) {
            // Never fall back to recording everything while "only the Suno app" is on.
            error("Suno app not found on this phone, so nothing was recorded. Install the Suno app, " +
                "or turn off 'only the Suno app' in settings to cast any app.")
        }
        CaptureService.start(getApplication(), resultCode, data, anyApp = true, onlyUid = suno?.uid ?: -1)
        for (i in 0 until 50) {
            if (CaptureService.state.value.running || CaptureService.state.value.error != null) break
            delay(100)
        }
        if (!CaptureService.state.value.running) error(CaptureService.state.value.error ?: "Capture didn't start")
        sendToSpeaker()
        _events.emit(UiEvent.OpenSunoApp)
    }

    fun openSunoApp() { _events.tryEmit(UiEvent.OpenSunoApp) }

    fun onCaptureDenied(what: String) = notify("Casting needs $what. Nothing was sent to the speaker.", NoticeKind.Err)

    private suspend fun sendToSpeaker() {
        _state.update { it.copy(busy = true) }
        try {
            val room = _state.value.room ?: error("Choose a speaker first")
            CastTarget.room = room
            val ctx = getApplication<App>()
            val base = Relay.baseUrl(ctx, settings.relayPort) ?: error("Not on Wi-Fi: the speaker can't reach this phone")
            RelayService.start(ctx, room.name)
            waitForRelay(base)
            LiveStream.title = _state.value.sunoAppLabel?.substringBefore(" (") ?: "Sunos"
            val uri = SonosXml.liveUri("$base/live.aac", settings.liveUriStyle)
            val current = runCatching { sonos.currentUri(room) }.getOrNull()
            if (current != uri) sonos.playStream(room, uri, "Sunos") else sonos.play(room)
            notify("Casting to ${room.name}. Play something in the Suno app.", NoticeKind.Ok)
            refreshSpeaker()
        } finally {
            _state.update { it.copy(busy = false) }
        }
    }

    fun stopCasting() = launchSafe {
        CaptureService.stop(getApplication())
        _state.value.room?.let { runCatching { sonos.stopPlayback(it) } }
        RelayService.stop(getApplication())
        notify("Stopped casting", NoticeKind.Info)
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

    // --- speaker controls ----------------------------------------------------------------
    fun togglePause() = launchSafe {
        val room = _state.value.room ?: return@launchSafe
        if (_state.value.speaker?.playing == true) sonos.pause(room) else sonos.play(room)
        refreshSpeaker()
    }

    fun setVolume(v: Int) = launchSafe { _state.value.room?.let { sonos.setVolume(it, v) } }

    private fun pollSpeaker() = viewModelScope.launch {
        while (isActive) {
            runCatching { refreshSpeaker() }
            delay(3000)
        }
    }

    private suspend fun refreshSpeaker() {
        val room = _state.value.room ?: return
        val np = sonos.nowPlaying(room)
        _state.update { it.copy(speaker = np) }
    }

    // --- settings ------------------------------------------------------------------------
    fun setCaptureOnlySuno(on: Boolean) {
        settings.captureOnlySuno = on
        _state.update { it.copy(captureOnlySuno = on) }
        if (CaptureService.state.value.running) notify("Stop and start casting again to apply", NoticeKind.Info)
    }

    fun setAutoMute(on: Boolean) {
        settings.autoMute = on
        _state.update { it.copy(autoMute = on) }
        if (CaptureService.state.value.running) notify("Stop and start casting again to apply", NoticeKind.Info)
    }

    /** Forget the result of the mute check, so it runs again on the next cast. */
    fun retestMute() {
        settings.muteWorks = "unknown"
        _state.update { it.copy(muteWorks = "unknown") }
        notify("The phone will be tested again the next time you cast", NoticeKind.Info)
    }

    fun setLiveUriStyle(style: String) {
        settings.liveUriStyle = style
        _state.update { it.copy(liveUriStyle = style) }
        if (CaptureService.state.value.running) launchSafe { sendToSpeaker() }
    }

    fun setRelayPort(port: Int) { settings.relayPort = port }
    val relayPort: Int get() = settings.relayPort

    fun setTheme(theme: String) {
        settings.theme = theme
        _state.update { it.copy(theme = theme) }
    }

    // --- notices -------------------------------------------------------------------------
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
