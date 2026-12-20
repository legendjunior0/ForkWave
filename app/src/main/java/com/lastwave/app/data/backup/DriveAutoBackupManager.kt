package com.lastwave.app.data.backup

import android.accounts.AccountManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

enum class DriveBackupFrequency(val label: String, val intervalHours: Long) {
    EVERY_12_HOURS("Every 12 hours", 12L),
    DAILY("Daily", 24L),
    WEEKLY("Weekly", 24L * 7L),
}

data class DriveAutoBackupSettings(
    val enabled: Boolean = false,
    val selectedAccountName: String? = null,
    val folderUri: String? = null,
    val folderName: String? = null,
    val frequency: DriveBackupFrequency = DriveBackupFrequency.DAILY,
    val lastBackupAt: Long = 0L,
    val lastError: String? = null,
)

@Singleton
class DriveAutoBackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val workManager = WorkManager.getInstance(context)

    private val _settings = MutableStateFlow(readSettings())
    val settings: StateFlow<DriveAutoBackupSettings> = _settings.asStateFlow()

    fun refresh() {
        _settings.value = readSettings()
    }

    /**
     * Returns Google accounts already present on this Android user profile.
     * GET_ACCOUNTS is requested by the UI before this is called; account
     * discovery never launches an account-add or sign-in flow.
     */
    fun googleAccounts(): List<String> = try {
        AccountManager.get(context)
            .getAccountsByType("com.google")
            .map { it.name }
            .filter { it.isNotBlank() }
            .distinct()
            .sortedBy { it.lowercase() }
    } catch (_: SecurityException) {
        emptyList()
    }

    /**
     * Switches the backup target to an account already on this device.
     * The previous folder grant is discarded so the next backup cannot
     * accidentally continue writing to the old account's Drive folder.
     */
    fun setGoogleAccount(accountName: String): Boolean {
        val normalizedName = accountName.trim()
        if (normalizedName.isBlank() || normalizedName !in googleAccounts()) return false
        if (_settings.value.selectedAccountName == normalizedName) return true

        val oldFolderUri = _settings.value.folderUri
        if (!oldFolderUri.isNullOrBlank()) {
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    Uri.parse(oldFolderUri),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }

        preferences.edit()
            .putString(KEY_ACCOUNT_NAME, normalizedName)
            .remove(KEY_FOLDER_URI)
            .remove(KEY_FOLDER_NAME)
            .putBoolean(KEY_ENABLED, false)
            .remove(KEY_LAST_ERROR)
            .apply()
        workManager.cancelUniqueWork(PERIODIC_WORK_NAME)
        workManager.cancelUniqueWork(MANUAL_WORK_NAME)
        refresh()
        return true
    }

    /**
     * The system folder picker lets the user choose their Google Drive account
     * in Drive's provider UI, then grant ForkWave durable access to one folder.
     * No Google OAuth client or API key is embedded in the APK.
     */
    fun setDriveFolder(uri: Uri): Boolean {
        if (_settings.value.selectedAccountName.isNullOrBlank()) return false
        // Require the Google Drive DocumentsProvider; do not silently back up
        // to local storage or a different cloud account selected in DocumentsUI.
        val authority = uri.authority.orEmpty()
        if (authority !in GOOGLE_DRIVE_AUTHORITIES) return false

        return try {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, flags)
            val folder = DocumentFile.fromTreeUri(context, uri) ?: return false
            if (!folder.canWrite()) return false

            preferences.edit()
                .putString(KEY_FOLDER_URI, uri.toString())
                .putString(KEY_FOLDER_NAME, folder.name?.takeIf { it.isNotBlank() } ?: "Google Drive folder")
                .remove(KEY_LAST_ERROR)
                .apply()
            refresh()
            if (_settings.value.enabled) {
                schedulePeriodic()
                enqueueBackupNow()
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun setEnabled(enabled: Boolean): Boolean {
        if (enabled && _settings.value.folderUri.isNullOrBlank()) return false
        preferences.edit().putBoolean(KEY_ENABLED, enabled).apply()
        refresh()
        if (enabled) {
            schedulePeriodic()
            enqueueBackupNow()
        } else {
            workManager.cancelUniqueWork(PERIODIC_WORK_NAME)
            workManager.cancelUniqueWork(MANUAL_WORK_NAME)
        }
        return true
    }

    fun setFrequency(frequency: DriveBackupFrequency) {
        preferences.edit().putString(KEY_FREQUENCY, frequency.name).apply()
        refresh()
        if (_settings.value.enabled) schedulePeriodic()
    }

    fun backupNow(): Boolean {
        if (_settings.value.folderUri.isNullOrBlank()) return false
        enqueueBackupNow()
        return true
    }

    internal fun recordBackupSuccess() {
        preferences.edit()
            .putLong(KEY_LAST_BACKUP_AT, System.currentTimeMillis())
            .remove(KEY_LAST_ERROR)
            .apply()
        refresh()
    }

    internal fun recordBackupError(message: String) {
        preferences.edit().putString(KEY_LAST_ERROR, message.take(240)).apply()
        refresh()
    }

    private fun readSettings(): DriveAutoBackupSettings {
        val frequency = runCatching {
            DriveBackupFrequency.valueOf(
                preferences.getString(KEY_FREQUENCY, DriveBackupFrequency.DAILY.name)
                    ?: DriveBackupFrequency.DAILY.name,
            )
        }.getOrDefault(DriveBackupFrequency.DAILY)
        return DriveAutoBackupSettings(
            enabled = preferences.getBoolean(KEY_ENABLED, false),
            selectedAccountName = preferences.getString(KEY_ACCOUNT_NAME, null),
            folderUri = preferences.getString(KEY_FOLDER_URI, null),
            folderName = preferences.getString(KEY_FOLDER_NAME, null),
            frequency = frequency,
            lastBackupAt = preferences.getLong(KEY_LAST_BACKUP_AT, 0L),
            lastError = preferences.getString(KEY_LAST_ERROR, null),
        )
    }

    private fun schedulePeriodic() {
        val frequency = _settings.value.frequency
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<DriveAutoBackupWorker>(
            frequency.intervalHours,
            TimeUnit.HOURS,
        ).setConstraints(constraints).build()
        workManager.enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    private fun enqueueBackupNow() {
        val request = OneTimeWorkRequestBuilder<DriveAutoBackupWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .build()
        workManager.enqueueUniqueWork(MANUAL_WORK_NAME, ExistingWorkPolicy.KEEP, request)
    }

    companion object {
        internal const val PREFERENCES_NAME = "forkwave_drive_auto_backup"
        internal const val PERIODIC_WORK_NAME = "forkwave_drive_auto_backup_periodic"
        internal const val MANUAL_WORK_NAME = "forkwave_drive_auto_backup_manual"
        internal const val BACKUP_FILE_NAME = "ForkWave-auto-backup.json"
        private val GOOGLE_DRIVE_AUTHORITIES = setOf(
            "com.google.android.apps.docs.storage",
            "com.google.android.apps.docs.storage.legacy",
        )

        internal const val KEY_ENABLED = "enabled"
        internal const val KEY_ACCOUNT_NAME = "account_name"
        internal const val KEY_FOLDER_URI = "folder_uri"
        internal const val KEY_FOLDER_NAME = "folder_name"
        internal const val KEY_FREQUENCY = "frequency"
        internal const val KEY_LAST_BACKUP_AT = "last_backup_at"
        internal const val KEY_LAST_ERROR = "last_error"
    }
}
