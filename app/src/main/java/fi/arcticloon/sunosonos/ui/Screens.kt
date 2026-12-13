package fi.arcticloon.sunosonos.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fi.arcticloon.sunosonos.Settings
import fi.arcticloon.sunosonos.suno.Collection
import fi.arcticloon.sunosonos.suno.Song
import fi.arcticloon.sunosonos.ui.segoy.Hairline
import fi.arcticloon.sunosonos.ui.segoy.Sg
import fi.arcticloon.sunosonos.ui.segoy.SgBadge
import fi.arcticloon.sunosonos.ui.segoy.SgButton
import fi.arcticloon.sunosonos.ui.segoy.SgButtonKind
import fi.arcticloon.sunosonos.ui.segoy.SgCover
import fi.arcticloon.sunosonos.ui.segoy.SgEmpty
import fi.arcticloon.sunosonos.ui.segoy.SgField
import fi.arcticloon.sunosonos.ui.segoy.SgLabel
import fi.arcticloon.sunosonos.ui.segoy.SgNotice
import fi.arcticloon.sunosonos.ui.segoy.SgOption
import fi.arcticloon.sunosonos.ui.segoy.SgPage
import fi.arcticloon.sunosonos.ui.segoy.SgRow
import fi.arcticloon.sunosonos.ui.segoy.SgSheet
import fi.arcticloon.sunosonos.ui.segoy.SgSpinner
import fi.arcticloon.sunosonos.ui.segoy.SgStatusLine
import fi.arcticloon.sunosonos.ui.segoy.SgTabs
import fi.arcticloon.sunosonos.ui.segoy.SgText
import fi.arcticloon.sunosonos.ui.segoy.SgToggle
import fi.arcticloon.sunosonos.ui.segoy.SgTone
import fi.arcticloon.sunosonos.ui.segoy.StatusItem
import kotlinx.coroutines.delay

private sealed interface SheetState {
    data object Speakers : SheetState
    data class SongActions(val songs: List<Song>, val index: Int) : SheetState
    data class CollectionActions(val item: Collection, val isAlbum: Boolean) : SheetState
}

@Composable
fun MainScreen(vm: MainViewModel, settings: Settings) {
    val state by vm.state.collectAsStateWithLifecycle()
    var showSettings by rememberSaveable { mutableStateOf(!settings.signedIn) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var sheet by remember { mutableStateOf<SheetState?>(null) }

    // Notices clear themselves after a few seconds; tapping clears them at once.
    LaunchedEffect(state.notice) { if (state.notice != null) { delay(4000); vm.dismissNotice() } }

    if (showSettings) {
        SettingsScreen(settings, state, vm, onClose = { showSettings = false; vm.settingsChanged() })
        return
    }

    SgPage {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Header(state, onSpeakers = { sheet = SheetState.Speakers }, onSettings = { showSettings = true })
            state.notice?.let { NoticeBar(it, vm::dismissNotice) }
            if (state.busy) SgSpinner("Starting playback…", work = true)

            Box(Modifier.weight(1f)) {
                when (tab) {
                    0 -> SongList(state, vm, onActions = { list, i -> sheet = SheetState.SongActions(list, i) })
                    1 -> CollectionList(state, state.albums, "no albums yet", vm::loadAlbums, vm::signIn) {
                        sheet = SheetState.CollectionActions(it, isAlbum = true)
                    }
                    else -> if (state.signedIn && !state.playlistsGranted) {
                        PlaylistsOff(state, vm)
                    } else CollectionList(state, state.playlists, "no playlists yet", vm::loadPlaylists, vm::signIn) {
                        sheet = SheetState.CollectionActions(it, isAlbum = false)
                    }
                }
            }
            NowPlayingPanel(state, vm)
            SgTabs(listOf("songs", "albums", "playlists"), tab) { i ->
                tab = i
                if (state.signedIn && i == 1 && state.albums.isEmpty()) vm.loadAlbums()
                if (state.signedIn && i == 2 && state.playlists.isEmpty()) vm.loadPlaylists()
            }
        }

        when (val s = sheet) {
            null -> Unit
            SheetState.Speakers -> SgSheet("Play on", onClose = { sheet = null }) {
                if (state.discovering) SgSpinner("Searching for speakers…")
                state.rooms.forEachIndexed { i, room ->
                    SgOption(i + 1, room.name, selected = room.uuid == state.room?.uuid,
                        meta = if (room.coordinatorUuid != room.uuid) "grouped" else null) {
                        vm.selectRoom(room); sheet = null
                    }
                }
                if (!state.discovering && state.rooms.isEmpty()) SgEmpty("no speakers on this wi-fi")
                Row(Modifier.padding(horizontal = Sg.space.space4, vertical = Sg.space.space2)) {
                    SgButton("Search again", { vm.refreshRooms() })
                }
            }
            is SheetState.SongActions -> {
                val song = s.songs[s.index]
                SgSheet(song.title, onClose = { sheet = null }) {
                    SgOption(1, "Play from here", meta = "the rest of the list follows") {
                        vm.playList(s.songs, start = s.index); sheet = null
                    }
                    SgOption(2, "Play only this song") { vm.playList(listOf(song)); sheet = null }
                    SgOption(3, "Add to queue") { vm.addToQueue(song); sheet = null }
                }
            }
            is SheetState.CollectionActions -> SgSheet(s.item.name, onClose = { sheet = null }) {
                SgOption(1, "Play") {
                    if (s.isAlbum) vm.playAlbum(s.item) else vm.playPlaylist(s.item); sheet = null
                }
                SgOption(2, "Shuffle") {
                    if (s.isAlbum) vm.playAlbum(s.item, shuffle = true) else vm.playPlaylist(s.item, shuffle = true)
                    sheet = null
                }
            }
        }
    }
}

