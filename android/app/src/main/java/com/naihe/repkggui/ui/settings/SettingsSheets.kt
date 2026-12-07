package com.naihe.repkggui.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.naihe.repkggui.R
import com.naihe.repkggui.core.AppLanguage
import com.naihe.repkggui.core.AppSettings
import com.naihe.repkggui.core.ThemeMode
import com.naihe.repkggui.ui.components.IosSheet
import com.naihe.repkggui.ui.components.SettingsGroupCard
import com.naihe.repkggui.ui.components.SettingsGroupDivider
import com.naihe.repkggui.ui.components.SettingsSwitchRow
import com.naihe.repkggui.ui.theme.LocalIsDarkTheme
import com.naihe.repkggui.ui.theme.findThemeColorPreset
import com.naihe.repkggui.ui.theme.formatHexRgb
import com.naihe.repkggui.ui.theme.hslToColor
import com.naihe.repkggui.ui.theme.parseHexColorOrNull
import com.naihe.repkggui.ui.theme.resolveThemeColorScheme
import com.naihe.repkggui.ui.theme.rgbToHsl

@Composable
internal fun ThemeAppearanceSheet(
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    onCustomClick: () -> Unit,
    onDismiss: () -> Unit
) {
    IosSheet(
        title = stringResource(R.string.settings_accent_color),
        onDismissRequest = onDismiss
    ) {
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            ThemePresetGrid(
                activePreset = findThemeColorPreset(settings.customAccentArgb),
                onSelectPreset = { argb -> onUpdate { it.copy(customAccentArgb = argb) } },
                onCustomClick = onCustomClick
            )
            if (settings.themeMode != ThemeMode.LIGHT) {
                SettingsGroupCard {
                    SettingsSwitchRow(
                        icon = Icons.Rounded.DarkMode,
                        title = stringResource(R.string.settings_amoled_dark),
                        subtitle = stringResource(R.string.settings_amoled_dark_desc),
                        checked = settings.amoledDark,
                        onCheckedChange = { checked -> onUpdate { it.copy(amoledDark = checked) } }
                    )
                }
            }
        }
    }
}

internal fun resolveAccentSelection(initialAccentArgb: Int?, hasEdited: Boolean, seed: Color): Int? =
    if (hasEdited) seed.toArgb() else initialAccentArgb

