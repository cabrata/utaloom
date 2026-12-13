package com.utaloom.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.utaloom.data.SpotifyLibrary
import com.utaloom.data.SpotifyRow
import com.utaloom.data.Stores
import com.utaloom.playback.Player
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun SpotifyScreen(id: String?, title: String) {
    val settings by Stores.settings.state.collectAsState()
    val connected by SpotifyLibrary.connected.collectAsState()
    var client by remember { mutableStateOf(settings.spotifyClientId) }
    val scope = rememberCoroutineScope()
    val browser = LocalUriHandler.current
    var retry by remember { mutableIntStateOf(0) }
    var busy by remember(id) { mutableStateOf(false) }
    var message by remember(id) { mutableStateOf<String?>(null) }
    var rows by remember(id, connected) { mutableStateOf(emptyList<SpotifyRow>()) }
    LaunchedEffect(id, connected, settings.offlineMode, retry) {
        if (!connected || settings.offlineMode) return@LaunchedEffect
        message = null
        busy = true
        rows = if (id == null) listOf(SpotifyRow("liked", "Liked Songs", "Spotify", null)) else emptyList()
        try {
            var offset = 0
            while (true) {
                val page = SpotifyLibrary.page(id, offset)
                rows = rows + page.items
                offset = page.next?.takeIf { it > offset && it < 100_000 } ?: break
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { message = "Could not read this Spotify collection. Check your access or reconnect." }
        finally { busy = false }
    }
    var matching by remember(id) { mutableStateOf(false) }
    fun play(tracks: List<SpotifyRow>) {
        if (matching || tracks.isEmpty() || Player.remoteControlled) return
        matching = true
        message = null
        scope.launch {
            try {
                val found = Player.playSpotify(title, tracks)
                if (!found) message = "No matching tracks on YouTube Music."
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = "Could not match songs. Try again." }
            finally { matching = false }
        }
    }
    VScrollColumn(Modifier.fillMaxSize().padding(horizontal = 24.dp), contentPadding = PaddingValues(vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(if (id == null || id == "liked") tr(title) else title, style = MaterialTheme.typography.headlineMedium)
            Text(tr("Read-only Spotify collections. Audio plays through YouTube Music."), style = MaterialTheme.typography.bodyMedium)
        }
        if (settings.offlineMode) item { Text(tr("Go online to access Spotify.")) }
        else if (!connected) item {
            Column(Modifier.widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(tr("Register this redirect URI in your Spotify app. Use its Client ID to allow read-only access for this session."))
                SelectionContainer { Text(SpotifyLibrary.REDIRECT, color = MaterialTheme.colorScheme.primary) }
                OutlinedTextField(client, { client = it.trim() }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Spotify Client ID") }, enabled = !busy)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({
                        busy = true
                        message = null
                        Stores.settings.update { it.copy(spotifyClientId = client) }
                        scope.launch {
                            try { SpotifyLibrary.connect(client) }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { message = "Spotify sign-in failed. Check the Client ID and redirect URI." }
                            finally { busy = false }
                        }
                    }, enabled = !busy && client.matches(Regex("[a-zA-Z0-9]{32}"))) { Text(tr("Connect Spotify")) }
                    TextButton({ browser.openUri("https://developer.spotify.com/dashboard") }) { Text("Spotify Dashboard") }
                }
            }
        } else {
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (id != null && rows.isNotEmpty()) {
                        Button({ play(rows) }, enabled = !matching && !busy) { Text(tr("Play all")) }
                        OutlinedButton({ play(rows.shuffled()) }, enabled = !matching && !busy) { Text(tr("Shuffle")) }
                    }
                    TextButton({ retry++ }, enabled = !busy && !matching) { Text(tr("Refresh")) }
                    TextButton({ SpotifyLibrary.disconnect() }, enabled = !matching) { Text(tr("Disconnect Spotify")) }
                }
            }
            if (!busy && rows.isEmpty() && message == null) item { Text(tr("No songs here yet.")) }
        }
        if (busy || matching) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        message?.let { item { Text(tr(it), color = MaterialTheme.colorScheme.error) } }
        if (connected && !settings.offlineMode) itemsIndexed(rows) { index, row ->
            Row(Modifier.fillMaxWidth().clickable(enabled = !matching && (id == null || !busy)) {
                if (id == null) Nav.go(Screen.Spotify(row.id, row.name)) else play(rows.drop(index))
            }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                AsyncImage(row.image, null, Modifier.size(48.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (row.id == "liked") tr(row.name) else row.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(row.subtitle, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (row.seconds > 0) Text(formatTime(row.seconds * 1000L))
            }
        }
    }
}
