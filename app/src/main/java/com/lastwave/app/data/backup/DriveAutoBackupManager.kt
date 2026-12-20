package com.lastwave.app.data.backup

import android.accounts.Account
import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.lastwave.app.BuildConfig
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
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class DriveAutoBackupState(
    val accountEmail: String? = null,
    val enabled: Boolean = false,
    /** 12 = every 12 hours, 24 = daily, 168 = weekly. */
    val intervalHours: Int = 24,
    val lastBackupAt: Long = 0L,
    val lastError: String? = null,
    val isRunning: Boolean = false,
)

@Singleton
class DriveAutoBackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val backupRepository: BackupRepository,
    private val httpClient: OkHttpClient,
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(readState())
    val state: StateFlow<DriveAutoBackupState> = _state.asStateFlow()

    fun setEnabled(enabled: Boolean) {
        if (enabled && _state.value.accountEmail.isNullOrBlank()) {
            setError("Choose a Google account before enabling automatic backup.")
            return
        }
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        refreshState()
        if (enabled) {
            schedulePeriodicWork()
            enqueueImmediateBackup()
        } else {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK_NAME)
            WorkManager.getInstance(context).cancelUniqueWork(IMMEDIATE_WORK_NAME)
        }
    }

    fun setIntervalHours(hours: Int) {
        if (hours !in ALLOWED_INTERVALS) return
        prefs.edit().putInt(KEY_INTERVAL_HOURS, hours).apply()
        refreshState()
        if (_state.value.enabled) schedulePeriodicWork()
    }

    fun setError(message: String?) {
        prefs.edit().putString(KEY_LAST_ERROR, message).apply()
        refreshState()
    }

    fun runNow() {
        if (_state.value.accountEmail.isNullOrBlank()) {
            setError("Choose a Google account first.")
            return
        }
        enqueueImmediateBackup()
    }

    fun disconnectAccount() {
        prefs.edit()
            .remove(KEY_ACCOUNT_EMAIL)
            .remove(KEY_FOLDER_ID)
            .remove(KEY_FILE_ID)
            .putBoolean(KEY_ENABLED, false)
            .apply()
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK_NAME)
        WorkManager.getInstance(context).cancelUniqueWork(IMMEDIATE_WORK_NAME)
        refreshState()
    }

    /**
     * Called only after the user completes Google's account picker and grants
     * Drive access. The access token is exchanged for an email identity and is
     * deliberately never persisted; WorkManager obtains a fresh token later.
     */
    suspend fun completeAccountAuthorization(accessToken: String) = withContext(Dispatchers.IO) {
        require(accessToken.isNotBlank()) { "Google did not return a Drive access token." }
        val request = Request.Builder()
            .url("https://www.googleapis.com/oauth2/v3/userinfo")
            .header("Authorization", "Bearer $accessToken")
            .header("Accept", "application/json")
            .build()
        val profile = executeJson(request)
        val email = profile.optString("email").trim()
        if (email.isBlank()) {
            throw IOException("Google account identity was not returned. Please select the account again.")
        }

        val previous = prefs.getString(KEY_ACCOUNT_EMAIL, null)
        val editor = prefs.edit().putString(KEY_ACCOUNT_EMAIL, email).remove(KEY_LAST_ERROR)
        if (!email.equals(previous, ignoreCase = true)) {
            editor.remove(KEY_FOLDER_ID).remove(KEY_FILE_ID)
        }
        editor.apply()
        refreshState()
        if (_state.value.enabled) {
            schedulePeriodicWork()
            enqueueImmediateBackup()
        }
    }

    suspend fun performBackup() {
        val email = prefs.getString(KEY_ACCOUNT_EMAIL, null)
            ?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Select a Google account in Settings → Backup & Restore.")

        _state.value = _state.value.copy(isRunning = true, lastError = null)
        prefs.edit().remove(KEY_LAST_ERROR).apply()
        try {
            withContext(Dispatchers.IO) {
                val authRequest = AuthorizationRequest.builder()
                    .setAccount(Account(email, GOOGLE_ACCOUNT_TYPE))
                    .setRequestedScopes(listOf(Scope(DRIVE_FILE_SCOPE)))
                    .build()
                val authResult = Identity.getAuthorizationClient(context).authorize(authRequest).await()
                if (authResult.hasResolution()) {
                    throw IllegalStateException(
                        "Google Drive needs you to reconnect the account. Tap Select Google account in settings."
                    )
                }
                val token = authResult.accessToken
                    ?.takeIf { it.isNotBlank() }
                    ?: throw IOException("Google did not return a Drive access token.")

                // This is exactly the same schema/content as the existing manual
                // Backup & Restore export. No downloaded audio or session cookies
                // are added by the Drive transport.
                val backupJson = backupRepository.buildBackup(BuildConfig.VERSION_NAME)
                val folderId = ensureBackupFolder(token)
                val fileId = findOrCreateBackupFile(token, folderId)
                uploadBackupFile(token, fileId, backupJson)
            }
            prefs.edit()
                .putLong(KEY_LAST_BACKUP_AT, System.currentTimeMillis())
                .remove(KEY_LAST_ERROR)
                .apply()
            refreshState()
        } catch (error: Exception) {
            prefs.edit().putString(KEY_LAST_ERROR, error.message ?: "Google Drive backup failed").apply()
            refreshState()
            throw error
        } finally {
            _state.value = _state.value.copy(isRunning = false)
        }
    }

    private fun ensureBackupFolder(token: String): String {
        prefs.getString(KEY_FOLDER_ID, null)?.takeIf { it.isNotBlank() }?.let { return it }
        val query = "name='$FOLDER_NAME' and mimeType='application/vnd.google-apps.folder' and trashed=false"
        val existing = listFiles(token, query).optJSONArray("files")
        val existingId = existing?.optJSONObject(0)?.optString("id")?.takeIf { it.isNotBlank() }
        if (existingId != null) {
            prefs.edit().putString(KEY_FOLDER_ID, existingId).apply()
            return existingId
        }

        val metadata = JSONObject()
            .put("name", FOLDER_NAME)
            .put("mimeType", "application/vnd.google-apps.folder")
        val request = driveRequest(token, "https://www.googleapis.com/drive/v3/files?fields=id")
            .post(metadata.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val id = executeJson(request).optString("id").takeIf { it.isNotBlank() }
            ?: throw IOException("Google Drive did not create the ForkWave Backups folder.")
        prefs.edit().putString(KEY_FOLDER_ID, id).apply()
        return id
    }

    private fun findOrCreateBackupFile(token: String, folderId: String): String {
        prefs.getString(KEY_FILE_ID, null)?.takeIf { it.isNotBlank() }?.let { return it }
        val query = "'$folderId' in parents and name='$BACKUP_FILE_NAME' and trashed=false"
        val files = listFiles(token, query).optJSONArray("files")
        val existingId = files?.optJSONObject(0)?.optString("id")?.takeIf { it.isNotBlank() }
        if (existingId != null) {
            prefs.edit().putString(KEY_FILE_ID, existingId).apply()
            return existingId
        }

        val metadata = JSONObject()
            .put("name", BACKUP_FILE_NAME)
            .put("mimeType", "application/json")
            .put("parents", JSONArray().put(folderId))
        val request = driveRequest(token, "https://www.googleapis.com/drive/v3/files?fields=id")
            .post(metadata.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val id = executeJson(request).optString("id").takeIf { it.isNotBlank() }
            ?: throw IOException("Google Drive did not create the backup file.")
        prefs.edit().putString(KEY_FILE_ID, id).apply()
        return id
    }

    private fun listFiles(token: String, query: String): JSONObject {
        val url = HttpUrl.Builder()
            .scheme("https")
            .host("www.googleapis.com")
            .addPathSegments("drive/v3/files")
            .addQueryParameter("q", query)
            .addQueryParameter("fields", "files(id,name,mimeType)")
            .addQueryParameter("pageSize", "10")
            .build()
        return executeJson(driveRequest(token, url.toString()).get().build())
    }

    private fun uploadBackupFile(token: String, fileId: String, content: String) {
        val url = "https://www.googleapis.com/upload/drive/v3/files/${URLEncoder.encode(fileId, "UTF-8")}?uploadType=media"
        val request = driveRequest(token, url)
            .patch(content.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        executeJson(request)
    }

    private fun driveRequest(token: String, url: String): Request.Builder =
        Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .header("User-Agent", "ForkWave-Android")

    private fun executeJson(request: Request): JSONObject {
        httpClient.newCall(request).execute().use { response ->
            val content = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("Google Drive returned HTTP ${response.code}: ${content.take(240)}")
            }
            return if (content.isBlank()) JSONObject() else JSONObject(content)
        }
    }

    private fun enqueueImmediateBackup() {
        val request = OneTimeWorkRequestBuilder<DriveAutoBackupWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            IMMEDIATE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    private fun schedulePeriodicWork() {
        val interval = _state.value.intervalHours.coerceIn(12, 168).toLong()
        val request = PeriodicWorkRequestBuilder<DriveAutoBackupWorker>(interval, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    private fun refreshState() {
        _state.value = readState().copy(isRunning = _state.value.isRunning)
    }

    private fun readState() = DriveAutoBackupState(
        accountEmail = prefs.getString(KEY_ACCOUNT_EMAIL, null),
        enabled = prefs.getBoolean(KEY_ENABLED, false),
        intervalHours = prefs.getInt(KEY_INTERVAL_HOURS, 24).let { if (it in ALLOWED_INTERVALS) it else 24 },
        lastBackupAt = prefs.getLong(KEY_LAST_BACKUP_AT, 0L),
        lastError = prefs.getString(KEY_LAST_ERROR, null),
        isRunning = false,
    )

    companion object {
        const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"
        const val USERINFO_EMAIL_SCOPE = "https://www.googleapis.com/auth/userinfo.email"
        const val OPENID_SCOPE = "openid"
        const val GOOGLE_ACCOUNT_TYPE = "com.google"
        const val ALLOWED_INTERVALS = listOf(12, 24, 168)

        private const val PREFS_NAME = "forkwave_drive_backup"
        private const val KEY_ACCOUNT_EMAIL = "account_email"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_INTERVAL_HOURS = "interval_hours"
        private const val KEY_LAST_BACKUP_AT = "last_backup_at"
        private const val KEY_LAST_ERROR = "last_error"
        private const val KEY_FOLDER_ID = "folder_id"
        private const val KEY_FILE_ID = "file_id"
        private const val FOLDER_NAME = "ForkWave Backups"
        private const val BACKUP_FILE_NAME = "ForkWave-auto-backup.json"
        private const val PERIODIC_WORK_NAME = "forkwave-drive-auto-backup"
        private const val IMMEDIATE_WORK_NAME = "forkwave-drive-auto-backup-now"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}

class DriveAutoBackupWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val entryPoint = EntryPointAccessors.fromApplication(
            applicationContext,
            DriveAutoBackupWorkerEntryPoint::class.java,
        )
        return try {
            entryPoint.driveAutoBackupManager().performBackup()
            Result.success()
        } catch (error: IOException) {
            Result.retry()
        } catch (error: Exception) {
            Result.failure()
        }
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface DriveAutoBackupWorkerEntryPoint {
    fun driveAutoBackupManager(): DriveAutoBackupManager
}
