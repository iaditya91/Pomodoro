package com.pomodoro.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Card
import androidx.compose.material.Checkbox
import androidx.compose.material.CheckboxDefaults
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TextFieldDefaults
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.widget.Toast
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import com.pomodoro.TaskReminderScheduler
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Calendar day of [millis] as a sortable number (yyyy * 1000 + day-of-year). */
private fun dayKey(millis: Long): Int {
    val c = Calendar.getInstance().apply { timeInMillis = millis }
    return c.get(Calendar.YEAR) * 1000 + c.get(Calendar.DAY_OF_YEAR)
}

/**
 * Orders tasks by scheduled day, then start time. Within a day, timed tasks come
 * before date-only ones; tasks with neither date nor time go last. A time without
 * a date counts as that time's own day (for Today tasks, that is today).
 */
private val scheduleOrder: Comparator<TodoTask> = compareBy<TodoTask, Int?>(nullsLast()) { t ->
    (t.scheduledDate ?: t.scheduledTime)?.let { dayKey(it) }
}.thenBy(nullsLast()) { it.startMinuteOfDay }

@Composable
fun TodoScreen(
    viewModel: TimerViewModel,
    onStartTask: () -> Unit
) {
    val tasks by viewModel.todoTasks.observeAsState(emptyList())
    val ctx = LocalContext.current
    var inputText by remember { mutableStateOf("") }

    // Scheduled tasks first, by date then time; unscheduled ones last. Today keeps
    // priority as the tie-breaker. Sorting is stable, so remaining ties keep their order.
    val todayTasks = tasks.filter { it.section == TodoSection.TODAY }
        .sortedWith(scheduleOrder.thenBy { it.priority.ordinal })
    val plannedTasks = tasks.filter { it.section == TodoSection.PLANNED }
        .sortedWith(scheduleOrder)
    val archivedTasks = tasks.filter { it.section == TodoSection.ARCHIVED }

    var todayExpanded by rememberSaveable { mutableStateOf(true) }
    var plannedExpanded by rememberSaveable { mutableStateOf(false) }
    // Deliberately not saveable: the archive starts collapsed every time the tab opens.
    var archiveExpanded by remember { mutableStateOf(false) }
    var editingTask by remember { mutableStateOf<TodoTask?>(null) }
    var showTimebox by rememberSaveable { mutableStateOf(false) }
    // Read each time the tab opens, so a change in Settings shows up on return.
    val timeboxOnTodo = remember { SettingsPrefs.loadTimeboxOnTodo(ctx) }

    // Android 14+ hands out the exact-alarm permission only on request; without it
    // reminders still fire, but the system may hold them back by several minutes.
    var exactAlarmsAllowed by remember { mutableStateOf(true) }
    val lifecycleOwner = ctx as? LifecycleOwner
    DisposableEffect(lifecycleOwner) {
        exactAlarmsAllowed = TaskReminderScheduler.canScheduleExact(ctx)
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                exactAlarmsAllowed = TaskReminderScheduler.canScheduleExact(ctx)
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        onDispose { lifecycleOwner?.lifecycle?.removeObserver(observer) }
    }
    val hasTimedTasks = tasks.any { it.scheduledTime != null || it.remindAt != null }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(24.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Todo",
                    style = MaterialTheme.typography.h5,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colors.onBackground,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = "${tasks.size} task${if (tasks.size != 1) "s" else ""}",
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onBackground.copy(alpha = 0.5f),
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            }

            IconButton(
                onClick = { showTimebox = true },
                modifier = Modifier
                    .size(44.dp)
                    .background(
                        MaterialTheme.colors.primary.copy(alpha = 0.12f),
                        RoundedCornerShape(12.dp)
                    )
            ) {
                Icon(
                    imageVector = Icons.Default.Schedule,
                    contentDescription = "Open timebox",
                    tint = MaterialTheme.colors.primary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Add task input
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                placeholder = {
                    Text(
                        "Add a task...",
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.4f)
                    )
                },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                colors = TextFieldDefaults.outlinedTextFieldColors(
                    backgroundColor = MaterialTheme.colors.surface,
                    focusedBorderColor = MaterialTheme.colors.primary,
                    unfocusedBorderColor = MaterialTheme.colors.onSurface.copy(alpha = 0.15f),
                    cursorColor = MaterialTheme.colors.primary,
                    textColor = MaterialTheme.colors.onSurface
                ),
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (inputText.isNotBlank()) {
                            viewModel.addTodoTask(inputText)
                            inputText = ""
                        }
                    }
                )
            )

            Spacer(modifier = Modifier.width(8.dp))

            IconButton(
                onClick = {
                    if (inputText.isNotBlank()) {
                        viewModel.addTodoTask(inputText)
                        inputText = ""
                    }
                },
                modifier = Modifier
                    .size(48.dp)
                    .background(
                        MaterialTheme.colors.primary,
                        RoundedCornerShape(12.dp)
                    )
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "Add task",
                    tint = MaterialTheme.colors.onPrimary,
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        if (hasTimedTasks && !exactAlarmsAllowed) {
            Spacer(modifier = Modifier.height(16.dp))
            ExactAlarmBanner(
                onGrant = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        runCatching {
                            ctx.startActivity(
                                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                                    .setData(Uri.parse("package:${ctx.packageName}"))
                            )
                        }
                    }
                }
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        if (timeboxOnTodo) {
            InlineTimebox(
                tasks = tasks,
                onAddAtSlot = { text, slotMillis -> viewModel.addTodoTaskAtSlot(text, slotMillis) },
                onAssignToSlot = { id, slotMillis -> viewModel.assignTodoToSlot(id, slotMillis) },
                onUnschedule = { id, day -> viewModel.removeTodoFromDay(id, day) },
                onToggleDone = { id, day -> viewModel.toggleTodoDoneOnDay(id, day) },
                onEditTask = { task -> editingTask = task },
                onPlayTask = { task ->
                    viewModel.startFocusWithTask(ctx, task.text, task.subtasks, task.focusMinutes)
                    onStartTask()
                }
            )
            Spacer(modifier = Modifier.height(20.dp))
        }

        if (tasks.isEmpty()) {
            EmptyTodoPlaceholder()
        } else {
            // Today section
            SectionHeader(
                title = "Today",
                count = todayTasks.size,
                expanded = todayExpanded,
                onToggle = { todayExpanded = !todayExpanded }
            )

            AnimatedVisibility(
                visible = todayExpanded,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                Column {
                    if (todayTasks.isEmpty()) {
                        Text(
                            text = "No tasks for today",
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onBackground.copy(alpha = 0.4f),
                            modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 8.dp)
                        )
                    } else {
                        todayTasks.forEach { task ->
                            Spacer(modifier = Modifier.height(8.dp))
                            TodayTaskCard(
                                task = task,
                                onToggleDone = { viewModel.toggleTodoDone(task.id) },
                                onPlay = {
                                    viewModel.startFocusWithTask(ctx, task.text, task.subtasks, task.focusMinutes)
                                    onStartTask()
                                },
                                onDelete = { viewModel.removeTodoTask(task.id) },
                                onEdit = { editingTask = task },
                                onSetPriority = { viewModel.setTodoPriority(task.id, it) }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Planned section
            SectionHeader(
                title = "Planned",
                count = plannedTasks.size,
                expanded = plannedExpanded,
                onToggle = { plannedExpanded = !plannedExpanded }
            )

            AnimatedVisibility(
                visible = plannedExpanded,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                Column {
                    if (plannedTasks.isEmpty()) {
                        Text(
                            text = "No planned tasks",
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onBackground.copy(alpha = 0.4f),
                            modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 8.dp)
                        )
                    } else {
                        plannedTasks.forEach { task ->
                            Spacer(modifier = Modifier.height(8.dp))
                            PlannedTaskCard(
                                task = task,
                                onPlay = {
                                    viewModel.startFocusWithTask(ctx, task.text, task.subtasks, task.focusMinutes)
                                    onStartTask()
                                },
                                onArchive = { viewModel.archiveTodo(task.id) },
                                onDelete = { viewModel.removeTodoTask(task.id) },
                                onMove = { viewModel.moveTodoToToday(task.id) },
                                onEdit = { editingTask = task }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Archive section
            SectionHeader(
                title = "Archive",
                count = archivedTasks.size,
                expanded = archiveExpanded,
                onToggle = { archiveExpanded = !archiveExpanded }
            )

            AnimatedVisibility(
                visible = archiveExpanded,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                Column {
                    if (archivedTasks.isEmpty()) {
                        Text(
                            text = "No archived tasks",
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onBackground.copy(alpha = 0.4f),
                            modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 8.dp)
                        )
                    } else {
                        archivedTasks.forEach { task ->
                            Spacer(modifier = Modifier.height(8.dp))
                            ArchivedTaskCard(
                                task = task,
                                onMove = { viewModel.moveTodoToToday(task.id) },
                                onDelete = { viewModel.removeTodoTask(task.id) }
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(80.dp))
    }

    // Task detail editing dialog
    editingTask?.let { task ->
        TaskDetailDialog(
            task = task,
            isToday = task.section == TodoSection.TODAY,
            onDismiss = { editingTask = null },
            onSave = { name, desc, subtasks, date, time, endTime, isRepeatable, repeatDays, priority, addPlanning, focusMinutes, isDone, remindAt, remindWithAlarm ->
                viewModel.updateTodoTask(task.id, name, desc, subtasks, date, time, isRepeatable, priority, addPlanning, focusMinutes, endTime, isDone, repeatDays, remindAt, remindWithAlarm)
                editingTask = null
            },
            onMovePlanned = if (task.section == TodoSection.TODAY) {
                { viewModel.moveTodoToPlanned(task.id) }
            } else null,
            onMoveArchive = { viewModel.archiveTodo(task.id) }
        )
    }

    if (showTimebox) {
        TimeboxDialog(
            tasks = tasks,
            onDismiss = { showTimebox = false },
            onAddAtSlot = { text, slotMillis ->
                viewModel.addTodoTaskAtSlot(text, slotMillis)
            },
            onAssignToSlot = { id, slotMillis ->
                viewModel.assignTodoToSlot(id, slotMillis)
            },
            onUnschedule = { id, day -> viewModel.removeTodoFromDay(id, day) },
            onToggleDone = { id, day -> viewModel.toggleTodoDoneOnDay(id, day) },
            onEditTask = { task -> editingTask = task },
            onPlayTask = { task ->
                showTimebox = false
                viewModel.startFocusWithTask(ctx, task.text, task.subtasks, task.focusMinutes)
                onStartTask()
            }
        )
    }
}

/** "9:30 AM", or "9:30 AM – 11:00 AM" when the task also has an end time. Null if untimed. */
private fun timeRangeLabel(task: TodoTask, format: SimpleDateFormat): String? {
    val start = task.scheduledTime ?: return null
    val end = task.endTime?.takeIf { task.endMinuteOfDay != null }
    return if (end != null) "${format.format(Date(start))} – ${format.format(Date(end))}"
    else format.format(Date(start))
}

@Composable
private fun SectionHeader(
    title: String,
    count: Int,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle() }
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.subtitle1,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colors.onBackground
        )

        Spacer(modifier = Modifier.width(8.dp))

        Text(
            text = "$count",
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onBackground.copy(alpha = 0.5f)
        )

        Spacer(modifier = Modifier.weight(1f))

        Icon(
            imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
            contentDescription = if (expanded) "Collapse" else "Expand",
            tint = MaterialTheme.colors.onBackground.copy(alpha = 0.5f),
            modifier = Modifier.size(24.dp)
        )
    }
}

/**
 * Shown when tasks have times on them but Android will not let us fire alarms at
 * the exact minute, so the user can turn that on in one tap.
 */
@Composable
private fun ExactAlarmBanner(onGrant: () -> Unit) {
    Card(
        backgroundColor = MaterialTheme.colors.primary.copy(alpha = 0.1f),
        shape = RoundedCornerShape(14.dp),
        elevation = 0.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .clickable { onGrant() }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.NotificationsActive,
                contentDescription = null,
                tint = MaterialTheme.colors.primary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Allow exact reminders",
                    style = MaterialTheme.typography.body2,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colors.onSurface
                )
                Text(
                    text = "Without this, timed tasks may be announced late.",
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f)
                )
            }
            Text(
                text = "Allow",
                style = MaterialTheme.typography.caption,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colors.primary
            )
        }
    }
}

@Composable
private fun EmptyTodoPlaceholder() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "\u2705",
            fontSize = 48.sp
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "No tasks yet",
            style = MaterialTheme.typography.h6,
            color = MaterialTheme.colors.onBackground.copy(alpha = 0.6f)
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Add a task and tap play to start a focus session",
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onBackground.copy(alpha = 0.4f)
        )
    }
}

/** P1 red, P2 orange, P3 blue, P4 gray (gray follows the theme so it reads in dark mode). */
@Composable
private fun priorityColor(priority: TaskPriority): Color = when (priority) {
    TaskPriority.P1 -> Color(0xFFE53935)
    TaskPriority.P2 -> Color(0xFFFB8C00)
    TaskPriority.P3 -> Color(0xFF1E88E5)
    TaskPriority.P4 -> MaterialTheme.colors.onSurface.copy(alpha = 0.45f)
}

/** Small "P1"-style flag chip. */
@Composable
private fun PriorityChip(priority: TaskPriority, dimmed: Boolean = false, modifier: Modifier = Modifier) {
    val color = priorityColor(priority).let { if (dimmed) it.copy(alpha = it.alpha * 0.5f) else it }
    Row(
        modifier = modifier
            .background(color.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Default.Flag,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(12.dp)
        )
        Spacer(modifier = Modifier.width(3.dp))
        Text(
            text = priority.label,
            style = MaterialTheme.typography.caption,
            fontWeight = FontWeight.Bold,
            color = color
        )
    }
}

/** A dropdown listing P1–P4 with their names and what they mean. */
@Composable
private fun PriorityMenu(
    expanded: Boolean,
    current: TaskPriority,
    onDismiss: () -> Unit,
    onSelect: (TaskPriority) -> Unit
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        TaskPriority.values().forEach { p ->
            DropdownMenuItem(onClick = {
                onSelect(p)
                onDismiss()
            }) {
                Icon(
                    imageVector = Icons.Default.Flag,
                    contentDescription = null,
                    tint = priorityColor(p),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f, fill = false)) {
                    Text(
                        text = "${p.label} · ${p.title}",
                        style = MaterialTheme.typography.body2,
                        fontWeight = if (p == current) FontWeight.Bold else FontWeight.Normal,
                        color = MaterialTheme.colors.onSurface
                    )
                    Text(
                        text = p.hint,
                        style = MaterialTheme.typography.caption,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.5f)
                    )
                }
                if (p == current) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "Current priority",
                        tint = MaterialTheme.colors.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TodayTaskCard(
    task: TodoTask,
    onToggleDone: () -> Unit,
    onPlay: () -> Unit,
    onDelete: () -> Unit,
    onEdit: () -> Unit,
    onSetPriority: (TaskPriority) -> Unit
) {
    val timeFormat = SimpleDateFormat("h:mm a", Locale.getDefault())
    var priorityMenuOpen by remember { mutableStateOf(false) }

    Card(
        backgroundColor = MaterialTheme.colors.surface,
        shape = RoundedCornerShape(16.dp),
        elevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .clickable { onToggleDone() }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box {
                    PriorityChip(
                        priority = task.priority,
                        dimmed = task.isDone,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { priorityMenuOpen = true }
                    )
                    PriorityMenu(
                        expanded = priorityMenuOpen,
                        current = task.priority,
                        onDismiss = { priorityMenuOpen = false },
                        onSelect = onSetPriority
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Text(
                    text = task.text,
                    style = MaterialTheme.typography.body1.copy(
                        textDecoration = if (task.isDone) TextDecoration.LineThrough else TextDecoration.None
                    ),
                    color = if (task.isDone)
                        MaterialTheme.colors.onSurface.copy(alpha = 0.4f)
                    else
                        MaterialTheme.colors.onSurface,
                    modifier = Modifier.weight(1f)
                )

                if (!task.isDone) {
                    IconButton(
                        onClick = onPlay,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Start focus session",
                            tint = MaterialTheme.colors.primary,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(4.dp))

                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = "Edit task details",
                            tint = MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(4.dp))
                }

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Delete task",
                        tint = MaterialTheme.colors.onSurface.copy(alpha = 0.35f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Show description, subtask count, and time if set
            if (task.description.isNotBlank() || task.scheduledTime != null || task.subtasks.isNotEmpty() || task.isRepeatable || task.remindAt != null) {
                Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp)) {
                    if (task.description.isNotBlank()) {
                        LinkifiedText(
                            text = task.description,
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                            maxLines = 2
                        )
                    }
                    if (task.subtasks.isNotEmpty()) {
                        val done = task.subtasks.count { it.isDone }
                        Text(
                            text = "$done/${task.subtasks.size} subtasks",
                            style = MaterialTheme.typography.caption,
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                    Row(
                        modifier = Modifier.padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (task.scheduledTime != null) {
                            Text(
                                text = timeRangeLabel(task, timeFormat).orEmpty(),
                                style = MaterialTheme.typography.caption,
                                color = MaterialTheme.colors.primary.copy(alpha = 0.8f)
                            )
                        }
                        if (task.isRepeatable) {
                            if (task.scheduledTime != null) {
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Repeats",
                                tint = MaterialTheme.colors.primary.copy(alpha = 0.8f),
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = RepeatDays.label(task.repeatDays),
                                style = MaterialTheme.typography.caption,
                                color = MaterialTheme.colors.primary.copy(alpha = 0.8f)
                            )
                        }
                    }
                    if (!task.isDone) PendingReminderLabel(task.remindAt, task.remindWithAlarm)
                }
            }

        }
    }
}

@Composable
private fun PlannedTaskCard(
    task: TodoTask,
    onPlay: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
    onMove: () -> Unit,
    onEdit: () -> Unit
) {
    val dateFormat = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
    val timeFormat = SimpleDateFormat("h:mm a", Locale.getDefault())

    Card(
        backgroundColor = MaterialTheme.colors.surface,
        shape = RoundedCornerShape(16.dp),
        elevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = task.text,
                    style = MaterialTheme.typography.body1,
                    color = MaterialTheme.colors.onSurface,
                    modifier = Modifier.weight(1f)
                )

                IconButton(
                    onClick = onPlay,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "Start focus session",
                        tint = MaterialTheme.colors.primary,
                        modifier = Modifier.size(24.dp)
                    )
                }

                Spacer(modifier = Modifier.width(4.dp))

                IconButton(
                    onClick = onEdit,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "Edit task details",
                        tint = MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(4.dp))

                IconButton(
                    onClick = onArchive,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Archive,
                        contentDescription = "Archive task",
                        tint = MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(4.dp))

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Delete task",
                        tint = MaterialTheme.colors.onSurface.copy(alpha = 0.35f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Show description, subtask count, and scheduled info if set
            if (task.description.isNotBlank() || task.subtasks.isNotEmpty() || task.scheduledDate != null || task.scheduledTime != null || task.isRepeatable || task.remindAt != null) {
                Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp)) {
                    if (task.description.isNotBlank()) {
                        LinkifiedText(
                            text = task.description,
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                            maxLines = 2
                        )
                    }
                    if (task.subtasks.isNotEmpty()) {
                        val done = task.subtasks.count { it.isDone }
                        Text(
                            text = "$done/${task.subtasks.size} subtasks",
                            style = MaterialTheme.typography.caption,
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                    val scheduleInfo = buildString {
                        if (task.scheduledDate != null) append(dateFormat.format(Date(task.scheduledDate)))
                        if (task.scheduledTime != null) {
                            if (isNotEmpty()) append(" at ")
                            append(timeRangeLabel(task, timeFormat))
                        }
                    }
                    Row(
                        modifier = Modifier.padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (scheduleInfo.isNotEmpty()) {
                            Text(
                                text = scheduleInfo,
                                style = MaterialTheme.typography.caption,
                                color = MaterialTheme.colors.primary.copy(alpha = 0.8f)
                            )
                        }
                        if (task.isRepeatable) {
                            if (scheduleInfo.isNotEmpty()) {
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Repeats",
                                tint = MaterialTheme.colors.primary.copy(alpha = 0.8f),
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = RepeatDays.label(task.repeatDays),
                                style = MaterialTheme.typography.caption,
                                color = MaterialTheme.colors.primary.copy(alpha = 0.8f)
                            )
                        }
                    }
                    PendingReminderLabel(task.remindAt, task.remindWithAlarm)
                }
            }

            // Move to Today option
            Text(
                text = "Move to Today",
                style = MaterialTheme.typography.caption,
                color = MaterialTheme.colors.primary,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clickable { onMove() }
                    .padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
            )
        }
    }
}

@Composable
private fun ArchivedTaskCard(
    task: TodoTask,
    onMove: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        backgroundColor = MaterialTheme.colors.surface,
        shape = RoundedCornerShape(16.dp),
        elevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = task.text,
                    style = MaterialTheme.typography.body1.copy(
                        textDecoration = if (task.isDone) TextDecoration.LineThrough else TextDecoration.None
                    ),
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                    modifier = Modifier.weight(1f)
                )

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Delete task",
                        tint = MaterialTheme.colors.onSurface.copy(alpha = 0.35f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Move to Today option
            Text(
                text = "Move to Today",
                style = MaterialTheme.typography.caption,
                color = MaterialTheme.colors.primary,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clickable { onMove() }
                    .padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
            )
        }
    }
}