@Composable
internal fun AccentColorSheet(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit, onDismiss: () -> Unit) {
    val isDark = LocalIsDarkTheme.current
    val initialSeed = settings.customAccentArgb?.let { Color(it or 0xFF000000.toInt()) }
        ?: resolveThemeColorScheme(null, isDark = false).primary
    val initialHsl = remember(initialSeed) { rgbToHsl(initialSeed) }
    var hue by rememberSaveable { mutableFloatStateOf(initialHsl[0]) }
    var saturation by rememberSaveable { mutableFloatStateOf(initialHsl[1].coerceIn(0f, 1f)) }
    var hexInput by rememberSaveable {
        mutableStateOf(formatHexRgb(initialSeed.toArgb()))
    }
    var hexError by rememberSaveable { mutableStateOf(false) }
    var hasEdited by rememberSaveable { mutableStateOf(false) }
    val seedColor = remember(hexInput, hue, saturation) {
        parseHexColorOrNull(hexInput)?.let(::Color) ?: hslToColor(hue, saturation, 0.48f)
    }
    val selectedAccent = resolveAccentSelection(settings.customAccentArgb, hasEdited, seedColor)
    val previewScheme = remember(selectedAccent, isDark, settings.amoledDark) {
        resolveThemeColorScheme(
            customAccentArgb = selectedAccent,
            isDark = isDark,
            amoledDark = settings.amoledDark
        )
    }
    val previewColor = previewScheme.primary

    IosSheet(
        title = stringResource(R.string.settings_accent_custom_title),
        onDismissRequest = onDismiss
    ) {
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = previewScheme.primaryContainer
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(previewColor)
                            .border(1.5.dp, previewScheme.onPrimaryContainer.copy(alpha = 0.22f), CircleShape)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = formatHexRgb(previewColor.toArgb()),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = previewScheme.onPrimaryContainer
                        )
                        Text(
                            text = stringResource(R.string.settings_accent_color),
                            style = MaterialTheme.typography.bodySmall,
                            color = previewScheme.onPrimaryContainer.copy(alpha = 0.78f)
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(R.string.settings_accent_hue),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                Color(0xFFFF3B30),
                                Color(0xFFFFCC00),
                                Color(0xFF34C759),
                                Color(0xFF32ADE6),
                                Color(0xFF5856D6),
                                Color(0xFFFF2D55),
                                Color(0xFFFF3B30)
                            )
                        )
                    )
            )
            Slider(
                value = hue,
                onValueChange = { next ->
                    hasEdited = true
                    hue = next
                    hexInput = formatHexRgb(hslToColor(hue, saturation, 0.48f).toArgb())
                    hexError = false
                },
                valueRange = 0f..360f
            )
            Text(
                text = stringResource(R.string.settings_accent_saturation),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Slider(
                value = saturation,
                onValueChange = { next ->
                    hasEdited = true
                    saturation = next
                    hexInput = formatHexRgb(hslToColor(hue, saturation, 0.48f).toArgb())
                    hexError = false
                },
                valueRange = 0f..1f
            )
            OutlinedTextField(
                value = hexInput,
                onValueChange = { text ->
                    hexInput = text
                    val parsed = parseHexColorOrNull(text)
                    if (parsed != null) {
                        hasEdited = true
                        val parsedHsl = rgbToHsl(Color(parsed))
                        hue = parsedHsl[0]
                        saturation = parsedHsl[1].coerceIn(0f, 1f)
                        hexError = false
                    } else {
                        hexError = true
                    }
                },
                label = { Text(stringResource(R.string.settings_accent_hex_label)) },
                isError = hexError,
                supportingText = if (hexError) {
                    { Text(stringResource(R.string.settings_accent_hex_invalid)) }
                } else null,
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        onUpdate { it.copy(customAccentArgb = null) }
                        onDismiss()
                    },
                    shape = CircleShape,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.settings_accent_reset_default))
                }
                Button(
                    onClick = {
                        onUpdate { it.copy(customAccentArgb = selectedAccent) }
                        onDismiss()
                    },
                    enabled = !hexError,
                    shape = CircleShape,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.settings_accent_apply))
                }
            }
        }
    }
}

@Composable
internal fun LanguageSheet(settings: AppSettings, onUpdate: ((AppSettings) -> AppSettings) -> Unit, onDismiss: () -> Unit) {
    IosSheet(
        title = stringResource(R.string.settings_language),
        onDismissRequest = onDismiss
    ) {
        val languages = listOf(
            AppLanguage.SYSTEM to stringResource(R.string.settings_lang_system),
            AppLanguage.ZH_CN to stringResource(R.string.settings_lang_zh_cn),
            AppLanguage.ZH_TW to stringResource(R.string.settings_lang_zh_tw),
            AppLanguage.EN_US to stringResource(R.string.settings_lang_en),
            AppLanguage.JA_JP to stringResource(R.string.settings_lang_ja)
        )
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                Column {
                    languages.forEachIndexed { idx, (lang, label) ->
                        val selected = settings.language == lang
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 52.dp)
                                .clickable {
                                    onUpdate { it.copy(language = lang) }
                                    onDismiss()
                                }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        if (idx < languages.lastIndex) {
                            SettingsGroupDivider(hasIcon = false)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun EditPathSheet(
    title: String,
    value: String,
    hint: String?,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit
) {
    IosSheet(title, onDismiss) {
        Column(
            Modifier
                .weight(1f, fill = false)
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            androidx.compose.material3.TextField(
                value = value,
                onValueChange = onValueChange,
                placeholder = if (hint != null) ({ Text(hint) }) else null,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = androidx.compose.material3.TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent
                )
            )
            Button(
                onClick = onSubmit,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Text(stringResource(R.string.action_save))
            }
        }
    }
}
