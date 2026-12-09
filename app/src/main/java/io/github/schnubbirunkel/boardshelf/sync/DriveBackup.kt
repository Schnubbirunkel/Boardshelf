package io.github.schnubbirunkel.boardshelf.sync

import android.app.PendingIntent
import android.content.Context
import android.os.Build
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import io.github.schnubbirunkel.boardshelf.data.Repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

enum class DriveBusy { UPLOAD, DOWNLOAD }

data class DriveState(
    val enabled: Boolean = false,
    val auto: Boolean = true,
    val busy: DriveBusy? = null,
    /** The backup on Drive, as last seen (null = none or not checked yet). */
    val remote: RemoteBackup? = null,
    /** A backup that another device uploaded and that this device has not loaded yet. */
    val newerRemote: RemoteBackup? = null,
    /** The user dismissed the prompt for this remote version ("later"). */
    val dismissedRemote: String? = null,
    /** Local changes that are not on Drive yet. */
    val dirty: Boolean = false,
    val lastUpload: Long = 0L,
    val needsReconnect: Boolean = false,
    val error: Throwable? = null,
)

/** Google needs the user's consent first – launch [intent] and call [DriveBackup.onConnected] afterwards. */
class DriveConsentNeeded(val intent: PendingIntent) : IOException("Google consent needed")

/** Google sign-in is not set up for this app (no OAuth client for package + signing key). */
class DriveSetupException(val code: Int) : IOException("Google sign-in not configured (code $code)")

/**
 * Backup of the whole collection to the hidden app folder of the user's Google Drive.
 *
 * Every device uploads its complete state (the same ZIP as the manual backup). To avoid that one device
 * silently overwrites what another one saved, a device only uploads automatically when the file on Drive
 * is still the one it uploaded or loaded itself. Otherwise the user is asked to load the newer state.
 */