// "Dec 24", with the year only when it is not the current one.
private fun shortDateLabel(millis: Long): String {
    val year = Calendar.getInstance().get(Calendar.YEAR)
    val dateYear = Calendar.getInstance().apply { timeInMillis = millis }.get(Calendar.YEAR)
    val pattern = if (year == dateYear) "MMM d" else "MMM d, yy"
    return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(millis))
}

// A narrow labelled picker box; the clear cross sits beside the label to leave room for the value.
@Composable
private fun CompactPickerField(
    label: String,
    value: String,
    isSet: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    clearDescription: String? = null,
    onClear: (() -> Unit)? = null
) {
    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth().height(24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.caption,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                modifier = Modifier.weight(1f)
            )
            if (onClear != null) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = clearDescription,
                    tint = MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onClear() }
                        .padding(4.dp)
                        .size(16.dp)
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colors.background)
                .let { if (onClick != null) it.clickable { onClick() } else it }
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.body2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colors.onSurface.copy(alpha = if (isSet) 1f else 0.4f)
            )
        }
    }
}

@Composable
private fun TaskDetailDialog(
    task: TodoTask,
    isToday: Boolean,
    onDismiss: () -> Unit,
    onSave: (name: String, description: String, subtasks: List<TodoSubtask>, date: Long?, time: Long?, endTime: Long?, isRepeatable: Boolean, repeatDays: List<Int>?, priority: TaskPriority, addPlanning: Boolean, focusMinutes: Int?, isDone: Boolean, remindAt: Long?, remindWithAlarm: Boolean) -> Unit,
    onMovePlanned: (() -> Unit)? = null,
    onMoveArchive: (() -> Unit)? = null
) {
    val ctx = LocalContext.current
    var taskName by remember { mutableStateOf(task.text) }
    var description by remember { mutableStateOf(task.description) }
    var subtasks by remember { mutableStateOf(task.subtasks) }
    var newSubtaskText by remember { mutableStateOf("") }
    var selectedDate by remember { mutableStateOf(task.scheduledDate) }
    var selectedTime by remember { mutableStateOf(task.scheduledTime) }
    // Optional; only kept while it is later in the day than the start time.
    var selectedEndTime by remember { mutableStateOf(task.endTime.takeIf { task.endMinuteOfDay != null }) }
    var isRepeatable by remember { mutableStateOf(task.isRepeatable) }
    var repeatDays by remember { mutableStateOf(task.repeatDays) }
    // Turning repeat on (or tapping "Change") asks for the frequency, and a time if none is set.
    var showRepeatSetup by remember { mutableStateOf(false) }
    var priority by remember { mutableStateOf(task.priority) }
    var addPlanning by remember { mutableStateOf(false) }
    var isDone by remember { mutableStateOf(task.isDone) }
    var remindWithAlarm by remember { mutableStateOf(task.remindWithAlarm) }
    // A reminder that has already gone by is dropped.
    var remindAt by remember { mutableStateOf(task.remindAt?.takeIf { it > System.currentTimeMillis() }) }
    // Blank means "use the default focus time from Settings".
    var focusMinutesText by remember { mutableStateOf(task.focusMinutes?.toString() ?: "") }
    val defaultFocusMinutes = remember { SettingsPrefs.loadPrefs(ctx).first }

    val timeFormat = SimpleDateFormat("h:mm a", Locale.getDefault())

    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(20.dp),
            backgroundColor = MaterialTheme.colors.surface,
            elevation = 8.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                // Task name field
                Text(
                    text = "Task Name",
                    style = MaterialTheme.typography.caption,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f)
                )
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedTextField(
                    value = taskName,
                    onValueChange = { taskName = it },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = TextFieldDefaults.outlinedTextFieldColors(
                        backgroundColor = MaterialTheme.colors.background,
                        focusedBorderColor = MaterialTheme.colors.primary,
                        unfocusedBorderColor = MaterialTheme.colors.onSurface.copy(alpha = 0.15f),
                        cursorColor = MaterialTheme.colors.primary,
                        textColor = MaterialTheme.colors.onSurface
                    ),
                    singleLine = true,
                    textStyle = MaterialTheme.typography.body1.copy(fontWeight = FontWeight.Bold),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Next
                    )
                )

                Spacer(modifier = Modifier.height(16.dp))

                // Description field
                Text(
                    text = "Description",
                    style = MaterialTheme.typography.caption,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f)
                )
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    placeholder = {
                        Text(
                            "Add details...",
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.4f)
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = TextFieldDefaults.outlinedTextFieldColors(
                        backgroundColor = MaterialTheme.colors.background,
                        focusedBorderColor = MaterialTheme.colors.primary,
                        unfocusedBorderColor = MaterialTheme.colors.onSurface.copy(alpha = 0.15f),
                        cursorColor = MaterialTheme.colors.primary,
                        textColor = MaterialTheme.colors.onSurface
                    ),
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences
                    )
                )

                // Mark as done and add planning, side by side. Both apply on save.
                Row(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { isDone = !isDone },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = isDone,
                            onCheckedChange = { isDone = it },
                            colors = CheckboxDefaults.colors(
                                checkedColor = MaterialTheme.colors.primary,
                                uncheckedColor = MaterialTheme.colors.onSurface.copy(alpha = 0.5f)
                            )
                        )
                        Text(
                            text = "Mark as done",
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onSurface
                        )
                    }
                    // Add planning also creates a duplicate "Plan for <task>" task.
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { addPlanning = !addPlanning },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = addPlanning,
                            onCheckedChange = { addPlanning = it },
                            colors = CheckboxDefaults.colors(
                                checkedColor = MaterialTheme.colors.primary,
                                uncheckedColor = MaterialTheme.colors.onSurface.copy(alpha = 0.5f)
                            )
                        )
                        Text(
                            text = "Add planning",
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onSurface
                        )
                    }
                }
                if (addPlanning) {
                    Text(
                        text = "Creates \"Plan for ${taskName.trim().ifBlank { task.text }}\" on save",
                        style = MaterialTheme.typography.caption,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Priority selector: one segment per level, tinted with its color.
                Text(
                    text = "Priority",
                    style = MaterialTheme.typography.caption,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f)
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    TaskPriority.values().forEachIndexed { index, p ->
                        if (index > 0) Spacer(modifier = Modifier.width(6.dp))
                        val selected = p == priority
                        val color = priorityColor(p)
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (selected) color.copy(alpha = 0.18f)
                                    else MaterialTheme.colors.background
                                )
                                .clickable { priority = p }
                                .padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Flag,
                                contentDescription = null,
                                tint = color,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = p.label,
                                style = MaterialTheme.typography.body2,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                color = if (selected) color else MaterialTheme.colors.onSurface.copy(alpha = 0.7f)
                            )
                        }
                    }
                }
                Text(
                    text = "${priority.title}: ${priority.hint}",
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                    modifier = Modifier.padding(start = 4.dp, top = 4.dp)
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Focus time and repeat, side by side.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Focus time: overrides the Settings default for this task only.
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Focus (min)",
                            style = MaterialTheme.typography.caption,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        OutlinedTextField(
                            value = focusMinutesText,
                            onValueChange = { input ->
                                focusMinutesText = input.filter { it.isDigit() }.trimStart('0').take(3)
                            },
                            placeholder = {
                                Text(
                                    "Default ($defaultFocusMinutes)",
                                    maxLines = 1,
                                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.4f)
                                )
                            },
                            modifier = Modifier.fillMaxWidth().height(56.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = TextFieldDefaults.outlinedTextFieldColors(
                                backgroundColor = MaterialTheme.colors.background,
                                focusedBorderColor = MaterialTheme.colors.primary,
                                unfocusedBorderColor = MaterialTheme.colors.onSurface.copy(alpha = 0.15f),
                                cursorColor = MaterialTheme.colors.primary,
                                textColor = MaterialTheme.colors.onSurface
                            ),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                    }

                    // Repeat: tap to set or change the frequency, the cross switches it off.
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Repeat",
                            style = MaterialTheme.typography.caption,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f)
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (isRepeatable) MaterialTheme.colors.primary.copy(alpha = 0.1f)
                                    else MaterialTheme.colors.background
                                )
                                .clickable { showRepeatSetup = true }
                                .padding(start = 10.dp, end = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                tint = if (isRepeatable) MaterialTheme.colors.primary
                                else MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (isRepeatable) RepeatDays.label(repeatDays) else "Off",
                                style = MaterialTheme.typography.body2,
                                fontWeight = if (isRepeatable) FontWeight.Bold else FontWeight.Normal,
                                color = if (isRepeatable) MaterialTheme.colors.primary
                                else MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (isRepeatable) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Turn repeat off",
                                    tint = MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { isRepeatable = false }
                                        .padding(8.dp)
                                        .size(16.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Subtasks section
                Text(
                    text = "Subtasks",
                    style = MaterialTheme.typography.caption,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f)
                )
                Spacer(modifier = Modifier.height(4.dp))

                subtasks.forEach { sub ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = sub.text,
                            style = MaterialTheme.typography.body2,
                            color = MaterialTheme.colors.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                subtasks = subtasks.filter { it.id != sub.id }
                            },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Remove subtask",
                                tint = MaterialTheme.colors.onSurface.copy(alpha = 0.35f),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = newSubtaskText,
                        onValueChange = { newSubtaskText = it },
                        placeholder = {
                            Text(
                                "Add subtask...",
                                color = MaterialTheme.colors.onSurface.copy(alpha = 0.4f)
                            )
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(12.dp),
                        colors = TextFieldDefaults.outlinedTextFieldColors(
                            backgroundColor = MaterialTheme.colors.background,
                            focusedBorderColor = MaterialTheme.colors.primary,
                            unfocusedBorderColor = MaterialTheme.colors.onSurface.copy(alpha = 0.15f),
                            cursorColor = MaterialTheme.colors.primary,
                            textColor = MaterialTheme.colors.onSurface
                        ),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (newSubtaskText.isNotBlank()) {
                                    subtasks = subtasks + TodoSubtask(text = newSubtaskText.trim())
                                    newSubtaskText = ""
                                }
                            }
                        )
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    IconButton(
                        onClick = {
                            if (newSubtaskText.isNotBlank()) {
                                subtasks = subtasks + TodoSubtask(text = newSubtaskText.trim())
                                newSubtaskText = ""
                            }
                        },
                        modifier = Modifier
                            .size(36.dp)
                            .background(
                                MaterialTheme.colors.primary,
                                RoundedCornerShape(10.dp)
                            )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Add subtask",
                            tint = MaterialTheme.colors.onPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Date, start and end time on one line.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CompactPickerField(
                        label = "Date",
                        value = when {
                            isToday -> "Today"
                            selectedDate != null -> shortDateLabel(selectedDate!!)
                            else -> "Pick"
                        },
                        isSet = !isToday && selectedDate != null,
                        // Today tasks are pinned to today, so their date can't be changed.
                        onClick = if (isToday) null else ({
                            val cal = Calendar.getInstance()
                            if (selectedDate != null) cal.timeInMillis = selectedDate!!
                            DatePickerDialog(
                                ctx,
                                { _, y, m, d ->
                                    val picked = Calendar.getInstance()
                                    picked.set(y, m, d, 0, 0, 0)
                                    picked.set(Calendar.MILLISECOND, 0)
                                    selectedDate = picked.timeInMillis
                                },
                                cal.get(Calendar.YEAR),
                                cal.get(Calendar.MONTH),
                                cal.get(Calendar.DAY_OF_MONTH)
                            ).show()
                        }),
                        modifier = Modifier.weight(1f)
                    )
                    CompactPickerField(
                        label = "Start",
                        value = selectedTime?.let { timeFormat.format(Date(it)) } ?: "Pick",
                        isSet = selectedTime != null,
                        onClick = {
                            val cal = Calendar.getInstance()
                            if (selectedTime != null) cal.timeInMillis = selectedTime!!
                            TimePickerDialog(
                                ctx,
                                { _, h, m ->
                                    val picked = Calendar.getInstance()
                                    picked.set(Calendar.HOUR_OF_DAY, h)
                                    picked.set(Calendar.MINUTE, m)
                                    picked.set(Calendar.SECOND, 0)
                                    picked.set(Calendar.MILLISECOND, 0)
                                    selectedTime = picked.timeInMillis
                                    // A start moved to or past the end makes the end meaningless.
                                    selectedEndTime?.let { end ->
                                        if (minuteOfDay(end) <= minuteOfDay(picked.timeInMillis)) {
                                            selectedEndTime = null
                                            Toast.makeText(ctx, "End time cleared: it was not after the new start", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                                cal.get(Calendar.HOUR_OF_DAY),
                                cal.get(Calendar.MINUTE),
                                false
                            ).show()
                        },
                        clearDescription = "Reset time",
                        onClear = if (selectedTime == null) null else ({
                            selectedTime = null
                            selectedEndTime = null
                        }),
                        modifier = Modifier.weight(1f)
                    )
                    // Optional end time; needs a start time to be measured against.
                    CompactPickerField(
                        label = "End",
                        value = selectedEndTime?.let { timeFormat.format(Date(it)) } ?: "Optional",
                        isSet = selectedEndTime != null,
                        onClick = {
                            val start = selectedTime
                            if (start == null) {
                                Toast.makeText(ctx, "Set a start time first", Toast.LENGTH_SHORT).show()
                            } else {
                                // Open on the current end, or an hour after the start.
                                val cal = Calendar.getInstance().apply {
                                    timeInMillis = selectedEndTime ?: (start + 60 * 60_000L)
                                }
                                TimePickerDialog(
                                    ctx,
                                    { _, h, m ->
                                        val picked = Calendar.getInstance().apply {
                                            timeInMillis = start
                                            set(Calendar.HOUR_OF_DAY, h)
                                            set(Calendar.MINUTE, m)
                                            set(Calendar.SECOND, 0)
                                            set(Calendar.MILLISECOND, 0)
                                        }.timeInMillis
                                        if (minuteOfDay(picked) > minuteOfDay(start)) {
                                            selectedEndTime = picked
                                        } else {
                                            Toast.makeText(ctx, "End time must be after the start time", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    cal.get(Calendar.HOUR_OF_DAY),
                                    cal.get(Calendar.MINUTE),
                                    false
                                ).show()
                            }
                        },
                        clearDescription = "Clear end time",
                        onClear = if (selectedEndTime == null) null else ({ selectedEndTime = null }),
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                RemindMeSection(
                    remindAt = remindAt,
                    onChange = { remindAt = it },
                    withAlarm = remindWithAlarm,
                    onWithAlarmChange = { remindWithAlarm = it }
                )

                // Move actions sit side by side on one row.
                if (onMovePlanned != null || onMoveArchive != null) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (onMovePlanned != null) {
                            Text(
                                text = "Move to Planned",
                                style = MaterialTheme.typography.body2,
                                color = MaterialTheme.colors.primary,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clickable {
                                        onMovePlanned()
                                        onDismiss()
                                    }
                                    .padding(vertical = 6.dp)
                            )
                            Spacer(modifier = Modifier.weight(1f))
                        }
                        if (onMoveArchive != null) {
                            Text(
                                text = "Move to Archive",
                                style = MaterialTheme.typography.body2,
                                color = MaterialTheme.colors.primary,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clickable {
                                        onMoveArchive()
                                        onDismiss()
                                    }
                                    .padding(vertical = 6.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // Save and Cancel buttons
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Cancel",
                        style = MaterialTheme.typography.button,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                        modifier = Modifier
                            .clickable { onDismiss() }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = "Save",
                        style = MaterialTheme.typography.button,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colors.primary,
                        modifier = Modifier
                            .clickable {
                                onSave(taskName, description, subtasks, selectedDate, selectedTime, selectedEndTime, isRepeatable, if (isRepeatable) repeatDays else null, priority, addPlanning, focusMinutesText.toIntOrNull(), isDone, remindAt, remindWithAlarm)
                                onDismiss()
                            }
                            .background(
                                MaterialTheme.colors.primary.copy(alpha = 0.1f),
                                RoundedCornerShape(10.dp)
                            )
                            .padding(horizontal = 20.dp, vertical = 10.dp)
                    )
                }
            }
        }
    }

    if (showRepeatSetup) {
        RepeatSetupDialog(
            initialDays = if (isRepeatable) repeatDays else RepeatDays.EVERY_DAY,
            // The time question is skipped when the task already has a time.
            needsTime = selectedTime == null,
            onDismiss = { showRepeatSetup = false },
            onConfirm = { days, time ->
                repeatDays = days
                if (time != null) selectedTime = time
                isRepeatable = true
                showRepeatSetup = false
            }
        )
    }
}

private fun reminderLabel(millis: Long): String =
    SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(millis))

/** "Reminder Jan 3, 9:00 AM" line on a task card; nothing once the moment has passed. */
@Composable
private fun PendingReminderLabel(remindAt: Long?, withAlarm: Boolean) {
    if (remindAt == null || remindAt <= System.currentTimeMillis()) return
    Row(
        modifier = Modifier.padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (withAlarm) Icons.Default.Alarm else Icons.Default.Notifications,
            contentDescription = null,
            tint = MaterialTheme.colors.primary.copy(alpha = 0.8f),
            modifier = Modifier.size(12.dp)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = "${if (withAlarm) "Alarm" else "Reminder"} ${reminderLabel(remindAt)}",
            style = MaterialTheme.typography.caption,
            color = MaterialTheme.colors.primary.copy(alpha = 0.8f)
        )
    }
}

/**
 * "Remind me" presets (counted from the tap) plus a custom date and time. The
 * reminder is applied when the task is saved.
 */
@Composable
private fun RemindMeSection(
    remindAt: Long?,
    onChange: (Long?) -> Unit,
    withAlarm: Boolean,
    onWithAlarmChange: (Boolean) -> Unit
) {
    val ctx = LocalContext.current

    fun pickCustom() {
        // Open on the current reminder, or an hour from now.
        val initial = Calendar.getInstance().apply {
            timeInMillis = remindAt ?: (System.currentTimeMillis() + 60 * 60_000L)
        }
        DatePickerDialog(
            ctx,
            { _, y, mo, d ->
                TimePickerDialog(
                    ctx,
                    { _, h, m ->
                        val picked = Calendar.getInstance().apply {
                            set(y, mo, d, h, m, 0)
                            set(Calendar.MILLISECOND, 0)
                        }.timeInMillis
                        if (picked > System.currentTimeMillis()) {
                            onChange(picked)
                        } else {
                            Toast.makeText(ctx, "Pick a time in the future", Toast.LENGTH_SHORT).show()
                        }
                    },
                    initial.get(Calendar.HOUR_OF_DAY),
                    initial.get(Calendar.MINUTE),
                    false
                ).show()
            },
            initial.get(Calendar.YEAR),
            initial.get(Calendar.MONTH),
            initial.get(Calendar.DAY_OF_MONTH)
        ).apply { datePicker.minDate = System.currentTimeMillis() - 1000 }.show()
    }

    Text(
        text = "Remind me",
        style = MaterialTheme.typography.caption,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f)
    )
    Spacer(modifier = Modifier.height(4.dp))

    val options = listOf<Pair<String, Long?>>(
        "30 min" to 30 * 60_000L,
        "1 hr" to 60 * 60_000L,
        "1 day" to 24 * 60 * 60_000L,
        "Custom" to null
    )
    Row(modifier = Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (label, delay) ->
            if (index > 0) Spacer(modifier = Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colors.background)
                    .clickable {
                        if (delay == null) pickCustom()
                        else onChange(System.currentTimeMillis() + delay)
                    }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.body2,
                    maxLines = 1,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.8f)
                )
            }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onWithAlarmChange(!withAlarm) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = withAlarm,
            onCheckedChange = onWithAlarmChange,
            colors = CheckboxDefaults.colors(
                checkedColor = MaterialTheme.colors.primary,
                uncheckedColor = MaterialTheme.colors.onSurface.copy(alpha = 0.5f)
            )
        )
        Column {
            Text(
                text = "Alarm",
                style = MaterialTheme.typography.body2,
                color = MaterialTheme.colors.onSurface
            )
            if (withAlarm) {
                Text(
                    text = "Rings until you dismiss it",
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.5f)
                )
            }
        }
    }

    if (remindAt != null) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Reminds you ${reminderLabel(remindAt)}",
                style = MaterialTheme.typography.caption,
                color = MaterialTheme.colors.primary,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Clear reminder",
                tint = MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onChange(null) }
                    .padding(8.dp)
                    .size(16.dp)
            )
        }
    }
}

