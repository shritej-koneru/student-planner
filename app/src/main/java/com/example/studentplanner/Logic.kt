package com.example.studentplanner

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

// ---- Grading ----

data class GradeScale(val key: String, val name: String, val worst: Double, val best: Double, val letters: Boolean = false) {
    private val letterValues: List<Pair<String, Double>> =
        "FEDCBA".flatMapIndexed { i, c -> listOf("$c-" to i - 0.3, "$c" to i.toDouble(), "$c+" to i + 0.3) }
            .filter { it.first != "F-" }

    /** Text typed by the user to a fraction, or null if this scale does not allow it. */
    fun parse(text: String): Double? {
        if (letters) {
            val value = letterValues.firstOrNull { it.first.equals(text.trim(), ignoreCase = true) }?.second
            return value?.let { it / best }
        }
        val value = text.trim().replace(',', '.').toDoubleOrNull() ?: return null
        if (!value.isFinite() || value < minOf(worst, best) || value > maxOf(worst, best)) return null
        return (value - worst) / (best - worst)
    }

    fun format(fraction: Double?): String {
        if (fraction == null) return "-"
        val value = worst + fraction * (best - worst)
        if (letters) return letterValues.minBy { abs(it.second - value) }.first
        return ((value * 100).roundToInt() / 100.0).toString().removeSuffix(".0")
    }
}

val gradeScales = listOf(10, 12, 15, 20, 30).map { GradeScale("$it", "Numeric from 0 to $it", 0.0, it.toDouble()) } +
    listOf(
        GradeScale("100", "Percentage from 0 to 100", 0.0, 100.0),
        GradeScale("1-6", "Numeric from 1 to 6", 1.0, 6.0),
        GradeScale("6-1", "Numeric from 6 to 1", 6.0, 1.0),
        GradeScale("5", "Numeric from 0 to 5", 0.0, 5.0),
        GradeScale("7", "Numeric from 0 to 7", 0.0, 7.0),
        GradeScale("A-F", "Alphabetical from A to F", 0.0, 5.0, letters = true),
    )

fun gradeScale(key: String) = gradeScales.firstOrNull { it.key == key } ?: gradeScales.first { it.key == "100" }

// ---- Timetable ----

fun firstDayOfWeek(settings: Settings): DayOfWeek =
    if (settings.weekStart == 0) WeekFields.of(Locale.getDefault()).firstDayOfWeek else DayOfWeek.of(settings.weekStart)

fun weekOf(date: LocalDate, settings: Settings): List<LocalDate> {
    val start = date.with(TemporalAdjusters.previousOrSame(firstDayOfWeek(settings)))
    return List(7) { start.plusDays(it.toLong()) }
}

fun Settings.isSchoolDay(date: LocalDate) = when (date.dayOfWeek) {
    DayOfWeek.SATURDAY -> showSaturday
    DayOfWeek.SUNDAY -> showSunday
    else -> true
}

fun Planner.holidayOn(date: LocalDate) = holidays.firstOrNull { date >= it.start && date <= it.end }

/** 1-based rotation day for a date, or null when there is no school that day. */
fun Planner.rotationDay(date: LocalDate, settings: Settings): Int? {
    val config = timetable ?: return null
    if (config.mode != RepeatMode.Rotation || !settings.isSchoolDay(date) || holidayOn(date) != null) return null
    // ponytail: walks day by day from the anchor; fine for school years, cache if it ever shows in profiles.
    var count = 0L
    var day = minOf(config.anchor, date)
    val end = maxOf(config.anchor, date)
    while (day < end) {
        if (settings.isSchoolDay(day) && holidayOn(day)?.pushSchedule != true) count++
        day = day.plusDays(1)
    }
    if (date < config.anchor) count = -count
    return Math.floorMod(count, config.cycle.toLong()).toInt() + 1
}

