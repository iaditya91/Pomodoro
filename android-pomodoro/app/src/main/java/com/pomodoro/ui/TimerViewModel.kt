package com.pomodoro.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.pomodoro.BackupChecklistItem
import com.pomodoro.BackupPayload
import com.pomodoro.BackupSettings
import com.pomodoro.DriveBackupHelper
import com.pomodoro.MiniTaskGenerator
import com.pomodoro.NotificationHelper
import com.pomodoro.TaskReminderScheduler
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.pomodoro.TimerForegroundService
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar

enum class TimerMode { FOCUS, REVIEW, BREAK }

/**
 * The order the timer steps through after FOCUS: review then break (default), or
 * break then review when [breakFirst] is set. Disabled steps are left out.
 */
fun timerModeOrder(
    breakFirst: Boolean,
    reviewEnabled: Boolean = true,
    breakEnabled: Boolean = true
): List<TimerMode> {
    val review = TimerMode.REVIEW.takeIf { reviewEnabled }
    val brk = TimerMode.BREAK.takeIf { breakEnabled }
    return if (breakFirst) listOfNotNull(TimerMode.FOCUS, brk, review)
    else listOfNotNull(TimerMode.FOCUS, review, brk)
}

/** The mode that follows [mode]; wraps back to FOCUS after the last step. */
fun nextTimerMode(
    mode: TimerMode,
    breakFirst: Boolean,
    reviewEnabled: Boolean = true,
    breakEnabled: Boolean = true
): TimerMode {
    val order = timerModeOrder(breakFirst, reviewEnabled, breakEnabled)
    val idx = order.indexOf(mode)
    return if (idx < 0) TimerMode.FOCUS else order.getOrElse(idx + 1) { TimerMode.FOCUS }
}

data class Subtask(
    val id: Long = System.nanoTime(),
    val text: String = "",
    val description: String = "",
    val minutes: Int = 0,
    val isDone: Boolean = false
)

data class ReviewItem(
    val id: Long = System.nanoTime(),
    val text: String = ""
)

data class ReviewAnswers(
    val wentWell: List<ReviewItem> = emptyList(),
    val didntGoWell: List<ReviewItem> = emptyList(),
    val improvements: List<ReviewItem> = emptyList()
)

enum class ReviewQuestion { WENT_WELL, DIDNT_GO_WELL, IMPROVEMENTS }

data class SavedReviewNote(
    val id: Long = System.nanoTime(),
    val taskName: String = "",
    val improvements: List<ReviewItem> = emptyList(),
    val timestamp: Long = System.currentTimeMillis()
)

/**
 * A single completed focus session recorded in the Journal.
 * The task name is written when the focus timer ends; [improvements]
 * are attached afterwards (as subpoints) if the review timer produced any.
 *
 * [startTime] is when the focus session began and [timestamp] is when it ended.
 * [note] holds any free-text the user adds manually. Entries can also be created
 * fully by hand from the Journal screen.
 *
 * [sourceTaskId] is set on entries created by ticking off a todo task, so that
 * un-ticking the task the same day can take the entry back out again.
 */
data class JournalEntry(
    val id: Long = System.nanoTime(),
    val taskName: String = "",
    val improvements: List<ReviewItem> = emptyList(),
    val note: String = "",
    val startTime: Long = 0L,
    val timestamp: Long = System.currentTimeMillis(),
    val sourceTaskId: Long? = null
)

/**
 * A "1% better every day" goal. [day] is the local calendar day it belongs to,
 * as "yyyy-MM-dd", so goals stay on their day regardless of time zone changes.
 */
data class DailyGoal(
    val id: Long = System.nanoTime(),
    val text: String = "",
    val day: String = "",
    val isDone: Boolean = false
)

/** A mistake noted down so it isn't repeated. */
data class Mistake(
    val id: Long = System.nanoTime(),
    val text: String = "",
    val timestamp: Long = System.currentTimeMillis(),
    val description: String = ""
)

/** Local calendar day key ("yyyy-MM-dd") for the given instant. */
fun goalDayKey(millis: Long = System.currentTimeMillis()): String {
    val c = Calendar.getInstance().apply { timeInMillis = millis }
    return "%04d-%02d-%02d".format(
        c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH)
    )
}

enum class TodoSection { TODAY, PLANNED, ARCHIVED }

/**
 * Urgency of a todo task. Declaration order is the sort order: P1 first.
 * P4 doubles as "no priority" and is what every task starts with.
 */
enum class TaskPriority(val label: String, val title: String, val hint: String) {
    P1("P1", "Critical", "Must be done now; blocks other work"),
    P2("P2", "High", "Needs to be done today or very soon"),
    P3("P3", "Medium", "Keeps things moving, no hard deadline"),
    P4("P4", "Low", "Nice to have, when there's spare time")
}

data class TodoSubtask(
    val id: Long = System.nanoTime(),
    val text: String = "",
    val isDone: Boolean = false
)

data class TodoTask(
    val id: Long = System.nanoTime(),
    val text: String = "",
    val section: TodoSection = TodoSection.PLANNED,
    val isDone: Boolean = false,
    val description: String = "",
    val subtasks: List<TodoSubtask> = emptyList(),
    val scheduledDate: Long? = null,
    val scheduledTime: Long? = null,
    val isRepeatable: Boolean = false,
    val priority: TaskPriority = TaskPriority.P4,
    /** Focus length for this task in minutes; null means use the default from Settings. */
    val focusMinutes: Int? = null,
    /**
     * Optional end of the task's time slot. Only its time of day matters, and it is
     * only meaningful alongside [scheduledTime], which is the start.
     */
    val endTime: Long? = null,
    /**
     * When the task was ticked off, or null while it is open. A non-repeatable task
     * done on an earlier day is archived by the day rollover, so it drops off the lists.
     */
    val completedAt: Long? = null,
    /**
     * Days of the week a repeating task comes back on, as [Calendar.DAY_OF_WEEK]
     * values. Null or empty means every day (tasks saved before this existed).
     */
    val repeatDays: List<Int>? = null,
    /** Starts of days a repeating task was removed from, just for that day. */
    val skippedDays: List<Long>? = null,
    /** Starts of later days a repeating task was already ticked off for. */
    val doneDays: List<Long>? = null,
    /**
     * One-off "remind me later" moment, separate from the task's schedule. Once it
     * has passed it is simply ignored.
     */
    val remindAt: Long? = null,
    /** Ring [remindAt] as an alarm rather than posting an ordinary notification. */
    val remindWithAlarm: Boolean = false
) {
    /** True when this repeating task comes back on [dayMillis]'s day and wasn't removed from it. */
    fun occursOn(dayMillis: Long): Boolean =
        repeatsOn(dayMillis) && skippedDays?.contains(dayStartOf(dayMillis)) != true

    /** Whether the occurrence on [dayMillis]'s day is ticked off. */
    fun isDoneOnDay(dayMillis: Long): Boolean {
        val day = dayStartOf(dayMillis)
        return if (scheduledDate?.let { dayStartOf(it) } == day) isDone
        else doneDays?.contains(day) == true
    }

    /** True when this repeating task has an occurrence on the day containing [dayMillis]. */
    fun repeatsOn(dayMillis: Long): Boolean {
        if (!isRepeatable) return false
        val days = repeatDays
        if (days.isNullOrEmpty()) return true
        val dow = Calendar.getInstance().apply { timeInMillis = dayMillis }.get(Calendar.DAY_OF_WEEK)
        return dow in days
    }

    /** Start of the first day on or after [fromDayStart] this task occurs on. */
    fun nextOccurrenceDay(fromDayStart: Long): Long {
        val c = Calendar.getInstance().apply { timeInMillis = dayStartOf(fromDayStart) }
        // Skipped days can push it out past a week, so look a while ahead.
        repeat(400) {
            if (occursOn(c.timeInMillis)) return c.timeInMillis
            c.add(Calendar.DAY_OF_YEAR, 1)
        }
        return dayStartOf(fromDayStart)
    }

    /**
     * This repeating task moved onto its occurrence on [day] (a day start): in Today
     * if that is [todayStart], else waiting in Planned, ticked if it was done ahead.
     * Per-day marks for days already behind it are dropped.
     */
    fun moveToOccurrence(day: Long, todayStart: Long): TodoTask {
        val done = doneDays?.contains(day) == true
        return copy(
            section = if (day == todayStart) TodoSection.TODAY else TodoSection.PLANNED,
            isDone = done,
            completedAt = if (done) System.currentTimeMillis() else null,
            scheduledDate = day,
            scheduledTime = scheduledTime?.let { timeOnDay(it, day) },
            skippedDays = skippedDays?.filter { it > day }?.takeIf { it.isNotEmpty() },
            doneDays = doneDays?.filter { it > day }?.takeIf { it.isNotEmpty() }
        )
    }

    /** Minutes the slot runs past midnight-of-day for start/end, or null when unset. */
    val startMinuteOfDay: Int? get() = scheduledTime?.let { minuteOfDay(it) }
    val endMinuteOfDay: Int?
        get() {
            val start = startMinuteOfDay ?: return null
            return endTime?.let { minuteOfDay(it) }?.takeIf { it > start }
        }
}

