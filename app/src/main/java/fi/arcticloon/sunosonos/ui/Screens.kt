package fi.arcticloon.sunosonos.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import fi.arcticloon.sunosonos.Settings
import fi.arcticloon.sunosonos.relay.RelayService
import fi.arcticloon.sunosonos.suno.Collection
import fi.arcticloon.sunosonos.suno.Song

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(vm: MainViewModel, settings: Settings) {
    val state by vm.state.collectAsStateWithLifecycle()
    var showSettings by rememberSaveable { mutableStateOf(!vm.hasToken) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        state.message?.let { snackbar.showSnackbar(it); vm.consumeMessage() }
    }

    if (showSettings) {
        SettingsScreen(settings, vm, onClose = { showSettings = false; vm.settingsChanged() })
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Suno → Sonos") },
                actions = {
                    RoomPicker(state, vm)
                    IconButton(onClick = { showSettings = true }) { Icon(Icons.Default.Settings, "Settings") }
                },
            )
        },
        bottomBar = { NowPlayingBar(state, vm) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (state.busy || state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            TabRow(selectedTabIndex = tab) {
                listOf("Songs", "Albums", "Playlists").forEachIndexed { i, label ->
                    Tab(selected = tab == i, onClick = {
                        tab = i
                        if (i == 1 && state.albums.isEmpty()) vm.loadAlbums()
                        if (i == 2 && state.playlists.isEmpty()) vm.loadPlaylists()
                    }, text = { Text(label) })
                }
            }
            when (tab) {
                0 -> SongList(state, vm)
                1 -> CollectionList(state.albums, onPlay = vm::playAlbum, onRefresh = vm::loadAlbums)
                else -> CollectionList(state.playlists, onPlay = vm::playPlaylist, onRefresh = vm::loadPlaylists)
            }
        }
    }
}

@Composable
private fun RoomPicker(state: UiState, vm: MainViewModel) {
    var open by remember { mutableStateOf(false) }
    Box {
        AssistChip(
            onClick = { open = true },
            label = { Text(state.room?.name ?: if (state.discovering) "Searching…" else "No speaker") },
            leadingIcon = { Icon(Icons.Default.Speaker, null, Modifier.size(18.dp)) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            state.rooms.forEach { room ->
                DropdownMenuItem(text = { Text(room.name) }, onClick = { vm.selectRoom(room); open = false })
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Search again") },
                leadingIcon = { Icon(Icons.Default.Refresh, null) },
                onClick = { vm.refreshRooms(); open = false },
            )
        }
    }
}

@Composable
private fun SongList(state: UiState, vm: MainViewModel) {
    if (state.songs.isEmpty()) {
        EmptyHint(if (state.loading) "Loading your songs…" else "No songs yet. Check your token in Settings, or share a song link from the Suno app.") {
            vm.loadSongs()
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.playList(state.songs) }) {
                    Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(4.dp)); Text("Play all")
                }
                OutlinedButton(onClick = { vm.playList(state.songs, shuffle = true) }) {
                    Icon(Icons.Default.Shuffle, null); Spacer(Modifier.width(4.dp)); Text("Shuffle")
                }
            }
        }
        itemsIndexed(state.songs, key = { _, s -> s.id }) { index, song ->
            SongRow(song, onPlay = { vm.playList(state.songs, start = index) }, onQueue = { vm.addToQueue(song) })
        }
        if (state.songsCursor != null) {
            item {
                OutlinedButton(onClick = { vm.loadSongs(more = true) }, Modifier.fillMaxWidth().padding(12.dp)) {
                    Text("Load more")
                }
            }
        }
    }
}

@Composable
private fun SongRow(song: Song, onPlay: () -> Unit, onQueue: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onPlay).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(song.coverUrl, 52)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            Text(listOfNotNull(song.artist, song.durationSec?.let(::mmss)).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = onQueue) { Icon(Icons.AutoMirrored.Filled.QueueMusic, "Add to queue") }
    }
}

