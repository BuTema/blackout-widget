package com.artem.blackoutwidget

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow

/** A newer build of the app is published: [build] identifies it, [url] is where its APK is. */
class UpdateInfo(val build: String, val url: String, val number: Int? = null, val notes: String = "")

/** The update download: while [active] nothing else about updating may be started; [progress] is 0..1, null while unknown. */
class DownloadState(val active: Boolean = false, val progress: Float? = null)

/** Shared by the home screen card and Settings, so both show the same download and both lock while it runs. */
object UpdateState {
    val download = MutableStateFlow(DownloadState())
}

/** The thin progress bar and its text under the install button. */
@Composable
fun DownloadProgress(state: DownloadState) {
    if (!state.active) return
    val progress = state.progress
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (progress != null) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        Text(
            stringResource(R.string.update_downloading) + if (progress != null) " " + (progress * 100).toInt() + "%" else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Result of an update check made on request: [info] is the newer build, [failed] means it could not be checked. */
class UpdateResult(val info: UpdateInfo?, val failed: Boolean = false)

/**
 * "A new version is available" card for the home screen. It exists only in the build that is installed by
 * hand from GitHub; the Google Play build updates through Google Play and shows nothing here.
 */
@Composable
fun UpdateBanner(modifier: Modifier = Modifier) {
    if (!AppUpdater.enabled) return
    val ctx = LocalContext.current
    var info by remember { mutableStateOf<UpdateInfo?>(null) }
    LaunchedEffect(Unit) { info = AppUpdater.check(ctx) }
    val update = info ?: return
    val download by UpdateState.download.collectAsState()
    Card(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.update_available), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.update_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (update.notes.isNotBlank()) {
                Text(stringResource(R.string.whats_new_title), style = MaterialTheme.typography.titleSmall)
                Text(update.notes, style = MaterialTheme.typography.bodyMedium)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(enabled = !download.active, onClick = {
                    AppUpdater.dismiss(ctx, update)
                    info = null
                }) { Text(stringResource(R.string.update_later)) }
                Button(enabled = !download.active, onClick = { AppUpdater.install(ctx, update) }) {
                    Text(stringResource(R.string.update_install))
                }
            }
            DownloadProgress(download)
        }
    }
}
