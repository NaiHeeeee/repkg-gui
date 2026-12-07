package com.naihe.repkggui.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal object AppUpdateInstaller {
    fun hasPermission(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    fun permissionIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", context.packageName, null))

    suspend fun install(context: Context, ready: UpdateDownloadState.Ready): UpdateDownloadState =
        InAppUpdater.handOff(ready) {
            val intent = withContext(Dispatchers.IO) {
                val directory = InAppUpdater.cacheDirectory(context)
                InAppUpdater.verifyForInstall(directory, ready) { ensureActive() }
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", ready.apkFile)
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val launch: () -> Unit = { context.startActivity(intent) }
            launch
        }
}