@Composable
private fun CollectionList(list: List<Collection>, onPlay: (Collection, Boolean) -> Unit, onRefresh: () -> Unit) {
    if (list.isEmpty()) {
        EmptyHint("Nothing here yet.", onRefresh)
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(list, key = { it.id }) { c ->
            Row(
                Modifier.fillMaxWidth().clickable { onPlay(c, false) }.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(c.coverUrl, 56)
                Text(c.name, Modifier.weight(1f).padding(horizontal = 12.dp), maxLines = 2,
                    overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                IconButton(onClick = { onPlay(c, true) }) { Icon(Icons.Default.Shuffle, "Shuffle") }
                IconButton(onClick = { onPlay(c, false) }) { Icon(Icons.Default.PlayArrow, "Play") }
            }
        }
    }
}

@Composable
private fun NowPlayingBar(state: UiState, vm: MainViewModel) {
    val np = state.nowPlaying ?: return
    var volume by remember(np.volume) { mutableFloatStateOf((np.volume ?: 20).toFloat()) }
    Surface(tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Cover(np.artUrl, 44)
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(np.title ?: "Nothing playing", maxLines = 1, overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.Medium)
                    np.artist?.let {
                        Text(it, maxLines = 1, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                IconButton(onClick = vm::previous) { Icon(Icons.Default.SkipPrevious, "Previous") }
                IconButton(onClick = vm::togglePlay) {
                    Icon(if (np.playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play/pause")
                }
                IconButton(onClick = vm::next) { Icon(Icons.Default.SkipNext, "Next") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Filled.VolumeUp, null, Modifier.size(18.dp))
                Slider(
                    value = volume, onValueChange = { volume = it },
                    onValueChangeFinished = { vm.setVolume(volume.toInt()) },
                    valueRange = 0f..100f, modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(settings: Settings, vm: MainViewModel, onClose: () -> Unit) {
    var token by remember { mutableStateOf(settings.sunoToken) }
    var apiBase by remember { mutableStateOf(settings.sunoApiBase) }
    var builtIn by remember { mutableStateOf(settings.builtInRelay) }
    var external by remember { mutableStateOf(settings.externalRelayUrl) }
    var port by remember { mutableStateOf(settings.relayPort.toString()) }
    val relayRunning by RelayService.running.collectAsStateWithLifecycle()

    fun save() {
        settings.sunoToken = token
        settings.sunoApiBase = apiBase
        settings.builtInRelay = builtIn
        settings.externalRelayUrl = external
        port.toIntOrNull()?.takeIf { it in 1024..65535 }?.let { settings.relayPort = it }
        onClose()
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Settings") },
            navigationIcon = {
                IconButton(onClick = ::save) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Save and close") }
            },
        )
    }) { pad ->
        Column(
            Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Suno", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth(), label = { Text("Suno token (library:read)") },
                singleLine = true, visualTransformation = PasswordVisualTransformation())
            OutlinedTextField(apiBase, { apiBase = it }, Modifier.fillMaxWidth(), label = { Text("Suno API base URL") },
                singleLine = true)

            HorizontalDivider()
            Text("Relay", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Built-in relay")
                    Text(
                        if (builtIn) "This phone streams to the Arc. Keep it on the same Wi-Fi while playing."
                        else "Use an always-on relay (e.g. the suno-sonos Docker container).",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(builtIn, { builtIn = it })
            }
            if (builtIn) {
                OutlinedTextField(port, { port = it }, Modifier.fillMaxWidth(), label = { Text("Port") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                if (relayRunning) OutlinedButton(onClick = vm::stopRelay) { Text("Stop relay now") }
            } else {
                OutlinedTextField(external, { external = it }, Modifier.fillMaxWidth(),
                    label = { Text("Relay URL, e.g. http://192.168.1.20:8787") }, singleLine = true)
            }
            Spacer(Modifier.size(8.dp))
            Button(onClick = ::save, Modifier.fillMaxWidth()) { Text("Save") }
        }
    }
}

@Composable
private fun Cover(url: String?, sizeDp: Int) {
    val mod = Modifier.size(sizeDp.dp).clip(RoundedCornerShape(6.dp))
        .background(MaterialTheme.colorScheme.surfaceVariant)
    if (url != null) AsyncImage(model = url, contentDescription = null, modifier = mod, contentScale = ContentScale.Crop)
    else Box(mod)
}

@Composable
private fun EmptyHint(text: String, onRetry: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.size(12.dp))
        OutlinedButton(onClick = onRetry) { Text("Retry") }
    }
}

private fun mmss(sec: Double) = "%d:%02d".format(sec.toInt() / 60, sec.toInt() % 60)
