package fi.arcticloon.sunosonos.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import fi.arcticloon.sunosonos.relay.RelayLog
import fi.arcticloon.sunosonos.ui.segoy.Glyph
import fi.arcticloon.sunosonos.ui.segoy.Hairline
import fi.arcticloon.sunosonos.ui.segoy.Sg
import fi.arcticloon.sunosonos.ui.segoy.SgBadge
import fi.arcticloon.sunosonos.ui.segoy.SgButton
import fi.arcticloon.sunosonos.ui.segoy.SgButtonKind
import fi.arcticloon.sunosonos.ui.segoy.SgEmpty
import fi.arcticloon.sunosonos.ui.segoy.SgField
import fi.arcticloon.sunosonos.ui.segoy.SgLabel
import fi.arcticloon.sunosonos.ui.segoy.SgNotice
import fi.arcticloon.sunosonos.ui.segoy.SgOption
import fi.arcticloon.sunosonos.ui.segoy.SgPage
import fi.arcticloon.sunosonos.ui.segoy.SgSpinner
import fi.arcticloon.sunosonos.ui.segoy.SgStatusLine
import fi.arcticloon.sunosonos.ui.segoy.SgText
import fi.arcticloon.sunosonos.ui.segoy.SgToggle
import fi.arcticloon.sunosonos.ui.segoy.SgTone
import fi.arcticloon.sunosonos.ui.segoy.StatusItem
import kotlinx.coroutines.delay

@Composable
fun MainScreen(vm: MainViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    var showSettings by rememberSaveable { mutableStateOf(false) }

    // Notices clear themselves after a few seconds; tapping clears them at once.
    LaunchedEffect(state.notice) { if (state.notice != null) { delay(5000); vm.dismissNotice() } }

    if (showSettings) {
        SettingsScreen(state, vm, onClose = { showSettings = false })
        return
    }
    val c = Sg.colors

    SgPage {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = Sg.space.space4, end = Sg.space.space1),
                verticalAlignment = Alignment.CenterVertically) {
                SgText("sunos", style = Sg.title, color = c.fgStrong, modifier = Modifier.weight(1f))
                SgButton("settings", { showSettings = true }, kind = SgButtonKind.Ghost)
            }
            SgStatusLine(listOf(
                StatusItem("on", state.room?.name ?: if (state.discovering) "searching…" else "! no speaker",
                    if (state.room == null && !state.discovering) c.warn else c.prompt),
                StatusItem("relay", if (state.relayRunning) "on" else "off", if (state.relayRunning) c.ok else null),
                StatusItem("cast", if (state.casting) "on" else "off", if (state.casting) c.claude else null),
            ))
            Hairline()
            state.notice?.let { NoticeBar(it, vm::dismissNotice) }
            if (state.busy) SgSpinner("Connecting to the speaker…", work = true)

            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Section("cast")
                if (state.casting) CastingPanel(state, vm) else {
                    Paragraph("Plays what the Suno app plays on your Sonos speaker. Start casting, then play " +
                        "songs in the Suno app as usual.")
                    Row(Modifier.padding(start = Sg.space.space4 + 22.dp, top = Sg.space.space2)) {
                        SgButton("Start casting", { vm.startCasting() }, kind = SgButtonKind.Primary,
                            enabled = state.room != null && !state.busy)
                    }
                }

                Section("speaker")
                if (state.discovering) SgSpinner("Searching for speakers…")
                state.rooms.forEachIndexed { i, room ->
                    SgOption(i + 1, room.name, selected = room.uuid == state.room?.uuid,
                        meta = if (room.coordinatorUuid != room.uuid) "grouped" else null) { vm.selectRoom(room) }
                }
                if (!state.discovering && state.rooms.isEmpty()) SgEmpty("no speakers on this wi-fi")
                Row(Modifier.padding(horizontal = Sg.space.space4, vertical = Sg.space.space2)) {
                    SgButton("Search again", { vm.refreshRooms() })
                }

                state.speaker?.let { SpeakerPanel(it, vm) }
                Spacer(Modifier.height(Sg.space.space8))
            }
        }
    }
}

@Composable
private fun CastingPanel(state: UiState, vm: MainViewModel) {
    val c = Sg.colors
    Row(Modifier.padding(horizontal = Sg.space.space4, vertical = Sg.space.space3)) {
        Glyph("▸", c.claude)
        Column {
            SgText("Casting ${if (state.captureOnlySuno && state.sunoAppLabel != null) "the Suno app" else "this phone's music"} " +
                "to ${state.room?.name ?: "the speaker"}", color = c.fgStrong)
            val cells = (state.captureLevel * 10).toInt().coerceIn(0, 10)
            Row(verticalAlignment = Alignment.CenterVertically) {
                SgText("capture ", style = Sg.small, color = c.fgMuted)
                SgText("▮".repeat(cells) + "▯".repeat(10 - cells), style = Sg.small,
                    color = if (cells > 0) c.ok else c.fgMuted, maxLines = 1,
                    modifier = Modifier.semantics { contentDescription = "capture level ${cells * 10}%" })
                SgText(if (cells > 0) "  sound" else "  silent", style = Sg.small, color = c.fgMuted)
            }
            state.muteStatus?.let { SgText(it, style = Sg.small, color = c.fgMuted) }
        }
    }
    Row(Modifier.padding(start = Sg.space.space4 + 22.dp), horizontalArrangement = Arrangement.spacedBy(Sg.space.space2)) {
        SgButton("Open Suno app", { vm.openSunoApp() })
        SgButton("Stop", { vm.stopCasting() }, kind = SgButtonKind.Danger)
    }
}

