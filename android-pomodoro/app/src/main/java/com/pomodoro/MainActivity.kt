package com.pomodoro

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.pomodoro.ui.PomodoroApp
import com.pomodoro.ui.TimerMode
import com.pomodoro.ui.TimerViewModel

class MainActivity : ComponentActivity() {

    private val timerViewModel: TimerViewModel by viewModels()

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* granted or not — we handle silently */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DriveBackupHelper.adoptExistingInstall(this)
        enableEdgeToEdge()
        requestNotificationPermission()
        setContent {
            PomodoroApp()
        }
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        when (intent?.action) {
            NotificationHelper.ACTION_ADVANCE_FROM_NOTIFICATION -> handleAdvanceIntent(intent)
            NotificationHelper.ACTION_OPEN_TODO -> {
                timerViewModel.openTodoFromReminder()
                intent.action = null
            }
        }
    }

    override fun onResume() {
        super.onResume()
        timerViewModel.syncFromDeadline()
        timerViewModel.refreshTodosForToday()
    }

    private fun handleAdvanceIntent(intent: Intent?) {
        if (intent?.action != NotificationHelper.ACTION_ADVANCE_FROM_NOTIFICATION) return
        val completedMode = intent.getStringExtra(NotificationHelper.EXTRA_COMPLETED_MODE)
            ?.let { runCatching { TimerMode.valueOf(it) }.getOrNull() }
        timerViewModel.advanceFromNotification(this, completedMode)
        intent.action = null
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this, Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
