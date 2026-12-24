package com.pomodoro

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pomodoro.ui.TodoSection

/**
 * Fires at the time a todo task was scheduled for: posts the reminder notification
 * and then rebuilds the alarm set, which rolls repeating tasks on to tomorrow.
 *
 * Only reached through the explicit alarm PendingIntent built by
 * [TaskReminderScheduler], so it stays unexported.
 */
class TaskReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == TaskReminderScheduler.ACTION_DISMISS_ALARM) {
            NotificationHelper.dismissTaskAlarm(
                context, intent.getLongExtra(TaskReminderScheduler.EXTRA_TASK_ID, 0L)
            )
            return
        }
        if (intent.action != TaskReminderScheduler.ACTION_TASK_REMINDER) return

        val taskId = intent.getLongExtra(TaskReminderScheduler.EXTRA_TASK_ID, 0L)
        val tasks = TaskReminderScheduler.loadTasks(context)

        // Prefer the stored task over the alarm's extras: it is current, and its
        // absence means the task was deleted after the alarm was set.
        val task = tasks.firstOrNull { it.id == taskId }
        val title = task?.text ?: intent.getStringExtra(TaskReminderScheduler.EXTRA_TASK_TITLE).orEmpty()
        val description = task?.description
            ?: intent.getStringExtra(TaskReminderScheduler.EXTRA_TASK_DESCRIPTION).orEmpty()

        val remindLater = intent.getBooleanExtra(TaskReminderScheduler.EXTRA_IS_REMIND_LATER, false)

        val alreadyHandled = task == null ||
            (remindLater && task.section == TodoSection.ARCHIVED) ||
            TaskReminderScheduler.isDoneOn(task, System.currentTimeMillis())
        if (!alreadyHandled && title.isNotBlank()) {
            if (remindLater && task?.remindWithAlarm == true) {
                NotificationHelper.notifyTaskAlarm(context, taskId, title, description)
            } else {
                NotificationHelper.notifyTaskReminder(context, taskId, title, description)
            }
        }

        // Drop the alarm that just ran and queue the next occurrence of anything repeating.
        TaskReminderScheduler.syncAll(context, tasks)
    }
}
