package com.artem.blackoutwidget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** The "Switch to queue X" button of the queue-changed notification. */
class GroupChangeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext
        val id = intent?.getStringExtra(EXTRA_PLACE) ?: return
        val group = GroupUtil.normalizeGroup(intent.getStringExtra(EXTRA_GROUP).orEmpty()) ?: return
        Prefs.applyGroup(app, id, group)
        Notifier.cancelGroupChange(app, id)
        Scheduler.refreshNow(app)
    }

    companion object {
        const val EXTRA_PLACE = "place"
        const val EXTRA_GROUP = "group"
    }
}
