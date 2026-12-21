package com.lastwave.app.data.backup

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.io.IOException

@EntryPoint
@InstallIn(SingletonComponent::class)
interface DriveAutoBackupWorkerEntryPoint {
    fun backupRepository(): BackupRepository
    fun driveAutoBackupManager(): DriveAutoBackupManager
}

/**
 * Writes the exact JSON produced by the existing manual Backup & Restore path.
 * Document-provider access is persisted when the user selects a Drive folder,
 * so WorkManager can update the same file without showing a picker each time.
 */
class DriveAutoBackupWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    companion object {
        const val KEY_MANUAL_REQUEST = "manual_backup_request"
    }


    override suspend fun doWork(): Result {
        val isManualRequest = inputData.getBoolean(KEY_MANUAL_REQUEST, false)
        val preferences = applicationContext.getSharedPreferences(
            DriveAutoBackupManager.PREFERENCES_NAME,
            Context.MODE_PRIVATE,
        )
        if (!isManualRequest && !preferences.getBoolean(DriveAutoBackupManager.KEY_ENABLED, false)) {
            return Result.success()
        }
        val treeUriText = preferences.getString(DriveAutoBackupManager.KEY_FOLDER_URI, null)
            ?: return Result.failure()
        val entryPoint = EntryPointAccessors.fromApplication(
            applicationContext,
            DriveAutoBackupWorkerEntryPoint::class.java,
        )
        val backupManager = entryPoint.driveAutoBackupManager()

        return try {
            val treeUri = Uri.parse(treeUriText)
            val root = DocumentFile.fromTreeUri(applicationContext, treeUri)
                ?: throw IOException("Google Drive folder is no longer available")
            if (!root.isDirectory || !root.canWrite()) {
                throw SecurityException("ForkWave no longer has write access to the selected Drive folder")
            }

            val packageInfo = applicationContext.packageManager.getPackageInfo(applicationContext.packageName, 0)
            val versionName = packageInfo.versionName ?: "unknown"
            val json = entryPoint.backupRepository().buildBackup(versionName)
            if (json.isBlank()) throw IOException("Backup data was empty")

            val existing = root.findFile(DriveAutoBackupManager.BACKUP_FILE_NAME)
            val target = existing ?: root.createFile(
                "application/json",
                DriveAutoBackupManager.BACKUP_FILE_NAME,
            ) ?: throw IOException("Could not create the backup file in Google Drive")

            val output = applicationContext.contentResolver.openOutputStream(target.uri, "wt")
                ?: throw IOException("Google Drive did not provide a writable output stream")
            output.bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write(json)
                writer.flush()
            }

            backupManager.recordBackupSuccess()
            Result.success()
        } catch (security: SecurityException) {
            backupManager.recordBackupError(security.message ?: "Drive permission was revoked")
            Result.failure()
        } catch (error: Exception) {
            backupManager.recordBackupError(error.localizedMessage ?: "Google Drive backup failed")
            if (runAttemptCount < 5) Result.retry() else Result.failure()
        }
    }
}
