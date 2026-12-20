package com.pomodoro.ui

import java.util.Calendar

/** The five families of cue a system can start from. */
enum class TriggerCategory(val label: String) {
    CLOCK("Clock based"),
    CHAIN("Chain based"),
    SYSTEM("System based"),
    CONTEXT("Context based"),
    CONDITION("Condition based")
}

/** A specific trigger within a [TriggerCategory]; [example] is shown as the input hint. */
enum class TriggerType(val category: TriggerCategory, val label: String, val example: String) {
    EXACT_TIME(TriggerCategory.CLOCK, "Exact time", "Every weekday at 8:30 AM"),
    CALENDAR_DAY(TriggerCategory.CLOCK, "Day of week / month", "Every Friday at 4:00 PM, or the 1st of every month"),
    INTERVAL(TriggerCategory.CLOCK, "Timer / interval", "Every 90 minutes"),
    HABIT_STACK(TriggerCategory.CHAIN, "Habit stacking", "Immediately after I close my laptop for lunch"),
    COMPLETION_CUE(TriggerCategory.CHAIN, "Completion cue", "As soon as a client call ends"),
    INCOMING_ACTIVITY(TriggerCategory.SYSTEM, "Incoming activity", "A prospect replies to an email"),
    THRESHOLD(TriggerCategory.SYSTEM, "Threshold crossed", "Inbox hits 20 unread messages"),
    ENTERING_SPACE(TriggerCategory.CONTEXT, "Entering a space", "Sitting down at my desk"),
    VISUAL_CUE(TriggerCategory.CONTEXT, "Visual cue", "Seeing my running shoes by the door"),
    ENERGY_SHIFT(TriggerCategory.CONDITION, "Energy / focus shift", "Feeling distracted or foggy in the afternoon"),
    BOTTLENECK(TriggerCategory.CONDITION, "Bottleneck alert", "Stuck on one bug for more than 15 minutes")
}

/** One weekly Feedback note: what to tweak in the Input or Process. */
data class SystemReview(
    val dateMillis: Long = 0L,
    val note: String = ""
)

/** A personal system built with the IPOF framework (Input, Process, Output, Feedback). */
data class PomoSystem(
    val id: Long = System.nanoTime(),
    val name: String = "",
    // Output
    val output: String = "",
    val weeklyTarget: Int = 0,
    // Input
    val triggerType: TriggerType = TriggerType.EXACT_TIME,
    val cue: String = "",
    val timeBlock: String = "",
    val materials: String = "",
    // Process
    val steps: List<String> = emptyList(),
    // Feedback
    val outputLog: List<Long> = emptyList(),
    val reviews: List<SystemReview> = emptyList(),
    val createdAt: Long = System.currentTimeMillis()
)

const val MIN_SYSTEM_STEPS = 1
/** Step fields shown initially in the editor; only MIN_SYSTEM_STEPS must be filled to save. */
const val DEFAULT_SYSTEM_STEP_FIELDS = 3
const val MAX_SYSTEM_STEPS = 5

/** Midnight at the start of the locale's week containing [now], shifted by [weekOffset] weeks. */
fun startOfWeek(now: Long, weekOffset: Int = 0): Long = Calendar.getInstance().apply {
    timeInMillis = now
    set(Calendar.HOUR_OF_DAY, 0)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
    add(Calendar.DAY_OF_YEAR, -((get(Calendar.DAY_OF_WEEK) - firstDayOfWeek + 7) % 7))
    add(Calendar.WEEK_OF_YEAR, weekOffset)
}.timeInMillis

/** Outputs logged in the week [weekOffset] weeks from the one containing [now]. */
fun PomoSystem.outputsInWeek(now: Long, weekOffset: Int = 0): Int {
    val start = startOfWeek(now, weekOffset)
    val end = startOfWeek(now, weekOffset + 1)
    return outputLog.count { it >= start && it < end }
}

/** True once a week has passed since the last review (or since the system was built). */
fun PomoSystem.isReviewDue(now: Long): Boolean {
    val since = reviews.lastOrNull()?.dateMillis ?: createdAt
    return now - since >= 7L * 24 * 60 * 60 * 1000
}

