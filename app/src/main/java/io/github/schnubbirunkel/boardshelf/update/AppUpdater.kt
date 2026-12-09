package io.github.schnubbirunkel.boardshelf.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import io.github.schnubbirunkel.boardshelf.BuildConfig
import io.github.schnubbirunkel.boardshelf.net.HttpException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** A release on GitHub that is newer than the installed app. */
data class AppRelease(
    val version: String,
    val notes: String,
    val apkUrl: String,
    val apkSize: Long,
    val pageUrl: String,
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: AppRelease) : UpdateState
    data class Downloading(val release: AppRelease, val progress: Float) : UpdateState
    data class ReadyToInstall(val release: AppRelease, val apk: File) : UpdateState
    /** [release] is set when the download failed (shown in the prompt), null when the check failed. */
    data class Failed(val message: String, val release: AppRelease? = null) : UpdateState
}

/**
 * Looks for a newer release of Boardshelf on GitHub, downloads its APK and hands it to the
 * system installer. Releases are signed with the same key, so they install over this version.
 */
class AppUpdater(private val context: Context, private val http: OkHttpClient) {

    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** The version the user chose to skip ("Später" on the prompt), so it is not offered again on its own. */
    var dismissedVersion: String?
        get() = prefs.getString("dismissed", null)
        set(v) = prefs.edit().putString("dismissed", v).apply()

    var autoCheck: Boolean
        get() = prefs.getBoolean("autoCheck", true)
        set(v) = prefs.edit().putBoolean("autoCheck", v).apply()

    val installedVersion: String get() = BuildConfig.VERSION_NAME.removeSuffix("-debug")

    /** Debug builds have their own app id; a release APK would not update them. */
    val supported: Boolean get() = !BuildConfig.DEBUG

    /** Runs once per app start (if enabled). Stays quiet on errors, e.g. when offline. */
    suspend fun checkInBackground() {
        if (!supported || !autoCheck || _state.value !is UpdateState.Idle) return
        check(quiet = true)
    }

    suspend fun check(quiet: Boolean = false) {
        if (_state.value is UpdateState.Checking || _state.value is UpdateState.Downloading) return
        _state.value = UpdateState.Checking
        _state.value = try {
            val release = fetchLatest()
            if (release != null && isNewer(release.version, installedVersion)) UpdateState.Available(release)
            else UpdateState.UpToDate
        } catch (e: Exception) {
            if (quiet) UpdateState.Idle else UpdateState.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /** "Später": hides the prompt; a skipped version is only offered again by a manual check. */
    fun dismiss() {
        (_state.value as? UpdateState.Available)?.let { dismissedVersion = it.release.version }
        if (_state.value !is UpdateState.Downloading) _state.value = UpdateState.Idle
    }

    /** Manual check from the settings: shows a skipped version again. */
    suspend fun checkNow() {
        dismissedVersion = null
        check(quiet = false)
    }

    suspend fun download(release: AppRelease) {
        if (_state.value is UpdateState.Downloading) return
        _state.value = UpdateState.Downloading(release, 0f)
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val target = File(dir, "Boardshelf-${release.version}.apk")
        _state.value = try {
            withContext(Dispatchers.IO) {
                val req = Request.Builder().url(release.apkUrl).header("Accept", "application/octet-stream").build()
                http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) throw HttpException(r.code, release.apkUrl)
                    val body = r.body ?: throw IOException("Empty body")
                    val total = body.contentLength().takeIf { it > 0 } ?: release.apkSize
                    body.byteStream().use { input ->
                        target.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            var lastReported = 0f
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                if (total > 0) {
                                    val p = (done.toFloat() / total).coerceIn(0f, 1f)
                                    if (p - lastReported >= 0.01f) {
                                        lastReported = p
                                        _state.value = UpdateState.Downloading(release, p)
                                    }
                                }
                            }
                        }
                    }
                    if (release.apkSize > 0 && target.length() != release.apkSize) throw IOException("Download incomplete")
                }
            }
            UpdateState.ReadyToInstall(release, target)
        } catch (e: Exception) {
            target.delete()
            UpdateState.Failed(e.message ?: e.javaClass.simpleName, release)
        }
    }

    /** True if Android lets Boardshelf install packages (Android 8+ asks once per app). */
    fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    fun installPermissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    fun installIntent(apk: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        @Suppress("DEPRECATION")
        return Intent(Intent.ACTION_INSTALL_PACKAGE)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
            .putExtra(Intent.EXTRA_RETURN_RESULT, false)
    }

    private suspend fun fetchLatest(): AppRelease? = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(LATEST_URL)
            .header("Accept", "application/vnd.github+json")
            .build()
        http.newCall(req).execute().use { r ->
            if (r.code == 404) return@withContext null
            if (!r.isSuccessful) throw HttpException(r.code, LATEST_URL)
            val json = JSONObject(r.body?.string() ?: return@withContext null)
            if (json.optBoolean("draft") || json.optBoolean("prerelease")) return@withContext null
            val version = json.optString("tag_name").removePrefix("v").trim()
            if (version.isEmpty()) return@withContext null
            val assets = json.optJSONArray("assets") ?: return@withContext null
            var apkUrl: String? = null
            var size = 0L
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name")
                if (name.endsWith(".apk") && !name.contains("debug")) {
                    apkUrl = a.optString("browser_download_url")
                    size = a.optLong("size")
                    break
                }
            }
            AppRelease(
                version = version,
                notes = json.optString("body").trim(),
                apkUrl = apkUrl ?: return@withContext null,
                apkSize = size,
                pageUrl = json.optString("html_url", RELEASES_URL),
            )
        }
    }

    companion object {
        const val LATEST_URL = "https://api.github.com/repos/Schnubbirunkel/Boardshelf/releases/latest"
        const val RELEASES_URL = "https://github.com/Schnubbirunkel/Boardshelf/releases"

        /** Compares dotted version numbers such as 1.10.0 and 1.9.2. */
        fun isNewer(candidate: String, installed: String): Boolean {
            val a = candidate.split('.', '-').map { it.toIntOrNull() ?: 0 }
            val b = installed.split('.', '-').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }
    }
}
