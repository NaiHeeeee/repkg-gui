package com.naihe.repkggui.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PermMedia
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.naihe.repkggui.R
import com.naihe.repkggui.core.AppPermissions
import com.naihe.repkggui.core.AppPermissionsSnapshot
import com.naihe.repkggui.core.MediaAccessState
import com.naihe.repkggui.core.OnboardingPrimaryAction
import com.naihe.repkggui.ui.components.IconBadge
import com.naihe.repkggui.ui.components.IosSheet
import com.naihe.repkggui.ui.components.SettingsGroupCard
import com.naihe.repkggui.ui.components.SettingsGroupDivider
import com.naihe.repkggui.ui.components.SettingsNavRow
import com.naihe.repkggui.ui.components.SettingsSwitchRow

@Composable
internal fun PermissionsSettingsPage(
    snapshot: AppPermissionsSnapshot,
    rootModeEnabled: Boolean,
    rootSubtitle: String,
    onRefreshPermissions: () -> Unit,
    onRequestAllFilesAccess: () -> Unit,
    onRequestMediaAccess: () -> Unit,
    onRequestNotifications: () -> Unit,
    onRequestPromotedNotifications: () -> Unit,
    onRequestInstallPackages: () -> Unit,
    onRootModeChange: (Boolean) -> Unit,
    onOpenAppDetails: () -> Unit
) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        onRefreshPermissions()
    }

    Text(
        text = stringResource(R.string.perm_settings_intro),
        modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    SettingsGroupCard(title = stringResource(R.string.perm_section_core)) {
        SettingsNavRow(
            icon = Icons.Rounded.FolderOpen,
            title = stringResource(R.string.perm_all_files_title),
            subtitle = stringResource(R.string.perm_all_files_desc),
            iconTint = if (snapshot.allFilesAccessGranted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            iconBg = if (snapshot.allFilesAccessGranted) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
            } else {
                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
            },
            trailingContent = {
                PermissionStatusPill(
                    granted = snapshot.allFilesAccessGranted,
                    emphasizeMissing = true
                )
            },
            onClick = onRequestAllFilesAccess
        )
        SettingsGroupDivider()
        SettingsNavRow(
            icon = Icons.Rounded.PermMedia,
            title = stringResource(R.string.perm_media_title),
            subtitle = stringResource(R.string.perm_media_desc),
            trailingContent = {
                MediaPermissionStatusPill(state = snapshot.mediaAccessState)
            },
            onClick = onRequestMediaAccess
        )
        SettingsGroupDivider()
        SettingsNavRow(
            icon = Icons.Rounded.Notifications,
            title = stringResource(R.string.perm_notifications_title),
            subtitle = stringResource(R.string.perm_notifications_desc),
            trailingContent = {
                PermissionStatusPill(
                    granted = snapshot.notificationsGranted,
                    emphasizeMissing = false
                )
            },
            onClick = onRequestNotifications
        )
    }

    Spacer(Modifier.height(18.dp))

    SettingsGroupCard(title = stringResource(R.string.perm_section_optional)) {
        if (snapshot.supportsPromotedNotifications) {
            SettingsNavRow(
                icon = Icons.Rounded.NotificationsActive,
                title = stringResource(R.string.perm_promoted_notifications_title),
                subtitle = stringResource(
                    if (snapshot.notificationsGranted) {
                        R.string.perm_promoted_notifications_desc
                    } else {
                        R.string.perm_promoted_notifications_need_base
                    }
                ),
                trailingContent = {
                    PermissionStatusPill(
                        granted = snapshot.promotedNotificationsGranted,
                        emphasizeMissing = false
                    )
                },
                onClick = onRequestPromotedNotifications
            )
            SettingsGroupDivider()
        }
        SettingsNavRow(
            icon = Icons.Rounded.SystemUpdate,
            title = stringResource(R.string.perm_install_packages_title),
            subtitle = stringResource(R.string.perm_install_packages_desc),
            trailingContent = {
                PermissionStatusPill(
                    granted = snapshot.installPackagesGranted,
                    emphasizeMissing = false
                )
            },
            onClick = onRequestInstallPackages
        )
        SettingsGroupDivider()
        SettingsSwitchRow(
            icon = Icons.Rounded.AdminPanelSettings,
            title = stringResource(R.string.settings_root_mode),
            subtitle = rootSubtitle,
            checked = rootModeEnabled,
            onCheckedChange = onRootModeChange
        )
    }

    Spacer(Modifier.height(18.dp))

    SettingsGroupCard(title = stringResource(R.string.perm_section_system)) {
        SettingsNavRow(
            icon = Icons.Rounded.Settings,
            title = stringResource(R.string.perm_open_system_settings),
            subtitle = stringResource(R.string.perm_open_system_settings_desc),
            onClick = onOpenAppDetails
        )
    }
}

