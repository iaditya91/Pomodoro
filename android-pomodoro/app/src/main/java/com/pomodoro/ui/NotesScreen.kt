package com.pomodoro.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.AlertDialog
import androidx.compose.material.Card
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Divider
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.TextButton
import androidx.compose.material.TextFieldDefaults
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.RadioButtonUnchecked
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun NotesScreen(viewModel: TimerViewModel) {
    val notes by viewModel.savedNotes.observeAsState(emptyList())
    val goals by viewModel.dailyGoals.observeAsState(emptyList())
    val mistakes by viewModel.mistakes.observeAsState(emptyList())

    var goalsExpanded by rememberSaveable { mutableStateOf(true) }
    var mistakesExpanded by rememberSaveable { mutableStateOf(false) }
    var improvementsExpanded by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colors.background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = "Improvements",
            style = MaterialTheme.typography.h5,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colors.onBackground,
            modifier = Modifier.padding(horizontal = 8.dp)
        )

        Spacer(modifier = Modifier.height(16.dp))

        // --- 1% better every day ---
        val todayGoals = goals.filter { it.day == goalDayKey() }
        SectionHeader(
            title = "1% Better Every Day",
            subtitle = "${todayGoals.count { it.isDone }}/${todayGoals.size} done today",
            expanded = goalsExpanded,
            onToggle = { goalsExpanded = !goalsExpanded }
        )
        AnimatedVisibility(visible = goalsExpanded) {
            DailyGoalsSection(
                goals = goals,
                onAdd = viewModel::addDailyGoal,
                onEdit = viewModel::updateDailyGoal,
                onMove = viewModel::moveDailyGoal,
                onToggle = viewModel::toggleDailyGoal,
                onDelete = viewModel::deleteDailyGoal
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // --- Mistakes ---
        SectionHeader(
            title = "Mistakes",
            subtitle = "${mistakes.size} noted",
            expanded = mistakesExpanded,
            onToggle = { mistakesExpanded = !mistakesExpanded }
        )
        AnimatedVisibility(visible = mistakesExpanded) {
            MistakesSection(
                mistakes = mistakes,
                onAdd = viewModel::addMistake,
                onUpdate = viewModel::updateMistake,
                onDelete = viewModel::deleteMistake
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        // --- Improvements from reviews ---
        SectionHeader(
            title = "Session Improvements",
            subtitle = "${notes.size} session${if (notes.size != 1) "s" else ""} recorded",
            expanded = improvementsExpanded,
            onToggle = { improvementsExpanded = !improvementsExpanded }
        )
        AnimatedVisibility(visible = improvementsExpanded) {
            Column(modifier = Modifier.padding(top = 12.dp)) {
                if (notes.isEmpty()) {
                    EmptyNotesPlaceholder()
                } else {
                    notes.forEach { note ->
                        NoteCard(
                            note = note,
                            onDelete = { viewModel.deleteNote(note.id) }
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(80.dp))
    }
}

@Composable
private fun SectionHeader(
    title: String,
    subtitle: String,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onToggle)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.h6,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colors.onBackground
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.caption,
                color = MaterialTheme.colors.onBackground.copy(alpha = 0.5f)
            )
        }
        Icon(
            imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            contentDescription = if (expanded) "Collapse" else "Expand",
            tint = MaterialTheme.colors.onBackground.copy(alpha = 0.6f)
        )
    }
}

// ---------------------------------------------------------------------------
// 1% better every day
// ---------------------------------------------------------------------------

private fun dayKeyToCalendar(key: String): Calendar {
    val parts = key.split("-").mapNotNull { it.toIntOrNull() }
    return Calendar.getInstance().apply {
        clear()
        if (parts.size == 3) set(parts[0], parts[1] - 1, parts[2])
    }
}

private fun Calendar.toDayKey(): String =
    "%04d-%02d-%02d".format(get(Calendar.YEAR), get(Calendar.MONTH) + 1, get(Calendar.DAY_OF_MONTH))

private fun shiftDayKey(key: String, days: Int): String =
    dayKeyToCalendar(key).apply { add(Calendar.DAY_OF_MONTH, days) }.toDayKey()

@Composable
private fun DailyGoalsSection(
    goals: List<DailyGoal>,
    onAdd: (day: String, text: String) -> Unit,
    onEdit: (id: Long, text: String) -> Unit,
    onMove: (id: Long, toDay: String) -> Unit,
    onToggle: (Long) -> Unit,
    onDelete: (Long) -> Unit
) {
    val today = goalDayKey()
    var selectedDay by rememberSaveable { mutableStateOf(today) }
    // Any day inside the week the strip shows.
    var weekAnchor by rememberSaveable { mutableStateOf(today) }
    var calendarExpanded by rememberSaveable { mutableStateOf(false) }
    // Month shown in the full calendar, as months since year 0, so it is saveable.
    var shownMonth by rememberSaveable {
        val c = Calendar.getInstance()
        mutableStateOf(c.get(Calendar.YEAR) * 12 + c.get(Calendar.MONTH))
    }
    val byDay = remember(goals) { goals.groupBy { it.day } }
    val dayGoals = byDay[selectedDay].orEmpty()
    val doneCount = dayGoals.count { it.isDone }
    val primary = MaterialTheme.colors.primary

    Card(
        backgroundColor = MaterialTheme.colors.surface,
        shape = RoundedCornerShape(20.dp),
        elevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Header: day + progress + calendar toggle
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(44.dp)) {
                    CircularProgressIndicator(
                        progress = 1f,
                        color = primary.copy(alpha = 0.15f),
                        strokeWidth = 4.dp,
                        modifier = Modifier.fillMaxSize()
                    )
                    CircularProgressIndicator(
                        progress = if (dayGoals.isEmpty()) 0f else doneCount / dayGoals.size.toFloat(),
                        color = primary,
                        strokeWidth = 4.dp,
                        modifier = Modifier.fillMaxSize()
                    )
                    Text(
                        text = if (dayGoals.isEmpty()) "–" else "$doneCount/${dayGoals.size}",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colors.onSurface
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when (selectedDay) {
                            today -> "Today"
                            shiftDayKey(today, -1) -> "Yesterday"
                            shiftDayKey(today, 1) -> "Tomorrow"
                            else -> formatDayKey(selectedDay, "EEEE")
                        },
                        style = MaterialTheme.typography.subtitle1,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colors.onSurface
                    )
                    Text(
                        text = formatDayKey(selectedDay, "MMM d, yyyy"),
                        style = MaterialTheme.typography.caption,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.5f)
                    )
                }
                if (selectedDay != today) {
                    Text(
                        text = "Today",
                        style = MaterialTheme.typography.caption,
                        fontWeight = FontWeight.SemiBold,
                        color = primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable {
                                selectedDay = today
                                weekAnchor = today
                                val c = Calendar.getInstance()
                                shownMonth = c.get(Calendar.YEAR) * 12 + c.get(Calendar.MONTH)
                            }
                            .background(primary.copy(alpha = 0.1f))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                }
                IconButton(
                    onClick = {
                        if (!calendarExpanded) {
                            val c = dayKeyToCalendar(selectedDay)
                            shownMonth = c.get(Calendar.YEAR) * 12 + c.get(Calendar.MONTH)
                        } else {
                            weekAnchor = selectedDay
                        }
                        calendarExpanded = !calendarExpanded
                    },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = if (calendarExpanded) Icons.Default.ExpandLess else Icons.Default.CalendarMonth,
                        contentDescription = if (calendarExpanded) "Show week" else "Show month",
                        tint = primary
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (calendarExpanded) {
                MiniCalendar(
                    monthIndex = shownMonth,
                    selectedDay = selectedDay,
                    today = today,
                    byDay = byDay,
                    onPrev = { shownMonth -= 1 },
                    onNext = { shownMonth += 1 },
                    onSelect = { selectedDay = it; weekAnchor = it }
                )
            } else {
                WeekStrip(
                    anchor = weekAnchor,
                    selectedDay = selectedDay,
                    today = today,
                    byDay = byDay,
                    onPrev = { weekAnchor = shiftDayKey(weekAnchor, -7) },
                    onNext = { weekAnchor = shiftDayKey(weekAnchor, 7) },
                    onSelect = { selectedDay = it }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            Divider(color = MaterialTheme.colors.onSurface.copy(alpha = 0.08f))
            Spacer(modifier = Modifier.height(8.dp))

            if (dayGoals.isEmpty()) {
                Text(
                    text = if (selectedDay == today) "What will make you 1% better today?"
                    else "No goals on this day",
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.45f),
                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp)
                )
            }

            val nextDay = shiftDayKey(selectedDay, 1)

            dayGoals.forEach { goal ->
                GoalRow(
                    goal = goal,
                    onToggle = { onToggle(goal.id) },
                    onEdit = { onEdit(goal.id, it) },
                    onMoveToNextDay = { onMove(goal.id, nextDay) },
                    onDelete = { onDelete(goal.id) }
                )
                Spacer(modifier = Modifier.height(6.dp))
            }

            AddItemField(
                placeholder = "Add a goal…",
                accent = primary,
                onAdd = { onAdd(selectedDay, it) }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GoalRow(
    goal: DailyGoal,
    onToggle: () -> Unit,
    onEdit: (String) -> Unit,
    onMoveToNextDay: () -> Unit,
    onDelete: () -> Unit
) {
    val primary = MaterialTheme.colors.primary
    var showActions by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(goal.text) }

    if (editing) {
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Edit goal") },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onEdit(draft)
                    editing = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } }
        )
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (goal.isDone) primary.copy(alpha = 0.08f)
                else MaterialTheme.colors.onSurface.copy(alpha = 0.04f)
            )
            .combinedClickable(
                onClick = { if (showActions) showActions = false else onToggle() },
                onLongClick = { showActions = !showActions }
            )
            .padding(start = 10.dp, top = 6.dp, bottom = 6.dp, end = if (showActions) 0.dp else 10.dp)
    ) {
        Icon(
            imageVector = if (goal.isDone) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
            contentDescription = if (goal.isDone) "Mark not done" else "Mark done",
            tint = if (goal.isDone) primary else MaterialTheme.colors.onSurface.copy(alpha = 0.35f),
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = goal.text,
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onSurface.copy(alpha = if (goal.isDone) 0.5f else 0.9f),
            textDecoration = if (goal.isDone) TextDecoration.LineThrough else null,
            modifier = Modifier.weight(1f)
        )
        if (showActions) {
            val muted = MaterialTheme.colors.onSurface.copy(alpha = 0.6f)
            IconButton(
                onClick = { draft = goal.text; editing = true; showActions = false },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(Icons.Default.Edit, contentDescription = "Edit goal", tint = muted, modifier = Modifier.size(18.dp))
            }
            IconButton(
                onClick = { showActions = false; onMoveToNextDay() },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(Icons.Default.Redo, contentDescription = "Move to next day", tint = muted, modifier = Modifier.size(18.dp))
            }
            IconButton(
                onClick = { showActions = false; onDelete() },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(Icons.Default.Delete, contentDescription = "Delete goal", tint = Color(0xFFE57373), modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** One week of days in a single row: the minimized calendar. */
@Composable
private fun WeekStrip(
    anchor: String,
    selectedDay: String,
    today: String,
    byDay: Map<String, List<DailyGoal>>,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSelect: (String) -> Unit
) {
    val start = dayKeyToCalendar(anchor).apply {
        val back = (get(Calendar.DAY_OF_WEEK) - firstDayOfWeek + 7) % 7
        add(Calendar.DAY_OF_MONTH, -back)
    }
    val dayLabel = SimpleDateFormat("EEE", Locale.getDefault())

    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onPrev, modifier = Modifier.size(28.dp)) {
            Icon(
                Icons.Default.ChevronLeft,
                contentDescription = "Previous week",
                tint = MaterialTheme.colors.onSurface.copy(alpha = 0.5f)
            )
        }
        Row(modifier = Modifier.weight(1f)) {
            repeat(7) { i ->
                val c = (start.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, i) }
                val key = c.toDayKey()
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = dayLabel.format(c.time).take(2),
                        fontSize = 10.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.45f)
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Box(modifier = Modifier.size(36.dp)) {
                        CalendarDay(
                            dayNum = c.get(Calendar.DAY_OF_MONTH),
                            goals = byDay[key].orEmpty(),
                            isSelected = key == selectedDay,
                            isToday = key == today,
                            onClick = { onSelect(key) }
                        )
                    }
                }
            }
        }
        IconButton(onClick = onNext, modifier = Modifier.size(28.dp)) {
            Icon(
                Icons.Default.ChevronRight,
                contentDescription = "Next week",
                tint = MaterialTheme.colors.onSurface.copy(alpha = 0.5f)
            )
        }
    }
}