/**
 * Asked when a task is set to repeat: how often (every day, weekdays, weekends
 * or picked days) and, if the task has no time yet, at what time.
 */
@Composable
private fun RepeatSetupDialog(
    initialDays: List<Int>?,
    needsTime: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (days: List<Int>?, time: Long?) -> Unit
) {
    val ctx = LocalContext.current
    val timeFormat = SimpleDateFormat("h:mm a", Locale.getDefault())
    // Every day is kept as the full set here and saved as null.
    var days by remember { mutableStateOf(initialDays?.takeIf { it.isNotEmpty() }?.toSet() ?: RepeatDays.ORDER.toSet()) }
    var pickedTime by remember { mutableStateOf<Long?>(null) }
    val canSave = days.isNotEmpty() && (!needsTime || pickedTime != null)

    fun pickTime() {
        val cal = Calendar.getInstance().apply { pickedTime?.let { timeInMillis = it } }
        TimePickerDialog(
            ctx,
            { _, h, m ->
                pickedTime = Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, h)
                    set(Calendar.MINUTE, m)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
            },
            cal.get(Calendar.HOUR_OF_DAY),
            cal.get(Calendar.MINUTE),
            false
        ).show()
    }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(20.dp),
            backgroundColor = MaterialTheme.colors.surface,
            elevation = 8.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = "Repeat task",
                    style = MaterialTheme.typography.subtitle1,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colors.onSurface
                )
                Spacer(modifier = Modifier.height(12.dp))

                if (needsTime) {
                    Text(
                        text = "At what time?",
                        style = MaterialTheme.typography.caption,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colors.background)
                            .clickable { pickTime() }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Schedule,
                            contentDescription = null,
                            tint = MaterialTheme.colors.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = pickedTime?.let { timeFormat.format(Date(it)) } ?: "Pick a time",
                            style = MaterialTheme.typography.body2,
                            color = if (pickedTime != null)
                                MaterialTheme.colors.onSurface
                            else
                                MaterialTheme.colors.onSurface.copy(alpha = 0.5f)
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }

                Text(
                    text = "How often?",
                    style = MaterialTheme.typography.caption,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f)
                )
                Spacer(modifier = Modifier.height(6.dp))
                val presets = listOf(
                    "Every day" to RepeatDays.ORDER.toSet(),
                    "Weekdays" to RepeatDays.WEEKDAYS.toSet(),
                    "Weekends" to RepeatDays.WEEKENDS.toSet()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    presets.forEach { (label, preset) ->
                        val selected = days == preset
                        Text(
                            text = label,
                            style = MaterialTheme.typography.body2,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) MaterialTheme.colors.primary else MaterialTheme.colors.onSurface,
                            maxLines = 1,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (selected) MaterialTheme.colors.primary.copy(alpha = 0.15f)
                                    else MaterialTheme.colors.background
                                )
                                .clickable { days = preset }
                                .padding(vertical = 10.dp)
                                .wrapContentWidth(Alignment.CenterHorizontally)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Or pick days",
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.5f)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    RepeatDays.ORDER.forEach { day ->
                        val selected = day in days
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(36.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(
                                    if (selected) MaterialTheme.colors.primary
                                    else MaterialTheme.colors.background
                                )
                                .clickable { days = if (selected) days - day else days + day },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = RepeatDays.SHORT_NAMES.getValue(day).take(2),
                                style = MaterialTheme.typography.caption,
                                fontWeight = FontWeight.Bold,
                                color = if (selected) MaterialTheme.colors.onPrimary else MaterialTheme.colors.onSurface
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = when {
                        days.isEmpty() -> "Pick at least one day"
                        needsTime && pickedTime == null -> "Pick a time so it shows in the timebox"
                        else -> "Repeats: ${RepeatDays.label(days.toList())}"
                    },
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.5f)
                )

                Spacer(modifier = Modifier.height(16.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Cancel",
                        style = MaterialTheme.typography.button,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                        modifier = Modifier
                            .clickable { onDismiss() }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = "Set repeat",
                        style = MaterialTheme.typography.button,
                        fontWeight = FontWeight.Bold,
                        color = if (canSave)
                            MaterialTheme.colors.primary
                        else
                            MaterialTheme.colors.primary.copy(alpha = 0.4f),
                        modifier = Modifier
                            .clickable(enabled = canSave) {
                                val saved = if (days.size == 7) RepeatDays.EVERY_DAY
                                    else RepeatDays.ORDER.filter { it in days }
                                onConfirm(saved, pickedTime)
                            }
                            .background(
                                MaterialTheme.colors.primary.copy(alpha = 0.1f),
                                RoundedCornerShape(10.dp)
                            )
                            .padding(horizontal = 20.dp, vertical = 10.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TimeboxDialog(
    tasks: List<TodoTask>,
    onDismiss: () -> Unit,
    onAddAtSlot: (text: String, slotMillis: Long) -> Unit,
    onAssignToSlot: (taskId: Long, slotMillis: Long) -> Unit,
    onUnschedule: (taskId: Long, dayStart: Long) -> Unit,
    onToggleDone: (taskId: Long, dayStart: Long) -> Unit,
    onEditTask: (TodoTask) -> Unit,
    onPlayTask: (TodoTask) -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(20.dp),
            backgroundColor = MaterialTheme.colors.surface,
            elevation = 8.dp,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 600.dp)
        ) {
            TimeboxContent(
                tasks = tasks,
                onClose = onDismiss,
                onAddAtSlot = onAddAtSlot,
                onAssignToSlot = onAssignToSlot,
                onUnschedule = onUnschedule,
                onToggleDone = onToggleDone,
                onEditTask = { task ->
                    onEditTask(task)
                    onDismiss()
                },
                onPlayTask = onPlayTask
            )
        }
    }
}

