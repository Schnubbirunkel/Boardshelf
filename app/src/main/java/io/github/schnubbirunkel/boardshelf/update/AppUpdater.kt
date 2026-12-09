package io.github.schnubbirunkel.boardshelf.update

import android.content.Context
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
    data class Failed(val message: String) : UpdateState
}

/**
 * Looks for a newer release of Boardshelf on GitHub. The APK itself is downloaded by the
 * browser and installed by the system, so the app needs no install permission of its own
 * (an app that installs packages itself is flagged by Play Protect when sideloaded).
 * Releases are signed with the same key, so they install over this version.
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
        if (_state.value is UpdateState.Checking) return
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
        _state.value = UpdateState.Idle
    }

    /** The download was handed to the browser: close the prompt, but offer it again next start if not installed. */
    fun downloadStarted() {
        _state.value = UpdateState.Idle
    }

    /** Manual check from the settings: shows a skipped version again. */
    suspend fun checkNow() {
        dismissedVersion = null
        check(quiet = false)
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
