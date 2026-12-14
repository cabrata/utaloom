package com.utaloom.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.utaloom.data.Stores
import com.utaloom.platform.DEFAULT_DISCORD_APPLICATION_ID
import com.utaloom.platform.DiscordPresence
import com.utaloom.platform.Scrobbling
import com.utaloom.platform.integrationCredentialValid
import com.utaloom.platform.lastFmConfigured
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.net.URI

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IntegrationSettings() {
    val s by Stores.settings.state.collectAsState()
    val scope = rememberCoroutineScope()
    val lastFmStatus by Scrobbling.lastFmStatus.collectAsState()
    val listenBrainzStatus by Scrobbling.listenBrainzStatus.collectAsState()
    val lastFmPending by Scrobbling.lastFmPendingCount.collectAsState(initial = 0)
    val listenBrainzPending by Scrobbling.listenBrainzPendingCount.collectAsState(initial = 0)
    val discordStatus by DiscordPresence.status.collectAsState()

    var showSecrets by remember { mutableStateOf(false) }
    var lastFmBusy by remember { mutableStateOf(false) }
    var listenBrainzBusy by remember { mutableStateOf(false) }
    var browserError by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(tr("External integrations"), style = MaterialTheme.typography.titleLarge)
        Text(
            tr("Integrations are opt-in and disabled by default. Credentials are stored locally and hidden by default. Pending listens retry automatically for up to seven days (500 listens). Turning scrobbling off or disconnecting clears that service's pending listens."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (s.offlineMode) {
            Text(tr("Offline mode: Last.fm and ListenBrainz requests paused. Pending listens stay saved."),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Show sensitive credentials"), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            SettingsSwitch(checked = showSecrets, onCheckedChange = { showSecrets = it },
                modifier = Modifier.semantics { contentDescription = "Show sensitive credentials" })
        }

        HorizontalDivider()

        // region Last.fm
        Text("Last.fm", style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("Enable Last.fm scrobbling"), style = MaterialTheme.typography.bodyMedium)
                Text(tr("Status: $lastFmStatus"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(tr(if (lastFmPending == 0) "No pending listens" else "Pending listens: $lastFmPending"), style = MaterialTheme.typography.bodySmall)
            }
            SettingsSwitch(
                checked = s.lastFmEnabled,
                onCheckedChange = Scrobbling::setLastFmEnabled,
                modifier = Modifier.semantics { contentDescription = "Enable Last.fm scrobbling" }
            )
        }

        OutlinedTextField(
            value = s.lastFmApiKey,
            onValueChange = { value -> Stores.settings.update { it.copy(lastFmApiKey = value.trim()) } },
            label = { Text(tr("API Key")) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = if (showSecrets) VisualTransformation.None else PasswordVisualTransformation()
        )

        OutlinedTextField(
            value = s.lastFmSecret,
            onValueChange = { value -> Stores.settings.update { it.copy(lastFmSecret = value.trim()) } },
            label = { Text(tr("Shared Secret")) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = if (showSecrets) VisualTransformation.None else PasswordVisualTransformation()
        )

        if (s.lastFmUsername.isNotBlank()) {
            Text(tr("Signed in as: ${s.lastFmUsername}"), style = MaterialTheme.typography.bodySmall)
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(
                onClick = {
                    scope.launch {
                        lastFmBusy = true
                        browserError = false
                        try {
                            Scrobbling.beginLastFmAuth().onSuccess { url ->
                                browserError = runCatching {
                                    check(!Stores.settings.value.offlineMode && Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE))
                                    Desktop.getDesktop().browse(URI(url))
                                }.isFailure
                            }
                        } catch (e: CancellationException) { throw e }
                        finally { lastFmBusy = false }
                    }
                },
                enabled = !s.offlineMode && !lastFmBusy && integrationCredentialValid(s.lastFmApiKey) && integrationCredentialValid(s.lastFmSecret),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("1. Authorize in browser")
            }

            OutlinedButton(
                onClick = { scope.launch {
                    lastFmBusy = true
                    try { Scrobbling.finishLastFmAuth() } finally { lastFmBusy = false }
                } },
                enabled = !s.offlineMode && !lastFmBusy && integrationCredentialValid(s.lastFmApiKey) && integrationCredentialValid(s.lastFmSecret),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("2. Complete sign in")
            }

            OutlinedButton(onClick = { Scrobbling.retryPending("lastfm") },
                enabled = !s.offlineMode && s.lastFmEnabled && lastFmConfigured(s) && lastFmPending > 0,
                modifier = Modifier.heightIn(min = 48.dp)) {
                Text(tr("Retry pending listens"))
            }
            if (s.lastFmSessionKey.isNotBlank()) {
                TextButton(onClick = Scrobbling::disconnectLastFm, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(tr("Disconnect"))
                }
            }
        }
        if (lastFmBusy) Text(tr("Contacting Last.fm..."), style = MaterialTheme.typography.bodySmall)
        if (browserError) Text(tr("Could not open your browser. Check the system default browser, then authorize again."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        // endregion

        HorizontalDivider()

        // region ListenBrainz
        Text("ListenBrainz", style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("Enable ListenBrainz scrobbling"), style = MaterialTheme.typography.bodyMedium)
                Text(tr("Status: $listenBrainzStatus"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(tr(if (listenBrainzPending == 0) "No pending listens" else "Pending listens: $listenBrainzPending"), style = MaterialTheme.typography.bodySmall)
            }
            SettingsSwitch(
                checked = s.listenBrainzEnabled,
                onCheckedChange = Scrobbling::setListenBrainzEnabled,
                modifier = Modifier.semantics { contentDescription = "Enable ListenBrainz scrobbling" }
            )
        }

        OutlinedTextField(
            value = s.listenBrainzToken,
            onValueChange = { token -> Stores.settings.update { it.copy(listenBrainzToken = token.trim()) } },
            label = { Text(tr("User Token")) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = if (showSecrets) VisualTransformation.None else PasswordVisualTransformation()
        )

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(
                onClick = { scope.launch {
                    listenBrainzBusy = true
                    try { Scrobbling.validateListenBrainzToken() } finally { listenBrainzBusy = false }
                } },
                enabled = !s.offlineMode && !listenBrainzBusy && integrationCredentialValid(s.listenBrainzToken),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(tr("Validate token"))
            }

            OutlinedButton(onClick = { Scrobbling.retryPending("listenbrainz") },
                enabled = !s.offlineMode && s.listenBrainzEnabled && integrationCredentialValid(s.listenBrainzToken) && listenBrainzPending > 0,
                modifier = Modifier.heightIn(min = 48.dp)) {
                Text(tr("Retry pending listens"))
            }
            if (s.listenBrainzToken.isNotBlank()) {
                TextButton(onClick = Scrobbling::clearListenBrainzToken, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(tr("Clear token"))
                }
            }
        }
        if (listenBrainzBusy) Text(tr("Validating ListenBrainz token..."), style = MaterialTheme.typography.bodySmall)
        // endregion

        HorizontalDivider()

        // region Discord Rich Presence
        Text("Discord Rich Presence", style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("Enable Discord presence"), style = MaterialTheme.typography.bodyMedium)
                Text(tr("Status: $discordStatus"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SettingsSwitch(
                checked = s.discordEnabled,
                onCheckedChange = { enabled -> Stores.settings.update { it.copy(discordEnabled = enabled) } },
                modifier = Modifier.semantics { contentDescription = "Enable Discord presence" }
            )
        }

        OutlinedTextField(
            value = s.discordApplicationId,
            onValueChange = { id -> Stores.settings.update { it.copy(discordApplicationId = id.trim()) } },
            label = { Text("Discord Application ID (optional)") },
            placeholder = { Text(DEFAULT_DISCORD_APPLICATION_ID) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        // endregion
    }
}
