package com.pomodoro

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Alarms do not survive a reboot, an app update, or a clock change, and they are
 * dropped when the exact-alarm permission is revoked. This receiver rebuilds them
 * from the persisted todo list whenever one of those happens.
 */
class ReminderBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> {
                TaskReminderScheduler.syncAll(context, TaskReminderScheduler.loadTasks(context))
            }
        }
    }
}
