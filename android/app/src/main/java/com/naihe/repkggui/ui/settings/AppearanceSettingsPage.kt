package com.naihe.repkggui.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.naihe.repkggui.R
import com.naihe.repkggui.core.AppSettings
import com.naihe.repkggui.core.ThemeMode
import com.naihe.repkggui.ui.components.SegmentedPillRow
import com.naihe.repkggui.ui.components.SettingsGroupCard
import com.naihe.repkggui.ui.components.SettingsGroupDivider
import com.naihe.repkggui.ui.components.SettingsSwitchRow
import com.naihe.repkggui.ui.theme.DefaultThemeColorPreset
import com.naihe.repkggui.ui.theme.ThemeColorPresets
import com.naihe.repkggui.ui.theme.bestContrastInk
import com.naihe.repkggui.ui.theme.findThemeColorPreset
import com.naihe.repkggui.ui.theme.formatHexRgb
import com.naihe.repkggui.ui.theme.hsvToColor
import com.naihe.repkggui.ui.theme.parseHexColorOrNull
import com.naihe.repkggui.ui.theme.rgbToHsv

@Composable
internal fun AppearanceSettingsPage(
    settings: AppSettings,
    liveAccentPreviewArgb: Int?,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onLiveAccentPreview: (Int?) -> Unit,
    onCommitCustomAccent: (Int?) -> Unit
) {
    val latestOnLivePreview by rememberUpdatedState(onLiveAccentPreview)
    DisposableEffect(Unit) {
        onDispose {
            latestOnLivePreview(null)
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // Display mode & AMOLED pure black
        SettingsGroupCard(title = stringResource(R.string.settings_display_mode_section)) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp)) {
                SegmentedPillRow(
                    options = listOf(
                        ThemeMode.SYSTEM to stringResource(R.string.settings_theme_system),
                        ThemeMode.LIGHT to stringResource(R.string.settings_theme_light),
                        ThemeMode.DARK to stringResource(R.string.settings_theme_dark)
                    ),
                    selected = settings.themeMode,
                    onSelect = { mode ->
                        onUpdateSettings { it.copy(themeMode = mode) }
                    }
                )
            }
            SettingsGroupDivider(hasIcon = false)
            val isLightMode = settings.themeMode == ThemeMode.LIGHT
            SettingsSwitchRow(
                icon = Icons.Rounded.DarkMode,
                title = stringResource(R.string.settings_amoled_dark),
                subtitle = stringResource(
                    if (isLightMode) R.string.settings_amoled_dark_light_hint
                    else R.string.settings_amoled_dark_desc
                ),
                checked = settings.amoledDark,
                enabled = !isLightMode,
                onCheckedChange = { checked ->
                    onUpdateSettings { it.copy(amoledDark = checked) }
                }
            )
        }

        // Dynamic color + 4x2 presets + inline custom 2D color picker
        SettingsGroupCard(title = stringResource(R.string.settings_accent_color)) {
            SettingsSwitchRow(
                icon = Icons.Rounded.AutoAwesome,
                title = stringResource(R.string.settings_dynamic_color),
                subtitle = stringResource(R.string.settings_dynamic_color_desc),
                checked = settings.useDynamicColor,
                onCheckedChange = { enabled ->
                    onLiveAccentPreview(null)
                    onUpdateSettings { it.copy(useDynamicColor = enabled) }
                }
            )
            SettingsGroupDivider()
            val activePreset = if (settings.useDynamicColor || liveAccentPreviewArgb != null) {
                null
            } else {
                findThemeColorPreset(settings.customAccentArgb)
            }
            ThemePresetGrid(
                activePreset = activePreset,
                onSelectPreset = { persistedArgb ->
                    onCommitCustomAccent(persistedArgb)
                },
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp)
            )
            SettingsGroupDivider(hasIcon = false)
            CustomColorSection(
                settings = settings,
                liveAccentPreviewArgb = liveAccentPreviewArgb,
                onLiveAccentPreview = onLiveAccentPreview,
                onCommitCustomAccent = onCommitCustomAccent
            )
        }
    }
}