@Composable
private fun MiniCalendar(
    monthIndex: Int,
    selectedDay: String,
    today: String,
    byDay: Map<String, List<DailyGoal>>,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSelect: (String) -> Unit
) {
    val year = monthIndex / 12
    val month = monthIndex % 12
    val first = Calendar.getInstance().apply {
        clear()
        set(year, month, 1)
    }
    val daysInMonth = first.getActualMaximum(Calendar.DAY_OF_MONTH)
    // Offset so the grid starts on the locale's first day of the week.
    val leading = (first.get(Calendar.DAY_OF_WEEK) - first.firstDayOfWeek + 7) % 7
    val monthTitle = SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(first.time)

    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onPrev, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Default.ChevronLeft, contentDescription = "Previous month")
        }
        Text(
            text = monthTitle,
            style = MaterialTheme.typography.subtitle2,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colors.onSurface,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onNext, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Default.ChevronRight, contentDescription = "Next month")
        }
    }

    // Weekday labels
    val labelCal = Calendar.getInstance()
    val dayLabel = SimpleDateFormat("EEEEE", Locale.getDefault())
    Row(modifier = Modifier.fillMaxWidth()) {
        repeat(7) { i ->
            labelCal.set(Calendar.DAY_OF_WEEK, (first.firstDayOfWeek - 1 + i) % 7 + 1)
            Text(
                text = dayLabel.format(labelCal.time),
                style = MaterialTheme.typography.caption,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colors.onSurface.copy(alpha = 0.45f),
                modifier = Modifier.weight(1f)
            )
        }
    }
    Spacer(modifier = Modifier.height(4.dp))

    val cells = leading + daysInMonth
    val rows = (cells + 6) / 7
    for (r in 0 until rows) {
        Row(modifier = Modifier.fillMaxWidth()) {
            for (c in 0 until 7) {
                val dayNum = r * 7 + c - leading + 1
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (dayNum in 1..daysInMonth) {
                        val key = "%04d-%02d-%02d".format(year, month + 1, dayNum)
                        Box(modifier = Modifier.size(36.dp)) {
                            CalendarDay(
                                dayNum = dayNum,
                                goals = byDay[key].orEmpty(),
                                isSelected = key == selectedDay,
                                isToday = key == today,
                                onClick = { onSelect(key) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarDay(
    dayNum: Int,
    goals: List<DailyGoal>,
    isSelected: Boolean,
    isToday: Boolean,
    onClick: () -> Unit
) {
    val primary = MaterialTheme.colors.primary
    val allDone = goals.isNotEmpty() && goals.all { it.isDone }
    val someDone = goals.any { it.isDone }
    val bg = when {
        isSelected -> primary
        allDone -> primary.copy(alpha = 0.25f)
        else -> Color.Transparent
    }
    val textColor = when {
        isSelected -> MaterialTheme.colors.onPrimary
        else -> MaterialTheme.colors.onSurface
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .clip(CircleShape)
            .background(bg)
            .then(
                if (isToday && !isSelected) Modifier.border(1.5.dp, primary, CircleShape) else Modifier
            )
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = dayNum.toString(),
            fontSize = 13.sp,
            fontWeight = if (isToday || isSelected) FontWeight.Bold else FontWeight.Normal,
            color = textColor
        )
        // Dot: filled when something was finished that day, faint when only planned.
        Box(
            modifier = Modifier
                .padding(top = 1.dp)
                .size(4.dp)
                .clip(CircleShape)
                .background(
                    when {
                        goals.isEmpty() -> Color.Transparent
                        isSelected -> MaterialTheme.colors.onPrimary
                        someDone -> primary
                        else -> MaterialTheme.colors.onSurface.copy(alpha = 0.3f)
                    }
                )
        )
    }
}

private fun formatDayKey(key: String, pattern: String): String =
    SimpleDateFormat(pattern, Locale.getDefault()).format(dayKeyToCalendar(key).time)

// ---------------------------------------------------------------------------
// Mistakes
// ---------------------------------------------------------------------------

@Composable
private fun MistakesSection(
    mistakes: List<Mistake>,
    onAdd: (String) -> Unit,
    onUpdate: (id: Long, text: String, description: String) -> Unit,
    onDelete: (Long) -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("MMM d, yyyy", Locale.getDefault()) }
    val accent = MaterialTheme.colors.error
    Card(
        backgroundColor = MaterialTheme.colors.surface,
        shape = RoundedCornerShape(20.dp),
        elevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            AddItemField(placeholder = "What went wrong? Note it to avoid it…", accent = accent, onAdd = onAdd)

            Spacer(modifier = Modifier.height(8.dp))

            if (mistakes.isEmpty()) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colors.onSurface.copy(alpha = 0.25f),
                        modifier = Modifier.size(32.dp)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "No mistakes noted yet",
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.45f)
                    )
                }
            }

            mistakes.forEach { m ->
                MistakeRow(
                    mistake = m,
                    date = dateFormat.format(Date(m.timestamp)),
                    accent = accent,
                    onSave = { text, description -> onUpdate(m.id, text, description) },
                    onDelete = { onDelete(m.id) }
                )
            }
        }
    }
}

