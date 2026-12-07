package com.naihe.repkggui.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.naihe.repkggui.R
import com.naihe.repkggui.ui.theme.ThemeColorPreset
import com.naihe.repkggui.ui.theme.ThemeColorPresets
import com.naihe.repkggui.ui.theme.bestContrastInk

@Composable
internal fun ThemePresetGrid(
    activePreset: ThemeColorPreset?,
    onSelectPreset: (Int?) -> Unit,
    onCustomClick: () -> Unit
) {
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        (ThemeColorPresets + listOf(null)).chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { preset ->
                    val isSelected = preset == activePreset
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .selectable(
                                selected = isSelected,
                                role = if (preset == null) Role.Button else Role.RadioButton,
                                onClick = { if (preset == null) onCustomClick() else onSelectPreset(preset.argb) }
                            )
                            .padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (preset == null) {
                            CustomSwatch(isSelected)
                        } else {
                            PresetSwatch(preset, isSelected)
                        }
                        Text(
                            text = stringResource(preset?.labelRes ?: R.string.settings_accent_custom),
                            style = MaterialTheme.typography.labelSmall,
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PresetSwatch(preset: ThemeColorPreset, isSelected: Boolean) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawArc(preset.ringLeft, startAngle = 90f, sweepAngle = 180f, useCenter = true)
            drawArc(preset.ringTopRight, startAngle = 270f, sweepAngle = 90f, useCenter = true)
            drawArc(preset.ringBottomRight, startAngle = 0f, sweepAngle = 90f, useCenter = true)
            drawCircle(preset.swatchCenter, radius = size.minDimension * 0.28f)
        }
        if (isSelected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = bestContrastInk(preset.swatchCenter, Color.Black, Color.White),
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun CustomSwatch(isSelected: Boolean) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(40.dp)
            .background(if (isSelected) colors.primary else colors.surfaceContainerHigh, CircleShape)
            .border(
                width = 1.5.dp,
                brush = Brush.sweepGradient(ThemeColorPresets.map { it.swatchCenter } + ThemeColorPresets.first().swatchCenter),
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (isSelected) Icons.Rounded.Check else Icons.Rounded.ColorLens,
            contentDescription = null,
            tint = if (isSelected) colors.onPrimary else colors.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
    }
}