@Composable
private fun CustomColorSection(
    settings: AppSettings,
    liveAccentPreviewArgb: Int?,
    onLiveAccentPreview: (Int?) -> Unit,
    onCommitCustomAccent: (Int?) -> Unit
) {
    val isCustomActive = !settings.useDynamicColor && (
        liveAccentPreviewArgb != null ||
            (settings.customAccentArgb != null && findThemeColorPreset(settings.customAccentArgb) == null)
        )

    val effectiveSeedArgb = liveAccentPreviewArgb
        ?: settings.customAccentArgb
        ?: DefaultThemeColorPreset.seedArgb

    var expanded by rememberSaveable { mutableStateOf(isCustomActive) }
    val initialHsv = remember { rgbToHsv(Color(effectiveSeedArgb or 0xFF000000.toInt())) }
    var hue by rememberSaveable { mutableFloatStateOf(initialHsv[0]) }
    var saturation by rememberSaveable { mutableFloatStateOf(initialHsv[1]) }
    var value by rememberSaveable { mutableFloatStateOf(initialHsv[2]) }
    var hexInput by rememberSaveable { mutableStateOf(formatHexRgb(effectiveSeedArgb)) }
    var hexError by rememberSaveable { mutableStateOf(false) }

    // Sync picker state only when an external color change differs from current picker output,
    // preserving the user's hue slider position when committing dark/achromatic colors.
    LaunchedEffect(settings.customAccentArgb, settings.useDynamicColor) {
        if (liveAccentPreviewArgb != null) return@LaunchedEffect
        val syncedArgb = (settings.customAccentArgb ?: DefaultThemeColorPreset.seedArgb) or 0xFF000000.toInt()
        val currentArgb = hsvToColor(hue, saturation, value).toArgb() or 0xFF000000.toInt()
        if (syncedArgb != currentArgb) {
            val hsv = rgbToHsv(Color(syncedArgb))
            hue = hsv[0]
            saturation = hsv[1]
            value = hsv[2]
        }
        hexInput = formatHexRgb(syncedArgb)
        hexError = false
    }

    val currentPickerColor = remember(hue, saturation, value) {
        hsvToColor(hue, saturation, value)
    }
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(dampingRatio = 0.86f, stiffness = 440f),
        label = "custom-color-chevron"
    )
    val rainbowRingColors = remember {
        ThemeColorPresets.filter { it.id != "neutral_black" }.map { Color(it.seedArgb) } +
            Color(DefaultThemeColorPreset.seedArgb)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 56.dp)
                .clickable { expanded = !expanded }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (isCustomActive) {
                val activeColor = Color(effectiveSeedArgb or 0xFF000000.toInt())
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(activeColor)
                        .border(1.5.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = bestContrastInk(activeColor, Color.Black, Color.White),
                        modifier = Modifier.size(18.dp)
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .border(1.75.dp, Brush.sweepGradient(rainbowRingColors), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ColorLens,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.settings_accent_custom_title),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (isCustomActive) {
                        formatHexRgb(effectiveSeedArgb)
                    } else {
                        stringResource(R.string.settings_accent_custom_desc)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isCustomActive) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(22.dp)
                    .rotate(arrowRotation)
            )
        }

        val expandSpec = remember {
            spring<androidx.compose.ui.unit.IntSize>(dampingRatio = 0.88f, stiffness = 440f)
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(expandSpec) + fadeIn(tween(150)),
            exit = shrinkVertically(expandSpec) + fadeOut(tween(120))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                HsvSaturationValuePanel(
                    hue = hue,
                    saturation = saturation,
                    value = value,
                    onSaturationValueChange = { nextSat, nextVal ->
                        saturation = nextSat
                        value = nextVal
                        val argb = hsvToColor(hue, nextSat, nextVal).toArgb()
                        hexInput = formatHexRgb(argb)
                        hexError = false
                        onLiveAccentPreview(argb)
                    },
                    onDragEnd = {
                        onCommitCustomAccent(hsvToColor(hue, saturation, value).toArgb())
                    }
                )

                HueGradientSlider(
                    hue = hue,
                    onHueChange = { nextHue ->
                        hue = nextHue
                        val argb = hsvToColor(nextHue, saturation, value).toArgb()
                        hexInput = formatHexRgb(argb)
                        hexError = false
                        onLiveAccentPreview(argb)
                    },
                    onDragEnd = {
                        onCommitCustomAccent(hsvToColor(hue, saturation, value).toArgb())
                    }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = hexInput,
                        onValueChange = { text ->
                            hexInput = text
                            val parsed = parseHexColorOrNull(text)
                            if (parsed != null) {
                                val parsedHsv = rgbToHsv(Color(parsed))
                                hue = parsedHsv[0]
                                saturation = parsedHsv[1]
                                value = parsedHsv[2]
                                hexError = false
                                onCommitCustomAccent(parsed)
                            } else {
                                hexError = true
                            }
                        },
                        label = { Text(stringResource(R.string.settings_accent_hex_label)) },
                        leadingIcon = {
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(currentPickerColor)
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                            )
                        },
                        isError = hexError,
                        supportingText = if (hexError) {
                            { Text(stringResource(R.string.settings_accent_hex_invalid)) }
                        } else null,
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    )

                    val canResetToDefault = settings.useDynamicColor ||
                        settings.customAccentArgb != null ||
                        liveAccentPreviewArgb != null
                    OutlinedButton(
                        onClick = {
                            onCommitCustomAccent(null)
                            expanded = false
                        },
                        enabled = canResetToDefault,
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .heightIn(min = 56.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.settings_accent_reset_default),
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HsvSaturationValuePanel(
    hue: Float,
    saturation: Float,
    value: Float,
    onSaturationValueChange: (Float, Float) -> Unit,
    onDragEnd: () -> Unit
) {
    val latestOnChange by rememberUpdatedState(onSaturationValueChange)
    val latestOnEnd by rememberUpdatedState(onDragEnd)
    val pureHueColor = remember(hue) { hsvToColor(hue, 1f, 1f) }
    val selectedColor = remember(hue, saturation, value) { hsvToColor(hue, saturation, value) }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(168.dp)
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val w = size.width.coerceAtLeast(1).toFloat()
                    val h = size.height.coerceAtLeast(1).toFloat()
                    fun dispatch(pos: Offset) {
                        val s = (pos.x / w).coerceIn(0f, 1f)
                        val v = (1f - pos.y / h).coerceIn(0f, 1f)
                        latestOnChange(s, v)
                    }
                    dispatch(down.position)
                    drag(down.id) { change ->
                        change.consume()
                        dispatch(change.position)
                    }
                    latestOnEnd()
                }
            }
    ) {
        drawRect(
            brush = Brush.horizontalGradient(listOf(Color.White, pureHueColor))
        )
        drawRect(
            brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black))
        )
        val cx = (saturation.coerceIn(0f, 1f) * size.width)
        val cy = ((1f - value.coerceIn(0f, 1f)) * size.height)
        val center = Offset(cx, cy)
        val radius = 10.dp.toPx()
        drawCircle(color = selectedColor, radius = radius, center = center)
        drawCircle(
            color = Color.White,
            radius = radius,
            center = center,
            style = Stroke(width = 2.5.dp.toPx())
        )
        drawCircle(
            color = Color.Black.copy(alpha = 0.45f),
            radius = radius + 1.25.dp.toPx(),
            center = center,
            style = Stroke(width = 1.dp.toPx())
        )
    }
}

