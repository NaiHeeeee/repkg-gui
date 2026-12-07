package com.naihe.repkggui.service

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class ExtractionNotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_DISMISS_RESULT) return
        val resultTag = intent.getStringExtra(EXTRA_RESULT_TAG)
        if (resultTag.isNullOrBlank()) return
        val manager = context.getSystemService(NotificationManager::class.java)
        runCatching { manager.cancel(resultTag, ExtractionNotifications.NOTIF_ID_RESULT) }
    }

    companion object {
        internal const val ACTION_DISMISS_RESULT = "com.naihe.repkggui.action.DISMISS_EXTRACTION_RESULT"
        internal const val EXTRA_RESULT_TAG = "result_tag"
    }
}
