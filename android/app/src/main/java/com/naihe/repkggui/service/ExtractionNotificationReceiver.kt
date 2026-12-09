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
        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, ExtractionNotifications.NOTIF_ID_RESULT)
        val manager = context.getSystemService(NotificationManager::class.java)
        runCatching { manager.cancel(resultTag, notifId) }
    }

    companion object {
        internal const val ACTION_DISMISS_RESULT = "com.naihe.repkggui.action.DISMISS_EXTRACTION_RESULT"
        internal const val EXTRA_RESULT_TAG = "result_tag"
        internal const val EXTRA_NOTIF_ID = "notif_id"
    }
}
