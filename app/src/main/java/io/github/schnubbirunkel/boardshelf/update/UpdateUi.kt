package io.github.schnubbirunkel.boardshelf.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import io.github.schnubbirunkel.boardshelf.R
import io.github.schnubbirunkel.boardshelf.ui.app
import io.github.schnubbirunkel.boardshelf.ui.openUrl
import kotlinx.coroutines.launch

/**
 * App-wide update prompt: checks GitHub once per app start and shows a dialog when a new
 * version is out. "Herunterladen" hands the APK to the browser; Android installs it from
 * the download notification over the current version.
 */
@Composable
fun UpdatePrompt() {
    val context = LocalContext.current
    val updater = context.app().updater
    val state by updater.state.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { updater.checkInBackground() }

    val s = state as? UpdateState.Available ?: return
    if (s.release.version == updater.dismissedVersion) return
    AlertDialog(
        onDismissRequest = { updater.dismiss() },
        title = { Text(stringResource(R.string.update_available_title, s.release.version)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.update_installed_version, updater.installedVersion), style = MaterialTheme.typography.bodySmall)
                val notes = releaseNotesText(s.release.notes)
                if (notes.isNotBlank()) {
                    Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                        Text(notes, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Text(stringResource(R.string.update_browser_explain), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            Button(onClick = { updater.downloadStarted(); context.openUrl(s.release.apkUrl) }) { Text(stringResource(R.string.update_download)) }
        },
        dismissButton = {
            TextButton(onClick = { updater.dismiss() }) { Text(stringResource(R.string.update_later)) }
        }
    )
}

/** "Updates" section for the settings screen. */
@Composable
fun UpdateSettings() {
    val context = LocalContext.current
    val updater = context.app().updater
    val state by updater.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var autoCheck by remember { mutableStateOf(updater.autoCheck) }

    Text(stringResource(R.string.update_installed_version, updater.installedVersion))
    if (!updater.supported) {
        Text(stringResource(R.string.update_debug_build), style = MaterialTheme.typography.bodySmall)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.update_auto))
            Text(stringResource(R.string.update_auto_explain), style = MaterialTheme.typography.bodySmall)
        }
        Switch(autoCheck, { autoCheck = it; updater.autoCheck = it })
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(
            enabled = state !is UpdateState.Checking,
            onClick = { scope.launch { updater.checkNow() } }
        ) { Text(stringResource(R.string.update_check_now)) }
        OutlinedButton(onClick = { context.openUrl(AppUpdater.RELEASES_URL) }) { Text(stringResource(R.string.update_all_releases)) }
    }
    when (val s = state) {
        UpdateState.Checking -> LinearProgressIndicator(Modifier.fillMaxWidth())
        UpdateState.UpToDate -> Text(stringResource(R.string.update_up_to_date), style = MaterialTheme.typography.bodySmall)
        is UpdateState.Available -> Text(stringResource(R.string.update_available_title, s.release.version), style = MaterialTheme.typography.bodySmall)
        is UpdateState.Failed ->
            Text(stringResource(R.string.update_check_failed, s.message), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        else -> Unit
    }
}

/** Release notes are Markdown with a little HTML; show them as plain text. */
internal fun releaseNotesText(md: String): String =
    md.lines()
        .filterNot { it.trim().startsWith("<img") }
        .joinToString("\n") { line ->
            line.replace(Regex("<[^>]+>"), "")
                .replace("**", "")
                .replace(Regex("^#+\\s*"), "")
                .replace(Regex("^\\s*[-*]\\s+"), "• ")
                .replace(Regex("\\[([^\\]]+)\\]\\([^)]+\\)"), "\$1")
        }
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
