package com.pomodoro

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.pomodoro.ui.TodoSection
import com.pomodoro.ui.TodoTask
import java.util.Calendar

/**
 * Schedules an alarm for every todo task that has a time on it, so the task is
 * announced with a notification at exactly that time — even when the app is not
 * running.
 *
 * The whole set of alarms is rebuilt from scratch on every change ([syncAll]):
 * the ids scheduled last time are kept in prefs so their alarms can be cancelled
 * before the new ones go in. That keeps deleted, rescheduled and completed tasks
 * from leaving stale alarms behind without having to diff task lists.
 */
object TaskReminderScheduler {

    const val ACTION_TASK_REMINDER = "com.pomodoro.ACTION_TASK_REMINDER"
    const val ACTION_DISMISS_ALARM = "com.pomodoro.ACTION_DISMISS_ALARM"
    const val EXTRA_TASK_ID = "task_id"
    const val EXTRA_TASK_TITLE = "task_title"
    const val EXTRA_TASK_DESCRIPTION = "task_description"
    /** Set on the alarm for a task's "remind me later", as opposed to its scheduled time. */
    const val EXTRA_IS_REMIND_LATER = "is_remind_later"

    /** Marks a "remind me later" entry in the stored ids of scheduled alarms. */
    private const val REMIND_LATER_PREFIX = "later:"

    private const val PREFS_NAME = "pomodoro_prefs"
    private const val KEY_TODOS = "todo_tasks"
    private const val KEY_SCHEDULED_IDS = "scheduled_reminder_ids"

    // A reminder whose moment is within this window of "now" counts as already
    // past. Without it, rescheduling from inside the alarm that just fired would
    // land on the same instant again and fire in a loop.
    private const val LEEWAY_MILLIS = 60_000L

    private val gson = Gson()