/** The repeat frequency presets offered in the task dialog. */
object RepeatDays {
    val EVERY_DAY: List<Int>? = null
    val WEEKDAYS = listOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY)
    val WEEKENDS = listOf(Calendar.SATURDAY, Calendar.SUNDAY)

    /** Short label like "Daily", "Weekdays", "Weekends" or "Mon, Wed, Fri". */
    fun label(days: List<Int>?): String {
        val set = days?.toSet()
        return when {
            set.isNullOrEmpty() || set.size == 7 -> "Daily"
            set == WEEKDAYS.toSet() -> "Weekdays"
            set == WEEKENDS.toSet() -> "Weekends"
            else -> ORDER.filter { it in set }.joinToString(", ") { SHORT_NAMES.getValue(it) }
        }
    }

    /** Monday-first display order. */
    val ORDER = listOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY, Calendar.SUNDAY)
    val SHORT_NAMES = mapOf(
        Calendar.MONDAY to "Mon", Calendar.TUESDAY to "Tue", Calendar.WEDNESDAY to "Wed",
        Calendar.THURSDAY to "Thu", Calendar.FRIDAY to "Fri", Calendar.SATURDAY to "Sat", Calendar.SUNDAY to "Sun"
    )
}

/** Local midnight of the day containing [millis]. */
fun dayStartOf(millis: Long): Long = Calendar.getInstance().apply {
    timeInMillis = millis
    set(Calendar.HOUR_OF_DAY, 0)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}.timeInMillis

/** [timeMillis]'s time of day moved onto the day starting at [dayStart]. */
fun timeOnDay(timeMillis: Long, dayStart: Long): Long {
    val tc = Calendar.getInstance().apply { timeInMillis = timeMillis }
    return Calendar.getInstance().apply {
        timeInMillis = dayStart
        set(Calendar.HOUR_OF_DAY, tc.get(Calendar.HOUR_OF_DAY))
        set(Calendar.MINUTE, tc.get(Calendar.MINUTE))
    }.timeInMillis
}

/** Minutes since local midnight for the given instant. */
fun minuteOfDay(millis: Long): Int {
    val c = Calendar.getInstance().apply { timeInMillis = millis }
    return c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
}

data class RoutineSubtask(
    val id: Long = System.nanoTime(),
    val text: String = "",
    val description: String = "",
    val minutes: Int = 0
)

data class Routine(
    val id: Long = System.nanoTime(),
    val name: String = "",
    val subtasks: List<RoutineSubtask> = emptyList(),
    val focusMinutes: Int = 25,
    val reviewMinutes: Int = 5,
    val breakMinutes: Int = 15,
    val focusCycles: Int = 4,
    val reviewEnabled: Boolean = true,
    val breakEnabled: Boolean = true,
    val useDefaultSettings: Boolean = true
)

enum class CheckItemMode { CHECK, TYPE }

data class FocusCheckItem(
    val text: String,
    val mode: CheckItemMode = CheckItemMode.CHECK,
    val isChecked: Boolean = false,
    val typedText: String = ""
) {
    val isCompleted: Boolean
        get() = when (mode) {
            CheckItemMode.CHECK -> isChecked
            CheckItemMode.TYPE -> typedText.trim().equals(text.trim(), ignoreCase = true)
        }
}

data class TimerUiState(
    val mode: TimerMode = TimerMode.FOCUS,
    val remainingMillis: Long = 0L,
    val isRunning: Boolean = false,
    val taskName: String = "",
    val subtasks: List<Subtask> = emptyList(),
    val reviewAnswers: ReviewAnswers = ReviewAnswers(),
    val isGenerating: Boolean = false,
    val generateError: String? = null,
    val focusChecklist: List<FocusCheckItem> = emptyList(),
    val checklistCompleted: Boolean = true
)

// Keys for the in-flight focus session mirrored to disk (see persistPendingFocus).
private const val KEY_PENDING_TASK = "pending_focus_task"
private const val KEY_PENDING_START = "pending_focus_start"
private const val KEY_PENDING_DEADLINE = "pending_focus_deadline"

// The calendar day (year * 1000 + day-of-year) the todo list was last rolled over on.
private const val KEY_TODO_DAY = "todo_last_day"

private const val KEY_DAILY_GOALS = "daily_goals"
private const val KEY_MISTAKES = "mistakes"
private const val KEY_SYSTEMS = "systems"

class TimerViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableLiveData(TimerUiState())
    val uiState: LiveData<TimerUiState> = _uiState

    private val _todoTasks = MutableLiveData<List<TodoTask>>(emptyList())
    val todoTasks: LiveData<List<TodoTask>> = _todoTasks

    private val _savedNotes = MutableLiveData<List<SavedReviewNote>>(emptyList())
    val savedNotes: LiveData<List<SavedReviewNote>> = _savedNotes

    private val _journalEntries = MutableLiveData<List<JournalEntry>>(emptyList())
    val journalEntries: LiveData<List<JournalEntry>> = _journalEntries

    private val _dailyGoals = MutableLiveData<List<DailyGoal>>(emptyList())
    val dailyGoals: LiveData<List<DailyGoal>> = _dailyGoals

    private val _mistakes = MutableLiveData<List<Mistake>>(emptyList())
    val mistakes: LiveData<List<Mistake>> = _mistakes

    // Id of the journal entry created for the focus session currently in progress,
    // so its improvements can be attached once the review is saved.
    private var currentJournalEntryId: Long? = null

    // Whether the current focus session has already been written to the Journal.
    // Guards against double-logging: the session is logged the moment the focus
    // timer reaches 0 (even in the background), and the later manual-advance calls
    // become no-ops. Reset to false whenever a new focus session begins.
    private var focusLogged = false

    // Wall-clock time the current focus session started, recorded in the journal entry.
    private var currentFocusStartMillis: Long = System.currentTimeMillis()

    private val _routines = MutableLiveData<List<Routine>>(emptyList())
    val routines: LiveData<List<Routine>> = _routines

    private val _systems = MutableLiveData<List<PomoSystem>>(emptyList())
    val systems: LiveData<List<PomoSystem>> = _systems

    private val _navigateHomeEvent = MutableLiveData<Long>()
    val navigateHomeEvent: LiveData<Long> = _navigateHomeEvent

    // Raised when a task reminder notification is tapped, to open the Todo tab.
    private val _navigateTodoEvent = MutableLiveData<Long>()
    val navigateTodoEvent: LiveData<Long> = _navigateTodoEvent

    fun openTodoFromReminder() {
        // Repeating tasks may have been reset by an alarm that fired while we were away.
        promoteScheduledTasks()
        _navigateTodoEvent.value = System.currentTimeMillis()
    }

    // Active routine tracking
    private var activeRoutine: Routine? = null
    private var currentCycle = 0

    private var tickJob: Job? = null
    private var deadlineMillis: Long = 0L  // absolute time when timer ends

    // defaults (minutes)
    private var focusMinutes = 25
    private var reviewMinutes = 5
    private var breakMinutes = 15

    private val prefs = application.getSharedPreferences("pomodoro_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()

    init {
        NotificationHelper.createChannel(application)
        _uiState.value = TimerUiState(remainingMillis = minutesToMillis(focusMinutes))
        loadPersistedData()
        promoteScheduledTasks()
        _savedNotes.observeForever { persistNotes(it) }
        _journalEntries.observeForever { persistJournal(it) }
        _dailyGoals.observeForever { prefs.edit().putString(KEY_DAILY_GOALS, gson.toJson(it)).apply() }
        _mistakes.observeForever { prefs.edit().putString(KEY_MISTAKES, gson.toJson(it)).apply() }
        _todoTasks.observeForever {
            persistTodos(it)
            // Keep the reminder alarms in step with every add / edit / delete / tick-off.
            TaskReminderScheduler.syncAll(application, it)
        }
        _routines.observeForever { persistRoutines(it) }
        _systems.observeForever { prefs.edit().putString(KEY_SYSTEMS, gson.toJson(it)).apply() }
        // After the observers are attached, so a recovered entry gets persisted too.
        flushPendingFocusSession()
        watchForMidnight()
    }

    /** Rolls the todo list over at 12:00 AM while the app is open. */
    private fun watchForMidnight() {
        viewModelScope.launch {
            while (true) {
                val nextMidnight = Calendar.getInstance().apply {
                    add(Calendar.DAY_OF_YEAR, 1)
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
                delay((nextMidnight - System.currentTimeMillis()).coerceAtLeast(1_000L))
                promoteScheduledTasks()
            }
        }
    }

    /** Called when the app comes back to the foreground, in case the day changed meanwhile. */
    fun refreshTodosForToday() = promoteScheduledTasks()

    private fun loadPersistedData() {
        prefs.getString("saved_notes", null)?.let { json ->
            try {
                val type = object : TypeToken<List<SavedReviewNote>>() {}.type
                _savedNotes.value = gson.fromJson(json, type)
            } catch (_: Exception) {}
        }
        prefs.getString("journal_entries", null)?.let { json ->
            try {
                val type = object : TypeToken<List<JournalEntry>>() {}.type
                _journalEntries.value = gson.fromJson(json, type)
            } catch (_: Exception) {}
        }
        prefs.getString("todo_tasks", null)?.let { json ->
            try {
                val type = object : TypeToken<List<TodoTask>>() {}.type
                _todoTasks.value = gson.fromJson(json, type)
            } catch (_: Exception) {}
        }
        prefs.getString(KEY_DAILY_GOALS, null)?.let { json ->
            try {
                val type = object : TypeToken<List<DailyGoal>>() {}.type
                _dailyGoals.value = gson.fromJson(json, type)
            } catch (_: Exception) {}
        }
        prefs.getString(KEY_MISTAKES, null)?.let { json ->
            try {
                val type = object : TypeToken<List<Mistake>>() {}.type
                _mistakes.value = gson.fromJson(json, type)
            } catch (_: Exception) {}
        }
        prefs.getString("routines", null)?.let { json ->
            try {
                val type = object : TypeToken<List<Routine>>() {}.type
                _routines.value = gson.fromJson(json, type)
            } catch (_: Exception) {}
        }
        prefs.getString(KEY_SYSTEMS, null)?.let { json ->
            try {
                val type = object : TypeToken<List<PomoSystem>>() {}.type
                _systems.value = gson.fromJson(json, type)
            } catch (_: Exception) {}
        }
    }

    // --- Systems (IPOF) ---

    fun saveSystem(system: PomoSystem) {
        val existing = _systems.value ?: emptyList()
        _systems.value =
            if (existing.any { it.id == system.id }) existing.map { if (it.id == system.id) system else it }
            else existing + system
    }

    fun deleteSystem(id: Long) {
        _systems.value = (_systems.value ?: emptyList()).filter { it.id != id }
    }

    fun logSystemOutput(id: Long) = editSystem(id) {
        it.copy(outputLog = it.outputLog + System.currentTimeMillis())
    }

    /** Removes the latest output, but only if it was logged this week. */
    fun undoSystemOutput(id: Long) = editSystem(id) {
        if (it.outputsInWeek(System.currentTimeMillis()) > 0) it.copy(outputLog = it.outputLog.dropLast(1))
        else it
    }

    fun addSystemReview(id: Long, note: String) = editSystem(id) {
        it.copy(reviews = it.reviews + SystemReview(System.currentTimeMillis(), note))
    }

    private fun editSystem(id: Long, change: (PomoSystem) -> PomoSystem) {
        _systems.value = (_systems.value ?: emptyList()).map { if (it.id == id) change(it) else it }
    }

    private fun persistNotes(notes: List<SavedReviewNote>) {
        prefs.edit().putString("saved_notes", gson.toJson(notes)).apply()
    }

    private fun persistJournal(entries: List<JournalEntry>) {
        prefs.edit().putString("journal_entries", gson.toJson(entries)).apply()
    }

    private fun persistTodos(todos: List<TodoTask>) {
        prefs.edit().putString("todo_tasks", gson.toJson(todos)).apply()
    }

    private fun persistRoutines(routines: List<Routine>) {
        prefs.edit().putString("routines", gson.toJson(routines)).apply()
    }

    // --- Pending focus session ---
    //
    // The focus session in progress is mirrored to disk so it can still be journaled
    // if it finishes while we are not around to see it: the app may be backgrounded,
    // the Activity (and with it the ViewModel and its tick job) may be destroyed, or
    // the process may be reclaimed once the foreground service stops itself at zero.
    // [deadline] is 0 while the session is paused/not yet started, so a paused session
    // is never mistaken for a finished one.

    private fun persistPendingFocus(taskName: String, startMillis: Long, deadline: Long) {
        prefs.edit()
            .putString(KEY_PENDING_TASK, taskName)
            .putLong(KEY_PENDING_START, startMillis)
            .putLong(KEY_PENDING_DEADLINE, deadline)
            .apply()
    }

    private fun clearPendingFocus() {
        prefs.edit()
            .remove(KEY_PENDING_TASK)
            .remove(KEY_PENDING_START)
            .remove(KEY_PENDING_DEADLINE)
            .apply()
    }

    /**
     * Journals a focus session that ran past its deadline while we weren't watching,
     * and restores the "focus complete" state so the completion notification still
     * advances the timer correctly. No-op unless a running focus session is on disk
     * whose deadline has passed.
     */
    private fun flushPendingFocusSession() {
        val deadline = prefs.getLong(KEY_PENDING_DEADLINE, 0L)
        if (deadline <= 0L || System.currentTimeMillis() < deadline) return
        val name = prefs.getString(KEY_PENDING_TASK, "").orEmpty().trim()
        val start = prefs.getLong(KEY_PENDING_START, 0L)
        clearPendingFocus()
        if (focusLogged) return
        focusLogged = true

        deadlineMillis = deadline
        currentFocusStartMillis = start
        val cur = _uiState.value ?: TimerUiState()
        _uiState.value = cur.copy(
            mode = TimerMode.FOCUS,
            remainingMillis = 0L,
            isRunning = false,
            taskName = name
        )

        if (name.isBlank()) {
            currentJournalEntryId = null
            return
        }
        val entry = JournalEntry(taskName = name, startTime = start, timestamp = deadline)
        currentJournalEntryId = entry.id
        _journalEntries.value = listOf(entry) + (_journalEntries.value ?: emptyList())
    }

    fun reloadDurations(ctx: Context) {
        val prefs = ctx.getSharedPreferences("pomodoro_prefs", Context.MODE_PRIVATE)
        focusMinutes = prefs.getInt("focus_minutes", 25)
        reviewMinutes = prefs.getInt("review_minutes", 5)
        breakMinutes = prefs.getInt("break_minutes", 15)
        val cur = _uiState.value ?: TimerUiState()
        if (!cur.isRunning) {
            _uiState.postValue(cur.copy(remainingMillis = minutesToMillis(durationForMode(cur.mode))))
        }
    }

    fun loadFocusChecklist(ctx: Context) {
        val items = SettingsPrefs.loadFocusChecklistItems(ctx)
        val mode = SettingsPrefs.loadChecklistMode(ctx)
        val cur = _uiState.value ?: TimerUiState()
        val checklist = items.map { FocusCheckItem(text = it, mode = mode) }
        _uiState.postValue(cur.copy(
            focusChecklist = checklist,
            checklistCompleted = checklist.isEmpty()
        ))
    }

    fun toggleChecklistItem(index: Int) {
        val cur = _uiState.value ?: return
        val updated = cur.focusChecklist.toMutableList()
        if (index in updated.indices) {
            updated[index] = updated[index].copy(isChecked = !updated[index].isChecked)
        }
        val allCompleted = updated.isEmpty() || updated.all { it.isCompleted }
        _uiState.postValue(cur.copy(focusChecklist = updated, checklistCompleted = allCompleted))
    }

    fun updateChecklistTypedText(index: Int, text: String) {
        val cur = _uiState.value ?: return
        val updated = cur.focusChecklist.toMutableList()
        if (index in updated.indices) {
            updated[index] = updated[index].copy(typedText = text)
        }
        val allCompleted = updated.isEmpty() || updated.all { it.isCompleted }
        _uiState.postValue(cur.copy(focusChecklist = updated, checklistCompleted = allCompleted))
    }

    fun toggleRunning() {
        val cur = _uiState.value ?: return
        if (cur.isRunning) {
            stopTicker()
        } else {
            deadlineMillis = System.currentTimeMillis() + cur.remainingMillis
            startTicker()
        }
        if (cur.mode == TimerMode.FOCUS && !focusLogged) {
            // Pausing stores a 0 deadline so a paused session is never recovered as finished.
            persistPendingFocus(
                cur.taskName,
                currentFocusStartMillis,
                if (cur.isRunning) 0L else deadlineMillis
            )
        }
        _uiState.postValue(cur.copy(isRunning = !cur.isRunning))
    }

    private fun startTicker(mode: TimerMode? = null) {
        tickJob?.cancel()
        val app = getApplication<Application>()
        val serviceMode = mode ?: _uiState.value?.mode ?: return
        TimerForegroundService.start(app, deadlineMillis, serviceMode)
        tickJob = viewModelScope.launch {
            while (true) {
                delay(1000L)
                val remaining = (deadlineMillis - System.currentTimeMillis()).coerceAtLeast(0L)
                val latest = _uiState.value ?: continue
                if (remaining <= 0L) {
                    // Record the focus session as soon as the timer ends, so it is
                    // journaled even if the user never manually advances.
                    if (latest.mode == TimerMode.FOCUS) logFocusToJournal()
                    _uiState.postValue(latest.copy(remainingMillis = 0L, isRunning = false))
                    tickJob?.cancel()
                    // Service handles its own completion notification. Move straight
                    // on to the next timer (focus -> review -> break -> focus).
                    advanceToNext(getApplication())
                    break
                } else {
                    _uiState.postValue(latest.copy(remainingMillis = remaining))
                }
            }
        }
    }

    private fun stopTicker() {
        tickJob?.cancel()
        tickJob = null
        TimerForegroundService.stop(getApplication())
    }

    private fun cancelTickJob() {
        tickJob?.cancel()
        tickJob = null
    }

    fun syncFromDeadline() {
        // A focus timer that finished while the app was away is journaled from disk —
        // the service stops itself at zero, so it is no longer running by the time we
        // get here and the in-memory tick job may never have seen the timer end.
        flushPendingFocusSession()

        if (!TimerForegroundService.isServiceRunning) {
            // Nothing ticking: make sure a timer that ran out while we were away shows
            // as finished rather than frozen mid-countdown.
            val cur = _uiState.value ?: return
            if (cur.isRunning && deadlineMillis > 0L && System.currentTimeMillis() >= deadlineMillis) {
                cancelTickJob()
                if (cur.mode == TimerMode.FOCUS) logFocusToJournal()
                _uiState.postValue(cur.copy(remainingMillis = 0L, isRunning = false))
                advanceToNext(getApplication())
            }
            return
        }

        val remaining = (TimerForegroundService.deadlineMillis - System.currentTimeMillis()).coerceAtLeast(0L)
        val cur = _uiState.value ?: return
        if (remaining <= 0L) {
            if (cur.mode == TimerMode.FOCUS) logFocusToJournal()
            _uiState.postValue(cur.copy(remainingMillis = 0L, isRunning = false))
            advanceToNext(getApplication())
        } else {
            deadlineMillis = TimerForegroundService.deadlineMillis
            _uiState.postValue(cur.copy(remainingMillis = remaining, isRunning = true))
            startTicker()
        }
    }

    fun totalMillisForMode(mode: TimerMode): Long = minutesToMillis(durationForMode(mode))

    private fun minutesToMillis(min: Int) = min * 60_000L

    private fun durationForMode(mode: TimerMode) = when (mode) {
        TimerMode.FOCUS -> focusMinutes
        TimerMode.REVIEW -> reviewMinutes
        TimerMode.BREAK -> breakMinutes
    }

    fun updateTaskName(name: String) {
        val cur = _uiState.value ?: return
        // Keep the on-disk copy current: the name is usually typed after the focus
        // timer has already started, and it is what ends up in the Journal.
        if (cur.mode == TimerMode.FOCUS && !focusLogged) {
            prefs.edit().putString(KEY_PENDING_TASK, name).apply()
        }
        _uiState.postValue(cur.copy(taskName = name))
    }

    fun addSubtask(text: String) {
        if (text.isBlank()) return
        val cur = _uiState.value ?: return
        _uiState.postValue(cur.copy(subtasks = cur.subtasks + Subtask(text = text)))
    }

    fun toggleSubtask(id: Long) {
        val cur = _uiState.value ?: return
        val updated = cur.subtasks.map {
            if (it.id == id) it.copy(isDone = !it.isDone) else it
        }
        _uiState.postValue(cur.copy(subtasks = updated))
    }

    fun removeSubtask(id: Long) {
        val cur = _uiState.value ?: return
        _uiState.postValue(cur.copy(subtasks = cur.subtasks.filter { it.id != id }))
    }

    fun generateMiniTasks(taskText: String) {
        if (taskText.isBlank()) return
        val cur = _uiState.value ?: return
        _uiState.postValue(cur.copy(isGenerating = true))
        viewModelScope.launch {
            val result = MiniTaskGenerator.generate(taskText)
            val latest = _uiState.value ?: return@launch
            if (result.isSuccess) {
                val newSubtasks = result.getOrDefault(emptyList()).map { Subtask(text = it) }
                _uiState.postValue(latest.copy(
                    subtasks = latest.subtasks + newSubtasks,
                    isGenerating = false,
                    generateError = null
                ))
            } else {
                _uiState.postValue(latest.copy(
                    isGenerating = false,
                    generateError = result.exceptionOrNull()?.message ?: "Failed to generate tasks"
                ))
            }
        }
    }

    fun clearGenerateError() {
        val cur = _uiState.value ?: return
        _uiState.postValue(cur.copy(generateError = null))
    }

    fun addReviewItem(question: ReviewQuestion, text: String) {
        if (text.isBlank()) return
        val cur = _uiState.value ?: return
        val answers = cur.reviewAnswers
        val item = ReviewItem(text = text)
        val updated = when (question) {
            ReviewQuestion.WENT_WELL -> answers.copy(wentWell = answers.wentWell + item)
            ReviewQuestion.DIDNT_GO_WELL -> answers.copy(didntGoWell = answers.didntGoWell + item)
            ReviewQuestion.IMPROVEMENTS -> answers.copy(improvements = answers.improvements + item)
        }
        _uiState.postValue(cur.copy(reviewAnswers = updated))
    }

    fun removeReviewItem(question: ReviewQuestion, id: Long) {
        val cur = _uiState.value ?: return
        val answers = cur.reviewAnswers
        val updated = when (question) {
            ReviewQuestion.WENT_WELL -> answers.copy(wentWell = answers.wentWell.filter { it.id != id })
            ReviewQuestion.DIDNT_GO_WELL -> answers.copy(didntGoWell = answers.didntGoWell.filter { it.id != id })
            ReviewQuestion.IMPROVEMENTS -> answers.copy(improvements = answers.improvements.filter { it.id != id })
        }
        _uiState.postValue(cur.copy(reviewAnswers = updated))
    }

    private fun saveCurrentReview() {
        val cur = _uiState.value ?: return
        val answers = cur.reviewAnswers
        // Attach any review improvements onto the journal entry created when
        // the focus timer ended, so they appear as subpoints under the task.
        attachImprovementsToJournal(answers.improvements)
        if (answers.improvements.isEmpty()) return
        val note = SavedReviewNote(
            taskName = cur.taskName,
            improvements = answers.improvements
        )
        val existing = _savedNotes.value ?: emptyList()
        _savedNotes.postValue(listOf(note) + existing)
    }

    fun deleteNote(id: Long) {
        val existing = _savedNotes.value ?: return
        _savedNotes.postValue(existing.filter { it.id != id })
    }

    // --- Journal ---

    /**
     * Records the current focus task in the Journal under today's date.
     * Called when a focus session ends (transitions out of FOCUS mode).
     * Entries with a blank task name are skipped.
     */
    private fun logFocusToJournal() {
        val cur = _uiState.value ?: return
        if (cur.mode != TimerMode.FOCUS) return
        if (focusLogged) return
        focusLogged = true
        clearPendingFocus()
        val name = cur.taskName.trim()
        if (name.isBlank()) {
            currentJournalEntryId = null
            return
        }
        val entry = JournalEntry(
            taskName = name,
            startTime = currentFocusStartMillis,
            timestamp = System.currentTimeMillis()
        )
        currentJournalEntryId = entry.id
        val existing = _journalEntries.value ?: emptyList()
        _journalEntries.postValue(listOf(entry) + existing)
    }

    /** Creates a brand-new journal entry from user input (custom note). */
    fun addCustomJournalEntry(
        taskName: String,
        startTime: Long,
        endTime: Long,
        improvements: List<ReviewItem>,
        note: String
    ) {
        val entry = JournalEntry(
            taskName = taskName.trim(),
            improvements = improvements,
            note = note.trim(),
            startTime = startTime,
            timestamp = endTime
        )
        val existing = _journalEntries.value ?: emptyList()
        _journalEntries.postValue(listOf(entry) + existing)
    }

    /** Applies user edits to an existing journal entry. */
    fun updateJournalEntry(
        id: Long,
        taskName: String,
        startTime: Long,
        endTime: Long,
        improvements: List<ReviewItem>,
        note: String
    ) {
        val existing = _journalEntries.value ?: return
        _journalEntries.postValue(existing.map {
            if (it.id == id) it.copy(
                taskName = taskName.trim(),
                startTime = startTime,
                timestamp = endTime,
                improvements = improvements,
                note = note.trim()
            ) else it
        })
    }

    private fun attachImprovementsToJournal(improvements: List<ReviewItem>) {
        val entryId = currentJournalEntryId ?: return
        if (improvements.isEmpty()) return
        val existing = _journalEntries.value ?: return
        _journalEntries.postValue(existing.map {
            if (it.id == entryId) it.copy(improvements = it.improvements + improvements) else it
        })
    }

    fun deleteJournalEntry(id: Long) {
        val existing = _journalEntries.value ?: return
        if (currentJournalEntryId == id) currentJournalEntryId = null
        _journalEntries.postValue(existing.filter { it.id != id })
    }

    // --- 1% better daily goals ---

    fun addDailyGoal(day: String, text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        _dailyGoals.value = (_dailyGoals.value ?: emptyList()) + DailyGoal(text = t, day = day)
    }

    /** Copies goals to [toDay] as not done, skipping any whose text that day already has. */
    fun copyDailyGoals(goals: List<DailyGoal>, toDay: String) {
        val current = _dailyGoals.value ?: emptyList()
        val existing = current.filter { it.day == toDay }.map { it.text.lowercase() }.toMutableSet()
        val copies = goals.filter { existing.add(it.text.lowercase()) }
            .mapIndexed { i, g -> DailyGoal(id = System.nanoTime() + i, text = g.text, day = toDay) }
        if (copies.isNotEmpty()) _dailyGoals.value = current + copies
    }

    fun updateDailyGoal(id: Long, text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        _dailyGoals.value = (_dailyGoals.value ?: emptyList()).map {
            if (it.id == id) it.copy(text = t) else it
        }
    }

    /** Moves a goal to [toDay]; if that day already has the same text, the goal is just removed. */
    fun moveDailyGoal(id: Long, toDay: String) {
        val current = _dailyGoals.value ?: emptyList()
        val goal = current.firstOrNull { it.id == id } ?: return
        val duplicate = current.any { it.id != id && it.day == toDay && it.text.equals(goal.text, ignoreCase = true) }
        _dailyGoals.value = if (duplicate) current.filter { it.id != id }
        else current.map { if (it.id == id) it.copy(day = toDay, isDone = false) else it }
    }

    fun toggleDailyGoal(id: Long) {
        _dailyGoals.value = (_dailyGoals.value ?: emptyList()).map {
            if (it.id == id) it.copy(isDone = !it.isDone) else it
        }
    }

    fun deleteDailyGoal(id: Long) {
        _dailyGoals.value = (_dailyGoals.value ?: emptyList()).filter { it.id != id }
    }

    // --- Mistakes ---

    fun addMistake(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        _mistakes.value = listOf(Mistake(text = t)) + (_mistakes.value ?: emptyList())
    }

    fun updateMistake(id: Long, text: String, description: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        _mistakes.value = (_mistakes.value ?: emptyList()).map {
            if (it.id == id) it.copy(text = t, description = description.trim()) else it
        }
    }

    fun deleteMistake(id: Long) {
        _mistakes.value = (_mistakes.value ?: emptyList()).filter { it.id != id }
    }

    // --- Backup / Restore ---

    enum class BackupStatus { IDLE, LOADING, SUCCESS, ERROR }

    private val _backupStatus = MutableLiveData(BackupStatus.IDLE)
    val backupStatus: LiveData<BackupStatus> = _backupStatus

    private val _backupMessage = MutableLiveData("")
    val backupMessage: LiveData<String> = _backupMessage

    fun backupToDrive(ctx: Context) {
        val notes = _savedNotes.value ?: emptyList()
        val todos = _todoTasks.value ?: emptyList()
        val journal = _journalEntries.value ?: emptyList()
        // Gather settings
        val (f, r, b) = SettingsPrefs.loadPrefs(ctx)
        val checklistItems = SettingsPrefs.loadFocusChecklistStorage(ctx)
        val checklistMode = SettingsPrefs.loadChecklistMode(ctx)
        val theme = com.pomodoro.ui.theme.ThemePreference.currentTheme.value.name
        val settings = BackupSettings(
            focusMinutes = f,
            reviewMinutes = r,
            breakMinutes = b,
            breakBeforeReview = SettingsPrefs.loadBreakBeforeReview(ctx),
            theme = theme,
            checklistMode = checklistMode.name,
            timeboxOnTodo = SettingsPrefs.loadTimeboxOnTodo(ctx),
            focusChecklist = checklistItems.map { BackupChecklistItem(text = it.text, isActive = it.isActive) }
        )
        _backupStatus.postValue(BackupStatus.LOADING)
        viewModelScope.launch {
            val result = DriveBackupHelper.backup(
                ctx, notes, todos, journal, settings,
                dailyGoals = _dailyGoals.value ?: emptyList(),
                mistakes = _mistakes.value ?: emptyList(),
                systems = _systems.value ?: emptyList(),
                routines = _routines.value ?: emptyList()
            )
            if (result.isSuccess) {
                _backupStatus.postValue(BackupStatus.SUCCESS)
                _backupMessage.postValue("Backed up ${notes.size} note(s), ${todos.size} task(s), ${journal.size} journal entr(ies), ${_routines.value?.size ?: 0} routine(s), settings")
            } else {
                _backupStatus.postValue(BackupStatus.ERROR)
                _backupMessage.postValue(result.exceptionOrNull()?.message ?: "Backup failed")
            }
        }
    }

    fun restoreFromDrive(ctx: Context) {
        _backupStatus.postValue(BackupStatus.LOADING)
        viewModelScope.launch {
            val result = DriveBackupHelper.restore(ctx)
            if (result.isSuccess) {
                val payload = result.getOrNull() ?: return@launch
                _savedNotes.postValue(payload.notes)
                _todoTasks.postValue(payload.todoTasks)
                if (payload.journalEntries.isNotEmpty()) {
                    _journalEntries.postValue(payload.journalEntries)
                }
                // Older backups predate these fields; Gson leaves them null then.
                payload.dailyGoals?.let { _dailyGoals.postValue(it) }
                payload.mistakes?.let { _mistakes.postValue(it) }
                payload.systems?.let { _systems.postValue(it) }
                payload.routines?.let { _routines.postValue(it) }
                // Restore settings if present
                payload.settings?.let { s ->
                    SettingsPrefs.savePrefs(ctx, s.focusMinutes, s.reviewMinutes, s.breakMinutes)
                    SettingsPrefs.saveBreakBeforeReview(ctx, s.breakBeforeReview)
                    s.timeboxOnTodo?.let { SettingsPrefs.saveTimeboxOnTodo(ctx, it) }
                    reloadDurations(ctx)
                    SettingsPrefs.saveFocusChecklistStorage(ctx, s.focusChecklist.map { ChecklistStorageItem(it.text, it.isActive) })
                    try {
                        SettingsPrefs.saveChecklistMode(ctx, CheckItemMode.valueOf(s.checklistMode))
                    } catch (_: Exception) { }
                    try {
                        val themeMode = com.pomodoro.ui.theme.ThemeMode.valueOf(s.theme)
                        com.pomodoro.ui.theme.ThemePreference.save(ctx, themeMode)
                    } catch (_: Exception) { }
                }
                DriveBackupHelper.setLinked(ctx, true)
                _backupStatus.postValue(BackupStatus.SUCCESS)
                _backupMessage.postValue("Restored ${payload.notes.size} note(s), ${payload.todoTasks.size} task(s), ${payload.routines?.size ?: 0} routine(s), settings")
            } else {
                _backupStatus.postValue(BackupStatus.ERROR)
                _backupMessage.postValue(result.exceptionOrNull()?.message ?: "Restore failed")
            }
        }
    }

    fun reportBackupError(message: String) {
        _backupStatus.postValue(BackupStatus.ERROR)
        _backupMessage.postValue(message)
    }

    fun clearBackupStatus() {
        _backupStatus.postValue(BackupStatus.IDLE)
        _backupMessage.postValue("")
    }

    fun startReview(ctx: Context) {
        reloadDurations(ctx)
        enterReview()
    }

    fun startBreak(ctx: Context) {
        reloadDurations(ctx)
        enterBreak()
    }

    // enterReview/enterBreak use the durations currently in memory, so a routine's
    // custom durations are not overwritten by the defaults.
    private fun enterReview() {
        logFocusToJournal()
        cancelTickJob()
        val cur = _uiState.value ?: TimerUiState()
        val millis = minutesToMillis(reviewMinutes)
        deadlineMillis = System.currentTimeMillis() + millis
        _uiState.postValue(cur.copy(
            mode = TimerMode.REVIEW,
            remainingMillis = millis,
            isRunning = true,
            reviewAnswers = ReviewAnswers()
        ))
        startTicker(TimerMode.REVIEW)
    }

    private fun enterBreak() {
        // Break can directly follow focus (break-before-review order), so the focus
        // session must be journaled here too; it is a no-op outside FOCUS mode.
        logFocusToJournal()
        val cur = _uiState.value ?: TimerUiState()
        if (cur.mode == TimerMode.REVIEW) saveCurrentReview()
        cancelTickJob()
        val millis = minutesToMillis(breakMinutes)
        deadlineMillis = System.currentTimeMillis() + millis
        _uiState.postValue(cur.copy(
            mode = TimerMode.BREAK,
            remainingMillis = millis,
            isRunning = true
        ))
        startTicker(TimerMode.BREAK)
    }

    private fun buildChecklist(ctx: Context): List<FocusCheckItem> {
        val items = SettingsPrefs.loadFocusChecklistItems(ctx)
        val mode = SettingsPrefs.loadChecklistMode(ctx)
        return items.map { FocusCheckItem(text = it, mode = mode) }
    }

    fun startFocus(ctx: Context) {
        reloadDurations(ctx)
        val cur = _uiState.value ?: TimerUiState()
        if (cur.mode == TimerMode.REVIEW) saveCurrentReview()
        cancelTickJob()
        val millis = minutesToMillis(focusMinutes)
        val checklist = buildChecklist(ctx)
        val hasChecklist = checklist.isNotEmpty()
        currentFocusStartMillis = System.currentTimeMillis()
        focusLogged = false
        deadlineMillis = System.currentTimeMillis() + millis
        persistPendingFocus("", currentFocusStartMillis, if (hasChecklist) 0L else deadlineMillis)
        _uiState.postValue(TimerUiState(
            mode = TimerMode.FOCUS,
            remainingMillis = millis,
            isRunning = !hasChecklist,
            focusChecklist = checklist,
            checklistCompleted = !hasChecklist
        ))
        if (!hasChecklist) {
            startTicker(TimerMode.FOCUS)
        } else {
            TimerForegroundService.stop(getApplication())
        }
    }

    fun startFocusWithTask(ctx: Context, taskName: String, todoSubtasks: List<TodoSubtask> = emptyList(), customFocusMinutes: Int? = null) {
        reloadDurations(ctx)
        // A task's own focus time wins over the Settings default for this session only;
        // the next reloadDurations() puts the default back.
        if (customFocusMinutes != null && customFocusMinutes > 0) focusMinutes = customFocusMinutes
        val cur = _uiState.value ?: TimerUiState()
        if (cur.mode == TimerMode.REVIEW) saveCurrentReview()
        cancelTickJob()
        val millis = minutesToMillis(focusMinutes)
        val checklist = buildChecklist(ctx)
        val hasChecklist = checklist.isNotEmpty()
        val focusSubtasks = todoSubtasks.map { sub ->
            Subtask(id = sub.id, text = sub.text, isDone = sub.isDone)
        }
        currentFocusStartMillis = System.currentTimeMillis()
        focusLogged = false
        deadlineMillis = System.currentTimeMillis() + millis
        persistPendingFocus(taskName, currentFocusStartMillis, if (hasChecklist) 0L else deadlineMillis)
        _uiState.postValue(TimerUiState(
            mode = TimerMode.FOCUS,
            remainingMillis = millis,
            isRunning = !hasChecklist,
            taskName = taskName,
            subtasks = focusSubtasks,
            focusChecklist = checklist,
            checklistCompleted = !hasChecklist
        ))
        if (!hasChecklist) {
            startTicker(TimerMode.FOCUS)
        } else {
            TimerForegroundService.stop(getApplication())
        }
    }

    // --- Todo Tasks ---

    fun addTodoTask(text: String) {
        if (text.isBlank()) return
        val existing = _todoTasks.value ?: emptyList()
        _todoTasks.postValue(existing + TodoTask(text = text.trim()))
    }

    fun addTodoTaskAtSlot(text: String, slotMillis: Long) {
        if (text.isBlank()) return
        val existing = _todoTasks.value ?: emptyList()
        val cal = Calendar.getInstance().apply { timeInMillis = slotMillis }
        val today = Calendar.getInstance()
        val isToday = cal.get(Calendar.YEAR) == today.get(Calendar.YEAR) &&
            cal.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)
        val dateOnly = Calendar.getInstance().apply {
            timeInMillis = slotMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        _todoTasks.postValue(existing + TodoTask(
            text = text.trim(),
            section = if (isToday) TodoSection.TODAY else TodoSection.PLANNED,
            scheduledDate = dateOnly,
            scheduledTime = slotMillis
        ))
    }

    fun unscheduleTodoTime(id: Long) {
        val existing = _todoTasks.value ?: return
        _todoTasks.postValue(existing.map {
            if (it.id == id) it.copy(scheduledTime = null, endTime = null) else it
        })
    }

    fun assignTodoToSlot(id: Long, slotMillis: Long) {
        val existing = _todoTasks.value ?: return
        val cal = Calendar.getInstance().apply { timeInMillis = slotMillis }
        val today = Calendar.getInstance()
        val isToday = cal.get(Calendar.YEAR) == today.get(Calendar.YEAR) &&
            cal.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)
        val dateOnly = Calendar.getInstance().apply {
            timeInMillis = slotMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        _todoTasks.postValue(existing.map {
            if (it.id == id) it.copy(
                section = if (isToday) TodoSection.TODAY else TodoSection.PLANNED,
                scheduledDate = dateOnly,
                scheduledTime = slotMillis
            ) else it
        })
    }

    fun removeTodoTask(id: Long) {
        val existing = _todoTasks.value ?: return
        _todoTasks.postValue(existing.filter { it.id != id })
    }

    fun moveTodoToToday(id: Long) {
        val existing = _todoTasks.value ?: return
        _todoTasks.postValue(existing.map {
            if (it.id == id) it.copy(section = TodoSection.TODAY) else it
        })
    }

    fun moveTodoToPlanned(id: Long) {
        val existing = _todoTasks.value ?: return
        _todoTasks.postValue(existing.map {
            if (it.id == id) {
                it.copy(section = TodoSection.PLANNED, scheduledDate = null, scheduledTime = null, endTime = null)
            } else it
        })
    }

    fun archiveTodo(id: Long) {
        val existing = _todoTasks.value ?: return
        _todoTasks.postValue(existing.map {
            if (it.id == id) it.copy(section = TodoSection.ARCHIVED) else it
        })
    }

    fun toggleTodoDone(id: Long) {
        val existing = _todoTasks.value ?: return
        val task = existing.find { it.id == id } ?: return
        val nowDone = !task.isDone
        _todoTasks.postValue(existing.map {
            if (it.id == id) {
                it.copy(isDone = nowDone, completedAt = if (nowDone) System.currentTimeMillis() else null)
            } else it
        })
        syncTaskCompletionToJournal(task, nowDone)
    }

    /**
     * Ticks a repeating task off (or back on) for just the day starting at [dayStart].
     * The task's current occurrence is its own done flag; later days are remembered.
     */
    fun toggleRepeatDoneOn(id: Long, dayStart: Long) {
        val existing = _todoTasks.value ?: return
        val task = existing.find { it.id == id } ?: return
        if (task.scheduledDate?.let { dayStartOf(it) } == dayStart) {
            toggleTodoDone(id)
            return
        }
        val current = task.doneDays.orEmpty()
        val updated = if (dayStart in current) current - dayStart else current + dayStart
        _todoTasks.postValue(existing.map {
            if (it.id == id) it.copy(doneDays = updated.takeIf { d -> d.isNotEmpty() }) else it
        })
    }

    /** Timebox checkbox: repeating tasks tick off just that day, others the whole task. */
    fun toggleTodoDoneOnDay(id: Long, dayStart: Long) {
        val task = _todoTasks.value?.find { it.id == id } ?: return
        if (task.isRepeatable) toggleRepeatDoneOn(id, dayStart) else toggleTodoDone(id)
    }

    /** Timebox cross: repeating tasks leave just that day, others lose their time slot. */
    fun removeTodoFromDay(id: Long, dayStart: Long) {
        val task = _todoTasks.value?.find { it.id == id } ?: return
        if (task.isRepeatable) skipRepeatOn(id, dayStart) else unscheduleTodoTime(id)
    }

    /**
     * Removes a repeating task from the day starting at [dayStart] only. When that
     * is the occurrence it is sitting on, it moves straight on to its next one.
     */
    fun skipRepeatOn(id: Long, dayStart: Long) {
        val existing = _todoTasks.value ?: return
        val todayStart = dayStartOf(System.currentTimeMillis())
        _todoTasks.postValue(existing.map { task ->
            if (task.id != id || !task.isRepeatable) return@map task
            val skipped = task.copy(
                skippedDays = (task.skippedDays.orEmpty() + dayStart).distinct(),
                doneDays = task.doneDays?.minus(dayStart)?.takeIf { it.isNotEmpty() }
            )
            if (task.scheduledDate?.let { dayStartOf(it) } == dayStart) {
                val next = skipped.nextOccurrenceDay(maxOf(dayStart, todayStart))
                skipped.moveToOccurrence(next, todayStart)
            } else skipped
        })
    }

    /**
     * Ticking a task off writes it into today's Journal; un-ticking it removes
     * today's entry again. Entries from earlier days are left alone, and nothing
     * here runs when a task is deleted, so the Journal keeps what was done.
     */
    private fun syncTaskCompletionToJournal(task: TodoTask, done: Boolean) {
        val journal = _journalEntries.value ?: emptyList()
        val now = Calendar.getInstance()
        fun isTodayEntryForTask(entry: JournalEntry): Boolean {
            if (entry.sourceTaskId != task.id) return false
            val c = Calendar.getInstance().apply { timeInMillis = entry.timestamp }
            return c.get(Calendar.YEAR) == now.get(Calendar.YEAR) &&
                c.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR)
        }
        if (done) {
            if (journal.any { isTodayEntryForTask(it) }) return
            val entry = JournalEntry(
                taskName = task.text,
                note = task.description,
                timestamp = now.timeInMillis,
                sourceTaskId = task.id
            )
            _journalEntries.value = listOf(entry) + journal
        } else {
            val remaining = journal.filterNot { isTodayEntryForTask(it) }
            if (remaining.size != journal.size) _journalEntries.value = remaining
        }
    }

    private fun promoteScheduledTasks() {
        val tasks = _todoTasks.value ?: return
        val todayCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val todayMillis = todayCal.timeInMillis
        val todayYear = todayCal.get(Calendar.YEAR)
        val todayDay = todayCal.get(Calendar.DAY_OF_YEAR)

        // A time on a Today task only means "at this time today", so it is wiped
        // once midnight passes. The first run just records the day: with nothing
        // to compare against there is no telling which times are stale.
        val dayKey = todayYear * 1000 + todayDay
        val lastDayKey = prefs.getInt(KEY_TODO_DAY, 0)
        val dayChanged = lastDayKey != 0 && lastDayKey != dayKey
        if (lastDayKey != dayKey) prefs.edit().putInt(KEY_TODO_DAY, dayKey).apply()

        fun isToday(millis: Long): Boolean {
            val c = Calendar.getInstance().apply { timeInMillis = millis }
            return c.get(Calendar.YEAR) == todayYear && c.get(Calendar.DAY_OF_YEAR) == todayDay
        }

        val updated = tasks.map { task ->
            if (task.section == TodoSection.ARCHIVED) {
                task
            } else if (
                !task.isRepeatable && task.isDone &&
                (task.completedAt?.let { !isToday(it) } ?: dayChanged)
            ) {
                // Ticked off on an earlier day: move it out of Today/Planned. Tasks done
                // before completedAt existed have no date, so they go at the next rollover.
                task.copy(section = TodoSection.ARCHIVED)
            } else if (
                dayChanged && !task.isRepeatable && task.section == TodoSection.TODAY &&
                (task.scheduledTime != null || task.scheduledDate != null) &&
                task.scheduledDate?.let { isToday(it) } != true
            ) {
                // Left over from a previous day: keep the task, drop its time slot.
                task.copy(scheduledDate = null, scheduledTime = null, endTime = null)
            } else if (task.isRepeatable) {
                val date = task.scheduledDate?.let { dayStartOf(it) }
                when {
                    // Already on today's occurrence; just make sure it sits in Today.
                    date == todayMillis ->
                        if (task.section != TodoSection.TODAY) task.copy(section = TodoSection.TODAY) else task
                    // Waiting for a later occurrence (e.g. a weekday task over the weekend).
                    date != null && date > todayMillis && task.occursOn(date) -> task
                    else -> {
                        // Roll on to the next day it repeats on: today if it repeats
                        // today, otherwise it waits in Planned until that day.
                        val next = task.nextOccurrenceDay(todayMillis)
                        task.moveToOccurrence(next, todayMillis)
                    }
                }
            } else if (task.section == TodoSection.PLANNED && task.scheduledDate != null) {
                val taskCal = Calendar.getInstance().apply { timeInMillis = task.scheduledDate }
                if (taskCal.get(Calendar.YEAR) == todayYear && taskCal.get(Calendar.DAY_OF_YEAR) == todayDay) {
                    task.copy(section = TodoSection.TODAY)
                } else task
            } else task
        }
        if (updated != tasks) _todoTasks.value = updated
    }

    fun setTodoPriority(id: Long, priority: TaskPriority) {
        val existing = _todoTasks.value ?: return
        _todoTasks.postValue(existing.map {
            if (it.id == id) it.copy(priority = priority) else it
        })
    }

    fun updateTodoTask(id: Long, name: String, description: String, subtasks: List<TodoSubtask>, scheduledDate: Long?, scheduledTime: Long?, isRepeatable: Boolean, priority: TaskPriority, addPlanning: Boolean = false, focusMinutes: Int? = null, endTime: Long? = null, isDone: Boolean? = null, repeatDays: List<Int>? = null, remindAt: Long? = null, remindWithAlarm: Boolean = false) {
        val existing = _todoTasks.value ?: return
        var doneChange: Pair<TodoTask, Boolean>? = null
        val today = Calendar.getInstance()
        val todayYear = today.get(Calendar.YEAR)
        val todayDay = today.get(Calendar.DAY_OF_YEAR)
        val todayDateOnly = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        _todoTasks.postValue(existing.flatMap {
            if (it.id == id) {
                val days = repeatDays?.distinct()?.takeIf { d -> isRepeatable && d.isNotEmpty() && d.size < 7 }
                // Anchor a repeating task to its first occurrence from today (or from the
                // chosen start date), so it isn't reset on its own creation day and lands
                // on a day it actually repeats on.
                val finalDate = if (isRepeatable) {
                    val probe = it.copy(isRepeatable = true, repeatDays = days)
                    val from = scheduledDate?.let { d -> maxOf(dayStartOf(d), todayDateOnly) } ?: todayDateOnly
                    probe.nextOccurrenceDay(from)
                } else scheduledDate
                val finalTime = if (isRepeatable && finalDate != null) scheduledTime?.let { t -> timeOnDay(t, finalDate) } else scheduledTime

                val isDateToday = finalDate != null && Calendar.getInstance().apply {
                    timeInMillis = finalDate
                }.let { cal -> cal.get(Calendar.YEAR) == todayYear && cal.get(Calendar.DAY_OF_YEAR) == todayDay }

                val newSection = when {
                    isDateToday && it.section == TodoSection.PLANNED -> TodoSection.TODAY
                    // A repeating task whose next occurrence is a later day waits in Planned.
                    isRepeatable && !isDateToday && it.section == TodoSection.TODAY -> TodoSection.PLANNED
                    else -> it.section
                }

                val updated = it.copy(
                    text = name.trim().ifBlank { it.text },
                    description = description,
                    subtasks = subtasks.filter { s -> s.text.isNotBlank() },
                    scheduledDate = finalDate,
                    scheduledTime = finalTime,
                    section = newSection,
                    isRepeatable = isRepeatable,
                    repeatDays = days,
                    remindAt = remindAt,
                    remindWithAlarm = remindWithAlarm,
                    priority = priority,
                    focusMinutes = focusMinutes?.takeIf { m -> m > 0 },
                    // An end time needs a start, and has to come after it.
                    endTime = endTime?.takeIf { e ->
                        finalTime != null && minuteOfDay(e) > minuteOfDay(finalTime)
                    }
                ).let { u ->
                    if (isDone == null || isDone == it.isDone) u
                    else u.copy(isDone = isDone, completedAt = if (isDone) System.currentTimeMillis() else null)
                        .also { d -> doneChange = d to isDone }
                }
                if (addPlanning) {
                    // Duplicate of the task, listed just before it since planning comes first.
                    val base = System.nanoTime()
                    val planning = updated.copy(
                        id = base,
                        text = "Plan for ${updated.text}",
                        isDone = false,
                        remindAt = null,
                        subtasks = updated.subtasks.mapIndexed { i, sub ->
                            sub.copy(id = base + 1 + i, isDone = false)
                        }
                    )
                    listOf(planning, updated)
                } else listOf(updated)
            } else listOf(it)
        })
        doneChange?.let { (t, done) -> syncTaskCompletionToJournal(t, done) }
    }

    fun toggleTodoSubtask(taskId: Long, subtaskId: Long) {
        val existing = _todoTasks.value ?: return
        _todoTasks.postValue(existing.map { task ->
            if (task.id == taskId) {
                task.copy(subtasks = task.subtasks.map { sub ->
                    if (sub.id == subtaskId) sub.copy(isDone = !sub.isDone) else sub
                })
            } else task
        })
    }

    // --- Routines ---

    fun addRoutine(routine: Routine) {
        val existing = _routines.value ?: emptyList()
        _routines.postValue(existing + routine)
    }

    fun updateRoutine(routine: Routine) {
        val existing = _routines.value ?: return
        _routines.postValue(existing.map { if (it.id == routine.id) routine else it })
    }

    fun deleteRoutine(id: Long) {
        val existing = _routines.value ?: return
        _routines.postValue(existing.filter { it.id != id })
    }

    fun startRoutine(ctx: Context, routine: Routine) {
        val cur = _uiState.value ?: TimerUiState()
        if (cur.mode == TimerMode.REVIEW) saveCurrentReview()
        cancelTickJob()

        activeRoutine = routine
        currentCycle = 1

        if (routine.useDefaultSettings) {
            reloadDurations(ctx)
        } else {
            focusMinutes = routine.focusMinutes
            reviewMinutes = routine.reviewMinutes
            breakMinutes = routine.breakMinutes
        }

        val millis = minutesToMillis(focusMinutes)
        val checklist = buildChecklist(ctx)
        val hasChecklist = checklist.isNotEmpty()
        val subtasks = routine.subtasks.map { Subtask(text = it.text, description = it.description, minutes = it.minutes) }
        currentFocusStartMillis = System.currentTimeMillis()
        focusLogged = false
        deadlineMillis = System.currentTimeMillis() + millis
        persistPendingFocus(routine.name, currentFocusStartMillis, if (hasChecklist) 0L else deadlineMillis)
        _uiState.postValue(TimerUiState(
            mode = TimerMode.FOCUS,
            remainingMillis = millis,
            isRunning = !hasChecklist,
            taskName = routine.name,
            subtasks = subtasks,
            focusChecklist = checklist,
            checklistCompleted = !hasChecklist
        ))
        if (!hasChecklist) {
            startTicker(TimerMode.FOCUS)
        } else {
            TimerForegroundService.stop(getApplication())
        }
    }

    private fun startNextCycleOrFinish(ctx: Context) {
        val routine = activeRoutine ?: return
        cancelTickJob()
        if (currentCycle < routine.focusCycles) {
            currentCycle++
            if (!routine.useDefaultSettings) focusMinutes = routine.focusMinutes
            val millis = minutesToMillis(focusMinutes)
            val checklist = buildChecklist(ctx)
            val hasChecklist = checklist.isNotEmpty()
            currentFocusStartMillis = System.currentTimeMillis()
            focusLogged = false
            deadlineMillis = System.currentTimeMillis() + millis
            persistPendingFocus(routine.name, currentFocusStartMillis, if (hasChecklist) 0L else deadlineMillis)
            _uiState.postValue(TimerUiState(
                mode = TimerMode.FOCUS,
                remainingMillis = millis,
                isRunning = !hasChecklist,
                taskName = routine.name,
                subtasks = routine.subtasks.map { Subtask(text = it.text) },
                focusChecklist = checklist,
                checklistCompleted = !hasChecklist
            ))
            if (!hasChecklist) {
                startTicker(TimerMode.FOCUS)
            } else {
                TimerForegroundService.stop(getApplication())
            }
        } else {
            activeRoutine = null
            currentCycle = 0
            clearPendingFocus()
            reloadDurations(ctx)
            _uiState.postValue(TimerUiState(
                mode = TimerMode.FOCUS,
                remainingMillis = minutesToMillis(focusMinutes)
            ))
            TimerForegroundService.stop(getApplication())
        }
    }

    /** The mode [advanceToNext] will move to, honouring the order setting and any active routine. */
    fun nextMode(ctx: Context): TimerMode {
        val mode = _uiState.value?.mode ?: TimerMode.FOCUS
        val routine = activeRoutine
        return nextTimerMode(
            mode = mode,
            breakFirst = SettingsPrefs.loadBreakBeforeReview(ctx),
            reviewEnabled = routine?.reviewEnabled ?: true,
            breakEnabled = routine?.breakEnabled ?: true
        )
    }

    fun advanceToNext(ctx: Context) {
        val cur = _uiState.value ?: return
        val routine = activeRoutine
        val next = nextMode(ctx)
        if (routine == null) {
            when (next) {
                TimerMode.REVIEW -> startReview(ctx)
                TimerMode.BREAK -> startBreak(ctx)
                TimerMode.FOCUS -> startFocus(ctx)
            }
            return
        }
        when (next) {
            TimerMode.REVIEW -> {
                if (!routine.useDefaultSettings) reviewMinutes = routine.reviewMinutes
                enterReview()
            }
            TimerMode.BREAK -> {
                if (!routine.useDefaultSettings) breakMinutes = routine.breakMinutes
                enterBreak()
            }
            TimerMode.FOCUS -> {
                logFocusToJournal()
                if (cur.mode == TimerMode.REVIEW) saveCurrentReview()
                startNextCycleOrFinish(ctx)
            }
        }
    }

    fun advanceFromNotification(ctx: Context, completedMode: TimerMode?) {
        val cur = _uiState.value
        // A timer that is actively running means the user (or auto-advance) has
        // already moved on: the notification is stale, so just open the app.
        // A fresh process starts idle in FOCUS and knows nothing about the timer
        // that finished, so trust the notification and continue from its mode.
        if (cur != null && cur.isRunning && cur.remainingMillis > 0L) {
            _navigateHomeEvent.postValue(System.currentTimeMillis())
            return
        }
        if (cur != null && completedMode != null && cur.mode != completedMode) {
            _uiState.value = cur.copy(mode = completedMode, remainingMillis = 0L, isRunning = false)
        }
        advanceToNext(ctx)
        _navigateHomeEvent.postValue(System.currentTimeMillis())
    }

    fun isRoutineActive(): Boolean = activeRoutine != null

    fun getRoutineCycleInfo(): Pair<Int, Int>? {
        val routine = activeRoutine ?: return null
        return currentCycle to routine.focusCycles
    }
}
