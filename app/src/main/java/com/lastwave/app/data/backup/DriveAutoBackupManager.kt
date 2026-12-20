package com.lastwave.app.data.backup

import android.accounts.Account
import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.CoroutineWorker
import android.net.Uri
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.WorkerParameters
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.AuthorizationRequest.Prompt
import com.google.android.gms.common.api.Scope
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

private const val DRIVE_BACKUP_PREFS = "forkwave_drive_auto_backup"
private const val DRIVE_BACKUP_WORK = "forkwave_google_drive_auto_backup"
private const val DRIVE_BACKUP_IMMEDIATE_WORK = "forkwave_google_drive_backup_now"
private const val DRIVE_BACKUP_FILE_NAME = "ForkWave-auto-backup.json"
private const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"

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
    val accountEmail: String? = null,
    val accountName: String? = null,
    val enabled: Boolean = false,
    val frequency: DriveBackupFrequency = DriveBackupFrequency.DAILY,
    val lastBackupAt: Long? = null,
    val lastError: String? = null,
    val isRunning: Boolean = false,
)

class DriveAuthorizationRequiredException(message: String) : IOException(message)

@Singleton
class DriveAutoBackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val backupRepository: BackupRepository,
    private val httpClient: OkHttpClient,
) {
    private val prefs = context.getSharedPreferences(DRIVE_BACKUP_PREFS, Context.MODE_PRIVATE)
    private val mutableState = MutableStateFlow(readState())
    val state: StateFlow<DriveAutoBackupState> = mutableState.asStateFlow()

    private fun readState() = DriveAutoBackupState(
        accountEmail = prefs.getString("account_email", null),
        accountName = prefs.getString("account_name", null),
        enabled = prefs.getBoolean("enabled", false),
        frequency = DriveBackupFrequency.fromStored(prefs.getString("frequency", null)),
        lastBackupAt = prefs.getLong("last_backup_at", 0L).takeIf { it > 0L },
        lastError = prefs.getString("last_error", null),
    )

    private fun refreshState() {
        mutableState.value = readState().copy(isRunning = mutableState.value.isRunning)
    }

    /** Called only after the foreground account chooser has granted Drive + profile scopes. */
    suspend fun acceptAccountSelection(authorizationResult: AuthorizationResult) = withContext(Dispatchers.IO) {
        if (authorizationResult.hasResolution()) {
            throw IOException("Google still needs permission. Choose the account again and approve Drive access.")
        }
        val token = authorizationResult.accessToken?.takeIf { it.isNotBlank() }
            ?: throw IOException("Google did not return a Drive access token.")
        val user = getGoogleUser(token)
        val email = user.optString("email").trim()
        if (email.isBlank()) throw IOException("Google did not return the selected account email.")

        prefs.edit()
            .putString("account_email", email)
            .putString("account_name", user.optString("name").takeIf { it.isNotBlank() })
            .remove("drive_file_id")
            .remove("last_error")
            .apply()
        refreshState()
        if (prefs.getBoolean("enabled", false)) schedulePeriodicBackup()
    }

    fun setFrequency(frequency: DriveBackupFrequency) {
        prefs.edit().putString("frequency", frequency.name).apply()
        refreshState()
        if (prefs.getBoolean("enabled", false)) schedulePeriodicBackup()
    }

    fun setEnabled(enabled: Boolean) {
        if (enabled && prefs.getString("account_email", null).isNullOrBlank()) {
            prefs.edit().putString("last_error", "Choose a Google account before enabling automatic backups.").apply()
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

    fun disconnectAccount() {
        prefs.edit()
            .remove("account_email")
            .remove("account_name")
            .remove("drive_file_id")
            .putBoolean("enabled", false)
            .remove("last_error")
            .apply()
        WorkManager.getInstance(context).cancelUniqueWork(DRIVE_BACKUP_WORK)
        WorkManager.getInstance(context).cancelUniqueWork(DRIVE_BACKUP_IMMEDIATE_WORK)
        refreshState()
    }

    fun refresh() = refreshState()

    fun schedulePeriodicBackup() {
        if (prefs.getString("account_email", null).isNullOrBlank() || !prefs.getBoolean("enabled", false)) return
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
        .build()

    /** Used by both the manual "Back up now" action and the scheduled worker. */
    suspend fun performBackup(): String = withContext(Dispatchers.IO) {
        val email = prefs.getString("account_email", null)?.takeIf { it.isNotBlank() }
            ?: throw DriveAuthorizationRequiredException("Choose a Google account in Settings → Backup & Restore.")

        mutableState.value = readState().copy(isRunning = true)
        try {
            val request = AuthorizationRequest.builder()
                .setAccount(Account(email, "com.google"))
                .setRequestedScopes(listOf(Scope(DRIVE_FILE_SCOPE), Scope("email"), Scope("profile")))
                .build()
            val authorization = Identity.getAuthorizationClient(context).authorize(request).await()
            if (authorization.hasResolution()) {
                throw DriveAuthorizationRequiredException(
                    "Google Drive access needs attention. Reconnect your Google account in Settings → Backup & Restore.",
                )
            }
            val accessToken = authorization.accessToken?.takeIf { it.isNotBlank() }
                ?: throw DriveAuthorizationRequiredException("Could not refresh Google Drive access. Reconnect your account.")

            val appVersion = runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }.getOrNull() ?: "unknown"
            // Exactly the same JSON payload used by the existing manual Backup action.
            val backupJson = backupRepository.buildBackup(appVersion)
            if (backupJson.isBlank()) throw IOException("ForkWave produced an empty backup.")

            val fileId = uploadBackup(accessToken, backupJson)
            prefs.edit()
                .putString("drive_file_id", fileId)
                .putLong("last_backup_at", System.currentTimeMillis())
                .remove("last_error")
                .apply()
            refreshState()
            DRIVE_BACKUP_FILE_NAME
        } catch (error: Exception) {
            val safeMessage = error.message?.take(240) ?: "Google Drive backup failed."
            prefs.edit().putString("last_error", safeMessage).apply()
            refreshState()
            throw error
        } finally {
            mutableState.value = readState().copy(isRunning = false)
        }
    }

    fun recordWorkerFailure(message: String) {
        prefs.edit().putString("last_error", message.take(240)).apply()
        refreshState()
    }

    private fun getGoogleUser(accessToken: String): JSONObject {
        val request = Request.Builder()
            .url("https://www.googleapis.com/oauth2/v2/userinfo")
            .header("Authorization", "Bearer $accessToken")
            .header("User-Agent", "ForkWave-Android")
            .get()
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Could not read the selected Google account (HTTP ${response.code}).")
            return JSONObject(response.body?.string().orEmpty())
        }
    }

    private fun uploadBackup(accessToken: String, content: String): String {
        val currentFileId = prefs.getString("drive_file_id", null)
        if (!currentFileId.isNullOrBlank()) {
            val updateUrl = "https://www.googleapis.com/upload/drive/v3/files/${Uri.encode(currentFileId)}?uploadType=media&fields=id"
            val update = Request.Builder()
                .url(updateUrl)
                .header("Authorization", "Bearer $accessToken")
                .header("User-Agent", "ForkWave-Android")
                .patch(content.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            httpClient.newCall(update).execute().use { response ->
                if (response.isSuccessful) return currentFileId
                if (response.code != 404) {
                    if (response.code == 401) throw DriveAuthorizationRequiredException("Google Drive authorization expired. Reconnect your account.")
                    throw IOException("Google Drive update failed (HTTP ${response.code}).")
                }
            }
            prefs.edit().remove("drive_file_id").apply()
        }

        val boundary = "forkwave_${UUID.randomUUID().toString().replace("-", "")}"
        val metadata = JSONObject()
            .put("name", DRIVE_BACKUP_FILE_NAME)
            .put("mimeType", "application/json")
            .put("description", "Automatic settings and library backup created by ForkWave.")
            .toString()
        val multipart = buildString {
            append("--").append(boundary).append("\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(metadata).append("\r\n")
            append("--").append(boundary).append("\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(content).append("\r\n")
            append("--").append(boundary).append("--\r\n")
        }
        val create = Request.Builder()
            .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id")
            .header("Authorization", "Bearer $accessToken")
            .header("User-Agent", "ForkWave-Android")
            .post(multipart.toRequestBody("multipart/related; boundary=$boundary".toMediaType()))
            .build()
        httpClient.newCall(create).execute().use { response ->
            if (!response.isSuccessful) {
                if (response.code == 401) throw DriveAuthorizationRequiredException("Google Drive authorization expired. Reconnect your account.")
                throw IOException("Google Drive upload failed (HTTP ${response.code}).")
            }
            val id = JSONObject(response.body?.string().orEmpty()).optString("id")
            if (id.isBlank()) throw IOException("Google Drive did not return a backup file ID.")
            return id
        }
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
        } catch (error: DriveAuthorizationRequiredException) {
            manager.recordWorkerFailure(error.message ?: "Reconnect your Google account to continue backups.")
            Result.failure()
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
