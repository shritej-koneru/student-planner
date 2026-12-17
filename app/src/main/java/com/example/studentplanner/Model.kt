@file:UseSerializers(DateSerializer::class)

package com.example.studentplanner

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import java.time.LocalDate

object DateSerializer : KSerializer<LocalDate> {
    override val descriptor = PrimitiveSerialDescriptor("Date", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: LocalDate) = encoder.encodeString(value.toString())
    override fun deserialize(decoder: Decoder): LocalDate = LocalDate.parse(decoder.decodeString())
}

interface Item {
    val id: Long // 0 = not saved yet
}

fun <T : Item> List<T>.nextId(): Long = (maxOfOrNull { it.id } ?: 0) + 1

fun <T : Item> List<T>.save(item: T, withId: T.(Long) -> T): List<T> =
    if (item.id == 0L) this + item.withId(nextId()) else map { if (it.id == item.id) item else it }

fun <T : Item> List<T>.remove(id: Long) = filter { it.id != id }

enum class TaskType { Homework, Exam, Reminder }
enum class RepeatMode { Weekly, Cycle, Rotation }
enum class RemindMode { DayBefore, Custom, None }
enum class AttendanceType(val label: String) { Absent("Absent"), Late("Late"), LeftEarly("Left early") }

val gradeCategories = listOf("Written", "Oral", "Practical")
val examCategories = listOf("Written", "Oral", "Practical", "Quiz", "Midterm", "Final")

@Serializable
data class Subject(
    override val id: Long = 0,
    val name: String = "",
    val color: Long = 0xFF2196F3,
    val room: String = "",
    val teacherId: Long = 0,
    val termIds: List<Long> = emptyList(),
    val note: String = "",
    val objective: Double? = null, // fraction of the grading scale
) : Item

/** day: 1 = Monday, or the rotation day number. week: 0 = every week, else the week of the cycle. */
@Serializable
data class Lesson(
    override val id: Long = 0,
    val subjectId: Long = 0,
    val day: Int = 1,
    val start: Int = 9 * 60,
    val end: Int = 10 * 60,
    val room: String = "",
    val teacherId: Long = 0,
    val note: String = "",
    val week: Int = 0,
) : Item

@Serializable
data class Attachment(val name: String, val uri: String)

@Serializable
data class Subtask(val title: String, val done: Boolean = false)

@Serializable
data class Task(
    override val id: Long = 0,
    val title: String = "",
    val type: TaskType = TaskType.Homework,
    val date: LocalDate,
    val subjectId: Long = 0,
    val done: Boolean = false,
    val archived: Boolean = false,
    val time: Int? = null,
    val duration: Int = 60,
    val remind: RemindMode = RemindMode.DayBefore,
    val remindDate: LocalDate? = null,
    val remindTime: Int = 16 * 60,
    val category: String = "",
    val color: Long? = null,
    val note: String = "",
    val attachments: List<Attachment> = emptyList(),
    val subtasks: List<Subtask> = emptyList(),
) : Item

/** score is a fraction of the grading scale (0 = worst, 1 = best), so changing scale converts grades. */
@Serializable
data class Grade(
    override val id: Long = 0,
    val subjectId: Long = 0,
    val score: Double = 0.0,
    val date: LocalDate,
    val termId: Long = 0,
    val category: String = "Written",
    val weight: Double = 100.0,
    val note: String = "",
) : Item

@Serializable
data class Teacher(
    override val id: Long = 0,
    val name: String = "",
    val phone: String = "",
    val email: String = "",
    val officeHours: String = "",
    val note: String = "",
) : Item

@Serializable
data class Attendance(
    override val id: Long = 0,
    val type: AttendanceType = AttendanceType.Absent,
    val date: LocalDate,
    val subjectId: Long = 0,
    val note: String = "",
) : Item

@Serializable
data class Recording(
    override val id: Long = 0,
    val name: String = "",
    val file: String = "",
    val date: LocalDate,
    val subjectId: Long = 0,
) : Item

@Serializable
data class Term(
    override val id: Long = 0,
    val name: String = "",
    val start: LocalDate? = null,
    val end: LocalDate? = null,
) : Item

@Serializable
data class Holiday(
    override val id: Long = 0,
    val name: String = "",
    val start: LocalDate,
    val end: LocalDate,
    val pushSchedule: Boolean = true,
) : Item

@Serializable
data class TimetableConfig(
    val mode: RepeatMode = RepeatMode.Weekly,
    val cycle: Int = 2, // weeks in a cycle, or number of rotation days
    val periods: Boolean = false,
    val anchor: LocalDate,
)

/** A timetable that is not the one currently shown. Switching swaps it with the live one. */
@Serializable
data class SavedTimetable(val id: Long, val name: String, val config: TimetableConfig, val lessons: List<Lesson>)

