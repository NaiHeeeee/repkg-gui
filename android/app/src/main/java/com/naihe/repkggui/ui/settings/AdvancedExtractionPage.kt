package com.naihe.repkggui.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.naihe.repkggui.R
import com.naihe.repkggui.core.AppSettings
import com.naihe.repkggui.core.ExtractFilterMode
import com.naihe.repkggui.ui.components.SegmentedPillRow
import com.naihe.repkggui.ui.components.SettingsGroupCard
import com.naihe.repkggui.ui.components.SettingsGroupDivider
import com.naihe.repkggui.ui.components.SettingsSwitchRow

@Composable
internal fun AdvancedExtractionContent(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Sub-group 1: File Filtering
        Column {
            Text(
                text = stringResource(R.string.settings_filter_group_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            SegmentedPillRow(
                options = listOf(
                    ExtractFilterMode.ALL to stringResource(R.string.settings_filter_all),
                    ExtractFilterMode.MEDIA to stringResource(R.string.settings_filter_media),
                    ExtractFilterMode.ONLY_EXTS to stringResource(R.string.settings_filter_only_exts),
                    ExtractFilterMode.IGNORE_EXTS to stringResource(R.string.settings_filter_ignore_exts)
                ),
                selected = settings.filterMode,
                onSelect = { mode -> onUpdate { it.copy(filterMode = mode) } }
            )
            if (settings.filterMode == ExtractFilterMode.ONLY_EXTS ||
                settings.filterMode == ExtractFilterMode.IGNORE_EXTS
            ) {
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = settings.filterExts,
                    onValueChange = { value -> onUpdate { it.copy(filterExts = value) } },
                    label = { Text(stringResource(R.string.settings_filter_exts_label)) },
                    placeholder = { Text(stringResource(R.string.settings_filter_exts_hint)) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        SettingsGroupCard(title = stringResource(R.string.settings_tex_group_title)) {
            SettingsSwitchRow(
                title = stringResource(R.string.settings_no_tex_convert),
                subtitle = stringResource(R.string.settings_no_tex_convert_desc),
                checked = settings.noTexConvert,
                onCheckedChange = { checked -> onUpdate { it.copy(noTexConvert = checked) } }
            )
            SettingsGroupDivider(hasIcon = false)
            SettingsSwitchRow(
                title = stringResource(R.string.settings_keep_raw_tex),
                subtitle = stringResource(R.string.settings_keep_raw_tex_desc),
                checked = settings.keepRawTex,
                enabled = !settings.noTexConvert,
                onCheckedChange = { checked -> onUpdate { it.copy(keepRawTex = checked) } }
            )
            SettingsGroupDivider(hasIcon = false)
            SettingsSwitchRow(
                title = stringResource(R.string.settings_write_tex_json),
                subtitle = stringResource(R.string.settings_write_tex_json_desc),
                checked = settings.writeTexJson,
                enabled = !settings.noTexConvert,
                onCheckedChange = { checked -> onUpdate { it.copy(writeTexJson = checked) } }
            )
        }

        SettingsGroupCard(title = stringResource(R.string.settings_folder_group_title)) {
            SettingsSwitchRow(
                title = stringResource(R.string.settings_use_project_name),
                subtitle = stringResource(R.string.settings_use_project_name_desc),
                checked = settings.useProjectName,
                enabled = settings.createFolderPerWallpaper,
                onCheckedChange = { checked -> onUpdate { it.copy(useProjectName = checked) } }
            )
            SettingsGroupDivider(hasIcon = false)
            SettingsSwitchRow(
                title = stringResource(R.string.settings_ignore_dir_structure),
                subtitle = stringResource(R.string.settings_ignore_dir_structure_desc),
                checked = settings.ignoreDirStructure,
                onCheckedChange = { checked -> onUpdate { it.copy(ignoreDirStructure = checked) } }
            )
            SettingsGroupDivider(hasIcon = false)
            SettingsSwitchRow(
                title = stringResource(R.string.settings_overwrite),
                subtitle = stringResource(R.string.settings_overwrite_desc),
                checked = settings.overwriteFiles,
                onCheckedChange = { checked -> onUpdate { it.copy(overwriteFiles = checked) } }
            )
        }
    }
}