class DriveBackup(
    private val context: Context,
    private val repo: Repository,
    http: OkHttpClient,
) {
    private val api = DriveApi(http)
    private val prefs = context.getSharedPreferences("drive", Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _state = MutableStateFlow(
        DriveState(
            enabled = prefs.getBoolean(K_ENABLED, false),
            auto = prefs.getBoolean(K_AUTO, true),
            dirty = prefs.getBoolean(K_DIRTY, false),
            lastUpload = prefs.getLong(K_LAST_UPLOAD, 0L),
        )
    )
    val state: StateFlow<DriveState> = _state.asStateFlow()

    val deviceId: String = prefs.getString(K_DEVICE, null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString(K_DEVICE, it).apply()
    }

    /** Drive version (modifiedTime) that this device uploaded or loaded last. */
    private var lastKnownRemote: String
        get() = prefs.getString(K_LAST_KNOWN, "") ?: ""
        set(v) { prefs.edit().putString(K_LAST_KNOWN, v).commit() }

    private val request = AuthorizationRequest.builder()
        .setRequestedScopes(listOf(Scope(SCOPE_APPDATA)))
        .build()

    // ------------------------------------------------------------------ auth

    /** Access token for Drive. Throws [DriveConsentNeeded] when the user has to agree first. */
    suspend fun token(): String {
        val result = try {
            Identity.getAuthorizationClient(context).authorize(request).await()
        } catch (e: ApiException) {
            if (e.statusCode == CommonStatusCodes.DEVELOPER_ERROR) throw DriveSetupException(e.statusCode)
            throw IOException("Google: ${CommonStatusCodes.getStatusCodeString(e.statusCode)}", e)
        }
        if (result.hasResolution()) throw DriveConsentNeeded(requireNotNull(result.pendingIntent))
        return result.accessToken ?: throw IOException("Google: no access token")
    }

    /** Called after the user connected their Google account. */
    fun onConnected() {
        prefs.edit().putBoolean(K_ENABLED, true).apply()
        _state.update { it.copy(enabled = true, needsReconnect = false, error = null) }
        scope.launch {
            val remote = runCatching { refresh() }.getOrNull()
            // first device: put the collection on Drive right away, so the other device can load it
            if (remote == null && _state.value.error == null) runCatching { upload(force = false) }
        }
    }

    fun disconnect() {
        prefs.edit().putBoolean(K_ENABLED, false).apply()
        _state.update { DriveState(enabled = false, auto = it.auto, dirty = it.dirty, lastUpload = it.lastUpload) }
    }

    fun setAuto(auto: Boolean) {
        prefs.edit().putBoolean(K_AUTO, auto).apply()
        _state.update { it.copy(auto = auto) }
    }

    fun dismissNewer() = _state.update { it.copy(dismissedRemote = it.newerRemote?.modifiedTime) }

    fun clearError() = _state.update { it.copy(error = null) }

    // ------------------------------------------------------------------ change tracking

    @Volatile private var quiet = false

    /**
     * Runs a change that only concerns this device (e.g. how the boxes are spread over the boards of
     * this screen) without marking the collection as changed, so it is not uploaded on its own.
     */
    suspend fun <T> withoutUpload(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        quiet = true
        try {
            val r = block()
            // Room reports changes asynchronously after the transaction – give it time while still quiet
            kotlinx.coroutines.delay(2000)
            r
        } finally {
            quiet = false
        }
    }

    /** Something in the collection changed (called by the database observer). */
    fun markDirty() {
        if (quiet || _state.value.dirty) return
        prefs.edit().putBoolean(K_DIRTY, true).apply()
        _state.update { it.copy(dirty = true) }
    }

    private fun setDirty(dirty: Boolean) {
        prefs.edit().putBoolean(K_DIRTY, dirty).commit()
        _state.update { it.copy(dirty = dirty) }
    }

    /** App went to the background: upload the changes soon (WorkManager, needs network). */
    fun onBackground() {
        val s = _state.value
        if (!s.enabled || !s.auto || !s.dirty || s.needsReconnect) return
        val work = OneTimeWorkRequestBuilder<DriveBackupWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(15, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, work)
    }

    /** App came to the foreground: look whether another device saved a newer state. */
    fun onForeground() {
        if (!_state.value.enabled || _state.value.busy != null) return
        scope.launch { runCatching { refresh() } }
    }

    // ------------------------------------------------------------------ drive

    /** Reads the backup's metadata from Drive and updates [state]. */
    suspend fun refresh(): RemoteBackup? = guarded {
        val remote = api.find(token(), FILE_NAME)
        _state.update {
            it.copy(
                remote = remote,
                newerRemote = remote?.takeIf { r -> isForeignNewer(r, deviceId, lastKnownRemote) },
                error = null,
            )
        }
        remote
    }

    /**
     * Uploads the collection. Without [force] nothing is uploaded when another device saved a newer
     * state in the meantime (returns false and sets [DriveState.newerRemote]).
     */
    suspend fun upload(force: Boolean): Boolean = mutex.withLock {
        guarded {
            val token = token()
            val remote = api.find(token, FILE_NAME)
            if (!force && remote != null && isForeignNewer(remote, deviceId, lastKnownRemote)) {
                _state.update { it.copy(remote = remote, newerRemote = remote) }
                return@guarded false
            }
            _state.update { it.copy(busy = DriveBusy.UPLOAD) }
            val tmp = File(context.cacheDir, "drive_upload.zip")
            val wasDirty = _state.value.dirty
            setDirty(false) // changes made during the upload mark it dirty again
            try {
                tmp.outputStream().use { repo.exportBackup(it) }
                val props = mapOf(
                    "deviceId" to deviceId,
                    "deviceName" to deviceName(),
                    "games" to repo.db.games().count().toString(),
                )
                val result = api.upload(token, FILE_NAME, tmp, remote?.id, props)
                lastKnownRemote = result.modifiedTime
                val now = System.currentTimeMillis()
                prefs.edit().putLong(K_LAST_UPLOAD, now).apply()
                _state.update { it.copy(remote = result, newerRemote = null, lastUpload = now) }
                true
            } catch (e: Exception) {
                if (wasDirty) setDirty(true)
                throw e
            } finally {
                tmp.delete()
                _state.update { it.copy(busy = null) }
            }
        }
    }

    /** Replaces the local collection with the backup on Drive. The app has to be restarted afterwards. */
    suspend fun restore(): Unit = mutex.withLock {
        guarded {
            val token = token()
            val remote = api.find(token, FILE_NAME) ?: throw IOException("No backup on Google Drive")
            _state.update { it.copy(busy = DriveBusy.DOWNLOAD) }
            val tmp = File(context.cacheDir, "drive_download.zip")
            try {
                api.download(token, remote.id, tmp)
                tmp.inputStream().use { repo.importBackup(it) }
                lastKnownRemote = remote.modifiedTime
                setDirty(false)
                _state.update { it.copy(remote = remote, newerRemote = null) }
            } finally {
                tmp.delete()
                _state.update { it.copy(busy = null) }
            }
        }
    }

    private suspend fun <T> guarded(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: DriveConsentNeeded) {
            _state.update { it.copy(needsReconnect = true, error = null) }
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(error = e) }
            throw e
        }
    }

    private fun deviceName(): String {
        val m = Build.MODEL.orEmpty()
        val brand = Build.MANUFACTURER.orEmpty().replaceFirstChar { it.uppercase() }
        return if (m.startsWith(brand, ignoreCase = true)) m else "$brand $m".trim()
    }

    companion object {
        const val FILE_NAME = "boardshelf-backup.zip"
        const val SCOPE_APPDATA = "https://www.googleapis.com/auth/drive.appdata"
        const val WORK_NAME = "drive-backup"
        private const val K_ENABLED = "enabled"
        private const val K_AUTO = "auto"
        private const val K_DIRTY = "dirty"
        private const val K_DEVICE = "deviceId"
        private const val K_LAST_KNOWN = "lastKnownRemote"
        private const val K_LAST_UPLOAD = "lastUpload"
    }
}
