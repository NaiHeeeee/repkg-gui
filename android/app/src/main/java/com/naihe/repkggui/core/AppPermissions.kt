package com.naihe.repkggui.core

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.naihe.repkggui.service.ExtractionNotificationSpec

enum class MediaAccessState {
    GRANTED,
    PARTIAL,
    NOT_GRANTED
}

data class AppPermissionsSnapshot(
    val allFilesAccessGranted: Boolean,
    val mediaAccessState: MediaAccessState,
    val notificationsGranted: Boolean,
    val supportsPromotedNotifications: Boolean,
    val promotedNotificationsGranted: Boolean,
    val installPackagesGranted: Boolean
) {
    val mediaAccessGranted: Boolean
        get() = mediaAccessState != MediaAccessState.NOT_GRANTED

    val totalManagedCount: Int
        get() = if (supportsPromotedNotifications) 5 else 4

    val grantedManagedCount: Int
        get() = (if (allFilesAccessGranted) 1 else 0) +
            (if (mediaAccessGranted) 1 else 0) +
            (if (notificationsGranted) 1 else 0) +
            (if (supportsPromotedNotifications && promotedNotificationsGranted) 1 else 0) +
            (if (installPackagesGranted) 1 else 0)

    val hasAllCorePermissions: Boolean
        get() = allFilesAccessGranted && mediaAccessGranted && notificationsGranted
}

enum class RuntimePermissionAction {
    REQUEST_RUNTIME,
    OPEN_SYSTEM_SETTINGS
}

enum class OnboardingPrimaryAction {
    REQUEST_NOTIFICATIONS,
    REQUEST_MEDIA,
    REQUEST_STORAGE,
    FINISH
}

object AppPermissions {
    fun snapshot(context: Context): AppPermissionsSnapshot {
        val allFiles = StorageAccess.hasAllFilesAccess()
        val mediaState = mediaAccessState(context)
        val notifications = hasNotificationPermission(context)
        val supportsPromoted = Build.VERSION.SDK_INT >= ExtractionNotificationSpec.LIVE_UPDATES_API
        val promoted = supportsPromoted && notifications && hasPromotedNotificationPermission(context)
        val installPackages = AppUpdateInstaller.hasPermission(context)
        return AppPermissionsSnapshot(
            allFilesAccessGranted = allFiles,
            mediaAccessState = mediaState,
            notificationsGranted = notifications,
            supportsPromotedNotifications = supportsPromoted,
            promotedNotificationsGranted = promoted,
            installPackagesGranted = installPackages
        )
    }