@Serializable
data class Planner(
    override val id: Long = 1,
    val name: String = "Planner",
    val timetable: TimetableConfig? = null,
    val timetableId: Long = 1,
    val timetableName: String = "Timetable",
    val saved: List<SavedTimetable> = emptyList(),
    val subjects: List<Subject> = emptyList(),
    val lessons: List<Lesson> = emptyList(),
    val tasks: List<Task> = emptyList(),
    val grades: List<Grade> = emptyList(),
    val teachers: List<Teacher> = emptyList(),
    val attendance: List<Attendance> = emptyList(),
    val recordings: List<Recording> = emptyList(),
    val terms: List<Term> = listOf(Term(1, "1st Term"), Term(2, "2nd Term")),
    val holidays: List<Holiday> = emptyList(),
) : Item {
    fun subject(id: Long) = subjects.firstOrNull { it.id == id }
    fun teacher(id: Long) = teachers.firstOrNull { it.id == id }
    fun term(id: Long) = terms.firstOrNull { it.id == id }

    /** Every timetable with its name, the live one first. */
    val timetables: List<Pair<Long, String>>
        get() = listOfNotNull(timetable?.let { timetableId to timetableName }) + saved.map { it.id to it.name }

    private fun stash() = timetable?.let { saved + SavedTimetable(timetableId, timetableName, it, lessons) } ?: saved
    private val nextTimetableId get() = (saved.map { it.id } + timetableId).max() + 1

    fun switchTimetable(id: Long): Planner {
        val target = saved.firstOrNull { it.id == id } ?: return this
        return copy(
            timetable = target.config, timetableId = target.id, timetableName = target.name, lessons = target.lessons,
            saved = stash().filter { it.id != id },
        )
    }

    /** Keeps the current timetable aside and starts an empty one, which the setup screen then fills in. */
    fun addTimetable() = copy(
        saved = stash(), timetable = null, lessons = emptyList(),
        timetableId = nextTimetableId, timetableName = "Timetable ${timetables.size + 1}",
    )

    fun removeTimetable(id: Long): Planner {
        if (id != timetableId) return copy(saved = saved.filter { it.id != id })
        val next = saved.firstOrNull() ?: return copy(timetable = null, lessons = emptyList(), timetableName = "Timetable")
        return copy(
            timetable = next.config, timetableId = next.id, timetableName = next.name, lessons = next.lessons,
            saved = saved.filter { it.id != next.id },
        )
    }

    fun renameTimetable(id: Long, name: String) =
        if (id == timetableId) copy(timetableName = name) else copy(saved = saved.map { if (it.id == id) it.copy(name = name) else it })

    fun removeSubject(id: Long) = copy(
        subjects = subjects.remove(id),
        saved = saved.map { s -> s.copy(lessons = s.lessons.filter { it.subjectId != id }) },
        lessons = lessons.filter { it.subjectId != id },
        grades = grades.filter { it.subjectId != id },
        tasks = tasks.map { if (it.subjectId == id) it.copy(subjectId = 0) else it },
        attendance = attendance.map { if (it.subjectId == id) it.copy(subjectId = 0) else it },
        recordings = recordings.map { if (it.subjectId == id) it.copy(subjectId = 0) else it },
    )

    fun removeTeacher(id: Long) = copy(
        teachers = teachers.remove(id),
        subjects = subjects.map { if (it.teacherId == id) it.copy(teacherId = 0) else it },
        saved = saved.map { s -> s.copy(lessons = s.lessons.map { if (it.teacherId == id) it.copy(teacherId = 0) else it }) },
        lessons = lessons.map { if (it.teacherId == id) it.copy(teacherId = 0) else it },
    )

    fun removeTerm(id: Long) = copy(
        terms = terms.remove(id),
        grades = grades.map { if (it.termId == id) it.copy(termId = 0) else it },
        subjects = subjects.map { it.copy(termIds = it.termIds - id) },
    )

    /** Weighted average as a fraction, or null without grades. termId 0 = all terms. */
    fun average(subjectId: Long, termId: Long = 0, category: String? = null): Double? {
        val own = grades.filter {
            it.subjectId == subjectId && (termId == 0L || it.termId == termId) && (category == null || it.category == category)
        }
        val weights = own.sumOf { it.weight }
        return if (weights > 0) own.sumOf { it.score * it.weight } / weights else null
    }

    fun overallAverage(termId: Long = 0): Double? =
        subjects.mapNotNull { average(it.id, termId) }.takeIf { it.isNotEmpty() }?.average()
}

@Serializable
data class Settings(
    val onboarded: Boolean = false,
    val theme: Int = 0,
    val systemColors: Boolean = false,
    val startTab: String = "Overview",
    val gradingSystem: String = "100",
    val classAlerts: Boolean = true,
    val classMinutesBefore: Int = 15,
    val classSound: Boolean = true,
    val taskSummary: Boolean = true,
    val summaryDays: Set<Int> = (1..7).toSet(),
    val summaryTime: Int = 16 * 60,
    val notifyIfEmpty: Boolean = false,
    val summarySound: Boolean = true,
    val dayLayout: Boolean = false,
    val showClassrooms: Boolean = true,
    val showSaturday: Boolean = true,
    val showSunday: Boolean = true,
    val defaultStart: Int = 9 * 60,
    val defaultDuration: Int = 60,
    val letteredDays: Boolean = false,
    val weekStart: Int = 0, // 0 = follow the phone's locale
    val agendaBoard: Boolean = false,
    val agendaClasses: Boolean = false,
    val showCompleted: Boolean = true,
    val showArchived: Boolean = false,
)

@Serializable
data class Store(
    val planners: List<Planner> = listOf(Planner()),
    val active: Long = 1,
    val settings: Settings = Settings(),
) {
    val planner get() = planners.firstOrNull { it.id == active } ?: planners.firstOrNull() ?: Planner()

    fun update(change: Planner.() -> Planner) = planner.let { current ->
        copy(planners = planners.map { if (it.id == current.id) current.change() else it })
    }

    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun fromJson(text: String): Store =
            json.decodeFromString(serializer(), text).also { require(it.planners.isNotEmpty()) }
    }
}