@Composable
private fun SpeakerPanel(np: fi.arcticloon.sunosonos.sonos.NowPlaying, vm: MainViewModel) {
    val c = Sg.colors
    var volume by remember(np.volume) { mutableIntStateOf(np.volume ?: 20) }
    Section("on the speaker")
    Row(Modifier.padding(horizontal = Sg.space.space4, vertical = Sg.space.space3), verticalAlignment = Alignment.CenterVertically) {
        SgText(np.title ?: "nothing playing", color = c.fgStrong, maxLines = 2, modifier = Modifier.weight(1f))
        if (np.playing) SgBadge("▸ playing", SgTone.Claude) else SgBadge("paused")
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = Sg.space.space2), verticalAlignment = Alignment.CenterVertically) {
        SgButton(if (np.playing) "pause" else "play", { vm.togglePause() })
        Spacer(Modifier.weight(1f))
        SgButton("−", { volume = (volume - 5).coerceAtLeast(0); vm.setVolume(volume) }, kind = SgButtonKind.Ghost)
        val cells = ((volume + 5) / 10).coerceIn(0, 10)
        SgText("█".repeat(cells) + "░".repeat(10 - cells), style = Sg.small, color = c.fg, maxLines = 1,
            modifier = Modifier.semantics { contentDescription = "volume $volume%" })
        SgButton("+", { volume = (volume + 5).coerceAtMost(100); vm.setVolume(volume) }, kind = SgButtonKind.Ghost)
        SgText("$volume%", style = Sg.small, color = c.fgMuted, maxLines = 1)
    }
}

@Composable
fun SettingsScreen(state: UiState, vm: MainViewModel, onClose: () -> Unit) {
    val c = Sg.colors
    var port by remember { mutableStateOf(vm.relayPort.toString()) }
    val portError = port.toIntOrNull()?.takeIf { it in 1024..65535 } == null
    val close: () -> Unit = {
        if (!portError) vm.setRelayPort(port.toInt())
        onClose()
    }
    BackHandler(onBack = close)

    SgPage {
        Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(end = Sg.space.space4), verticalAlignment = Alignment.CenterVertically) {
                SgButton("‹ back", close, kind = SgButtonKind.Ghost)
                SgText("settings", style = Sg.title, color = c.fgStrong)
            }
            Hairline()
            state.notice?.let { NoticeBar(it, vm::dismissNotice) }

            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                Section("capture")
                SgToggle(
                    "Only the Suno app", state.captureOnlySuno, { vm.setCaptureOnlySuno(it) },
                    meta = when {
                        !state.captureOnlySuno -> "records any app that allows it, including other music, videos and games"
                        state.sunoAppLabel != null -> "records only ${state.sunoAppLabel}"
                        else -> "! suno app not found on this phone; casting won't start until it's installed or this is off"
                    },
                )

                SgToggle(
                    "Mute the phone while casting", state.autoMute, { vm.setAutoMute(it) },
                    meta = when {
                        !state.autoMute -> "the phone plays along"
                        state.muteWorks == "yes" -> "works on this phone · volume is restored when you stop · volume buttons control the speaker"
                        state.muteWorks == "no" -> "! this phone silences the cast when muted, so it keeps playing"
                        else -> "checked automatically the first time sound plays"
                    },
                )
                if (state.muteWorks != "unknown") {
                    Row(Modifier.padding(horizontal = Sg.space.space4, vertical = Sg.space.space2)) {
                        SgButton("Test again", { vm.retestMute() })
                    }
                }

                Section("stream address style")
                Paragraph("If the speaker won't play the stream, try another style.")
                listOf(
                    "aac" to "aac:// (default)",
                    "mp3radio" to "x-rincon-mp3radio://",
                    "http" to "plain http://",
                ).forEachIndexed { i, (id, meta) ->
                    SgOption(i + 1, id, selected = state.liveUriStyle == id, meta = meta) { vm.setLiveUriStyle(id) }
                }

                Section("relay")
                Column(Modifier.padding(Sg.space.space4), verticalArrangement = Arrangement.spacedBy(Sg.space.space4)) {
                    SgField("Port", port, { port = it }, number = true,
                        error = if (portError) "Use a number from 1024 to 65535." else null,
                        hint = "applies the next time casting starts")
                    SgLabel("recent requests")
                    val log by RelayLog.lines.collectAsStateWithLifecycle()
                    SgText(
                        log.joinToString("\n").ifBlank { "none yet: start casting, then come back here" },
                        style = Sg.small, color = c.fg,
                        modifier = Modifier.fillMaxWidth().background(c.surface).padding(Sg.space.space3),
                    )
                    SgText("lines from the speaker's address mean it's playing the stream; none means it can't reach this phone",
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
private fun NoticeBar(n: Notice, onDismiss: () -> Unit) {
    val tone = when (n.kind) { NoticeKind.Ok -> SgTone.Ok; NoticeKind.Err -> SgTone.Err; NoticeKind.Info -> SgTone.Neutral }
    SgNotice(n.text, tone, onDismiss = onDismiss)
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
