package com.naihe.repkggui.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.naihe.repkggui.R
import com.naihe.repkggui.ui.MainViewModel
import java.text.DateFormat
import java.util.Date

@Composable
internal fun TaskCenterPage(viewModel: MainViewModel) {
    val records by viewModel.taskRecords.collectAsStateWithLifecycle()
    val packState by viewModel.packState.collectAsStateWithLifecycle()
    if (records.isEmpty()) Text(stringResource(R.string.task_center_empty), modifier = Modifier.padding(16.dp))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        records.forEach { record ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val kind = stringResource(when (record.kind) {
                        "extract" -> R.string.task_center_extract
                        "pack" -> R.string.task_center_pack
                        else -> R.string.task_center_import
                    })
                    val status = stringResource(when (record.status) {
                        "running" -> R.string.task_center_running
                        "success" -> R.string.task_center_success
                        "error" -> R.string.task_center_error
                        "cancelled" -> R.string.task_center_cancelled
                        else -> R.string.task_center_interrupted
                    })
                    Text("$kind · $status", style = MaterialTheme.typography.titleMedium)
                    Text(record.name, style = MaterialTheme.typography.bodyMedium)
                    Text(DateFormat.getDateTimeInstance().format(Date(record.started)), style = MaterialTheme.typography.labelSmall)
                    if (record.status == "running") LinearProgressIndicator(progress = { record.progress / 100f }, modifier = Modifier.fillMaxWidth())
                    if (record.details.isNotBlank()) Text(record.details, style = MaterialTheme.typography.bodySmall)
                    if (record.output.isNotBlank()) Text(record.output, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                        if (record.status == "running") TextButton(onClick = {
                            when (record.kind) {
                                "extract" -> viewModel.cancelExtraction()
                                "pack" -> viewModel.cancelPacking()
                                else -> viewModel.cancelImport()
                            }
                        }) { Text(stringResource(R.string.action_cancel)) }
                        if (record.status in setOf("error", "cancelled") && viewModel.hasRetryTask(record)) {
                            TextButton(
                                enabled = (record.kind != "pack" || !packState.isRunning) && viewModel.canRetryTask(record),
                                onClick = { viewModel.retryTask(record) }
                            ) { Text(stringResource(R.string.update_retry)) }
                        }
                    }
                }
            }
        }
    }
}
