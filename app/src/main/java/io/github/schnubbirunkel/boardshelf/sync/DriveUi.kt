package io.github.schnubbirunkel.boardshelf.sync

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.auth.api.identity.Identity
import io.github.schnubbirunkel.boardshelf.R
import io.github.schnubbirunkel.boardshelf.ui.app
import io.github.schnubbirunkel.boardshelf.ui.errorText
import kotlinx.coroutines.launch
import java.time.Instant
import kotlin.system.exitProcess

/** Restarts the app (needed after a restore, the database is replaced). */
fun restartApp(context: Context) {
    val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    context.startActivity(intent)
    exitProcess(0)
}

fun Context.driveErrorText(t: Throwable): String = when (t) {
    is DriveSetupException -> getString(R.string.drive_err_setup, t.code)
    is DriveAuthException, is DriveConsentNeeded -> getString(R.string.drive_err_auth)
    else -> errorText(t)
}

private fun Context.remoteText(r: RemoteBackup): String {
    val millis = runCatching { Instant.parse(r.modifiedTime).toEpochMilli() }.getOrDefault(0L)
    val time = DateUtils.formatDateTime(
        this, millis,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR
    )
    val device = r.deviceName.ifBlank { getString(R.string.drive_unknown_device) }
    return getString(R.string.drive_remote_info, time, device, r.games, Formatter.formatShortFileSize(this, r.size))
}

/** Connects the Google account (asks for consent when needed). */
@Composable
private fun rememberConnect(onError: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val drive = context.app().drive
    val scope = rememberCoroutineScope()
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        val data = r.data
        if (r.resultCode != Activity.RESULT_OK || data == null) return@rememberLauncherForActivityResult
        try {
            val result = Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)
            if (result.accessToken != null) drive.onConnected() else onError(context.getString(R.string.drive_err_auth))
        } catch (e: Exception) {
            onError(context.driveErrorText(e))
        }
    }
    return {
        scope.launch {
            try {
                drive.token()
                drive.onConnected()
            } catch (e: DriveConsentNeeded) {
                consent.launch(IntentSenderRequest.Builder(e.intent.intentSender).build())
            } catch (e: Exception) {
                onError(context.driveErrorText(e))
            }
        }
    }
}

/** The "Google Drive" card in the settings. */
@Composable
fun DriveSettings() {
    val context = LocalContext.current
    val drive = context.app().drive
    val s by drive.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var confirmRestore by remember { mutableStateOf(false) }
    val connect = rememberConnect { message = it }
    LaunchedEffect(s.enabled) { if (s.enabled) runCatching { drive.refresh() } }

    Text(stringResource(R.string.drive_explain), style = MaterialTheme.typography.bodySmall)
    if (!s.enabled) {
        Button(onClick = { message = null; connect() }) { Text(stringResource(R.string.drive_connect)) }
    } else {
        if (s.needsReconnect) {
            Text(stringResource(R.string.drive_reconnect_needed), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            Button(onClick = { message = null; connect() }) { Text(stringResource(R.string.drive_reconnect)) }
        }
        Text(
            s.remote?.let { context.remoteText(it) } ?: stringResource(R.string.drive_no_backup),
            style = MaterialTheme.typography.bodyMedium
        )
        if (s.dirty) Text(stringResource(R.string.drive_local_changes), style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.drive_auto))
                Text(stringResource(R.string.drive_auto_explain), style = MaterialTheme.typography.bodySmall)
            }
            Switch(s.auto, { drive.setAuto(it) })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = s.busy == null, onClick = {
                message = null
                scope.launch {
                    message = try {
                        if (drive.upload(force = false)) context.getString(R.string.drive_uploaded) else null
                    } catch (e: Exception) {
                        context.driveErrorText(e)
                    }
                }
            }) { Text(stringResource(R.string.drive_upload_now)) }
            OutlinedButton(enabled = s.busy == null && s.remote != null, onClick = { confirmRestore = true }) {
                Text(stringResource(R.string.drive_restore))
            }
        }
        if (s.busy != null) LinearProgressIndicator(Modifier.fillMaxWidth())
        TextButton(onClick = { drive.disconnect() }) { Text(stringResource(R.string.drive_disconnect)) }
    }
    message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

    if (confirmRestore) {
        AlertDialog(
            onDismissRequest = { confirmRestore = false },
            title = { Text(stringResource(R.string.drive_restore_title)) },
            text = { Text(stringResource(R.string.drive_restore_confirm)) },
            confirmButton = {
                Button(onClick = {
                    confirmRestore = false
                    scope.launch {
                        try {
                            drive.restore(); restartApp(context)
                        } catch (e: Exception) {
                            message = context.driveErrorText(e)
                        }
                    }
                }) { Text(stringResource(R.string.drive_restore)) }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = false }) { Text(stringResource(R.string.action_cancel)) } }
        )
    }
}

/**
 * Shown on top of every screen: another device saved a newer state on Drive (load it?),
 * and the progress while loading.
 */
@Composable
fun DrivePrompt() {
    val context = LocalContext.current
    val drive = context.app().drive
    val s by drive.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }

    if (s.busy == DriveBusy.DOWNLOAD) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.drive_loading)) },
            text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
            confirmButton = {}
        )
        return
    }

    val newer = s.newerRemote
    if (s.enabled && newer != null && newer.modifiedTime != s.dismissedRemote && s.busy == null) {
        AlertDialog(
            onDismissRequest = { drive.dismissNewer() },
            title = { Text(stringResource(R.string.drive_newer_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(context.remoteText(newer))
                    Text(stringResource(if (s.dirty) R.string.drive_newer_text_dirty else R.string.drive_newer_text))
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                Button(onClick = {
                    error = null
                    scope.launch {
                        try {
                            drive.restore(); restartApp(context)
                        } catch (e: Exception) {
                            error = context.driveErrorText(e)
                        }
                    }
                }) { Text(stringResource(R.string.drive_newer_load)) }
            },
            dismissButton = {
                Row {
                    if (s.dirty) TextButton(onClick = {
                        error = null
                        scope.launch {
                            try {
                                drive.upload(force = true)
                            } catch (e: Exception) {
                                error = context.driveErrorText(e)
                            }
                        }
                    }) { Text(stringResource(R.string.drive_newer_keep)) }
                    TextButton(onClick = { drive.dismissNewer() }) { Text(stringResource(R.string.update_later)) }
                }
            }
        )
    }
}