    /** Reads the persisted todo list — used when the app process was started by an alarm. */
    fun loadTasks(ctx: Context): List<TodoTask> {
        val json = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_TODOS, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<TodoTask>>() {}.type
            gson.fromJson<List<TodoTask>>(json, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Cancels every previously scheduled reminder and re-schedules from [tasks]. */
    fun syncAll(ctx: Context, tasks: List<TodoTask>) {
        val alarmManager = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        prefs.getStringSet(KEY_SCHEDULED_IDS, emptySet())
            ?.toSet()
            ?.forEach { key ->
                val later = key.startsWith(REMIND_LATER_PREFIX)
                key.removePrefix(REMIND_LATER_PREFIX).toLongOrNull()
                    ?.let { cancel(ctx, alarmManager, it, later) }
            }

        val now = System.currentTimeMillis()
        val scheduled = mutableSetOf<String>()
        tasks.forEach { task ->
            reminderTimeFor(task, now)?.let { at ->
                if (schedule(ctx, alarmManager, task, at, remindLater = false)) {
                    scheduled.add(task.id.toString())
                }
            }
            remindLaterTimeFor(task, now)?.let { at ->
                if (schedule(ctx, alarmManager, task, at, remindLater = true)) {
                    scheduled.add(REMIND_LATER_PREFIX + task.id)
                }
            }
        }

        prefs.edit().putStringSet(KEY_SCHEDULED_IDS, scheduled).apply()
    }

    /**
     * The next moment [task] should be announced, or null when it should not be.
     *
     * A task only has a reminder if it has a time. The date it belongs to is its
     * [TodoTask.scheduledDate], falling back to today for tasks sitting in the
     * Today section. Repeating tasks always roll on to their next occurrence;
     * one-off tasks whose moment has passed get nothing.
     */
    fun reminderTimeFor(task: TodoTask, now: Long): Long? {
        if (task.section == TodoSection.ARCHIVED) return null
        val time = task.scheduledTime ?: return null

        val timeOfDay = Calendar.getInstance().apply { timeInMillis = time }
        val hour = timeOfDay.get(Calendar.HOUR_OF_DAY)
        val minute = timeOfDay.get(Calendar.MINUTE)

        if (task.isRepeatable) {
            val next = Calendar.getInstance().apply {
                // Start from the task's own date when it is still ahead (e.g. a weekday
                // task waiting over the weekend), otherwise from today.
                timeInMillis = maxOf(now, task.scheduledDate ?: now)
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            // Walk forward to the first slot that is still ahead, falls on a day the
            // task repeats on, and isn't an occurrence that was already ticked off.
            repeat(8) {
                if (next.timeInMillis > now + LEEWAY_MILLIS &&
                    task.occursOn(next.timeInMillis) &&
                    !isDoneOn(task, next.timeInMillis)
                ) return next.timeInMillis
                next.add(Calendar.DAY_OF_YEAR, 1)
            }
            return null
        }

        if (task.isDone) return null

        val anchorDate = task.scheduledDate
            ?: if (task.section == TodoSection.TODAY) now else return null

        val at = Calendar.getInstance().apply {
            timeInMillis = anchorDate
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        return if (at > now + LEEWAY_MILLIS) at else null
    }

    /**
     * When [task]'s "remind me later" should fire, or null when there is none
     * pending. It is a fixed instant, so it needs no leeway to avoid re-firing.
     */
    fun remindLaterTimeFor(task: TodoTask, now: Long): Long? {
        if (task.section == TodoSection.ARCHIVED) return null
        if (!task.isRepeatable && task.isDone) return null
        return task.remindAt?.takeIf { it > now }
    }

    /**
     * Whether [task] counts as done on the day containing [dayMillis]. A repeating
     * task is only done for the occurrence it was ticked on; the app resets it the
     * next time it opens, but an alarm may fire before that.
     */
    fun isDoneOn(task: TodoTask, dayMillis: Long): Boolean {
        if (!task.isRepeatable) return task.isDone
        return task.isDoneOnDay(dayMillis)
    }

    /** True when the OS lets us fire alarms at the exact minute the user asked for. */
    fun canScheduleExact(ctx: Context): Boolean {
        val alarmManager = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }
    }

    private fun schedule(
        ctx: Context,
        alarmManager: AlarmManager,
        task: TodoTask,
        atMillis: Long,
        remindLater: Boolean
    ): Boolean {
        val pendingIntent = reminderIntent(
            ctx,
            task.id,
            remindLater,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        ) { intent ->
            intent.putExtra(EXTRA_IS_REMIND_LATER, remindLater)
            intent.putExtra(EXTRA_TASK_TITLE, task.text)
            intent.putExtra(EXTRA_TASK_DESCRIPTION, task.description)
        } ?: return false

        return try {
            if (remindLater && task.remindWithAlarm && canScheduleExact(ctx)) {
                // An alarm-clock alarm is never deferred, and shows in the status bar.
                val open = PendingIntent.getActivity(
                    ctx, 0, Intent(ctx, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE
                )
                alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(atMillis, open), pendingIntent)
            } else if (canScheduleExact(ctx)) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pendingIntent)
            } else {
                // Without the exact-alarm permission the best we can do is a
                // doze-friendly inexact alarm, which may run a few minutes late.
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pendingIntent)
            }
            true
        } catch (_: SecurityException) {
            try {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pendingIntent)
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun cancel(ctx: Context, alarmManager: AlarmManager, taskId: Long, remindLater: Boolean) {
        val pendingIntent = reminderIntent(
            ctx,
            taskId,
            remindLater,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        ) ?: return
        alarmManager.cancel(pendingIntent)
        pendingIntent.cancel()
    }

    /**
     * The PendingIntent identifying one of a task's reminders. The task id goes into the
     * intent's data (and the request code) so each task addresses its own alarm —
     * extras are ignored when the system matches PendingIntents.
     */
    private fun reminderIntent(
        ctx: Context,
        taskId: Long,
        remindLater: Boolean,
        flags: Int,
        fill: (Intent) -> Unit = {}
    ): PendingIntent? {
        val intent = Intent(ctx, TaskReminderReceiver::class.java).apply {
            action = ACTION_TASK_REMINDER
            val kind = if (remindLater) "todo-later" else "todo"
            data = Uri.parse("pomodoro://$kind/$taskId")
            putExtra(EXTRA_TASK_ID, taskId)
            fill(this)
        }
        return PendingIntent.getBroadcast(ctx, requestCodeFor(taskId), intent, flags)
    }

    private fun requestCodeFor(taskId: Long): Int = taskId.hashCode()
}