@Composable
internal fun FirstRunPermissionsSheet(
    snapshot: AppPermissionsSnapshot,
    notificationAttemptedInSession: Boolean,
    mediaAttemptedInSession: Boolean,
    onRefreshPermissions: () -> Unit,
    onRequestAllFilesAccess: () -> Unit,
    onRequestMediaAccess: () -> Unit,
    onRequestNotifications: () -> Unit,
    onRequestPromotedNotifications: () -> Unit,
    onRequestInstallPackages: () -> Unit,
    onComplete: () -> Unit
) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        onRefreshPermissions()
    }

    val primaryAction = AppPermissions.resolveOnboardingPrimaryAction(
        snapshot = snapshot,
        notificationAttemptedInSession = notificationAttemptedInSession,
        mediaAttemptedInSession = mediaAttemptedInSession
    )

    IosSheet(
        title = stringResource(R.string.perm_onboarding_title),
        onDismissRequest = onComplete
    ) {
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
        ) {
            Text(
                text = stringResource(R.string.perm_onboarding_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
            Spacer(Modifier.height(14.dp))

            SettingsGroupCard(title = stringResource(R.string.perm_section_core)) {
                OnboardingPermissionRow(
                    icon = Icons.Rounded.FolderOpen,
                    title = stringResource(R.string.perm_all_files_title),
                    subtitle = stringResource(R.string.perm_all_files_desc),
                    granted = snapshot.allFilesAccessGranted,
                    emphasizeMissing = true,
                    onClick = onRequestAllFilesAccess
                )
                SettingsGroupDivider()
                OnboardingPermissionRow(
                    icon = Icons.Rounded.PermMedia,
                    title = stringResource(R.string.perm_media_title),
                    subtitle = stringResource(R.string.perm_media_desc),
                    granted = snapshot.mediaAccessState == MediaAccessState.GRANTED,
                    partial = snapshot.mediaAccessState == MediaAccessState.PARTIAL,
                    emphasizeMissing = false,
                    onClick = onRequestMediaAccess
                )
                SettingsGroupDivider()
                OnboardingPermissionRow(
                    icon = Icons.Rounded.Notifications,
                    title = stringResource(R.string.perm_notifications_title),
                    subtitle = stringResource(R.string.perm_notifications_desc),
                    granted = snapshot.notificationsGranted,
                    emphasizeMissing = false,
                    onClick = onRequestNotifications
                )
            }

            Spacer(Modifier.height(14.dp))

            SettingsGroupCard(title = stringResource(R.string.perm_section_optional_short)) {
                if (snapshot.supportsPromotedNotifications) {
                    OnboardingPermissionRow(
                        icon = Icons.Rounded.NotificationsActive,
                        title = stringResource(R.string.perm_promoted_notifications_title),
                        subtitle = stringResource(
                            if (snapshot.notificationsGranted) {
                                R.string.perm_promoted_notifications_desc
                            } else {
                                R.string.perm_promoted_notifications_need_base
                            }
                        ),
                        granted = snapshot.promotedNotificationsGranted,
                        emphasizeMissing = false,
                        onClick = onRequestPromotedNotifications
                    )
                    SettingsGroupDivider()
                }
                OnboardingPermissionRow(
                    icon = Icons.Rounded.SystemUpdate,
                    title = stringResource(R.string.perm_install_packages_title),
                    subtitle = stringResource(R.string.perm_install_packages_desc),
                    granted = snapshot.installPackagesGranted,
                    emphasizeMissing = false,
                    onClick = onRequestInstallPackages
                )
            }
            Spacer(Modifier.height(8.dp))
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Button(
                onClick = {
                    when (primaryAction) {
                        OnboardingPrimaryAction.REQUEST_NOTIFICATIONS -> onRequestNotifications()
                        OnboardingPrimaryAction.REQUEST_MEDIA -> onRequestMediaAccess()
                        OnboardingPrimaryAction.REQUEST_STORAGE -> onRequestAllFilesAccess()
                        OnboardingPrimaryAction.FINISH -> onComplete()
                    }
                },
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Text(
                    text = stringResource(
                        when (primaryAction) {
                            OnboardingPrimaryAction.REQUEST_NOTIFICATIONS -> R.string.perm_onboarding_next_notifications
                            OnboardingPrimaryAction.REQUEST_MEDIA -> R.string.perm_onboarding_next_media
                            OnboardingPrimaryAction.REQUEST_STORAGE -> R.string.perm_onboarding_next_storage
                            OnboardingPrimaryAction.FINISH -> R.string.perm_onboarding_start
                        }
                    )
                )
            }
            if (primaryAction != OnboardingPrimaryAction.FINISH) {
                TextButton(
                    onClick = onComplete,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 42.dp)
                ) {
                    Text(stringResource(R.string.perm_onboarding_later))
                }
            }
        }
    }
}

