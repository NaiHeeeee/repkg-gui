package com.naihe.repkggui

import android.Manifest
import android.os.Build
import com.naihe.repkggui.core.AppPermissions
import com.naihe.repkggui.core.AppPermissionsSnapshot
import com.naihe.repkggui.core.MediaAccessState
import com.naihe.repkggui.core.OnboardingPrimaryAction
import com.naihe.repkggui.core.RuntimePermissionAction
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppPermissionsTest {

    @Test
    fun snapshotCountsReflectApiSupportAndCoreStatus() {
        val preAndroid16 = AppPermissionsSnapshot(
            allFilesAccessGranted = true,
            mediaAccessState = MediaAccessState.GRANTED,
            notificationsGranted = true,
            supportsPromotedNotifications = false,
            promotedNotificationsGranted = true, // ignored when unsupported
            installPackagesGranted = false
        )
        assertEquals(4, preAndroid16.totalManagedCount)
        assertEquals(3, preAndroid16.grantedManagedCount)
        assertTrue(preAndroid16.hasAllCorePermissions)

        val android16AllGranted = AppPermissionsSnapshot(
            allFilesAccessGranted = true,
            mediaAccessState = MediaAccessState.PARTIAL,
            notificationsGranted = true,
            supportsPromotedNotifications = true,
            promotedNotificationsGranted = true,
            installPackagesGranted = true
        )
        assertEquals(5, android16AllGranted.totalManagedCount)
        assertEquals(5, android16AllGranted.grantedManagedCount)
        assertTrue(android16AllGranted.mediaAccessGranted)
        assertTrue(android16AllGranted.hasAllCorePermissions)

        val missingMediaAndStorage = AppPermissionsSnapshot(
            allFilesAccessGranted = false,
            mediaAccessState = MediaAccessState.NOT_GRANTED,
            notificationsGranted = true,
            supportsPromotedNotifications = true,
            promotedNotificationsGranted = false,
            installPackagesGranted = true
        )
        assertEquals(5, missingMediaAndStorage.totalManagedCount)
        assertEquals(2, missingMediaAndStorage.grantedManagedCount)
        assertFalse(missingMediaAndStorage.mediaAccessGranted)
        assertFalse(missingMediaAndStorage.hasAllCorePermissions)
    }

    @Test
    fun mediaPermissionsAndStatesMatchAndroidSdkLevels() {
        // Android 12 (API 31/32): READ_EXTERNAL_STORAGE
        assertArrayEquals(
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE),
            AppPermissions.mediaPermissionsForSdk(Build.VERSION_CODES.S)
        )
        assertEquals(
            MediaAccessState.GRANTED,
            AppPermissions.resolveMediaAccessState(
                sdkInt = Build.VERSION_CODES.S,
                readExternalGranted = true,
                imagesGranted = false,
                videoGranted = false,
                partialVisualGranted = false
            )
        )
        assertEquals(
            MediaAccessState.NOT_GRANTED,
            AppPermissions.resolveMediaAccessState(
                sdkInt = Build.VERSION_CODES.S_V2,
                readExternalGranted = false,
                imagesGranted = true,
                videoGranted = true,
                partialVisualGranted = true
            )
        )

        // Android 13 (API 33): READ_MEDIA_IMAGES + READ_MEDIA_VIDEO
        assertArrayEquals(
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO),
            AppPermissions.mediaPermissionsForSdk(Build.VERSION_CODES.TIRAMISU)
        )
        assertEquals(
            MediaAccessState.GRANTED,
            AppPermissions.resolveMediaAccessState(
                sdkInt = Build.VERSION_CODES.TIRAMISU,
                readExternalGranted = false,
                imagesGranted = true,
                videoGranted = true,
                partialVisualGranted = false
            )
        )
        assertEquals(
            MediaAccessState.PARTIAL,
            AppPermissions.resolveMediaAccessState(
                sdkInt = Build.VERSION_CODES.TIRAMISU,
                readExternalGranted = false,
                imagesGranted = true,
                videoGranted = false,
                partialVisualGranted = false
            )
        )

        // Android 14+ (API 34+): includes READ_MEDIA_VISUAL_USER_SELECTED
        assertArrayEquals(
            arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            ),
            AppPermissions.mediaPermissionsForSdk(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        )
        assertEquals(
            MediaAccessState.PARTIAL,
            AppPermissions.resolveMediaAccessState(
                sdkInt = 36,
                readExternalGranted = false,
                imagesGranted = false,
                videoGranted = false,
                partialVisualGranted = true
            )
        )
        assertEquals(
            MediaAccessState.NOT_GRANTED,
            AppPermissions.resolveMediaAccessState(
                sdkInt = 36,
                readExternalGranted = false,
                imagesGranted = false,
                videoGranted = false,
                partialVisualGranted = false
            )
        )
    }

    @Test
    fun notificationAndMediaActionsRouteRuntimeOrSettingsAccurately() {
        // Android 12 (API 31/32): no runtime POST_NOTIFICATIONS dialog
        assertEquals(
            RuntimePermissionAction.OPEN_SYSTEM_SETTINGS,
            AppPermissions.resolveNotificationAction(
                sdkInt = Build.VERSION_CODES.S,
                granted = false,
                previouslyRequested = false,
                shouldShowRationale = false
            )
        )
        // Android 13+: first request -> runtime dialog
        assertEquals(
            RuntimePermissionAction.REQUEST_RUNTIME,
            AppPermissions.resolveNotificationAction(
                sdkInt = Build.VERSION_CODES.TIRAMISU,
                granted = false,
                previouslyRequested = false,
                shouldShowRationale = false
            )
        )
        // Android 13+: denied once (rationale true) -> runtime dialog again
        assertEquals(
            RuntimePermissionAction.REQUEST_RUNTIME,
            AppPermissions.resolveNotificationAction(
                sdkInt = 36,
                granted = false,
                previouslyRequested = true,
                shouldShowRationale = true
            )
        )
        // Android 13+: permanently denied -> system settings
        assertEquals(
            RuntimePermissionAction.OPEN_SYSTEM_SETTINGS,
            AppPermissions.resolveNotificationAction(
                sdkInt = 36,
                granted = false,
                previouslyRequested = true,
                shouldShowRationale = false
            )
        )

        // Media permission routing
        assertEquals(
            RuntimePermissionAction.OPEN_SYSTEM_SETTINGS,
            AppPermissions.resolveMediaAction(
                state = MediaAccessState.GRANTED,
                previouslyRequested = false,
                shouldShowRationale = false
            )
        )
        assertEquals(
            RuntimePermissionAction.REQUEST_RUNTIME,
            AppPermissions.resolveMediaAction(
                state = MediaAccessState.PARTIAL,
                previouslyRequested = true,
                shouldShowRationale = false
            )
        )
        assertEquals(
            RuntimePermissionAction.REQUEST_RUNTIME,
            AppPermissions.resolveMediaAction(
                state = MediaAccessState.NOT_GRANTED,
                previouslyRequested = false,
                shouldShowRationale = false
            )
        )
        assertEquals(
            RuntimePermissionAction.OPEN_SYSTEM_SETTINGS,
            AppPermissions.resolveMediaAction(
                state = MediaAccessState.NOT_GRANTED,
                previouslyRequested = true,
                shouldShowRationale = false
            )
        )
    }

    @Test
    fun firstRunOnboardingShowsOnlyWhenIncompleteAndCorePermissionsMissing() {
        val noneGranted = AppPermissionsSnapshot(
            allFilesAccessGranted = false,
            mediaAccessState = MediaAccessState.NOT_GRANTED,
            notificationsGranted = false,
            supportsPromotedNotifications = true,
            promotedNotificationsGranted = false,
            installPackagesGranted = false
        )
        val storageAndNotificationsOnly = noneGranted.copy(
            allFilesAccessGranted = true,
            notificationsGranted = true
        )
        val coreGranted = storageAndNotificationsOnly.copy(mediaAccessState = MediaAccessState.GRANTED)

        assertTrue(AppPermissions.shouldShowFirstRunOnboarding(onboardingCompleted = false, snapshot = noneGranted))
        assertTrue(AppPermissions.shouldShowFirstRunOnboarding(onboardingCompleted = false, snapshot = storageAndNotificationsOnly))
        assertFalse(AppPermissions.shouldShowFirstRunOnboarding(onboardingCompleted = false, snapshot = coreGranted))
        assertFalse(AppPermissions.shouldShowFirstRunOnboarding(onboardingCompleted = true, snapshot = noneGranted))
    }

    @Test
    fun onboardingPrimaryActionAdvancesWithoutTrappingUser() {
        val noneGranted = AppPermissionsSnapshot(
            allFilesAccessGranted = false,
            mediaAccessState = MediaAccessState.NOT_GRANTED,
            notificationsGranted = false,
            supportsPromotedNotifications = true,
            promotedNotificationsGranted = false,
            installPackagesGranted = false
        )

        // Step 1: fast in-app notification prompt
        assertEquals(
            OnboardingPrimaryAction.REQUEST_NOTIFICATIONS,
            AppPermissions.resolveOnboardingPrimaryAction(
                noneGranted,
                notificationAttemptedInSession = false,
                mediaAttemptedInSession = false
            )
        )
        // Step 2: fast in-app media prompt
        assertEquals(
            OnboardingPrimaryAction.REQUEST_MEDIA,
            AppPermissions.resolveOnboardingPrimaryAction(
                noneGranted,
                notificationAttemptedInSession = true,
                mediaAttemptedInSession = false
            )
        )
        // Step 3: jump to All Files Access settings
        assertEquals(
            OnboardingPrimaryAction.REQUEST_STORAGE,
            AppPermissions.resolveOnboardingPrimaryAction(
                noneGranted,
                notificationAttemptedInSession = true,
                mediaAttemptedInSession = true
            )
        )
        // Step 4: finishes once storage granted and prompts attempted (or granted)
        assertEquals(
            OnboardingPrimaryAction.FINISH,
            AppPermissions.resolveOnboardingPrimaryAction(
                noneGranted.copy(allFilesAccessGranted = true),
                notificationAttemptedInSession = true,
                mediaAttemptedInSession = true
            )
        )
        // When all core permissions granted, finishes immediately
        assertEquals(
            OnboardingPrimaryAction.FINISH,
            AppPermissions.resolveOnboardingPrimaryAction(
                noneGranted.copy(
                    allFilesAccessGranted = true,
                    mediaAccessState = MediaAccessState.GRANTED,
                    notificationsGranted = true
                ),
                notificationAttemptedInSession = false,
                mediaAttemptedInSession = false
            )
        )
    }
}
