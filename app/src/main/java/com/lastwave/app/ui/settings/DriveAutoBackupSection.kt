package com.lastwave.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lastwave.app.data.backup.DriveAutoBackupManager
import com.lastwave.app.data.backup.DriveAutoBackupSettings
import com.lastwave.app.data.backup.DriveBackupFrequency
import java.text.DateFormat
import java.util.Date

@Composable
internal fun DriveAutoBackupSection(
    settings: DriveAutoBackupSettings,
    availableAccounts: List<String>,
    showAccountPicker: Boolean,
    onSwitchAccount: () -> Unit,
    onDismissAccountPicker: () -> Unit,
    onSelectAccount: (String) -> Unit,
    onChooseFolder: () -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onFrequencyChange: (DriveBackupFrequency) -> Unit,
    onBackupNow: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("Google Drive auto backup", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (settings.enabled) "Automatic backup is enabled" else "Keep a current copy of your ForkWave backup in Drive",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.enabled,
                    onCheckedChange = onEnabledChange,
                    enabled = !settings.folderUri.isNullOrBlank() || settings.enabled,
                )
            }

            Text(
                settings.selectedAccountName?.let { "Google account: $it" }
                    ?: "Select a Google account already added to this device.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = onSwitchAccount,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (settings.selectedAccountName.isNullOrBlank()) "Select Google account" else "Switch Google account")
            }

            Text(
                settings.folderName?.let { "Destination folder: $it" }
                    ?: "Choose a Drive folder for the selected account.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = onChooseFolder,
                enabled = !settings.selectedAccountName.isNullOrBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (settings.folderUri.isNullOrBlank()) "Choose Drive folder" else "Change Drive folder")
            }

            Text("Backup frequency", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DriveBackupFrequency.entries.forEach { frequency ->
                    FilterChip(
                        selected = settings.frequency == frequency,
                        onClick = { onFrequencyChange(frequency) },
                        label = { Text(frequency.label, maxLines = 1) },
                    )
                }
            }

            Button(
                onClick = onBackupNow,
                enabled = !settings.folderUri.isNullOrBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Back up now")
            }

            if (settings.lastBackupAt > 0L) {
                Text(
                    "Last backup: ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(settings.lastBackupAt))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            settings.lastError?.let { error ->
                Text(
                    "Last backup issue: $error",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Text(
                "ForkWave updates one file named ${DriveAutoBackupManager.BACKUP_FILE_NAME}. It contains the same settings, playlists, EQ and preference data as the existing Backup & Restore export. Device sign-in sessions are excluded.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (showAccountPicker) {
        AlertDialog(
            onDismissRequest = onDismissAccountPicker,
            title = { Text("Choose a Google account") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (availableAccounts.isEmpty()) {
                        Text(
                            "No Google accounts are currently visible to ForkWave. Android controls which accounts apps can see. This selector will not add accounts.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    } else {
                        availableAccounts.forEach { account ->
                            TextButton(
                                onClick = { onSelectAccount(account) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = account,
                                    modifier = Modifier.fillMaxWidth(),
                                    color = if (account == settings.selectedAccountName) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismissAccountPicker) {
                    Text("Cancel")
                }
            },
        )
    }
}