/** Ready-made systems the user can add with one tap and edit afterwards. */
val systemTemplates: List<PomoSystem> = listOf(
    PomoSystem(
        name = "Hydration",
        output = "Drink 3 L of water a day",
        weeklyTarget = 7,
        triggerType = TriggerType.HABIT_STACK,
        cue = "A full 1 L bottle on my desk; refill it after every finish",
        timeBlock = "Bottle 1 by noon, bottle 2 by 4 PM, bottle 3 by 8 PM",
        materials = "1 L water bottle",
        steps = listOf("Drink a glass right after waking up", "Finish bottle 1 by noon", "Finish bottle 2 by 4 PM", "Finish bottle 3 by 8 PM")
    ),
    PomoSystem(
        name = "Short exercise",
        output = "Exercise for 20 minutes, 5 days a week",
        weeklyTarget = 5,
        triggerType = TriggerType.EXACT_TIME,
        cue = "Every weekday at 7:00 AM",
        timeBlock = "7:00 – 7:20 AM",
        materials = "Workout clothes laid out the night before",
        steps = listOf("Put on workout clothes", "5-minute warm-up", "15 minutes of strength or cardio", "Log the session")
    ),
    PomoSystem(
        name = "Deep work block",
        output = "90 minutes of distraction-free work on the top priority, daily",
        weeklyTarget = 5,
        triggerType = TriggerType.EXACT_TIME,
        cue = "Every weekday at 9:00 AM",
        timeBlock = "9:00 – 10:30 AM",
        materials = "Top priority picked the night before; phone in another room",
        steps = listOf("Close email and chat", "Start a focus timer", "Work only on the top priority", "Write down where you stopped")
    ),
    PomoSystem(
        name = "Morning planning",
        output = "Pick the top 3 tasks for the day, every day",
        weeklyTarget = 7,
        triggerType = TriggerType.HABIT_STACK,
        cue = "Right after my first coffee",
        timeBlock = "10 minutes",
        materials = "Notebook or the Todo tab",
        steps = listOf("Review today's calendar", "Choose the top 3 tasks", "Put each on a time block")
    ),
    PomoSystem(
        name = "Daily reading",
        output = "Read 20 pages a day",
        weeklyTarget = 7,
        triggerType = TriggerType.ENTERING_SPACE,
        cue = "Sitting down in bed at night",
        timeBlock = "9:30 – 10:00 PM",
        materials = "Book on the pillow, phone on the charger across the room",
        steps = listOf("Phone on the charger", "Read 20 pages", "Write down one takeaway")
    ),
    PomoSystem(
        name = "Sleep wind-down",
        output = "In bed with screens off by 10:30 PM",
        weeklyTarget = 7,
        triggerType = TriggerType.EXACT_TIME,
        cue = "Every night at 9:45 PM",
        timeBlock = "9:45 – 10:30 PM",
        materials = "Alarm set for the wind-down start",
        steps = listOf("Screens off", "Prepare tomorrow's clothes and bag", "Dim the lights", "Lights out")
    ),
    PomoSystem(
        name = "Weekly review",
        output = "One weekly review completed every Friday",
        weeklyTarget = 1,
        triggerType = TriggerType.CALENDAR_DAY,
        cue = "Every Friday at 4:00 PM",
        timeBlock = "4:00 – 4:45 PM",
        materials = "Last week's task list and journal",
        steps = listOf("Check each system's output against its target", "Note what worked and what stalled", "Tweak one step in one system", "Plan next week's top priorities")
    ),
    PomoSystem(
        name = "Cold outreach",
        output = "20 personalized emails sent daily",
        weeklyTarget = 100,
        triggerType = TriggerType.EXACT_TIME,
        cue = "Every weekday at 8:30 AM",
        timeBlock = "8:30 – 9:15 AM",
        materials = "Pre-verified list of 20 prospects",
        steps = listOf("Pick a prospect", "Customize the first line", "Paste the template and schedule the send", "Log it in the tracker")
    )
)
