package com.lastwave.app.data.backup

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

private const val DRIVE_BACKUP_PREFS = "forkwave_drive_auto_backup"
private const val DRIVE_BACKUP_WORK = "forkwave_google_drive_auto_backup"
private const val DRIVE_BACKUP_IMMEDIATE_WORK = "forkwave_google_drive_backup_now"
private const val DRIVE_BACKUP_FILE_NAME = "ForkWave-auto-backup.json"

enum class DriveBackupFrequency(val label: String, val intervalHours: Long) {
    TWELVE_HOURS("12 hours", 12),
    DAILY("Daily", 24),
    WEEKLY("Weekly", 24 * 7);

    companion object {
        fun fromStored(value: String?): DriveBackupFrequency =
            entries.firstOrNull { it.name == value } ?: DAILY
    }
}

data class DriveAutoBackupState(
    val folderName: String? = null,
    val enabled: Boolean = false,
    val frequency: DriveBackupFrequency = DriveBackupFrequency.DAILY,
    val lastBackupAt: Long? = null,
    val lastError: String? = null,
    val isRunning: Boolean = false,
)

class DriveExistingBackupException(message: String) : IOException(message)

@Singleton
class DriveAutoBackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val backupRepository: BackupRepository,
) {
    private val prefs = context.getSharedPreferences(DRIVE_BACKUP_PREFS, Context.MODE_PRIVATE)
    private val mutableState = MutableStateFlow(readState())
    val state: StateFlow<DriveAutoBackupState> = mutableState.asStateFlow()

    private fun readState() = DriveAutoBackupState(
        folderName = prefs.getString("folder_name", null),
        enabled = prefs.getBoolean("enabled", false),
        frequency = DriveBackupFrequency.fromStored(prefs.getString("frequency", null)),
        lastBackupAt = prefs.getLong("last_backup_at", 0L).takeIf { it > 0L },
        lastError = prefs.getString("last_error", null),
    )

    private fun refreshState() {
        mutableState.value = readState().copy(isRunning = mutableState.value.isRunning)
    }

    /** Persist the user-selected document-tree grant for background access after reboot. */
    fun setBackupFolder(treeUri: Uri) {
        val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
            android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        context.contentResolver.takePersistableUriPermission(treeUri, flags)
        val folder = DocumentFile.fromTreeUri(context, treeUri)
            ?: throw IOException("Android could not open the selected Google Drive folder.")
        if (!folder.isDirectory || !folder.canWrite()) {
            throw IOException("Choose a folder that allows ForkWave to create and update files.")
        }
        prefs.edit()
            .putString("tree_uri", treeUri.toString())
            .putString("folder_name", folder.name?.takeIf { it.isNotBlank() } ?: "Selected Google Drive folder")
            .putBoolean("linked_existing_backup", false)
            .remove("last_error")
            .apply()
        refreshState()
        if (prefs.getBoolean("enabled", false)) {
            schedulePeriodicBackup()
            enqueueImmediateBackup()
        }
    }

    fun setFrequency(frequency: DriveBackupFrequency) {
        prefs.edit().putString("frequency", frequency.name).apply()
        refreshState()
        if (prefs.getBoolean("enabled", false)) schedulePeriodicBackup()
    }

    fun setEnabled(enabled: Boolean) {
        if (enabled && prefs.getString("tree_uri", null).isNullOrBlank()) {
            prefs.edit().putString("last_error", "Choose a Google Drive folder before enabling automatic backups.").apply()
            refreshState()
            return
        }
        prefs.edit().putBoolean("enabled", enabled).apply()
        refreshState()
        if (enabled) {
            schedulePeriodicBackup()
            enqueueImmediateBackup()
        } else {
            WorkManager.getInstance(context).cancelUniqueWork(DRIVE_BACKUP_WORK)
            WorkManager.getInstance(context).cancelUniqueWork(DRIVE_BACKUP_IMMEDIATE_WORK)
        }
    }

    fun disconnectFolder() {
        val saved = prefs.getString("tree_uri", null)
        prefs.edit()
            .remove("tree_uri")
            .remove("folder_name")
            .putBoolean("enabled", false)
            .putBoolean("linked_existing_backup", false)
            .remove("last_error")
            .apply()
        WorkManager.getInstance(context).cancelUniqueWork(DRIVE_BACKUP_WORK)
        WorkManager.getInstance(context).cancelUniqueWork(DRIVE_BACKUP_IMMEDIATE_WORK)
        if (!saved.isNullOrBlank()) {
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    Uri.parse(saved),
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }
        refreshState()
    }

    fun schedulePeriodicBackup() {
        if (prefs.getString("tree_uri", null).isNullOrBlank() || !prefs.getBoolean("enabled", false)) return
        val frequency = DriveBackupFrequency.fromStored(prefs.getString("frequency", null))
        val request = PeriodicWorkRequestBuilder<DriveAutoBackupWorker>(
            frequency.intervalHours, TimeUnit.HOURS,
        )
            .setConstraints(networkConstraints())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            DRIVE_BACKUP_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    private fun enqueueImmediateBackup() {
        val request = OneTimeWorkRequestBuilder<DriveAutoBackupWorker>()
            .setConstraints(networkConstraints())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            DRIVE_BACKUP_IMMEDIATE_WORK,
            ExistingWorkPolicy.KEEP,
            request,
        )
    }

    private fun networkConstraints() = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .setRequiresBatteryNotLow(true)
        .setRequiresStorageNotLow(true)
        .build()

    /** Create/update the same JSON file used by the existing manual Backup action. */
    suspend fun performBackup(allowOverwriteExisting: Boolean = false): String = withContext(Dispatchers.IO) {
        val treeUri = prefs.getString("tree_uri", null)?.takeIf { it.isNotBlank() }
            ?: throw IOException("Choose a Google Drive folder in Settings → Backup & Restore.")
        mutableState.value = readState().copy(isRunning = true)
        try {
            val folder = DocumentFile.fromTreeUri(context, Uri.parse(treeUri))
                ?: throw IOException("The selected folder is no longer available. Choose it again.")
            if (!folder.isDirectory || !folder.canWrite()) {
                throw IOException("ForkWave cannot write to the selected folder. Choose it again.")
            }

            val existing = folder.findFile(DRIVE_BACKUP_FILE_NAME)
            if (existing != null && !prefs.getBoolean("linked_existing_backup", false) && !allowOverwriteExisting) {
                throw DriveExistingBackupException(
                    "A ForkWave backup already exists in this folder. Restore it first, or tap Back up now to replace it.",
                )
            }

            val appVersion = runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }.getOrNull() ?: "unknown"
            // Byte-for-byte same BackupRepository JSON payload as manual Backup & Restore.
            val backupJson = backupRepository.buildBackup(appVersion)
            if (backupJson.isBlank()) throw IOException("ForkWave produced an empty backup.")

            val target = existing ?: folder.createFile("application/json", DRIVE_BACKUP_FILE_NAME)
                ?: throw IOException("Android could not create the backup file in the selected folder.")
            context.contentResolver.openOutputStream(target.uri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use {
                it.write(backupJson)
                it.flush()
            } ?: throw IOException("Android could not open the backup file for writing.")

            prefs.edit()
                .putBoolean("linked_existing_backup", true)
                .putLong("last_backup_at", System.currentTimeMillis())
                .remove("last_error")
                .apply()
            refreshState()
            DRIVE_BACKUP_FILE_NAME
        } catch (error: Exception) {
            prefs.edit().putString("last_error", error.message?.take(240) ?: "Google Drive backup failed.").apply()
            refreshState()
            throw error
        } finally {
            mutableState.value = readState().copy(isRunning = false)
        }
    }

    /** Reads and validates the selected folder's existing JSON backup for Restore. */
    suspend fun downloadBackup(): String = withContext(Dispatchers.IO) {
        val treeUri = prefs.getString("tree_uri", null)?.takeIf { it.isNotBlank() }
            ?: throw IOException("Choose a Google Drive folder in Settings → Backup & Restore.")
        mutableState.value = readState().copy(isRunning = true)
        try {
            val folder = DocumentFile.fromTreeUri(context, Uri.parse(treeUri))
                ?: throw IOException("The selected folder is no longer available. Choose it again.")
            val file = folder.findFile(DRIVE_BACKUP_FILE_NAME)
                ?: throw IOException("No ForkWave automatic backup was found in this folder.")
            val content = context.contentResolver.openInputStream(file.uri)?.bufferedReader(Charsets.UTF_8)?.use {
                it.readText()
            } ?: throw IOException("Android could not read the selected backup file.")

            when (backupRepository.checkBackup(content)) {
                is BackupCheck.Valid -> content
                BackupCheck.UnsupportedSchema ->
                    throw IOException("This backup was created by a newer ForkWave version. Update the app before restoring it.")
                BackupCheck.Invalid ->
                    throw IOException("The selected file is not a valid ForkWave backup.")
            }
        } catch (error: Exception) {
            prefs.edit().putString("last_error", error.message?.take(240) ?: "Google Drive restore failed.").apply()
            refreshState()
            throw error
        } finally {
            mutableState.value = readState().copy(isRunning = false)
        }
    }

    /** Only link an existing backup after Restore has been confirmed and applied successfully. */
    fun linkExistingBackupAfterRestore() {
        prefs.edit()
            .putBoolean("linked_existing_backup", true)
            .remove("last_error")
            .apply()
        refreshState()
    }

    fun recordWorkerFailure(message: String) {
        prefs.edit().putString("last_error", message.take(240)).apply()
        refreshState()
    }
}

class DriveAutoBackupWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        val manager = EntryPointAccessors.fromApplication(
            applicationContext,
            DriveAutoBackupWorkerEntryPoint::class.java,
        ).driveAutoBackupManager()
        return try {
            manager.performBackup()
            Result.success()
        } catch (error: DriveExistingBackupException) {
            // Don't permanently fail periodic work: a fresh install must restore
            // the existing backup or explicitly replace it before scheduled runs proceed.
            manager.recordWorkerFailure(error.message ?: "Restore the existing backup before automatic backups can replace it.")
            Result.success()
        } catch (error: IOException) {
            manager.recordWorkerFailure(error.message ?: "Drive backup failed; WorkManager will retry.")
            Result.retry()
        } catch (error: Exception) {
            Log.e("ForkWaveDriveBackup", "Automatic backup failed", error)
            manager.recordWorkerFailure(error.message ?: "Automatic Drive backup failed.")
            Result.failure()
        }
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface DriveAutoBackupWorkerEntryPoint {
    fun driveAutoBackupManager(): DriveAutoBackupManager
}
