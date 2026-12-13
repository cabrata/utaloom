package com.utaloom.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.utaloom.data.SpotifyLibrary
import com.utaloom.data.SpotifyRow
import com.utaloom.data.Stores
import com.utaloom.data.spotifyConnected
import com.utaloom.platform.SpotifyLoginExpired
import com.utaloom.playback.Player
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
internal fun SpotifyScreen(
    id: String?,
    title: String,
    signIn: suspend () -> Unit = ::signInToSpotify,
) {
    val settings by Stores.settings.state.collectAsState()
    val connected = settings.spotifyConnected
    var message by remember(id) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    var login by remember { mutableStateOf<Job?>(null) }
    val signingIn = login != null
    var expired by remember { mutableStateOf(false) }
    LaunchedEffect(settings.offlineMode) { if (settings.offlineMode) login?.cancel() }
    var retry by remember { mutableIntStateOf(0) }
    fun connect() {
        if (signingIn || settings.offlineMode) return
        message = null
        login = scope.launch {
            try {
                signIn()
                if (expired && SpotifyLibrary.connected) retry++
            }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = "Could not sign in to Spotify. Check your connection and try again." }
            finally { login = null }
        }
    }
    var busy by remember(id) { mutableStateOf(false) }
    var rows by remember(id, connected) { mutableStateOf(emptyList<SpotifyRow>()) }
    LaunchedEffect(id, connected, settings.offlineMode, retry) {
        if (!connected && id != null && (Nav.current as? Screen.Spotify)?.id == id) Nav.back()
        if (!connected || settings.offlineMode) return@LaunchedEffect
        message = null
        expired = false
        busy = true
        val pinned = if (id == null) listOf(SpotifyRow("liked", "Liked Songs", "Spotify", null)) else emptyList()
        rows = pinned
        try {
            SpotifyLibrary.load(id) { rows = pinned + it }
        } catch (e: CancellationException) { throw e }
        catch (_: SpotifyLoginExpired) {
            expired = true
            rows = emptyList()
        }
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
        else if (!connected || expired) item {
            Column(Modifier.widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(tr(if (expired) "Sign in again to reconnect Canvas and Spotify Library."
                    else "Sign in once for Canvas, playlists and Liked Songs."))
                Text(tr("Utaloom reads the collection you open in the Spotify Web Player."), style = MaterialTheme.typography.bodySmall)
                if (signingIn) {
                    Text(tr("Finish signing in to Spotify in the browser window."))
                    TextButton({ login?.cancel() }) { Text(tr("Cancel")) }
                } else {
                    Button(::connect) { Text(tr("Sign in to Spotify")) }
                    if (connected) TextButton({ scope.launch { signOutOfSpotify() } }) { Text(tr("Sign out of Spotify")) }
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
                    TextButton({ scope.launch { signOutOfSpotify() } }, enabled = !matching) { Text(tr("Sign out of Spotify")) }
                }
            }
            if (!busy && rows.isEmpty() && message == null) item { Text(tr("No songs here yet.")) }
        }
        if (busy || signingIn || matching) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        message?.let { item { Text(tr(it), color = MaterialTheme.colorScheme.error) } }
        if (connected && !expired && !settings.offlineMode) itemsIndexed(rows) { index, row ->
            Row(Modifier.fillMaxWidth().clickable(enabled = !matching) {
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