/** A mistake; tap it to edit its title and description in place. */
@Composable
private fun MistakeRow(
    mistake: Mistake,
    date: String,
    accent: Color,
    onSave: (text: String, description: String) -> Unit,
    onDelete: () -> Unit
) {
    var editing by rememberSaveable(mistake.id) { mutableStateOf(false) }
    var title by rememberSaveable(mistake.id) { mutableStateOf(mistake.text) }
    var description by rememberSaveable(mistake.id) { mutableStateOf(mistake.description) }
    val sentences = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
    val fieldColors = TextFieldDefaults.outlinedTextFieldColors(
        focusedBorderColor = accent,
        cursorColor = accent,
        focusedLabelColor = accent
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(accent.copy(alpha = 0.06f))
            .clickable(enabled = !editing) {
                title = mistake.text
                description = mistake.description
                editing = true
            }
            .height(IntrinsicSize.Min),
        verticalAlignment = if (editing) Alignment.Top else Alignment.CenterVertically
    ) {
        // Accent bar down the left edge.
        Box(
            modifier = Modifier
                .width(4.dp)
                .fillMaxHeight()
                .background(accent.copy(alpha = 0.7f))
        )
        if (editing) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(10.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Mistake") },
                    singleLine = true,
                    keyboardOptions = sentences,
                    colors = fieldColors,
                    textStyle = MaterialTheme.typography.body2,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description (what happened, how to avoid it)") },
                    keyboardOptions = sentences,
                    colors = fieldColors,
                    textStyle = MaterialTheme.typography.body2,
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                ) {
                    TextButton(onClick = { editing = false }) {
                        Text("Cancel", color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f))
                    }
                    TextButton(
                        enabled = title.isNotBlank(),
                        onClick = {
                            onSave(
                                title.trim().replaceFirstChar { it.titlecase(Locale.getDefault()) },
                                description.trim().replaceFirstChar { it.titlecase(Locale.getDefault()) }
                            )
                            editing = false
                        }
                    ) {
                        Text("Save", color = accent, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        } else {
            Icon(
                imageVector = Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = accent.copy(alpha = 0.8f),
                modifier = Modifier
                    .padding(start = 10.dp)
                    .size(18.dp)
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 10.dp, top = 10.dp, bottom = 10.dp)
            ) {
                Text(
                    text = mistake.text,
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.9f)
                )
                if (mistake.description.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = mistake.description,
                        style = MaterialTheme.typography.body2,
                        fontSize = 13.sp,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.65f)
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = if (mistake.description.isBlank()) "$date · Tap to add a description" else date,
                    style = MaterialTheme.typography.caption,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.4f)
                )
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(40.dp)) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Delete mistake",
                    tint = MaterialTheme.colors.onSurface.copy(alpha = 0.3f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

/** A pill-shaped single-line input with a round add button; Enter also adds. */
@Composable
private fun AddItemField(placeholder: String, accent: Color, onAdd: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val submit = {
        if (text.isNotBlank()) {
            onAdd(text.trim().replaceFirstChar { it.titlecase(Locale.getDefault()) })
            text = ""
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .clip(RoundedCornerShape(50))
            .background(MaterialTheme.colors.onSurface.copy(alpha = 0.05f))
            .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
    ) {
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (text.isEmpty()) {
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.body2,
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.4f)
                )
            }
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                textStyle = MaterialTheme.typography.body2.copy(color = MaterialTheme.colors.onSurface),
                cursorBrush = SolidColor(accent),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.fillMaxWidth()
            )
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(if (text.isNotBlank()) accent else accent.copy(alpha = 0.2f))
                .clickable(enabled = text.isNotBlank(), onClick = submit)
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = "Add",
                tint = Color.White,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun EmptyNotesPlaceholder() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "\uD83D\uDCDD",
            fontSize = 48.sp
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "No improvements yet",
            style = MaterialTheme.typography.h6,
            color = MaterialTheme.colors.onBackground.copy(alpha = 0.6f)
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Add improvements during review to see them here",
            style = MaterialTheme.typography.body2,
            color = MaterialTheme.colors.onBackground.copy(alpha = 0.4f)
        )
    }
}