@Composable
private fun Header(state: UiState, onSpeakers: () -> Unit, onSettings: () -> Unit) {
    val c = Sg.colors
    Row(
        Modifier.fillMaxWidth().padding(start = Sg.space.space4, end = Sg.space.space1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SgText("sunos", style = Sg.title, color = c.fgStrong, modifier = Modifier.weight(1f))
        SgButton("speaker", onSpeakers, kind = SgButtonKind.Ghost)
        SgButton("settings", onSettings, kind = SgButtonKind.Ghost)
    }
    SgStatusLine(listOf(
        StatusItem("on", state.room?.name ?: if (state.discovering) "searching…" else "! no speaker",
            if (state.room == null && !state.discovering) c.warn else c.prompt),
        StatusItem("relay", if (state.relayRunning) "on" else "off", if (state.relayRunning) c.ok else null),
        StatusItem("suno", if (state.signedIn) "✓" else "! out", if (state.signedIn) c.ok else c.warn),
    ))
    Hairline()
}

@Composable
private fun PlaylistsOff(state: UiState, vm: MainViewModel) {
    val c = Sg.colors
    Column(Modifier.fillMaxWidth().padding(vertical = Sg.space.space3)) {
        Row(Modifier.padding(horizontal = Sg.space.space4)) {
            if (state.playlistsDeclined) {
                fi.arcticloon.sunosonos.ui.segoy.Glyph("!", c.warn)
                SgText("Suno didn't grant playlist access. On Suno's sign-in page, leave the " +
                    "library permission ticked and approve.", color = c.fgStrong)
            } else {
                fi.arcticloon.sunosonos.ui.segoy.Glyph("※", c.fgMuted)
                SgText("playlists are off", color = c.fgMuted)
            }
        }
        Spacer(Modifier.height(Sg.space.space2))
        Row(Modifier.padding(start = Sg.space.space4 + 22.dp, end = Sg.space.space4)) {
            SgText("Suno only lists playlists for apps that may also change your library " +
                "(${Settings.PLAYLIST_SCOPE}). Sunos only reads: it never creates, edits or deletes anything. " +
                "Turning playlists on signs in again with that one extra permission. " +
                "You can turn it off any time in settings → playlists.",
                style = Sg.small, color = c.fgMuted)
        }
        Spacer(Modifier.height(Sg.space.space3))
        if (state.signingIn) SgSpinner("Waiting for Suno sign-in…", meta = "finish it in the browser")
        else Row(Modifier.padding(start = Sg.space.space4 + 22.dp)) {
            SgButton("Turn on playlists", { vm.setPlaylists(true) })
        }
    }
}

@Composable
private fun NoticeBar(n: Notice, onDismiss: () -> Unit) {
    val tone = when (n.kind) { NoticeKind.Ok -> SgTone.Ok; NoticeKind.Err -> SgTone.Err; NoticeKind.Info -> SgTone.Neutral }
    SgNotice(n.text, tone, onDismiss = onDismiss)
}

@Composable
private fun SongList(state: UiState, vm: MainViewModel, onActions: (List<Song>, Int) -> Unit) {
    if (!state.signedIn) {
        SgEmpty("not signed in to suno. share a song from the suno app to play it, or sign in to browse.",
            "Sign in") { vm.signIn() }
        return
    }
    if (state.songs.isEmpty()) {
        if (state.loading) SgSpinner("Loading your songs…", work = true)
        else SgEmpty("no songs yet", "Retry") { vm.loadSongs() }
        return
    }
    val playingTitle = state.nowPlaying?.title
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Row(
                Modifier.padding(horizontal = Sg.space.space4, vertical = Sg.space.space3),
                horizontalArrangement = Arrangement.spacedBy(Sg.space.space2),
            ) {
                SgButton("Play all", { vm.playList(state.songs) }, kind = SgButtonKind.Primary)
                SgButton("Shuffle", { vm.playList(state.songs, shuffle = true) })
                if (state.playbackMode == "capture" && state.captureSource == "app" && !state.captureRunning) {
                    SgButton("Cast", { vm.startCasting() }, kind = SgButtonKind.Ghost)
                }
            }
            Hairline()
        }
        itemsIndexed(state.songs, key = { _, s -> s.id }) { index, song ->
            val playing = playingTitle != null && playingTitle == song.title
            SgRow(
                title = song.title,
                glyph = if (playing) "▸" else "›",
                glyphColor = if (playing) Sg.colors.claude else Sg.colors.fgMuted,
                meta = listOfNotNull(song.artist, song.durationSec?.let(::mmss), if (playing) "playing" else null)
                    .joinToString(" · "),
                leading = { SgCover(song.coverUrl, 40.dp) },
                state = if (playing) "playing" else null,
                onLongClick = { onActions(state.songs, index) },
                onClick = { vm.playList(state.songs, start = index) },
            )
        }
        item {
            when {
                state.loading -> SgSpinner("Loading more…", work = true)
                state.songsCursor != null -> Row(Modifier.padding(Sg.space.space4)) {
                    SgButton("Load more", { vm.loadSongs(more = true) })
                }
            }
            SgText("tap a song to play from there · long-press for more", style = Sg.small,
                color = Sg.colors.fgMuted, modifier = Modifier.padding(Sg.space.space4))
        }
    }
}