/** Which week of an N-week cycle a date falls in (1-based). */
fun Planner.cycleWeek(date: LocalDate): Int {
    val config = timetable ?: return 1
    val monday = TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)
    val weeks = ChronoUnit.WEEKS.between(config.anchor.with(monday), date.with(monday))
    return Math.floorMod(weeks, config.cycle.toLong()).toInt() + 1
}

fun Planner.lessonsOn(date: LocalDate, settings: Settings): List<Lesson> {
    if (holidayOn(date) != null || !settings.isSchoolDay(date)) return emptyList()
    val found = when (timetable?.mode) {
        RepeatMode.Rotation -> rotationDay(date, settings).let { day -> lessons.filter { it.day == day } }
        RepeatMode.Cycle -> cycleWeek(date).let { week ->
            lessons.filter { it.day == date.dayOfWeek.value && (it.week == 0 || it.week == week) }
        }
        else -> lessons.filter { it.day == date.dayOfWeek.value }
    }
    return found.sortedBy { it.start }
}

fun Planner.clashes(lesson: Lesson) = lessons.any {
    it.id != lesson.id && it.day == lesson.day && (it.week == 0 || lesson.week == 0 || it.week == lesson.week) &&
        lesson.start < it.end && it.start < lesson.end
}

fun Planner.nextClass(subjectId: Long, from: LocalDateTime, settings: Settings): Pair<LocalDate, Lesson>? =
    (0L..60L).asSequence().map(from.toLocalDate()::plusDays).mapNotNull { date ->
        lessonsOn(date, settings)
            .firstOrNull { it.subjectId == subjectId && date.atStartOfDay().plusMinutes(it.start.toLong()) > from }
            ?.let { date to it }
    }.firstOrNull()

fun rotationName(day: Int, settings: Settings) =
    if (settings.letteredDays) "Day ${'A' + (day - 1)}" else "Day $day"

// ---- Reminders ----

data class Alert(val at: LocalDateTime, val title: String, val text: String, val isClass: Boolean)

private fun LocalDate.atMinute(minute: Int) = atStartOfDay().plusMinutes(minute.toLong())

/** Every notification due after [from] and no later than [to]. */
fun Store.alerts(from: LocalDateTime, to: LocalDateTime): List<Alert> {
    val result = mutableListOf<Alert>()
    val days = generateSequence(from.toLocalDate()) { it.plusDays(1) }.takeWhile { it <= to.toLocalDate().plusDays(1) }.toList()
    for (planner in planners) {
        if (settings.classAlerts) for (date in days) for (lesson in planner.lessonsOn(date, settings)) {
            val subject = planner.subject(lesson.subjectId)?.name ?: "Class"
            val text = listOf(formatTime(lesson.start), lesson.room).filter { it.isNotBlank() }.joinToString(" · ")
            result += Alert(date.atMinute(lesson.start - settings.classMinutesBefore), "Upcoming class: $subject", text, true)
        }
        if (settings.taskSummary) for (date in days) {
            if (date.dayOfWeek.value !in settings.summaryDays) continue
            val due = planner.tasks.filter {
                it.date == date.plusDays(1) && !it.done && !it.archived && it.remind == RemindMode.DayBefore
            }
            if (due.isEmpty() && !settings.notifyIfEmpty) continue
            val title = when (due.size) {
                0 -> "Nothing due tomorrow"
                1 -> "1 event tomorrow"
                else -> "${due.size} events tomorrow"
            }
            result += Alert(date.atMinute(settings.summaryTime), title, due.joinToString(", ") { it.title }, false)
        }
        for (task in planner.tasks) {
            val date = task.remindDate ?: continue
            if (task.remind == RemindMode.Custom && !task.done && !task.archived) {
                result += Alert(date.atMinute(task.remindTime), task.title, "${task.type.name} reminder", false)
            }
        }
    }
    return result.filter { it.at > from && it.at <= to }.distinct().sortedBy { it.at }
}

fun formatTime(minutes: Int): String =
    LocalTime.of(minutes.coerceIn(0, 24 * 60 - 1) / 60, minutes.coerceIn(0, 24 * 60 - 1) % 60).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
