package io.echomuse.app.alarms

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.echomuse.app.service.EchoMuseRuntime

/** Handles alarm fire broadcasts and system events that require re-arming persisted alarms. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext ?: context
        when (intent.action) {
            AlarmScheduler.ACTION_ALARM_FIRE -> {
                val id = intent.getStringExtra(AlarmScheduler.EXTRA_ALARM_ID)
                    ?: intent.data?.schemeSpecificPart
                    ?: return
                EchoMuseRuntime.initialize(app)
                AlarmScheduler.fired(app, id)
            }
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            -> AlarmScheduler.restore(app)
        }
    }
}
