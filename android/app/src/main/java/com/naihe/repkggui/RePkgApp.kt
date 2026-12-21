package com.naihe.repkggui

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.annotation.MainThread
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.gif.AnimatedImageDecoder
import coil3.request.crossfade
import com.naihe.repkggui.service.ExtractionNotifications
import com.topjohnwu.superuser.Shell

class RePkgApp : Application(), SingletonImageLoader.Factory {
    private var startedActivities = 0

    @get:MainThread
    internal val isAppInForeground: Boolean
        get() = startedActivities > 0

    companion object {
        init {
            Shell.enableVerboseLogging = BuildConfig.DEBUG
            Shell.setDefaultBuilder(
                Shell.Builder.create()
                    .setFlags(Shell.FLAG_MOUNT_MASTER)
                    .setTimeout(10)
            )
        }
    }

    override fun onCreate() {
        super.onCreate()
        com.naihe.repkggui.core.StorageAccess.cleanupPackStage(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities++
                ExtractionNotifications.clearFinishedIfIdle(activity)
            }

            override fun onActivityResumed(activity: Activity) {
                ExtractionNotifications.clearFinishedIfIdle(activity)
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities--
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        return ImageLoader.Builder(context)
            .components {
                add(AnimatedImageDecoder.Factory())
            }
            .crossfade(true)
            .build()
    }
}
