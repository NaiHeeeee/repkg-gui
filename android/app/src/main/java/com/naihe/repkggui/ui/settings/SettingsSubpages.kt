package com.naihe.repkggui.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.naihe.repkggui.R
import com.naihe.repkggui.core.AppSettings
import com.naihe.repkggui.ui.components.IosNavigationBar
import com.naihe.repkggui.ui.components.SettingsGroupCard
import com.naihe.repkggui.ui.components.SettingsGroupDivider
import com.naihe.repkggui.ui.components.SettingsNavRow
import com.naihe.repkggui.ui.components.SettingsSwitchRow

enum class SettingsPage(val title: Int) {
    APPEARANCE(R.string.settings_appearance_title),
    PERMISSIONS(R.string.settings_permissions_title),
    SCAN_DIRECTORIES(R.string.settings_manage_dirs_title),
    MANAGED_DIRECTORY(R.string.settings_managed_dir),
    OUTPUT_DIRECTORY(R.string.settings_output_dir),
    EXTRACTION(R.string.settings_advanced_extraction),
    TASKS(R.string.task_center_title),
    ABOUT(R.string.settings_about_title)
}

@Composable
internal fun SettingsSubpage(
    page: SettingsPage,
    bottomInset: Dp,
    onBack: () -> Unit,
    isInteractive: Boolean = true,
    content: @Composable () -> Unit
) {
    val latestBg by rememberUpdatedState(MaterialTheme.colorScheme.background)
    val backdrop = rememberLayerBackdrop {
        drawRect(latestBg)
        drawContent()
    }
    val scrollState = rememberScrollState()
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            IosNavigationBar(
                title = stringResource(page.title),
                collapse = 1f,
                backdrop = backdrop,
                onBack = onBack,
                scrollState = if (isInteractive) scrollState else null
            )
        }
    ) { insets ->
        Column(
            Modifier
                .fillMaxSize()
                .layerBackdrop(backdrop)
                .background(latestBg)
                .then(
                    if (isInteractive) {
                        Modifier.verticalScroll(scrollState)
                    } else {
                        Modifier.graphicsLayer {
                            translationY = -scrollState.value.toFloat()
                        }
                    }
                )
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    top = insets.calculateTopPadding() + 10.dp,
                    bottom = bottomInset
                )
        ) {
            content()
        }
    }
}

@Composable
internal fun ScanDirectoriesPage(directories: List<String>, onRemove: (String) -> Unit, onEdit: () -> Unit, onPick: () -> Unit) {
    SettingsGroupCard {
        directories.forEachIndexed { index, path ->
            if (index > 0) SettingsGroupDivider(hasIcon = false)
            ListItem(
                headlineContent = { Text(path, style = MaterialTheme.typography.bodyMedium) },
                trailingContent = if (directories.size > 1) {
                    {
                        IconButton(onClick = { onRemove(path) }) {
                            Icon(Icons.Rounded.Close, stringResource(R.string.settings_remove_scan_dir))
                        }
                    }
                } else null,
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            )
        }
    }
    Spacer(Modifier.height(18.dp))
    SettingsGroupCard {
        SettingsNavRow(icon = Icons.Rounded.Edit, title = stringResource(R.string.settings_add_manual_path), onClick = onEdit)
        SettingsGroupDivider()
        SettingsNavRow(icon = Icons.Rounded.Add, title = stringResource(R.string.settings_add_scan_dir), onClick = onPick)
    }
}

@Composable
internal fun ManagedDirectoryPage(
    path: String,
    usage: String,
    isBusy: Boolean,
    canClear: Boolean,
    deleteSourceOnLibraryImport: Boolean,
    onDeleteSourceOnLibraryImportChange: (Boolean) -> Unit,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onPick: () -> Unit,
    onRestore: () -> Unit,
    onClear: () -> Unit
) {
    Text(
        stringResource(R.string.managed_purpose),
        Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    SettingsGroupCard {
        DirectoryPath(path, usage)
        SettingsGroupDivider(hasIcon = false)
        SettingsNavRow(icon = Icons.Rounded.FolderOpen, title = stringResource(R.string.managed_open), onClick = onOpen)
    }
    Spacer(Modifier.height(18.dp))
    SettingsGroupCard {
        SettingsSwitchRow(
            icon = Icons.Rounded.DeleteSweep,
            title = stringResource(R.string.managed_delete_source_after_import),
            subtitle = stringResource(R.string.managed_delete_source_after_import_desc),
            checked = deleteSourceOnLibraryImport,
            enabled = !isBusy,
            onCheckedChange = onDeleteSourceOnLibraryImportChange
        )
    }
    Spacer(Modifier.height(18.dp))
    SettingsGroupCard(title = stringResource(R.string.managed_change)) {
        DirectoryEditRows(enabled = !isBusy, onEdit = onEdit, onPick = onPick)
        SettingsGroupDivider()
        SettingsNavRow(
            icon = Icons.Rounded.RestartAlt,
            title = stringResource(R.string.managed_restore),
            enabled = !isBusy && path != AppSettings.defaultManagedLibraryDir(),
            onClick = onRestore
        )
    }
    Spacer(Modifier.height(18.dp))
    val error = MaterialTheme.colorScheme.error
    SettingsGroupCard {
        SettingsNavRow(
            icon = Icons.Rounded.DeleteOutline,
            title = stringResource(R.string.managed_clear),
            enabled = !isBusy && canClear,
            titleColor = error,
            iconTint = error,
            iconBg = MaterialTheme.colorScheme.errorContainer,
            showChevron = false,
            onClick = onClear
        )
    }
}

@Composable
internal fun OutputDirectoryPage(path: String, onEdit: () -> Unit, onPick: () -> Unit) {
    SettingsGroupCard {
        DirectoryPath(path)
        SettingsGroupDivider(hasIcon = false)
        DirectoryEditRows(enabled = true, onEdit = onEdit, onPick = onPick)
    }
}

@Composable
private fun DirectoryPath(path: String, title: String? = null) {
    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (title != null) Text(title, style = MaterialTheme.typography.titleMedium)
        Text(path, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DirectoryEditRows(enabled: Boolean, onEdit: () -> Unit, onPick: () -> Unit) {
    SettingsNavRow(icon = Icons.Rounded.FolderCopy, title = stringResource(R.string.settings_pick_folder), enabled = enabled, onClick = onPick)
    SettingsGroupDivider()
    SettingsNavRow(icon = Icons.Rounded.Edit, title = stringResource(R.string.settings_edit_path), enabled = enabled, onClick = onEdit)
}