@Composable
private fun NoteCard(note: SavedReviewNote, onDelete: () -> Unit) {
    val dateFormat = SimpleDateFormat("MMM d, yyyy  h:mm a", Locale.getDefault())
    val dateStr = dateFormat.format(Date(note.timestamp))

    Card(
        backgroundColor = MaterialTheme.colors.surface,
        shape = RoundedCornerShape(16.dp),
        elevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Header: task name + date + delete
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    if (note.taskName.isNotBlank()) {
                        Text(
                            text = note.taskName,
                            style = MaterialTheme.typography.subtitle1,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colors.onSurface
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                    }
                    Text(
                        text = dateStr,
                        style = MaterialTheme.typography.caption,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.45f)
                    )
                }

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Delete note",
                        tint = MaterialTheme.colors.onSurface.copy(alpha = 0.35f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            note.improvements.forEach { item ->
                Row(
                    modifier = Modifier.padding(start = 8.dp, top = 3.dp, bottom = 3.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        text = "\u2022",
                        color = MaterialTheme.colors.primary,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(end = 8.dp, top = 1.dp)
                    )
                    Text(
                        text = item.text,
                        style = MaterialTheme.typography.body2,
                        color = MaterialTheme.colors.onSurface.copy(alpha = 0.85f)
                    )
                }
            }
        }
    }
}

