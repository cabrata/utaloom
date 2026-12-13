package com.utaloom.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.utaloom.data.AccountSync
import com.utaloom.data.Stores

/** Existing settings typography and spacing keep account consent separate from one-shot imports. */
@Composable
fun AccountSyncSettings() {
    val settings by Stores.settings.state.collectAsState()
    val sync by AccountSync.state.collectAsState()
    val connected = !settings.offlineMode && !settings.cookie.isNullOrBlank()
    val canImport = connected && !sync.importing && !sync.writing
    val canRetry = connected && settings.syncAccountLikes && !sync.writing && !sync.importing
    val hand = Modifier.pointerHoverIcon(PointerIcon.Hand)

    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(tr("YouTube library sync"), style = MaterialTheme.typography.titleMedium)
        Text(
            tr("Import adds missing liked songs and saved bookmarks to this device. It never removes local items or uploads your library. Saved playlists stay online bookmarks, not local copies of their songs."),
            style = MaterialTheme.typography.bodySmall,
        )
        if (!connected) Text(
            tr(if (settings.offlineMode) "Offline mode is on. Imports and YouTube updates are paused; local likes still work."
            else "Sign in to YouTube Music above to import or send like changes."),
            style = MaterialTheme.typography.bodySmall,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(AccountSync::importLikedSongs, hand.heightIn(min = 48.dp), enabled = canImport) { Text(tr("Import liked songs")) }
            OutlinedButton(AccountSync::importSavedCollections, hand.heightIn(min = 48.dp), enabled = canImport) { Text(tr("Import saved collections")) }
        }
        if (sync.importing) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            TextButton(AccountSync::cancelImport, hand.heightIn(min = 48.dp)) { Text(tr("Cancel import")) }
        }
        sync.importStatus?.let { message ->
            Text(tr(message), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall,
                color = if (sync.importError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            if (sync.importError) Text(tr("Use the import buttons to retry. No local items are deleted."), style = MaterialTheme.typography.bodySmall)
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).then(if (connected || settings.syncAccountLikes) hand else Modifier)
                .toggleable(settings.syncAccountLikes, enabled = connected || settings.syncAccountLikes, role = Role.Switch, onValueChange = AccountSync::setLikeSync)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(tr("Send future like changes to YouTube"), style = MaterialTheme.typography.titleMedium)
                Text(tr("Off by default. When enabled, each new like or unlike is saved locally first, then sent to this account. Existing likes are not uploaded. Turning this on does not retry pending changes."),
                    style = MaterialTheme.typography.bodySmall)
            }
            SettingsSwitch(settings.syncAccountLikes, onCheckedChange = null, enabled = connected || settings.syncAccountLikes)
        }
        if (sync.pending > 0) Text("${sync.pending} pending like changes for this login. Retained on this device until sent; never retried just because you sign in.", style = MaterialTheme.typography.bodySmall)
        if (sync.otherAccountPending > 0) Text("${sync.otherAccountPending} pending changes belong to another login and will not be sent to this account. Updating a login cookie starts a separate queue.", style = MaterialTheme.typography.bodySmall)
        if (sync.writing) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            TextButton(AccountSync::cancelLikeWrites, hand.heightIn(min = 48.dp)) { Text(tr("Stop sending")) }
        }
        sync.writeStatus?.let { message ->
            Text(tr(message), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall,
                color = if (sync.writeError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        }
        if (sync.pending > 0 || sync.writeError) OutlinedButton(AccountSync::retryPendingLikes, hand.heightIn(min = 48.dp), enabled = canRetry) {
            Text(tr("Retry pending changes"))
        }
    }
}
