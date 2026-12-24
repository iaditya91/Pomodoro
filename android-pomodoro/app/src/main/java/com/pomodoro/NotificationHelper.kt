package com.pomodoro

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.pomodoro.ui.SettingsPrefs
import com.pomodoro.ui.TimerMode
import com.pomodoro.ui.nextTimerMode

object NotificationHelper {

    private const val CHANNEL_ID = "pomodoro_timer"
    private const val REMINDER_CHANNEL_ID = "todo_task_reminders"
    private const val ALARM_CHANNEL_ID = "todo_task_alarms"
    private const val NOTIFICATION_ID = 1001

    // Reminder notification ids live in their own range so a task can never
    // replace (or be replaced by) the timer notification.
    private const val REMINDER_ID_BASE = 100_000
    // Separate from reminders, so one can't silently replace a ringing alarm.
    private const val ALARM_ID_BASE = 200_000

    const val ACTION_ADVANCE_FROM_NOTIFICATION = "com.pomodoro.ACTION_ADVANCE_FROM_NOTIFICATION"
    const val EXTRA_COMPLETED_MODE = "completed_mode"
    const val ACTION_OPEN_TODO = "com.pomodoro.ACTION_OPEN_TODO"
    const val EXTRA_TASK_ID = "task_id"

    fun createChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val audioAttr = AudioAttributes.Builder()
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .build()

            val channel = NotificationChannel(
                CHANNEL_ID,
                "Timer Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifications when Pomodoro timer finishes"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 300, 200, 300)
                setSound(soundUri, audioAttr)
            }

            val manager = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
        createReminderChannel(ctx)
    }

    /**
     * Channel for todo task reminders. Kept separate from the timer channel so the
     * two can be silenced independently, and created on demand because a reminder
     * can wake the process up without any screen having run first.
     */
    fun createReminderChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            val audioAttr = AudioAttributes.Builder()
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                .build()

            val channel = NotificationChannel(
                REMINDER_CHANNEL_ID,
                "Task Reminders",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Reminders for todo tasks scheduled at a specific time"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 300, 200, 300)
                setSound(soundUri, audioAttr)
            }

            val manager = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    /** Announces that [title] is due right now. Tapping it opens the Todo tab. */
    fun notifyTaskReminder(ctx: Context, taskId: Long, title: String, description: String) {
        createReminderChannel(ctx)

        val intent = Intent(ctx, MainActivity::class.java).apply {
            action = ACTION_OPEN_TODO
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_TASK_ID, taskId)
        }
        val pendingIntent = PendingIntent.getActivity(
            ctx, taskId.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val body = description.ifBlank { "It's time for this task." }

        val notification = NotificationCompat.Builder(ctx, REMINDER_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setSubText("Task reminder")
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setSound(soundUri)
            .setVibrate(longArrayOf(0, 300, 200, 300))
            .setContentIntent(pendingIntent)
            .build()

        try {
            NotificationManagerCompat.from(ctx).notify(reminderNotificationId(taskId), notification)
        } catch (_: SecurityException) {
            // Permission not granted — silent fallback
        }

        vibrate(ctx)
    }

    /**
     * Rings for [title] until dismissed: an alarm-volume sound that loops, plus a
     * full-screen [AlarmActivity] when the phone is locked or idle.
     */
    fun notifyTaskAlarm(ctx: Context, taskId: Long, title: String, description: String) {
        val manager = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            ALARM_CHANNEL_ID,
            "Task Alarms",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            this.description = "Alarms you set on todo tasks"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 800, 600)
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .build()
            )
        }
        manager.createNotificationChannel(channel)

        val screenIntent = Intent(ctx, AlarmActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
            putExtra(EXTRA_TASK_ID, taskId)
            putExtra(TaskReminderScheduler.EXTRA_TASK_TITLE, title)
            putExtra(TaskReminderScheduler.EXTRA_TASK_DESCRIPTION, description)
        }
        val screen = PendingIntent.getActivity(
            ctx, taskId.hashCode(), screenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dismissIntent = Intent(ctx, TaskReminderReceiver::class.java).apply {
            action = TaskReminderScheduler.ACTION_DISMISS_ALARM
            data = Uri.parse("pomodoro://todo-alarm/$taskId")
            putExtra(TaskReminderScheduler.EXTRA_TASK_ID, taskId)
        }
        val dismiss = PendingIntent.getBroadcast(
            ctx, taskId.hashCode(), dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val body = description.ifBlank { "It's time for this task." }
        val notification = NotificationCompat.Builder(ctx, ALARM_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(body)
            .setSubText("Task alarm")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(false)
            .setContentIntent(screen)
            .setFullScreenIntent(screen, true)
            .addAction(0, "Dismiss", dismiss)
            .build()
        // Loop the channel's sound until the notification is dealt with.
        notification.flags = notification.flags or Notification.FLAG_INSISTENT

        try {
            NotificationManagerCompat.from(ctx).notify(alarmNotificationId(taskId), notification)
        } catch (_: SecurityException) {
            // Permission not granted — silent fallback
        }
    }

    /** Stops the ringing alarm for [taskId]. */
    fun dismissTaskAlarm(ctx: Context, taskId: Long) {
        NotificationManagerCompat.from(ctx).cancel(alarmNotificationId(taskId))
    }

    private fun alarmNotificationId(taskId: Long): Int =
        ALARM_ID_BASE + taskId.hashCode().mod(100_000)

    private fun reminderNotificationId(taskId: Long): Int =
        REMINDER_ID_BASE + taskId.hashCode().mod(100_000)

    fun notifyTimerComplete(ctx: Context, completedMode: TimerMode) {
        val title = when (completedMode) {
            TimerMode.FOCUS -> "Focus Complete!"
            TimerMode.REVIEW -> "Review Complete!"
            TimerMode.BREAK -> "Break Over!"
        }
        val next = nextTimerMode(completedMode, SettingsPrefs.loadBreakBeforeReview(ctx))
        val body = when (next) {
            TimerMode.REVIEW -> if (completedMode == TimerMode.FOCUS) "Great work! Time to review." else "Time to review."
            TimerMode.BREAK -> if (completedMode == TimerMode.FOCUS) "Great work! Take a break now." else "Nice! Take a break now."
            TimerMode.FOCUS -> "Ready to focus again?"
        }

        val intent = Intent(ctx, MainActivity::class.java).apply {
            action = ACTION_ADVANCE_FROM_NOTIFICATION
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_COMPLETED_MODE, completedMode.name)
        }
        val pendingIntent = PendingIntent.getActivity(
            ctx, completedMode.ordinal, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

        val notification = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setSound(soundUri)
            .setVibrate(longArrayOf(0, 300, 200, 300))
            .setContentIntent(pendingIntent)
            .build()

        try {
            NotificationManagerCompat.from(ctx).notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // Permission not granted — silent fallback
        }

        // Also vibrate the device directly for extra feedback
        vibrate(ctx)
    }

    private fun vibrate(ctx: Context) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                manager?.defaultVibrator?.vibrate(
                    VibrationEffect.createWaveform(longArrayOf(0, 300, 200, 300), -1)
                )
            } else {
                @Suppress("DEPRECATION")
                val vibrator = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator?.vibrate(
                        VibrationEffect.createWaveform(longArrayOf(0, 300, 200, 300), -1)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(longArrayOf(0, 300, 200, 300), -1)
                }
            }
        } catch (_: Exception) {
            // Vibration not available
        }
    }
}
