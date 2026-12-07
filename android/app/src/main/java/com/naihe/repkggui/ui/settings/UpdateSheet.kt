package com.naihe.repkggui.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.naihe.repkggui.R
import com.naihe.repkggui.core.UpdateChecker
import com.naihe.repkggui.core.UpdateDownloadState
import com.naihe.repkggui.core.UpdateError
import com.naihe.repkggui.ui.components.IosSheet

internal fun updateFraction(state: UpdateDownloadState.Downloading): Float? =
    state.totalBytes?.takeIf { it > 0 }?.let { (state.downloadedBytes.toDouble() / it).coerceIn(0.0, 1.0).toFloat() }

@Composable
internal fun UpdateSheet(
    release: UpdateChecker.CheckResult.UpdateAvailable,
    state: UpdateDownloadState,
    checking: Boolean,
    checkError: String?,
    onCheck: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onInstall: () -> Unit,
    onPermission: () -> Unit,
    onOpenRelease: () -> Unit,
    onDismiss: () -> Unit
) {
    IosSheet(title = stringResource(R.string.update_title), onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false)
                .verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(release.version, style = MaterialTheme.typography.titleMedium)
            if (release.assetSize > 0) {
                Text(updateSize(release.assetSize), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (release.releaseNotes.isNotBlank()) {
                Text(stringResource(R.string.update_notes), style = MaterialTheme.typography.titleSmall)
                Text(
                    release.releaseNotes,
                    modifier = Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            when (state) {
                UpdateDownloadState.Idle -> when {
                    release.downloadUrl == null -> Text(stringResource(R.string.update_manual_only))
                    release.checksumFetchFailed -> Text(stringResource(R.string.update_checksum_fetch_failed))
                    release.sha256 == null -> Text(stringResource(R.string.update_missing_checksum))
                    else -> Button(onClick = onDownload, enabled = !checking, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.update_download))
                    }
                }
                is UpdateDownloadState.Downloading -> {
                    val fraction = updateFraction(state)
                    if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        val downloaded = updateSize(state.downloadedBytes)
                        Text(state.totalBytes?.let { stringResource(R.string.update_progress_fmt, downloaded, updateSize(it)) }
                            ?: downloaded)
                        fraction?.let { Text(stringResource(R.string.update_percent_fmt, (it * 100).toInt())) }
                    }
                    if (state.verifying) Text(stringResource(R.string.update_verifying))
                    OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.update_cancel_download))
                    }
                }
                is UpdateDownloadState.Ready -> {
                    Text(stringResource(R.string.update_verified))
                    Button(onClick = onInstall, enabled = !checking, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.update_install))
                    }
                }
                is UpdateDownloadState.Installing -> {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(stringResource(R.string.update_installing))
                }
                is UpdateDownloadState.PermissionRequired -> {
                    Text(stringResource(R.string.update_permission_explanation))
                    Button(onClick = onPermission, enabled = !checking, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.update_permission_open))
                    }
                }
                is UpdateDownloadState.Error -> {
                    val reason = when (state.reason) {
                        UpdateError.MISSING_CHECKSUM -> R.string.update_missing_checksum
                        UpdateError.HASH_MISMATCH -> R.string.update_hash_mismatch
                        UpdateError.INVALID_PACKAGE -> R.string.update_invalid_package
                        UpdateError.INVALID_SIZE -> R.string.update_invalid_size
                        UpdateError.DOWNLOAD_FAILED -> R.string.update_download_failed
                        UpdateError.INSTALL_FAILED -> R.string.update_install_failed
                    }
                    Text(stringResource(reason), color = MaterialTheme.colorScheme.error)
                    if (state.reason != UpdateError.MISSING_CHECKSUM) {
                        Button(onClick = if (state.retryInstall != null) onInstall else onDownload, enabled = !checking, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.update_retry))
                        }
                    }
                }
            }
            if (state !is UpdateDownloadState.Downloading && state !is UpdateDownloadState.Installing) {
                if (checkError != null) {
                    Text(stringResource(R.string.settings_update_failed_fmt, checkError), color = MaterialTheme.colorScheme.error)
                }
                OutlinedButton(onClick = onCheck, enabled = !checking, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(if (checking) R.string.settings_checking_update else R.string.update_check_again))
                }
                TextButton(onClick = onOpenRelease, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.settings_open_release))
                }
            }
        }
    }
}

@Composable
private fun updateSize(bytes: Long) = stringResource(R.string.update_size_fmt, bytes / 1_000_000.0)
