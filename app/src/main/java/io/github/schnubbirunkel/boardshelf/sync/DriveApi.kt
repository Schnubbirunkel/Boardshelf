package io.github.schnubbirunkel.boardshelf.sync

import io.github.schnubbirunkel.boardshelf.net.HttpException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The backup file in the app's hidden folder on Google Drive. */
data class RemoteBackup(
    val id: String,
    /** RFC 3339 timestamp as Drive reports it; also used as version marker. */
    val modifiedTime: String,
    val size: Long,
    val deviceId: String,
    val deviceName: String,
    val games: Int,
)

/**
 * Minimal Google Drive REST v3 client for the hidden app data folder (scope drive.appdata).
 * Only this app can see the files in that folder; they count towards the user's Drive storage.
 */
class DriveApi(http: OkHttpClient) {
    private val http = http.newBuilder()
        .readTimeout(5, TimeUnit.MINUTES)
        .writeTimeout(5, TimeUnit.MINUTES)
        .build()

    suspend fun find(token: String, name: String): RemoteBackup? = withContext(Dispatchers.IO) {
        val url = "$API/files".toHttpUrl().newBuilder()
            .addQueryParameter("spaces", "appDataFolder")
            .addQueryParameter("q", "name = '$name' and trashed = false")
            .addQueryParameter("orderBy", "modifiedTime desc")
            .addQueryParameter("fields", "files($FIELDS)")
            .build()
        val json = call(Request.Builder().url(url).auth(token).build())
        val files = JSONObject(json).optJSONArray("files") ?: return@withContext null
        if (files.length() == 0) null else parse(files.getJSONObject(0))
    }

    suspend fun get(token: String, id: String): RemoteBackup = withContext(Dispatchers.IO) {
        val url = "$API/files/$id".toHttpUrl().newBuilder().addQueryParameter("fields", FIELDS).build()
        parse(JSONObject(call(Request.Builder().url(url).auth(token).build())))
    }

    /** Uploads [file] (resumable upload, so large backups work). Replaces the file [existingId] if given. */
    suspend fun upload(
        token: String,
        name: String,
        file: File,
        existingId: String?,
        properties: Map<String, String>,
    ): RemoteBackup = withContext(Dispatchers.IO) {
        val meta = JSONObject().put("appProperties", JSONObject(properties))
        if (existingId == null) meta.put("name", name).put("parents", org.json.JSONArray().put("appDataFolder"))
        val url = (if (existingId == null) "$UPLOAD/files" else "$UPLOAD/files/$existingId").toHttpUrl().newBuilder()
            .addQueryParameter("uploadType", "resumable")
            .build()
        val body = meta.toString().toRequestBody(JSON)
        val start = Request.Builder().url(url).auth(token)
            .header("X-Upload-Content-Type", ZIP.toString())
            .header("X-Upload-Content-Length", file.length().toString())
            .method(if (existingId == null) "POST" else "PATCH", body)
            .build()
        val session = http.newCall(start).execute().use { r ->
            if (!r.isSuccessful) throw HttpException(r.code, url.toString())
            r.header("Location") ?: throw IOException("Drive: no upload session")
        }
        val put = Request.Builder().url(session).auth(token).put(file.asRequestBody(ZIP)).build()
        val json = call(put)
        get(token, JSONObject(json).getString("id"))
    }

    suspend fun download(token: String, id: String, target: File) = withContext(Dispatchers.IO) {
        val url = "$API/files/$id".toHttpUrl().newBuilder().addQueryParameter("alt", "media").build()
        http.newCall(Request.Builder().url(url).auth(token).build()).execute().use { r ->
            if (!r.isSuccessful) throw HttpException(r.code, url.toString())
            val body = r.body ?: throw IOException("Empty body")
            target.parentFile?.mkdirs()
            target.outputStream().use { out -> body.byteStream().copyTo(out) }
        }
    }

    private fun call(req: Request): String = http.newCall(req).execute().use { r ->
        if (r.code == 401) throw DriveAuthException(r.code)
        if (!r.isSuccessful) throw HttpException(r.code, req.url.toString())
        r.body?.string() ?: ""
    }

    private fun Request.Builder.auth(token: String) = header("Authorization", "Bearer $token")

    private fun parse(o: JSONObject): RemoteBackup {
        val p = o.optJSONObject("appProperties")
        return RemoteBackup(
            id = o.getString("id"),
            modifiedTime = o.optString("modifiedTime"),
            size = o.optString("size").toLongOrNull() ?: 0L,
            deviceId = p?.optString("deviceId").orEmpty(),
            deviceName = p?.optString("deviceName").orEmpty(),
            games = p?.optString("games")?.toIntOrNull() ?: 0,
        )
    }

    companion object {
        private const val API = "https://www.googleapis.com/drive/v3"
        private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3"
        private const val FIELDS = "id,modifiedTime,size,appProperties"
        private val JSON = "application/json; charset=UTF-8".toMediaType()
        private val ZIP = "application/zip".toMediaType()
    }
}

class DriveAuthException(val code: Int) : IOException("Google Drive: access denied (HTTP $code)")