    fun mediaAccessState(context: Context): MediaAccessState {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val images = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_IMAGES
            ) == PackageManager.PERMISSION_GRANTED
            val video = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_VIDEO
            ) == PackageManager.PERMISSION_GRANTED
            val partialVisual = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                ) == PackageManager.PERMISSION_GRANTED
            resolveMediaAccessState(
                sdkInt = Build.VERSION.SDK_INT,
                readExternalGranted = false,
                imagesGranted = images,
                videoGranted = video,
                partialVisualGranted = partialVisual
            )
        } else {
            val readExternal = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            resolveMediaAccessState(
                sdkInt = Build.VERSION.SDK_INT,
                readExternalGranted = readExternal,
                imagesGranted = false,
                videoGranted = false,
                partialVisualGranted = false
            )
        }
    }

    internal fun resolveMediaAccessState(
        sdkInt: Int,
        readExternalGranted: Boolean,
        imagesGranted: Boolean,
        videoGranted: Boolean,
        partialVisualGranted: Boolean
    ): MediaAccessState {
        if (sdkInt < Build.VERSION_CODES.TIRAMISU) {
            return if (readExternalGranted) MediaAccessState.GRANTED else MediaAccessState.NOT_GRANTED
        }
        return when {
            imagesGranted && videoGranted -> MediaAccessState.GRANTED
            imagesGranted || videoGranted -> MediaAccessState.PARTIAL
            sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && partialVisualGranted -> MediaAccessState.PARTIAL
            else -> MediaAccessState.NOT_GRANTED
        }
    }

    @SuppressLint("InlinedApi")
    fun mediaPermissionsForSdk(sdkInt: Int = Build.VERSION.SDK_INT): Array<String> = when {
        sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        )
        sdkInt >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO
        )
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    fun hasNotificationPermission(context: Context): Boolean {
        val enabled = runCatching {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }.getOrDefault(false)
        if (!enabled) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("NewApi")
    private fun hasPromotedNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < ExtractionNotificationSpec.LIVE_UPDATES_API) return false
        return runCatching {
            context.getSystemService(NotificationManager::class.java)
                ?.canPostPromotedNotifications() == true
        }.getOrDefault(false)
    }

    internal fun resolveNotificationAction(
        sdkInt: Int,
        granted: Boolean,
        previouslyRequested: Boolean,
        shouldShowRationale: Boolean
    ): RuntimePermissionAction {
        if (granted || sdkInt < Build.VERSION_CODES.TIRAMISU) {
            return RuntimePermissionAction.OPEN_SYSTEM_SETTINGS
        }
        return if (!previouslyRequested || shouldShowRationale) {
            RuntimePermissionAction.REQUEST_RUNTIME
        } else {
            RuntimePermissionAction.OPEN_SYSTEM_SETTINGS
        }
    }

    internal fun resolveMediaAction(
        state: MediaAccessState,
        previouslyRequested: Boolean,
        shouldShowRationale: Boolean
    ): RuntimePermissionAction = when (state) {
        MediaAccessState.GRANTED -> RuntimePermissionAction.OPEN_SYSTEM_SETTINGS
        MediaAccessState.PARTIAL -> RuntimePermissionAction.REQUEST_RUNTIME
        MediaAccessState.NOT_GRANTED -> if (!previouslyRequested || shouldShowRationale) {
            RuntimePermissionAction.REQUEST_RUNTIME
        } else {
            RuntimePermissionAction.OPEN_SYSTEM_SETTINGS
        }
    }

    internal fun shouldShowFirstRunOnboarding(
        onboardingCompleted: Boolean,
        snapshot: AppPermissionsSnapshot
    ): Boolean = !onboardingCompleted && !snapshot.hasAllCorePermissions

    internal fun resolveOnboardingPrimaryAction(
        snapshot: AppPermissionsSnapshot,
        notificationAttemptedInSession: Boolean,
        mediaAttemptedInSession: Boolean
    ): OnboardingPrimaryAction = when {
        !snapshot.notificationsGranted && !notificationAttemptedInSession ->
            OnboardingPrimaryAction.REQUEST_NOTIFICATIONS
        !snapshot.mediaAccessGranted && !mediaAttemptedInSession ->
            OnboardingPrimaryAction.REQUEST_MEDIA
        !snapshot.allFilesAccessGranted ->
            OnboardingPrimaryAction.REQUEST_STORAGE
        else ->
            OnboardingPrimaryAction.FINISH
    }

    fun openAllFilesAccessSettings(context: Context): Boolean = launchFirstAvailable(
        context,
        listOf(
            Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                packageUri(context)
            ),
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
            appDetailsIntent(context)
        )
    )

    fun openNotificationSettings(context: Context): Boolean = launchFirstAvailable(
        context,
        listOf(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            appDetailsIntent(context)
        )
    )

    @SuppressLint("NewApi")
    fun openPromotedNotificationSettings(context: Context): Boolean {
        val candidates = buildList {
            if (Build.VERSION.SDK_INT >= ExtractionNotificationSpec.LIVE_UPDATES_API) {
                add(
                    Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                )
            }
            add(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            )
            add(appDetailsIntent(context))
        }
        return launchFirstAvailable(context, candidates)
    }

    fun openInstallUnknownAppsSettings(context: Context): Boolean = launchFirstAvailable(
        context,
        listOf(
            AppUpdateInstaller.permissionIntent(context),
            appDetailsIntent(context)
        )
    )

    fun openAppDetailsSettings(context: Context): Boolean =
        launchFirstAvailable(context, listOf(appDetailsIntent(context)))

    private fun appDetailsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(context))

    private fun packageUri(context: Context): Uri =
        Uri.fromParts("package", context.packageName, null)

    private fun launchFirstAvailable(context: Context, intents: List<Intent>): Boolean {
        for (intent in intents) {
            if (context !is Activity) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val launched = runCatching { context.startActivity(intent) }.isSuccess
            if (launched) return true
        }
        return false
    }
}