@Composable
private fun HueGradientSlider(
    hue: Float,
    onHueChange: (Float) -> Unit,
    onDragEnd: () -> Unit
) {
    val latestOnChange by rememberUpdatedState(onHueChange)
    val latestOnEnd by rememberUpdatedState(onDragEnd)
    val spectrum = remember {
        listOf(
            Color(0xFFFF0000),
            Color(0xFFFFFF00),
            Color(0xFF00FF00),
            Color(0xFF00FFFF),
            Color(0xFF0000FF),
            Color(0xFFFF00FF),
            Color(0xFFFF0000)
        )
    }
    val thumbColor = remember(hue) { hsvToColor(hue, 1f, 1f) }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(28.dp)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val thumbPad = 11.dp.toPx()
                    val trackWidth = (size.width - thumbPad * 2f).coerceAtLeast(1f)
                    fun dispatch(pos: Offset) {
                        val fraction = ((pos.x - thumbPad) / trackWidth).coerceIn(0f, 1f)
                        latestOnChange(fraction * 360f)
                    }
                    dispatch(down.position)
                    drag(down.id) { change ->
                        change.consume()
                        dispatch(change.position)
                    }
                    latestOnEnd()
                }
            }
    ) {
        val thumbRadius = 11.dp.toPx()
        val trackHeight = 12.dp.toPx()
        val trackTop = (size.height - trackHeight) / 2f
        val trackWidth = (size.width - thumbRadius * 2f).coerceAtLeast(1f)

        drawRoundRect(
            brush = Brush.horizontalGradient(
                colors = spectrum,
                startX = thumbRadius,
                endX = thumbRadius + trackWidth
            ),
            topLeft = Offset(thumbRadius, trackTop),
            size = Size(trackWidth, trackHeight),
            cornerRadius = CornerRadius(trackHeight / 2f, trackHeight / 2f)
        )
        drawRoundRect(
            color = Color.Black.copy(alpha = 0.12f),
            topLeft = Offset(thumbRadius, trackTop),
            size = Size(trackWidth, trackHeight),
            cornerRadius = CornerRadius(trackHeight / 2f, trackHeight / 2f),
            style = Stroke(width = 0.75.dp.toPx())
        )

        val fraction = (hue.coerceIn(0f, 360f) / 360f)
        val center = Offset(thumbRadius + fraction * trackWidth, size.height / 2f)
        drawCircle(color = thumbColor, radius = thumbRadius, center = center)
        drawCircle(
            color = Color.White,
            radius = thumbRadius,
            center = center,
            style = Stroke(width = 2.5.dp.toPx())
        )
        drawCircle(
            color = Color.Black.copy(alpha = 0.45f),
            radius = thumbRadius + 1.25.dp.toPx(),
            center = center,
            style = Stroke(width = 1.dp.toPx())
        )
    }
}
