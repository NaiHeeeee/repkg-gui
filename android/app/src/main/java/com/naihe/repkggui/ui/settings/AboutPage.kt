package com.naihe.repkggui.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.naihe.repkggui.BuildConfig
import com.naihe.repkggui.R
import com.naihe.repkggui.core.UpdateChecker
import com.naihe.repkggui.ui.components.SettingsGroupCard
import com.naihe.repkggui.ui.components.SettingsGroupDivider
import com.naihe.repkggui.ui.components.SettingsNavRow

private data class OpenSourceLibrary(
    val name: String,
    val license: String,
    val copyright: String,
    val url: String
)

private val OPEN_SOURCE_LIBRARIES = listOf(
    OpenSourceLibrary(
        name = "AndroidLiquidGlass (Backdrop)",
        license = "Apache-2.0",
        copyright = "Copyright 2025 Kyant",
        url = "https://github.com/Kyant0/AndroidLiquidGlass"
    ),
    OpenSourceLibrary(
        name = "Capsule / Shapes",
        license = "Apache-2.0",
        copyright = "Copyright Kyant",
        url = "https://github.com/Kyant0/Capsule"
    ),
    OpenSourceLibrary(
        name = "RePKG",
        license = "MIT",
        copyright = "Copyright notscuffed",
        url = "https://github.com/notscuffed/repkg"
    ),
    OpenSourceLibrary(
        name = "libsu",
        license = "Apache-2.0",
        copyright = "Copyright topjohnwu",
        url = "https://github.com/topjohnwu/libsu"
    ),
    OpenSourceLibrary(
        name = "Coil",
        license = "Apache-2.0",
        copyright = "Copyright Coil Contributors",
        url = "https://github.com/coil-kt/coil"
    ),
    OpenSourceLibrary(
        name = "Jetpack Compose & AndroidX",
        license = "Apache-2.0",
        copyright = "Copyright The Android Open Source Project",
        url = "https://github.com/androidx/androidx"
    ),
    OpenSourceLibrary(
        name = "image-rs",
        license = "MIT / Apache-2.0",
        copyright = "Copyright image-rs Contributors",
        url = "https://github.com/image-rs/image"
    ),
    OpenSourceLibrary(
        name = "lz4_flex",
        license = "MIT",
        copyright = "Copyright PSeitz",
        url = "https://github.com/PSeitz/lz4_flex"
    ),
    OpenSourceLibrary(
        name = "texture2ddecoder",
        license = "MIT",
        copyright = "Copyright K0lb3",
        url = "https://github.com/K0lb3/texture2ddecoder"
    ),
    OpenSourceLibrary(
        name = "jni-rs",
        license = "MIT / Apache-2.0",
        copyright = "Copyright jni-rs Contributors",
        url = "https://github.com/jni-rs/jni-rs"
    )
)

@Composable
internal fun AboutContent(onOpenUrl: (String) -> Unit) {
    val context = LocalContext.current
    val appIconBitmap = remember(context) {
        runCatching {
            context.applicationInfo.loadIcon(context.packageManager)
                .toBitmap(width = 192, height = 192)
                .asImageBitmap()
        }.getOrNull()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // App Icon + Name + Version + Description
        if (appIconBitmap != null) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                shadowElevation = 2.dp
            ) {
                Image(
                    bitmap = appIconBitmap,
                    contentDescription = stringResource(R.string.app_name),
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(22.dp))
                )
            }
            Spacer(Modifier.height(12.dp))
        }

        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(6.dp))
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
        ) {
            Text(
                text = "${stringResource(R.string.settings_about_version_label)} v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.settings_about_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        )

        Spacer(Modifier.height(18.dp))

        SettingsGroupCard(title = stringResource(R.string.settings_about_repo_section)) {
            SettingsNavRow(
                icon = Icons.Rounded.Code,
                title = stringResource(R.string.settings_open_repo),
                subtitle = "github.com/naiheeeee/repkg-gui · MIT · Copyright (c) 2025 NaiHe",
                onClick = { onOpenUrl(UpdateChecker.REPO_URL) }
            )
        }

        Spacer(Modifier.height(18.dp))

        SettingsGroupCard(title = stringResource(R.string.settings_about_oss_section)) {
            OPEN_SOURCE_LIBRARIES.forEachIndexed { idx, lib ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 58.dp)
                        .clickable { onOpenUrl(lib.url) }
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = lib.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                            ) {
                                Text(
                                    text = lib.license,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = lib.copyright,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.size(16.dp)
                    )
                }
                if (idx < OPEN_SOURCE_LIBRARIES.lastIndex) {
                    SettingsGroupDivider(hasIcon = false)
                }
            }
        }
    }
}
