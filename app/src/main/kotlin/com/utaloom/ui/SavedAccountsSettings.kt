package com.utaloom.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.dp
import com.utaloom.data.SavedAccount
import com.utaloom.data.SavedAccounts
import com.utaloom.data.Stores
import com.utaloom.data.toSavedAccountOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Explicit saved-identity controls. This UI never starts login or displays credentials. */
@Composable
fun SavedAccountsSettings(onSessionChanged: () -> Unit = ::applySession) {
    val settings by Stores.settings.state.collectAsState()
    val accounts by SavedAccounts.state.collectAsState()
    val activeId = SavedAccounts.activeId(settings)
    val current = settings.toSavedAccountOrNullForUi()
    val scope = rememberCoroutineScope()
    var pendingRemove by remember { mutableStateOf<SavedAccount?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }

    fun runAction(action: suspend () -> Boolean, after: () -> Unit = {}) {
        if (busy) return
        busy = true
        status = null
        scope.launch {
            val result = try { Result.success(withContext(Dispatchers.IO) { action() }) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { busy = false; throw cancelled }
            catch (failure: Exception) { Result.failure(failure) }
            busy = false
            result.onSuccess { if (it) after() else status = "No valid signed-in account found." }
                .onFailure { status = "Saved account action failed. Existing login was kept." }
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr("Saved YouTube Music accounts"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        Text(
            tr("Save signed-in identities on this device. Switching stops account-bound sync work and turns like sync off until enabled for new account."),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(tr(current?.displayName() ?: "No valid signed-in account"), style = MaterialTheme.typography.bodyLarge)
                current?.email?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            Button(
                onClick = { runAction({ SavedAccounts.saveCurrent() }) },
                enabled = current != null && !busy && !SavedAccounts.loadFailed,
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) { Text(tr(if (current != null && accounts.any { it.id == current.id }) "Update saved" else "Save account")) }
        }
        if (SavedAccounts.loadFailed) {
            Text(tr("Saved accounts could not be loaded. Existing saved-accounts.json was kept. Restore a valid copy in the Utaloom data folder, then restart. Current login is unchanged."),
                color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        }
        if (accounts.isEmpty() && !SavedAccounts.loadFailed) {
            Text(tr("No saved accounts. Use Save account after signing in."), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        } else {
            HorizontalDivider(Modifier.padding(horizontal = 24.dp))
            accounts.forEach { account ->
                SavedAccountRow(
                    account = account,
                    active = account.id == activeId,
                    enabled = !busy,
                    onActivate = {
                        runAction({ SavedAccounts.activate(account) }, onSessionChanged)
                    },
                    onRemove = { pendingRemove = account },
                )
            }
        }
        status?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 24.dp)) }
    }

    pendingRemove?.let { account ->
        val active = account.id == activeId
        AlertDialog(
            onDismissRequest = { if (!busy) pendingRemove = null },
            title = { Text(tr(if (active) "Remove active account?" else "Remove saved account?")) },
            text = { Text(tr(if (active) "This removes saved credentials and signs out. Local library stays on this device." else "This removes saved credentials. Current login stays active.")) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRemove = null
                        runAction({ SavedAccounts.remove(account.id) }, after = { if (active) onSessionChanged() })
                    },
                    enabled = !busy,
                ) { Text(tr("Remove"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton({ pendingRemove = null }, enabled = !busy) { Text(tr("Cancel")) } },
        )
    }
}

@Composable
private fun SavedAccountRow(
    account: SavedAccount,
    active: Boolean,
    enabled: Boolean,
    onActivate: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Thumb(account.avatar, 48.dp, modifier = Modifier.size(48.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(account.displayName(), style = MaterialTheme.typography.bodyLarge)
            account.email.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (active) Text(tr("Active"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        if (!active) OutlinedButton(onClick = onActivate, enabled = enabled, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(tr("Use")) }
        TextButton(onClick = onRemove, enabled = enabled, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) { Text(tr("Remove")) }
    }
}

private fun SavedAccount.displayName(): String = name.ifBlank { email.ifBlank { "Saved account" } }

private fun com.utaloom.data.Settings.toSavedAccountOrNullForUi(): SavedAccount? = toSavedAccountOrNull()
