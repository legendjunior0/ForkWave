package com.lastwave.app.data.backup

import android.accounts.Account
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.Scope
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

private const val DRIVE_BACKUP_PREFS = "forkwave_drive_auto_backup"
private const val DRIVE_BACKUP_WORK = "forkwave_google_drive_auto_backup"
private const val DRIVE_BACKUP_IMMEDIATE_WORK = "forkwave_google_drive_backup_now"
private const val DRIVE_BACKUP_FILE_NAME = "ForkWave-auto-backup.json"
private const val DRIVE_APPDATA_SCOPE = "https://www.googleapis.com/auth/drive.appdata"
private const val GOOGLE_ACCOUNT_TYPE = "com.google"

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
private class DriveUnauthorizedException : IOException("Google Drive refused the access token.")
private class DriveFileMissingException : IOException("The existing Drive backup no longer exists.")
class DriveExistingBackupException(message: String) : IOException(message)
private class DriveHttpException(val statusCode: Int, message: String) : IOException(message)

@Singleton
class DriveAutoBackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val backupRepository: BackupRepository,
    private val httpClient: OkHttpClient,
) {
    private val prefs = context.getSharedPreferences(DRIVE_BACKUP_PREFS, Context.MODE_PRIVATE)
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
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

    /** Called after the account chooser and Drive app-data consent have completed. */
    suspend fun acceptAccountSelection(authorizationResult: AuthorizationResult) = withContext(Dispatchers.IO) {
        if (authorizationResult.hasResolution()) {
            throw IOException("Google Drive permission was not completed. Choose the account and approve access.")
        }
        val token = authorizationResult.accessToken?.takeIf { it.isNotBlank() }
            ?: throw IOException("Google did not return a Drive access token.")
        val user = getGoogleUser(token)
        val email = user.optString("emailAddress").trim()
        if (email.isBlank()) throw IOException("Google did not return the selected account.")

        prefs.edit()
            .putString("account_email", email)
            .putString("account_name", user.optString("displayName").takeIf { it.isNotBlank() })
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

    /** Stops scheduling locally and best-effort revokes ForkWave's Drive permission. */
    fun disconnectAccount() {
        val email = prefs.getString("account_email", null)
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
        if (!email.isNullOrBlank()) {
            backgroundScope.launch { revokeDriveAccess(email) }
        }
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
        .setRequiresBatteryNotLow(true)
        .setRequiresStorageNotLow(true)
        .build()

    /** Used by both the manual action and the scheduled worker. */
    suspend fun performBackup(allowOverwriteExisting: Boolean = false): String = withContext(Dispatchers.IO) {
        val email = prefs.getString("account_email", null)?.takeIf { it.isNotBlank() }
            ?: throw DriveAuthorizationRequiredException("Choose a Google account in Settings → Backup & Restore.")
        mutableState.value = readState().copy(isRunning = true)
        try {
            val appVersion = runCatching {
                context.packageManager.getPackageInfo(context.packageName, 0).versionName
            }.getOrNull() ?: "unknown"
            // This is byte-for-byte the same JSON payload as the existing manual Backup action.
            val backupJson = backupRepository.buildBackup(appVersion)
            if (backupJson.isBlank()) throw IOException("ForkWave produced an empty backup.")

            withFreshDriveToken(email) { token ->
                val fileId = uploadBackup(token, backupJson, allowOverwriteExisting)
                prefs.edit()
                    .putString("drive_file_id", fileId)
                    .putLong("last_backup_at", System.currentTimeMillis())
                    .remove("last_error")
                    .apply()
            }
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

    /** Downloads and validates the same JSON payload used by manual Restore. */
    suspend fun downloadBackup(): String = withContext(Dispatchers.IO) {
        val email = prefs.getString("account_email", null)?.takeIf { it.isNotBlank() }
            ?: throw DriveAuthorizationRequiredException("Choose a Google account in Settings → Backup & Restore.")
        mutableState.value = readState().copy(isRunning = true)
        try {
            withFreshDriveToken(email) { token ->
                val fileId = prefs.getString("drive_file_id", null)?.takeIf { it.isNotBlank() }
                    ?: findBackupFile(token)
                    ?: throw IOException("No ForkWave automatic backup was found in this Google account.")
                val url = "https://www.googleapis.com/drive/v3/files/${Uri.encode(fileId)}"
                    .toHttpUrl().newBuilder()
                    .addQueryParameter("alt", "media")
                    .build()
                val request = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .header("User-Agent", "ForkWave-Android")
                    .get()
                    .build()
                val content = execute(request).use { response ->
                    response.body?.string().orEmpty()
                }
                when (backupRepository.checkBackup(content)) {
                    is BackupCheck.Valid -> content
                    BackupCheck.UnsupportedSchema ->
                        throw IOException("This Drive backup was created by a newer ForkWave version. Update the app before restoring it.")
                    BackupCheck.Invalid ->
                        throw IOException("The file in Google Drive is not a valid ForkWave backup.")
                }
            }
        } catch (error: Exception) {
            prefs.edit().putString("last_error", error.message?.take(240) ?: "Google Drive restore failed.").apply()
            refreshState()
            throw error
        } finally {
            mutableState.value = readState().copy(isRunning = false)
        }
    }

    /** Link the remote file only after the user has confirmed and completed Restore. */
    suspend fun linkExistingBackupAfterRestore() = withContext(Dispatchers.IO) {
        val email = prefs.getString("account_email", null)?.takeIf { it.isNotBlank() }
            ?: throw DriveAuthorizationRequiredException("Choose a Google account before linking this backup.")
        val fileId = withFreshDriveToken(email) { token ->
            findBackupFile(token)
                ?: throw IOException("The restored ForkWave backup is no longer in this Google account.")
        }
        prefs.edit().putString("drive_file_id", fileId).remove("last_error").apply()
        refreshState()
    }

    fun recordWorkerFailure(message: String) {
        prefs.edit().putString("last_error", message.take(240)).apply()
        refreshState()
    }

    private fun buildAuthorizationRequest(email: String? = null): AuthorizationRequest =
        AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(DRIVE_APPDATA_SCOPE)))
            .apply { if (email != null) setAccount(Account(email, GOOGLE_ACCOUNT_TYPE)) }
            .build()

    private suspend fun authorizeAccount(email: String): String {
        val result = Identity.getAuthorizationClient(context)
            .authorize(buildAuthorizationRequest(email))
            .await()
        if (result.hasResolution()) {
            throw DriveAuthorizationRequiredException(
                "Google Drive access needs attention. Reconnect your Google account in Settings → Backup & Restore.",
            )
        }
        return result.accessToken?.takeIf { it.isNotBlank() }
            ?: throw DriveAuthorizationRequiredException("Could not obtain Google Drive access. Reconnect your account.")
    }

    /** Play services can cache an expired token; clear it and retry once if Drive returns 401. */
    private suspend fun <T> withFreshDriveToken(email: String, block: (String) -> T): T {
        val firstToken = authorizeAccount(email)
        return try {
            block(firstToken)
        } catch (unauthorized: DriveUnauthorizedException) {
            runCatching {
                Identity.getAuthorizationClient(context)
                    .clearToken(ClearTokenRequest.builder().setToken(firstToken).build())
                    .await()
            }
            try {
                block(authorizeAccount(email))
            } catch (_: DriveUnauthorizedException) {
                throw DriveAuthorizationRequiredException(
                    "Google Drive access is no longer valid. Reconnect your Google account in Settings → Backup & Restore.",
                )
            }
        }
    }

    private fun getGoogleUser(accessToken: String): JSONObject {
        val url = "https://www.googleapis.com/drive/v3/about".toHttpUrl().newBuilder()
            .addQueryParameter("fields", "user(emailAddress,displayName)")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .header("User-Agent", "ForkWave-Android")
            .get()
            .build()
        execute(request).use { response ->
            return JSONObject(response.body?.string().orEmpty()).optJSONObject("user")
                ?: throw IOException("Google did not return the selected account.")
        }
    }

    private fun findBackupFile(token: String): String? {
        val url = "https://www.googleapis.com/drive/v3/files".toHttpUrl().newBuilder()
            .addQueryParameter("spaces", "appDataFolder")
            .addQueryParameter("q", "name = '$DRIVE_BACKUP_FILE_NAME' and trashed = false")
            .addQueryParameter("fields", "files(id,name,modifiedTime,size)")
            .addQueryParameter("pageSize", "10")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("User-Agent", "ForkWave-Android")
            .get()
            .build()
        execute(request).use { response ->
            val files = JSONObject(response.body?.string().orEmpty()).optJSONArray("files") ?: return null
            return files.optJSONObject(0)?.optString("id")?.takeIf { it.isNotBlank() }
        }
    }

    private fun uploadBackup(accessToken: String, content: String, allowOverwriteExisting: Boolean): String {
        var fileId = prefs.getString("drive_file_id", null)
        if (fileId.isNullOrBlank()) {
            fileId = findBackupFile(accessToken)
            if (!fileId.isNullOrBlank() && !allowOverwriteExisting) {
                throw DriveExistingBackupException(
                    "A ForkWave backup already exists in this Google account. Restore it first, or tap Back up now to replace it.",
                )
            }
        }

        val bytes = content.toByteArray(Charsets.UTF_8)
        val metadata = JSONObject()
            .put("name", DRIVE_BACKUP_FILE_NAME)
            .put("mimeType", "application/json")
            .put("parents", JSONArray().put("appDataFolder"))
            .put("description", "Automatic settings and library backup created by ForkWave.")
        val mediaType = "application/json; charset=UTF-8".toMediaType()

        // Drive limits simple and multipart uploads to 5 MB. Larger settings/playlists
        // backups use a resumable session, which is more reliable on mobile networks.
        if (bytes.size > 5 * 1024 * 1024) {
            return try {
                uploadResumable(accessToken, bytes, metadata, fileId)
            } catch (_: DriveFileMissingException) {
                // The cached file was deleted from Drive after the last run. Start a
                // new resumable create rather than leaving future backups permanently broken.
                prefs.edit().remove("drive_file_id").apply()
                uploadResumable(accessToken, bytes, metadata, null)
            }
        }

        if (!fileId.isNullOrBlank()) {
            val updateUrl = "https://www.googleapis.com/upload/drive/v3/files/${Uri.encode(fileId)}"
                .toHttpUrl().newBuilder()
                .addQueryParameter("uploadType", "media")
                .addQueryParameter("fields", "id")
                .build()
            val update = Request.Builder()
                .url(updateUrl)
                .header("Authorization", "Bearer $accessToken")
                .header("User-Agent", "ForkWave-Android")
                .patch(bytes.toRequestBody(mediaType))
                .build()
            try {
                execute(update).use { return fileId }
            } catch (_: DriveFileMissingException) {
                prefs.edit().remove("drive_file_id").apply()
            }
        }

        val multipartBody = MultipartBody.Builder()
            .setType("multipart/related".toMediaType())
            .addPart(metadata.toString().toRequestBody("application/json; charset=UTF-8".toMediaType()))
            .addPart(bytes.toRequestBody(mediaType))
            .build()
        val createUrl = "https://www.googleapis.com/upload/drive/v3/files".toHttpUrl().newBuilder()
            .addQueryParameter("uploadType", "multipart")
            .addQueryParameter("fields", "id,name,modifiedTime,size")
            .build()
        val create = Request.Builder()
            .url(createUrl)
            .header("Authorization", "Bearer $accessToken")
            .header("User-Agent", "ForkWave-Android")
            .post(multipartBody)
            .build()
        execute(create).use { response ->
            val id = JSONObject(response.body?.string().orEmpty()).optString("id")
            if (id.isBlank()) throw IOException("Google Drive did not return a backup file ID.")
            return id
        }
    }

    /** Creates/updates the same JSON file using Drive's resumable upload protocol. */
    private fun uploadResumable(
        accessToken: String,
        bytes: ByteArray,
        metadata: JSONObject,
        existingFileId: String?,
    ): String {
        val base = if (existingFileId.isNullOrBlank()) {
            "https://www.googleapis.com/upload/drive/v3/files"
        } else {
            "https://www.googleapis.com/upload/drive/v3/files/${Uri.encode(existingFileId)}"
        }
        val initiateUrl = base.toHttpUrl().newBuilder()
            .addQueryParameter("uploadType", "resumable")
            .addQueryParameter("fields", "id,name,modifiedTime,size")
            .build()
        val initiateBody = if (existingFileId.isNullOrBlank()) {
            metadata.toString().toRequestBody("application/json; charset=UTF-8".toMediaType())
        } else {
            ByteArray(0).toRequestBody(null)
        }
        val initiate = Request.Builder()
            .url(initiateUrl)
            .header("Authorization", "Bearer $accessToken")
            .header("User-Agent", "ForkWave-Android")
            .header("X-Upload-Content-Type", "application/json")
            .header("X-Upload-Content-Length", bytes.size.toString())
            .method(if (existingFileId.isNullOrBlank()) "POST" else "PATCH", initiateBody)
            .build()

        val sessionUrl = execute(initiate).use { response ->
            response.header("Location")
                ?: throw IOException("Google Drive did not return a resumable upload session.")
        }
        // The API accepts the complete file in one PUT when there is no fixed
        // request-time limit. WorkManager can retry the job if the network drops.
        val upload = Request.Builder()
            .url(sessionUrl)
            .header("User-Agent", "ForkWave-Android")
            .put(bytes.toRequestBody("application/json".toMediaType()))
            .build()
        execute(upload).use { response ->
            val id = JSONObject(response.body?.string().orEmpty())
                .optString("id")
                .ifBlank { existingFileId.orEmpty() }
            if (id.isBlank()) throw IOException("Google Drive did not return a backup file ID.")
            return id
        }
    }

    private fun execute(request: Request): okhttp3.Response {
        val response = httpClient.newCall(request).execute()
        if (response.isSuccessful) return response
        response.use {
            when (it.code) {
                401 -> throw DriveUnauthorizedException()
                404 -> throw DriveFileMissingException()
                in 500..599 -> throw IOException("Google Drive is having trouble (HTTP ${it.code}).")
                else -> {
                    val message = runCatching {
                        JSONObject(it.body?.string().orEmpty())
                            .optJSONObject("error")?.optString("message")
                    }.getOrNull()?.takeIf { it.isNotBlank() }
                    throw DriveHttpException(it.code, message ?: "Google Drive said no (HTTP ${it.code}).")
                }
            }
        }
    }

    private suspend fun revokeDriveAccess(email: String) {
        runCatching {
            val request = RevokeAccessRequest.builder()
                .setAccount(Account(email, GOOGLE_ACCOUNT_TYPE))
                .setScopes(listOf(Scope(DRIVE_APPDATA_SCOPE)))
                .build()
            Identity.getAuthorizationClient(context).revokeAccess(request).await()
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
        } catch (error: DriveExistingBackupException) {
            // Keep periodic WorkManager execution alive. A fresh install must restore
            // the existing appDataFolder backup before future scheduled runs overwrite it.
            manager.recordWorkerFailure(error.message ?: "Restore the existing backup before automatic backups can replace it.")
            Result.success()
        } catch (error: DriveHttpException) {
            manager.recordWorkerFailure(error.message ?: "Google Drive rejected the backup.")
            if (error.statusCode == 429 ||
                (error.statusCode == 403 && error.message.orEmpty().contains("rate", ignoreCase = true))
            ) Result.retry() else Result.failure()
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