/** The timebox shown inline on the Todo screen, above Today. */
@Composable
private fun InlineTimebox(
    tasks: List<TodoTask>,
    onAddAtSlot: (text: String, slotMillis: Long) -> Unit,
    onAssignToSlot: (taskId: Long, slotMillis: Long) -> Unit,
    onUnschedule: (taskId: Long, dayStart: Long) -> Unit,
    onToggleDone: (taskId: Long, dayStart: Long) -> Unit,
    onEditTask: (TodoTask) -> Unit,
    onPlayTask: (TodoTask) -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        backgroundColor = MaterialTheme.colors.surface,
        elevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        TimeboxContent(
            tasks = tasks,
            onClose = null,
            onAddAtSlot = onAddAtSlot,
            onAssignToSlot = onAssignToSlot,
            onUnschedule = onUnschedule,
            onToggleDone = onToggleDone,
            onEditTask = onEditTask,
            onPlayTask = onPlayTask,
            // The screen itself scrolls, so the hour list needs a fixed height.
            hoursModifier = Modifier.height(320.dp)
        )
    }
}

/**
 * Day switcher plus the 24 hourly slots. Shared by the popup and the inline
 * timebox; [onClose] adds a close button to the header when non-null.
 */
@Composable
private fun TimeboxContent(
    tasks: List<TodoTask>,
    onClose: (() -> Unit)?,
    onAddAtSlot: (text: String, slotMillis: Long) -> Unit,
    onAssignToSlot: (taskId: Long, slotMillis: Long) -> Unit,
    onUnschedule: (taskId: Long, dayStart: Long) -> Unit,
    onToggleDone: (taskId: Long, dayStart: Long) -> Unit,
    onEditTask: (TodoTask) -> Unit,
    onPlayTask: (TodoTask) -> Unit,
    hoursModifier: Modifier = Modifier
) {
    val hourLabelFormat = SimpleDateFormat("h:mm a", Locale.getDefault())
    val dateFormat = SimpleDateFormat("EEE, MMM d", Locale.getDefault())

    fun startOfToday(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    // Refreshed on every resume, so it stays correct past midnight.
    var todayStart by remember { mutableStateOf(startOfToday()) }
    // The day being timeboxed: today by default, or any later day the user picks.
    // Reset to today whenever the screen resumes (see the lifecycle observer below).
    var selectedDayStart by rememberSaveable { mutableStateOf(todayStart) }
    val isSelectedToday = selectedDayStart == todayStart
    val context = LocalContext.current

    fun shiftDay(days: Int) {
        val shifted = Calendar.getInstance().apply {
            timeInMillis = selectedDayStart
            add(Calendar.DAY_OF_YEAR, days)
        }.timeInMillis
        selectedDayStart = maxOf(shifted, todayStart)
    }
    fun slotMillisFor(hour: Int): Long = Calendar.getInstance().apply {
        timeInMillis = selectedDayStart
        set(Calendar.HOUR_OF_DAY, hour)
    }.timeInMillis

    val tomorrowStart = remember(todayStart) {
        Calendar.getInstance().apply {
            timeInMillis = todayStart
            add(Calendar.DAY_OF_YEAR, 1)
        }.timeInMillis
    }
    val dayLabel = when (selectedDayStart) {
        todayStart -> "Today · " + dateFormat.format(Date(selectedDayStart))
        tomorrowStart -> "Tomorrow · " + dateFormat.format(Date(selectedDayStart))
        else -> dateFormat.format(Date(selectedDayStart))
    }

    val currentHourIndex = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

    // Bucket tasks into 24 hourly slots for the selected day. A task with an end
    // time appears in every hour its slot covers.
    val slotTasks: List<List<TodoTask>> = remember(tasks, selectedDayStart) {
        val buckets = Array(24) { mutableListOf<TodoTask>() }
        tasks.forEach { task ->
            if (task.section == TodoSection.ARCHIVED) return@forEach
            val time = task.scheduledTime ?: return@forEach
            val taskCal = Calendar.getInstance().apply { timeInMillis = time }
            // Match slot if scheduledDate is the selected day, or (no date set,
            // section==TODAY and the selected day is today).
            val dateMatches = if (task.isRepeatable) {
                // A repeating task shows on every day it repeats on, from its
                // current occurrence onwards.
                val from = task.scheduledDate?.let { dayStartOf(it) } ?: todayStart
                selectedDayStart >= from && task.occursOn(selectedDayStart)
            } else task.scheduledDate?.let {
                val d = Calendar.getInstance().apply { timeInMillis = it }
                val t = Calendar.getInstance().apply { timeInMillis = selectedDayStart }
                d.get(Calendar.YEAR) == t.get(Calendar.YEAR) &&
                    d.get(Calendar.DAY_OF_YEAR) == t.get(Calendar.DAY_OF_YEAR)
            } ?: (isSelectedToday && task.section == TodoSection.TODAY)
            if (!dateMatches) return@forEach
            val hour = taskCal.get(Calendar.HOUR_OF_DAY)
            // Ending exactly on the hour (e.g. 11:00) does not spill into that hour.
            val lastHour = task.endMinuteOfDay?.let { (it - 1) / 60 } ?: hour
            for (h in hour..maxOf(hour, lastHour)) buckets[h].add(task)
        }
        buckets.map { it.toList() }
    }

    var addingForHour by remember { mutableStateOf<Int?>(null) }

    Column(modifier = Modifier.padding(16.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 36.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Timebox",
                style = MaterialTheme.typography.h6,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (onClose != null) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close timebox",
                        tint = MaterialTheme.colors.onSurface.copy(alpha = 0.55f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Day switcher: arrows step a day at a time, the label opens a calendar.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    MaterialTheme.colors.background,
                    RoundedCornerShape(12.dp)
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { shiftDay(-1) },
                enabled = !isSelectedToday,
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.KeyboardArrowLeft,
                    contentDescription = "Previous day",
                    tint = MaterialTheme.colors.onSurface.copy(
                        alpha = if (isSelectedToday) 0.2f else 0.7f
                    )
                )
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable {
                        val cal = Calendar.getInstance().apply { timeInMillis = selectedDayStart }
                        DatePickerDialog(
                            context,
                            { _, year, month, day ->
                                selectedDayStart = Calendar.getInstance().apply {
                                    timeInMillis = todayStart
                                    set(year, month, day)
                                }.timeInMillis.coerceAtLeast(todayStart)
                            },
                            cal.get(Calendar.YEAR),
                            cal.get(Calendar.MONTH),
                            cal.get(Calendar.DAY_OF_MONTH)
                        ).apply { datePicker.minDate = todayStart }.show()
                    }
                    .padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = dayLabel,
                    style = MaterialTheme.typography.body2,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colors.primary
                )
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = "Pick a date",
                    tint = MaterialTheme.colors.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
            IconButton(
                onClick = { shiftDay(1) },
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.KeyboardArrowRight,
                    contentDescription = "Next day",
                    tint = MaterialTheme.colors.onSurface.copy(alpha = 0.7f)
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Open on the current hour rather than 12:00 AM. Rows differ in height
        // (hours with tasks are taller), so the row's real offset is measured.
        // Every time the screen resumes (switching back to the Todo tab, returning
        // to the app) the day resets to today and the list jumps to the current
        // hour; it also jumps when today is re-selected. In
        // between the user scrolls freely.
        val timeboxScroll = rememberScrollState()
        var currentHourOffset by remember { mutableStateOf<Int?>(null) }
        var scrollRequest by remember { mutableStateOf(0) }
        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    todayStart = startOfToday()
                    selectedDayStart = todayStart
                    scrollRequest++
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }
        LaunchedEffect(scrollRequest, isSelectedToday) {
            if (scrollRequest == 0 || !isSelectedToday) return@LaunchedEffect
            // Wait until the current hour row is placed and the list has been
            // measured, so the scroll isn't clamped away mid-transition.
            val offset = snapshotFlow {
                currentHourOffset?.takeIf {
                    timeboxScroll.maxValue in 1 until Int.MAX_VALUE
                }
            }.filterNotNull().first()
            timeboxScroll.scrollTo(offset)
        }

        Column(
            modifier = hoursModifier
                .fillMaxWidth()
                .verticalScroll(timeboxScroll)
        ) {
            for (hour in 0..23) {
                val slotMillis = slotMillisFor(hour)
                val items = slotTasks[hour]
                val isCurrentHour = isSelectedToday && hour == currentHourIndex
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .let { mod ->
                            if (isCurrentHour) mod.onGloballyPositioned { coords ->
                                currentHourOffset = coords.positionInParent().y.toInt()
                            } else mod
                        }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    // Left: time label
                    Text(
                        text = hourLabelFormat.format(Date(slotMillis)),
                        style = MaterialTheme.typography.caption,
                        fontWeight = if (isCurrentHour) FontWeight.Bold else FontWeight.Normal,
                        color = if (isCurrentHour)
                            MaterialTheme.colors.primary
                        else
                            MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                        modifier = Modifier
                            .width(72.dp)
                            .padding(top = 12.dp)
                    )

                    // Right: slot content
                    if (items.isEmpty()) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp)
                                .background(
                                    MaterialTheme.colors.background,
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable { addingForHour = hour }
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "Add task at this hour",
                                tint = MaterialTheme.colors.onSurface.copy(alpha = 0.35f),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Add task",
                                style = MaterialTheme.typography.body2,
                                color = MaterialTheme.colors.onSurface.copy(alpha = 0.4f)
                            )
                        }
                    } else {
                        Column(modifier = Modifier.weight(1f)) {
                            items.forEach { slotTask ->
                                // A repeating task shows the done state of this day's occurrence.
                                val task = if (slotTask.isRepeatable)
                                    slotTask.copy(isDone = slotTask.isDoneOnDay(selectedDayStart)) else slotTask
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 4.dp)
                                        .background(
                                            MaterialTheme.colors.primary.copy(alpha = 0.12f),
                                            RoundedCornerShape(10.dp)
                                        )
                                        .padding(
                                            start = 2.dp,
                                            top = 4.dp,
                                            bottom = 4.dp
                                        ),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconButton(
                                        onClick = { onToggleDone(task.id, selectedDayStart) },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (task.isDone) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                            contentDescription = if (task.isDone) "Mark as not done" else "Mark as done",
                                            tint = if (task.isDone)
                                                MaterialTheme.colors.primary
                                            else
                                                MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable { onEditTask(slotTask) }
                                            .padding(vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = task.text,
                                            style = MaterialTheme.typography.body2.copy(
                                                textDecoration = if (task.isDone) TextDecoration.LineThrough else TextDecoration.None
                                            ),
                                            fontWeight = FontWeight.Medium,
                                            color = if (task.isDone)
                                                MaterialTheme.colors.onSurface.copy(alpha = 0.45f)
                                            else
                                                MaterialTheme.colors.onSurface,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = timeRangeLabel(task, hourLabelFormat)
                                                ?: hourLabelFormat.format(Date(slotMillis)),
                                            style = MaterialTheme.typography.caption,
                                            color = MaterialTheme.colors.primary
                                        )
                                    }
                                    if (!task.isDone) {
                                        IconButton(
                                            onClick = { onPlayTask(task) },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.PlayArrow,
                                                contentDescription = "Start focus session",
                                                tint = MaterialTheme.colors.primary,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                    // On a repeating task this removes it from this day only.
                                    IconButton(
                                        onClick = { onUnschedule(task.id, selectedDayStart) },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = if (task.isRepeatable) "Remove from this day" else "Untime task",
                                            tint = MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                            // Allow adding another task in the same hour
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { addingForHour = hour }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = "Add another task at this hour",
                                    tint = MaterialTheme.colors.onSurface.copy(alpha = 0.35f),
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Add another",
                                    style = MaterialTheme.typography.caption,
                                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.45f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    addingForHour?.let { hour ->
        val slotMillis = slotMillisFor(hour)
        // Repeating tasks always snap back to today, so they can't be placed on another day.
        val untimedTasks = tasks.filter {
            it.scheduledTime == null && !it.isDone &&
                (it.section == TodoSection.TODAY || it.section == TodoSection.PLANNED) &&
                (isSelectedToday || !it.isRepeatable)
        }
        val timeLabel = hourLabelFormat.format(Date(slotMillis))
        AddSlotTaskDialog(
            slotLabel = if (isSelectedToday) timeLabel
                else "$timeLabel, ${dateFormat.format(Date(slotMillis))}",
            untimedTasks = untimedTasks,
            onDismiss = { addingForHour = null },
            onConfirm = { text ->
                onAddAtSlot(text, slotMillis)
                addingForHour = null
            },
            onPickExisting = { taskId ->
                onAssignToSlot(taskId, slotMillis)
                addingForHour = null
            }
        )
    }
}

@Composable
private fun AddSlotTaskDialog(
    slotLabel: String,
    untimedTasks: List<TodoTask>,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    onPickExisting: (Long) -> Unit
) {
    var text by remember { mutableStateOf("") }
    var dropdownExpanded by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(20.dp),
            backgroundColor = MaterialTheme.colors.surface,
            elevation = 8.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = "New task at $slotLabel",
                    style = MaterialTheme.typography.subtitle1,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colors.onSurface
                )
                Spacer(modifier = Modifier.height(12.dp))

                if (untimedTasks.isNotEmpty()) {
                    Text(
                        text = "Pick existing task",
                        style = MaterialTheme.typography.caption,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    MaterialTheme.colors.background,
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable { dropdownExpanded = true }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Choose from ${untimedTasks.size} untimed task${if (untimedTasks.size != 1) "s" else ""}",
                                style = MaterialTheme.typography.body2,
                                color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = "Show existing tasks",
                                tint = MaterialTheme.colors.onSurface.copy(alpha = 0.5f),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = dropdownExpanded,
                            onDismissRequest = { dropdownExpanded = false },
                            modifier = Modifier.heightIn(max = 280.dp)
                        ) {
                            untimedTasks.forEach { existing ->
                                DropdownMenuItem(onClick = {
                                    dropdownExpanded = false
                                    onPickExisting(existing.id)
                                }) {
                                    Column {
                                        Text(
                                            text = existing.text,
                                            style = MaterialTheme.typography.body2,
                                            color = MaterialTheme.colors.onSurface,
                                            maxLines = 1
                                        )
                                        Text(
                                            text = if (existing.section == TodoSection.TODAY) "Today" else "Planned",
                                            style = MaterialTheme.typography.caption,
                                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.5f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Or create new",
                        style = MaterialTheme.typography.caption,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f)
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                }

                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = {
                        Text(
                            "Task name",
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.4f)
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = TextFieldDefaults.outlinedTextFieldColors(
                        backgroundColor = MaterialTheme.colors.background,
                        focusedBorderColor = MaterialTheme.colors.primary,
                        unfocusedBorderColor = MaterialTheme.colors.onSurface.copy(alpha = 0.15f),
                        cursorColor = MaterialTheme.colors.primary,
                        textColor = MaterialTheme.colors.onSurface
                    ),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (text.isNotBlank()) onConfirm(text.trim())
                        }
                    )
                )
                Spacer(modifier = Modifier.height(16.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Cancel",
                        style = MaterialTheme.typography.button,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                        modifier = Modifier
                            .clickable { onDismiss() }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = "Add",
                        style = MaterialTheme.typography.button,
                        fontWeight = FontWeight.Bold,
                        color = if (text.isNotBlank())
                            MaterialTheme.colors.primary
                        else
                            MaterialTheme.colors.primary.copy(alpha = 0.4f),
                        modifier = Modifier
                            .clickable(enabled = text.isNotBlank()) {
                                onConfirm(text.trim())
                            }
                            .background(
                                MaterialTheme.colors.primary.copy(alpha = 0.1f),
                                RoundedCornerShape(10.dp)
                            )
                            .padding(horizontal = 20.dp, vertical = 10.dp)
                    )
                }
            }
        }
    }
}