@Composable
private fun OnboardingPermissionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    granted: Boolean,
    partial: Boolean = false,
    emphasizeMissing: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 60.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        IconBadge(
            icon = icon,
            containerColor = when {
                granted -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                partial -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.75f)
                emphasizeMissing -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
                else -> MaterialTheme.colorScheme.surfaceVariant
            },
            iconTint = when {
                granted -> MaterialTheme.colorScheme.primary
                partial -> MaterialTheme.colorScheme.onTertiaryContainer
                emphasizeMissing -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        OnboardingActionPill(granted = granted, partial = partial)
    }
}

@Composable
private fun MediaPermissionStatusPill(state: MediaAccessState) {
    when (state) {
        MediaAccessState.GRANTED -> PermissionStatusPill(granted = true, emphasizeMissing = false)
        MediaAccessState.PARTIAL -> {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.tertiaryContainer) {
                Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = stringResource(R.string.perm_status_partial),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        maxLines = 1
                    )
                }
            }
        }
        MediaAccessState.NOT_GRANTED -> PermissionStatusPill(granted = false, emphasizeMissing = false)
    }
}

@Composable
private fun PermissionStatusPill(
    granted: Boolean,
    emphasizeMissing: Boolean
) {
    val containerColor = when {
        granted -> MaterialTheme.colorScheme.primaryContainer
        emphasizeMissing -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val contentColor = when {
        granted -> MaterialTheme.colorScheme.onPrimaryContainer
        emphasizeMissing -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(shape = CircleShape, color = containerColor) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (granted) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(13.dp)
                )
            }
            Text(
                text = stringResource(if (granted) R.string.perm_status_granted else R.string.perm_status_not_granted),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = contentColor,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun OnboardingActionPill(granted: Boolean, partial: Boolean = false) {
    val containerColor = when {
        granted -> MaterialTheme.colorScheme.primaryContainer
        partial -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.secondaryContainer
    }
    val contentColor = when {
        granted -> MaterialTheme.colorScheme.onPrimaryContainer
        partial -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onSecondaryContainer
    }
    Surface(shape = CircleShape, color = containerColor) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (granted) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(13.dp)
                )
            }
            Text(
                text = stringResource(
                    when {
                        granted -> R.string.perm_status_granted
                        partial -> R.string.perm_status_partial
                        else -> R.string.perm_all_files_action
                    }
                ),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = contentColor,
                maxLines = 1
            )
        }
    }
}