@Composable
private fun CollectionList(
    state: UiState,
    list: List<Collection>,
    emptyText: String,
    onRefresh: () -> Unit,
    onSignIn: () -> Unit,
    onOpen: (Collection) -> Unit,
) {
    if (!state.signedIn) {
        SgEmpty("sign in to suno to see these", "Sign in", onSignIn)
        return
    }
    if (list.isEmpty()) {
        SgEmpty(emptyText, "Retry", onRefresh)
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(list, key = { it.id }) { c ->
            SgRow(title = c.name, meta = c.count?.let { "$it song${if (it == 1) "" else "s"}" },
                leading = { SgCover(c.coverUrl, 48.dp) }, onClick = { onOpen(c) })
        }
    }
}

@Composable
private fun NowPlayingPanel(state: UiState, vm: MainViewModel) {
    val np = state.nowPlaying ?: return
    val c = Sg.colors
    var volume by remember(np.volume) { mutableIntStateOf(np.volume ?: 20) }
    Column(Modifier.fillMaxWidth().background(c.surface)) {
        Hairline()
        Row(
            Modifier.fillMaxWidth().padding(start = Sg.space.space4, end = Sg.space.space4, top = Sg.space.space3),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SgCover(np.artUrl, 44.dp)
            Column(Modifier.weight(1f).padding(horizontal = Sg.space.space3)) {
                SgText(np.title ?: "nothing playing", color = c.fgStrong, maxLines = 2)
                np.artist?.let { SgText(it, style = Sg.small, color = c.fgMuted, maxLines = 1) }
            }
            if (np.playing) SgBadge("▸ playing", SgTone.Claude) else SgBadge("paused")
        }
        if (state.captureRunning) {
            Row(
                Modifier.fillMaxWidth().padding(start = Sg.space.space4, end = Sg.space.space1, top = Sg.space.space2),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val cells = (state.captureLevel * 10).toInt().coerceIn(0, 10)
                SgText("capture ", style = Sg.small, color = c.fgMuted)
                SgText("▮".repeat(cells) + "▯".repeat(10 - cells), style = Sg.small,
                    color = if (cells > 0) c.ok else c.fgMuted, maxLines = 1,
                    modifier = Modifier.semantics { contentDescription = "capture level ${cells * 10}%" })
                SgText("  " + (state.captureStatus ?: if (cells > 0) "sound" else "silent"), style = Sg.small,
                    color = c.fgMuted, maxLines = 1, modifier = Modifier.weight(1f))
                SgButton("stop", { vm.stopCapture() }, kind = SgButtonKind.Ghost)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Sg.space.space2),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SgButton("‹ prev", { vm.previous() }, kind = SgButtonKind.Ghost)
            SgButton(if (np.playing) "pause" else "play", { vm.togglePlay() })
            SgButton("next ›", { vm.next() }, kind = SgButtonKind.Ghost)
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Sg.space.space2),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SgText("vol", style = Sg.small, color = c.fgMuted, modifier = Modifier.padding(start = Sg.space.space2))
            SgButton("−", { volume = (volume - 5).coerceAtLeast(0); vm.setVolume(volume) }, kind = SgButtonKind.Ghost)
            val cells = ((volume + 5) / 10).coerceIn(0, 10)
            SgText(
                "█".repeat(cells) + "░".repeat(10 - cells),
                style = Sg.small, color = c.fg, maxLines = 1,
                modifier = Modifier.semantics { contentDescription = "volume $volume%" },
            )
            SgButton("+", { volume = (volume + 5).coerceAtMost(100); vm.setVolume(volume) }, kind = SgButtonKind.Ghost)
            SgText("$volume%", style = Sg.small, color = c.fgMuted, maxLines = 1)
        }
    }
}

