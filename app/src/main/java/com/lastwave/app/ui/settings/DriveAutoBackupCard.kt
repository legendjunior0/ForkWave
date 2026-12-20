package com.lastwave.app.ui.settings

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.lastwave.app.data.backup.DriveAutoBackupManager
import com.lastwave.app.data.backup.DriveAutoBackupState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

@HiltViewModel
class DriveAutoBackupViewModel @Inject constructor(
    private val manager: DriveAutoBackupManager,
) : ViewModel() {
    val state = manager.state

    fun setEnabled(enabled: Boolean) = manager.setEnabled(enabled)
    fun setInterval(hours: Int) = manager.setIntervalHours(hours)
    fun runNow() = manager.runNow()
    fun setError(message: String) = manager.setError(message)

    fun accountAuthorized(accessToken: String) {
        viewModelScope.launch {
            runCatching { manager.completeAccountAuthorization(accessToken) }
                .onFailure { manager.setError(it.message ?: "Could not connect Google Drive.") }
        }
    }
}

@Composable
internal fun DriveAutoBackupCard(
    viewModel: DriveAutoBackupViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()

    val authorizationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            runCatching {
                Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(result.data!!)
            }.onSuccess { authorization ->
                val token = authorization.accessToken
                if (!token.isNullOrBlank()) viewModel.accountAuthorized(token)
                else viewModel.setError("Google did not return Drive access. Try choosing the account again.")
            }.onFailure {
                viewModel.setError(it.message ?: "Google Drive authorization was cancelled.")
            }
        } else {
            viewModel.setError("Google Drive account selection was cancelled.")
        }
    }

    fun chooseGoogleAccount() {
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(
                listOf(
                    Scope(DriveAutoBackupManager.DRIVE_FILE_SCOPE),
                    Scope(DriveAutoBackupManager.USERINFO_EMAIL_SCOPE),
                    Scope(DriveAutoBackupManager.OPENID_SCOPE),
                ),
            )
            .setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT)
            .build()

        Identity.getAuthorizationClient(context)
            .authorize(request)
            .addOnSuccessListener { authorization ->
                if (authorization.hasResolution()) {
                    val pendingIntent = authorization.pendingIntent
                    if (pendingIntent != null) {
                        authorizationLauncher.launch(
                            IntentSenderRequest.Builder(pendingIntent.intentSender).build(),
                        )
                    } else {
                        viewModel.setError("Google needs authorization, but did not provide an account picker.")
                    }
                } else {
                    val token = authorization.accessToken
                    if (!token.isNullOrBlank()) viewModel.accountAuthorized(token)
                    else viewModel.setError("Google did not return Drive access. Try again.")
                }
            }
            .addOnFailureListener { error ->
                viewModel.setError(error.message ?: "Could not open Google account selection.")
            }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Google Drive auto backup", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Keep the same backup JSON used by Backup & Restore safely in your Google Drive.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (state.accountEmail.isNullOrBlank()) {
                Button(onClick = ::chooseGoogleAccount, modifier = Modifier.fillMaxWidth()) {
                    Text("Choose Google account")
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Backup account", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(state.accountEmail.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                    }
                    TextButton(onClick = ::chooseGoogleAccount) { Text("Change") }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Automatic backup", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (state.enabled) "Backups run while the device is online."
                        else "Automatically upload a backup on your chosen schedule.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = state.enabled,
                    onCheckedChange = viewModel::setEnabled,
                    enabled = !state.accountEmail.isNullOrBlank(),
                )
            }

            Text("Backup frequency", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(12 to "12 hours", 24 to "Daily", 168 to "Weekly").forEach { (hours, label) ->
                    FilterChip(
                        modifier = Modifier.weight(1f),
                        selected = state.intervalHours == hours,
                        onClick = { viewModel.setInterval(hours) },
                        label = { Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }

            BackupStatus(state)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = viewModel::runNow,
                    enabled = !state.accountEmail.isNullOrBlank() && !state.isRunning,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(if (state.isRunning) "Backing up…" else "Back up now")
                }
                if (!state.accountEmail.isNullOrBlank()) {
                    TextButton(onClick = {
                        viewModel.setError("To change accounts, tap Change above.")
                    }) {
                        Text(" ")
                    }
                }
            }
        }
    }
}

@Composable
private fun BackupStatus(state: DriveAutoBackupState) {
    val lastBackup = state.lastBackupAt.takeIf { it > 0L }?.let {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))
    }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            when {
                state.isRunning -> "Uploading backup to Google Drive…"
                lastBackup != null -> "Last backup: $lastBackup"
                state.accountEmail != null -> "Drive is connected. No backup uploaded yet."
                else -> "Choose an account to connect Google Drive."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        state.lastError?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}