@Composable
fun SettingsScreen(settings: Settings, state: UiState, vm: MainViewModel, onClose: () -> Unit) {
    val c = Sg.colors
    var builtIn by remember { mutableStateOf(settings.builtInRelay) }
    var external by remember { mutableStateOf(settings.externalRelayUrl) }
    var port by remember { mutableStateOf(settings.relayPort.toString()) }
    var mcpUrl by remember { mutableStateOf(settings.mcpUrl) }
    var manualToken by remember { mutableStateOf("") }
    var advanced by rememberSaveable { mutableStateOf(false) }
    val portError = port.toIntOrNull()?.takeIf { it in 1024..65535 } == null

    val saveAndClose: () -> Unit = {
        settings.builtInRelay = builtIn
        settings.externalRelayUrl = external
        if (!portError) settings.relayPort = port.toInt()
        settings.mcpUrl = mcpUrl
        onClose()
    }
    BackHandler(onBack = saveAndClose)

    SgPage {
        Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(end = Sg.space.space4), verticalAlignment = Alignment.CenterVertically) {
                SgButton("‹ back", saveAndClose, kind = SgButtonKind.Ghost)
                SgText("settings", style = Sg.title, color = c.fgStrong)
            }
            Hairline()
            state.notice?.let { NoticeBar(it, vm::dismissNotice) }

            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Section("suno")
                if (state.signedIn) {
                    SgRow("Signed in to Suno", glyph = "✓", glyphColor = c.ok,
                        meta = "library browsing on", state = "signed in", onClick = {})
                    Row(Modifier.padding(Sg.space.space4)) {
                        SgButton("Sign out", { vm.signOut() }, kind = SgButtonKind.Danger)
                    }
                } else {
                    Paragraph("Sign in with your Suno account to browse your songs, albums and playlists. " +
                        "Sharing a song from the Suno app works without signing in.")
                    if (state.signingIn) SgSpinner("Waiting for Suno sign-in…", meta = "finish it in the browser")
                    else Row(Modifier.padding(horizontal = Sg.space.space4, vertical = Sg.space.space2)) {
                        SgButton("Sign in with Suno", { vm.signIn() }, kind = SgButtonKind.Primary)
                    }
                }
                SgToggle("Show advanced Suno settings", advanced, { advanced = it })
                if (advanced) {
                    Column(Modifier.padding(Sg.space.space4), verticalArrangement = Arrangement.spacedBy(Sg.space.space4)) {
                        SgField("Suno MCP server", mcpUrl, { mcpUrl = it }, hint = "sign-in is discovered from this address")
                        SgField("Access token", manualToken, { manualToken = it }, password = true,
                            hint = "only if you have a token from elsewhere; it can't be refreshed")
                        SgButton("Use this token", { vm.useManualToken(manualToken); manualToken = "" },
                            enabled = manualToken.isNotBlank())
                        SgLabel("sign-in diagnostics")
                        val diag = settings.authDiagnostics.ifBlank { "no sign-in yet" }
                        val lastError = settings.lastAuthError
                        SgText(diag + if (lastError.isNotBlank()) "\nlast error  $lastError" else "",
                            style = Sg.code, color = c.fg,
                            modifier = Modifier.fillMaxWidth().background(c.surface).padding(Sg.space.space3))
                    }
                }

                if (state.signedIn) {
                    Section("playlists")
                    SgToggle(
                        "Playlists", state.playlistsGranted, { vm.setPlaylists(it) },
                        meta = when {
                            state.signingIn -> "waiting for suno sign-in…"
                            state.playlistsGranted -> "suno granted library:write; turning off signs in again without it"
                            state.playlistsDeclined -> "suno didn't grant it last time; turn on to try again"
                            else -> "needs suno's library:write permission; turning on signs in again"
                        },
                    )
                }

                Section("playback")
                listOf(
                    "capture" to "plays in suno's own player on this phone and sends the sound to the speaker",
                    "direct" to "streams song files to the speaker; suno currently refuses this for suno.com songs",
                ).forEachIndexed { i, (id, meta) ->
                    SgOption(i + 1, id, selected = state.playbackMode == id, meta = meta) { vm.setPlaybackMode(id) }
                }
                if (state.playbackMode == "capture") {
                    SgLabel("sound comes from", Modifier.padding(horizontal = Sg.space.space4, vertical = Sg.space.space2))
                    listOf(
                        "app" to "the suno app: songs open there, sunos sends their sound to the speaker",
                        "sunos" to "built-in player: needs a suno.com sign-in inside sunos (google sign-in won't work there)",
                    ).forEachIndexed { i, (id, meta) ->
                        SgOption(i + 1, id, selected = state.captureSource == id, meta = meta) { vm.setCaptureSource(id) }
                    }
                    if (state.captureSource == "app") {
                        SgToggle(
                            "Only the Suno app", state.captureOnlySuno, { vm.setCaptureOnlySuno(it) },
                            meta = when {
                                !state.captureOnlySuno -> "records any app that allows it, including other music, videos and games"
                                state.sunoAppLabel != null -> "records only ${state.sunoAppLabel}"
                                else -> "! suno app not found on this phone; recording any app instead"
                            },
                        )
                        Paragraph("Tap a song in Sunos and it opens in the Suno app; or just play anything in the " +
                            "Suno app and tap Start casting. If the capture meter stays empty, the Suno app doesn't " +
                            "allow recording; then try the built-in player.")
                        Row(Modifier.padding(horizontal = Sg.space.space4, vertical = Sg.space.space2)) {
                            SgButton("Start casting", { vm.startCasting() })
                        }
                    } else {
                        Paragraph("Private songs play only when this player is signed in to suno.com " +
                            "(separate from Sign in with Suno above). Keep Sunos open while playing; the screen can turn off.")
                        Row(Modifier.padding(horizontal = Sg.space.space4, vertical = Sg.space.space2)) {
                            SgButton("Sign in to suno.com", { vm.openSunoWeb() })
                        }
                    }
                    SgLabel("stream address style", Modifier.padding(horizontal = Sg.space.space4, vertical = Sg.space.space2))
                    listOf(
                        "mp3radio" to "x-rincon-mp3radio:// (default)",
                        "aac" to "aac:// (try if the speaker won't play)",
                        "http" to "plain http://",
                    ).forEachIndexed { i, (id, meta) ->
                        SgOption(i + 1, id, selected = state.liveUriStyle == id, meta = meta) { vm.setLiveUriStyle(id) }
                    }
                }

                Section("relay")
                SgToggle(
                    "Built-in relay", builtIn, { builtIn = it },
                    meta = if (builtIn) "this phone streams to the speaker; keep it on the same wi-fi while playing"
                    else "use an always-on relay, such as the suno-sonos docker container",
                )
                Column(Modifier.padding(Sg.space.space4), verticalArrangement = Arrangement.spacedBy(Sg.space.space4)) {
                    if (builtIn) {
                        SgField("Port", port, { port = it }, number = true,
                            error = if (portError) "Use a number from 1024 to 65535." else null)
                        if (state.relayRunning) SgButton("Stop relay", { vm.stopRelay() }, kind = SgButtonKind.Danger)
                    } else {
                        SgField("Relay address", external, { external = it }, hint = "for example http://192.168.1.20:8787")
                    }
                    SgButton("Test relay", { vm.testRelay() })
                    SgLabel("recent requests")
                    val log by fi.arcticloon.sunosonos.relay.RelayLog.lines.collectAsStateWithLifecycle()
                    SgText(
                        log.joinToString("\n").ifBlank { "none yet — play a song, then come back here" },
                        style = Sg.small, color = c.fg,
                        modifier = Modifier.fillMaxWidth().background(c.surface).padding(Sg.space.space3),
                    )
                    SgText("lines from the speaker's address are the Arc fetching songs; none means it can't reach this phone",
                        style = Sg.small, color = c.fgMuted)
                }

                Section("theme")
                listOf("system" to "follows the phone", "phosphor" to "green on black", "daylight" to "light")
                    .forEachIndexed { i, (id, meta) ->
                        SgOption(i + 1, id, selected = state.theme == id, meta = meta) { vm.setTheme(id) }
                    }
                Spacer(Modifier.height(Sg.space.space8))
            }
        }
    }
}

@Composable
private fun Section(name: String) {
    Spacer(Modifier.height(Sg.space.space6))
    SgLabel(name, Modifier.padding(horizontal = Sg.space.space4, vertical = Sg.space.space2))
    Hairline()
}

@Composable
private fun Paragraph(text: String) {
    Row(Modifier.padding(horizontal = Sg.space.space4, vertical = Sg.space.space3)) {
        Spacer(Modifier.width(22.dp))
        SgText(text, color = Sg.colors.fg)
    }
}

private fun mmss(sec: Double) = "%d:%02d".format(sec.toInt() / 60, sec.toInt() % 60)
