// The add/edit form for every kind of item.
package com.example.studentplanner

import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate

@Composable
fun Editor(item: Item, vm: PlannerViewModel, fromPhoto: () -> Unit = {}, close: () -> Unit) {
    when (item) {
        is Task -> TaskEditor(item, vm, close, fromPhoto)
        is Lesson -> LessonEditor(item, vm, close)
        is Subject -> SubjectEditor(item, vm, close)
        is Grade -> GradeEditor(item, vm, close)
        is Teacher -> TeacherEditor(item, vm, close)
        is Attendance -> AttendanceEditor(item, vm, close)
        is Term -> TermEditor(item, vm, close)
        is Holiday -> HolidayEditor(item, vm, close)
    }
}

private fun title(item: Item, kind: String) = if (item.id == 0L) "New $kind" else "Edit $kind"

/** Subject chooser that can also create one on the spot. */
@Composable
private fun SubjectPick(vm: PlannerViewModel, selected: Long, pick: (Long) -> Unit) {
    var creating by remember { mutableStateOf(false) }
    val planner = vm.planner
    Pick(
        "Add subject", Icons.Outlined.School, listOf(0L) + planner.subjects.map { it.id } + listOf(-1L),
        selected.takeIf { it != 0L },
        { id -> if (id == -1L) "Add new subject" else planner.subject(id)?.name ?: "No subject" },
    ) { if (it == -1L) creating = true else pick(it) }
    if (creating) Prompt("New subject", "", { creating = false }) { name ->
        if (name.isNotEmpty()) {
            val id = planner.subjects.nextId()
            vm.edit { copy(subjects = subjects.save(Subject(name = name, color = colorPack[subjects.size * 3 % colorPack.size][1])) { copy(id = it) }) }
            pick(id)
        }
    }
}

@Composable
private fun TeacherPick(vm: PlannerViewModel, selected: Long, pick: (Long) -> Unit) {
    var creating by remember { mutableStateOf(false) }
    val planner = vm.planner
    Pick(
        "Add a teacher", Icons.Outlined.Person, listOf(0L) + planner.teachers.map { it.id } + listOf(-1L),
        selected.takeIf { it != 0L },
        { id -> if (id == -1L) "Add new teacher" else planner.teacher(id)?.name ?: "No teacher" },
    ) { if (it == -1L) creating = true else pick(it) }
    if (creating) Prompt("New teacher", "", { creating = false }) { name ->
        if (name.isNotEmpty()) {
            val id = planner.teachers.nextId()
            vm.edit { copy(teachers = teachers.save(Teacher(name = name)) { copy(id = it) }) }
            pick(id)
        }
    }
}

// ---- Homework, exam, reminder ----

@Composable
private fun TaskEditor(task: Task, vm: PlannerViewModel, close: () -> Unit, fromPhoto: () -> Unit) {
    var draft by remember { mutableStateOf(task) }
    var subtask by remember { mutableStateOf("") }
    val context = LocalContext.current
    val attach = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        // The file is copied into the app, so it survives the original being moved and goes into backups.
        // ponytail: a file removed from a draft before saving stays on disk until the next restore.
        val copy = uri?.let { copyAttachment(context, it) }
        if (copy != null) draft = draft.copy(attachments = draft.attachments + copy)
    }
    val kind = draft.type.name.lowercase()

    Form(
        title(task, kind), close,
        valid = draft.title.isNotBlank() && (draft.remind != RemindMode.Custom || draft.remindDate != null),
        delete = if (task.id == 0L) null else ({
            vm.edit { copy(tasks = tasks.remove(task.id)) }
            close()
        }),
        save = {
            vm.edit { copy(tasks = tasks.save(draft.copy(title = draft.title.trim())) { copy(id = it) }) }
            close()
        },
    ) {
        Section {
            Row {
                if (draft.type != TaskType.Exam) RadioButton(draft.done, { draft = draft.copy(done = !draft.done) }, Modifier.padding(start = 8.dp, top = 4.dp))
                Input(draft.title, "Add a title") { draft = draft.copy(title = it) }
            }
        }
        Section {
            DateEntry("Date", draft.date) { draft = draft.copy(date = it) }
            if (draft.type == TaskType.Exam) {
                TimeEntry("Add time", draft.time) { draft = draft.copy(time = it) }
                if (draft.time != null) Pick("Duration", Icons.Outlined.Timelapse, listOf(30, 45, 60, 90, 120, 180), draft.duration, { "$it minutes" }) {
                    draft = draft.copy(duration = it)
                }
            }
            Pick(
                "Remind me", Icons.Outlined.Notifications, RemindMode.entries, draft.remind,
                {
                    when (it) {
                        RemindMode.DayBefore -> "Remind at ${formatTime(vm.settings.summaryTime)}, day before"
                        RemindMode.Custom -> "Pick date & time"
                        RemindMode.None -> "No reminder"
                    }
                },
            ) { draft = draft.copy(remind = it, remindDate = if (it == RemindMode.Custom) draft.remindDate ?: draft.date else draft.remindDate) }
            if (draft.remind == RemindMode.Custom) {
                DateEntry("Reminder date", draft.remindDate) { draft = draft.copy(remindDate = it) }
                TimeEntry("Reminder time", draft.remindTime) { draft = draft.copy(remindTime = it) }
            }
        }
        Section {
            if (draft.type == TaskType.Reminder) ColorEntry(draft.color) { draft = draft.copy(color = it) }
            else SubjectPick(vm, draft.subjectId) { draft = draft.copy(subjectId = it) }
            if (draft.type == TaskType.Exam) Pick(
                "Add category", Icons.Outlined.Category, listOf("") + examCategories, draft.category.ifEmpty { null },
                { it.ifEmpty { "No category" } },
            ) { draft = draft.copy(category = it) }
            Entry("Add attachments", icon = Icons.Outlined.AttachFile, placeholder = true, onClick = { attach.launch(arrayOf("*/*")) })
            draft.attachments.forEach { file ->
                Entry(
                    file.name, icon = Icons.Outlined.Description,
                    onClick = { openAttachment(context, file) },
                ) {
                    IconButton({ draft = draft.copy(attachments = draft.attachments - file) }) { Icon(Icons.Default.Close, "Remove ${file.name}") }
                }
            }
        }
        Section { Input(draft.note, "Add a note", lines = 3) { draft = draft.copy(note = it) } }
        Section {
            Label("Subtasks")
            draft.subtasks.forEachIndexed { i, item ->
                fun set(next: List<Subtask>) {
                    draft = draft.copy(subtasks = next)
                }
                Entry(
                    item.title, struck = item.done,
                    leading = { Checkbox(item.done, { done -> set(draft.subtasks.toMutableList().also { it[i] = item.copy(done = done) }) }) },
                ) {
                    IconButton({ set(draft.subtasks.filterIndexed { j, _ -> j != i }) }) { Icon(Icons.Default.Close, "Remove ${item.title}") }
                }
            }
            Row {
                Box(Modifier.weight(1f)) { Input(subtask, "Add subtask", Icons.Default.Add) { subtask = it } }
                if (subtask.isNotBlank()) TextButton({
                    draft = draft.copy(subtasks = draft.subtasks + Subtask(subtask.trim()))
                    subtask = ""
                }) { Text("Add") }
            }
        }
        // Only when making new homework: fill the planner from a photo of the homework list instead.
        if (task.id == 0L && task.type == TaskType.Homework) Section {
            Entry(
                "Add homework from a photo", "Take or pick a picture of your homework list and I'll make the tasks",
                icon = Icons.Outlined.AddPhotoAlternate, onClick = fromPhoto,
            )
        }
    }
}

// ---- Class ----

@Composable
private fun LessonEditor(lesson: Lesson, vm: PlannerViewModel, close: () -> Unit) {
    val planner = vm.planner
    val settings = vm.settings
    val config = planner.timetable ?: TimetableConfig(anchor = LocalDate.now())
    var draft by remember { mutableStateOf(lesson) }
    var existing by remember { mutableStateOf(planner.subjects.isNotEmpty()) }
    var newName by remember { mutableStateOf("") }
    var multiple by remember { mutableStateOf(false) }
    var days by remember { mutableStateOf(setOf(lesson.day)) }

    val rotation = config.mode == RepeatMode.Rotation
    val options = if (rotation) (1..config.cycle).toList() else (1..7).toList()
    fun label(day: Int) = if (rotation) rotationName(day, settings) else dayName(day)

    val chosen = (if (multiple) days else setOf(draft.day)).sorted()
    val clash = chosen.firstOrNull { planner.clashes(draft.copy(day = it)) }
    val problem = when {
        draft.end <= draft.start -> "The class must end after it starts."
        chosen.isEmpty() -> "Choose at least one day."
        clash != null -> "This overlaps another class on ${label(clash)}."
        else -> null
    }
    val named = if (existing) planner.subject(draft.subjectId) != null else newName.isNotBlank()

    Form(
        title(lesson, "class"), close,
        valid = problem == null && named,
        delete = if (lesson.id == 0L) null else ({
            vm.edit { copy(lessons = lessons.remove(lesson.id)) }
            close()
        }),
        save = {
            vm.edit {
                var next = this
                var subjectId = draft.subjectId
                if (!existing) {
                    subjectId = subjects.nextId()
                    next = next.copy(subjects = subjects.save(Subject(name = newName.trim(), color = colorPack[subjects.size * 3 % colorPack.size][1])) { copy(id = it) })
                }
                chosen.forEachIndexed { i, day ->
                    // The first day keeps the id being edited; the rest are new classes.
                    val item = draft.copy(id = if (i == 0) draft.id else 0, day = day, subjectId = subjectId, room = draft.room.trim())
                    next = next.copy(lessons = next.lessons.save(item) { copy(id = it) })
                }
                next
            }
            close()
        },
    ) {
        Section {
            Toggle("Add from existing subject", existing) { existing = it }
            if (existing) SubjectPick(vm, draft.subjectId) { draft = draft.copy(subjectId = it) }
            else Input(newName, "Add a name", Icons.Outlined.School) { newName = it }
        }
        Section {
            if (multiple) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    options.forEach { day -> FilterChip(day in days, { days = if (day in days) days - day else days + day }, { Text(label(day)) }) }
                }
            } else Pick("Day", Icons.Outlined.Event, options, draft.day, ::label) { draft = draft.copy(day = it) }

            if (config.periods) {
                // A period is a slot of the default duration counted from the default start.
                val periods = (1..12).filter { settings.defaultStart + it * settings.defaultDuration <= 24 * 60 }
                fun startOf(period: Int) = settings.defaultStart + (period - 1) * settings.defaultDuration
                val from = periods.firstOrNull { startOf(it) == draft.start }
                val to = periods.firstOrNull { startOf(it) + settings.defaultDuration == draft.end }
                Pick("From period", Icons.Outlined.Schedule, periods, from, { "Period $it" }, named = true) {
                    draft = draft.copy(start = startOf(it), end = maxOf(draft.end, startOf(it) + settings.defaultDuration))
                }
                Pick("To period", Icons.Outlined.Schedule, periods, to, { "Period $it" }, named = true) { draft = draft.copy(end = startOf(it) + settings.defaultDuration) }
            } else {
                TimeEntry("From", draft.start) {
                    val length = (draft.end - draft.start).coerceAtLeast(0)
                    draft = draft.copy(start = it, end = minOf(it + length, 24 * 60 - 1))
                }
                TimeEntry("To", draft.end, null) { draft = draft.copy(end = it) }
            }
            if (config.mode == RepeatMode.Cycle) Pick(
                "Repeat", Icons.Outlined.Repeat, (0..config.cycle).toList(), draft.week,
                { if (it == 0) "Every week" else "Week $it of ${config.cycle}" },
            ) { draft = draft.copy(week = it) }
            if (lesson.id == 0L) Toggle("Add multiple days", multiple) {
                multiple = it
                days = setOf(draft.day)
            }
        }
        Section {
            Input(draft.room, "Room", Icons.Outlined.LocationOn) { draft = draft.copy(room = it) }
            TeacherPick(vm, draft.teacherId) { draft = draft.copy(teacherId = it) }
        }
        Section { Input(draft.note, "Note", lines = 3) { draft = draft.copy(note = it) } }
        problem?.let { Text(it, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error) }
    }
}

// ---- Subject ----

@Composable
private fun SubjectEditor(subject: Subject, vm: PlannerViewModel, close: () -> Unit) {
    var draft by remember { mutableStateOf(subject) }
    Form(
        title(subject, "subject"), close,
        valid = draft.name.isNotBlank(),
        delete = if (subject.id == 0L) null else ({
            vm.edit { removeSubject(subject.id) }
            close()
        }),
        save = {
            vm.edit { copy(subjects = subjects.save(draft.copy(name = draft.name.trim())) { copy(id = it) }) }
            close()
        },
    ) {
        Section {
            Input(draft.name, "Add a name", Icons.Outlined.School) { draft = draft.copy(name = it) }
            ColorEntry(draft.color) { draft = draft.copy(color = it) }
        }
        Section {
            Input(draft.room, "Add a room", Icons.Outlined.LocationOn) { draft = draft.copy(room = it) }
            TeacherPick(vm, draft.teacherId) { draft = draft.copy(teacherId = it) }
        }
        val terms = vm.planner.terms
        if (terms.isNotEmpty()) Section {
            Label("Terms (optional)")
            terms.forEach { term ->
                val on = term.id in draft.termIds
                Entry(term.name, onClick = { draft = draft.copy(termIds = if (on) draft.termIds - term.id else draft.termIds + term.id) }) {
                    Checkbox(on, null)
                }
            }
        }
        Section { Input(draft.note, "Add a note", lines = 4) { draft = draft.copy(note = it) } }
    }
}

// ---- Grade ----

@Composable
private fun GradeEditor(grade: Grade, vm: PlannerViewModel, close: () -> Unit) {
    val planner = vm.planner
    val scale = gradeScale(vm.settings.gradingSystem)
    var draft by remember { mutableStateOf(grade) }
    var score by remember { mutableStateOf(if (grade.id == 0L) "" else scale.format(grade.score)) }
    var weight by remember { mutableStateOf(if (grade.weight == 100.0) "" else grade.weight.toString().removeSuffix(".0")) }
    // An untouched grade keeps its exact stored value, which may not survive formatting.
    val parsedScore = if (grade.id != 0L && score == scale.format(grade.score)) grade.score else scale.parse(score)
    val parsedWeight = if (weight.isBlank()) 100.0 else weight.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }

    Form(
        title(grade, "grade"), close,
        valid = parsedScore != null && parsedWeight != null && planner.subject(draft.subjectId) != null,
        delete = if (grade.id == 0L) null else ({
            vm.edit { copy(grades = grades.remove(grade.id)) }
            close()
        }),
        save = {
            vm.edit { copy(grades = grades.save(draft.copy(score = parsedScore!!, weight = parsedWeight!!)) { copy(id = it) }) }
            close()
        },
    ) {
        Section {
            Input(score, "Add a grade", Icons.Outlined.EmojiEvents, if (scale.letters) KeyboardType.Text else KeyboardType.Decimal) { score = it }
            if (score.isNotBlank() && parsedScore == null) {
                Text("Grade not allowed. ${scale.name}.", Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error)
            }
        }
        Section {
            SubjectPick(vm, draft.subjectId) { draft = draft.copy(subjectId = it) }
            DateEntry("Date", draft.date) { draft = draft.copy(date = it) }
            Pick(
                "Pick a term", Icons.Outlined.DateRange, listOf(0L) + planner.terms.map { it.id }, draft.termId.takeIf { it != 0L },
                { planner.term(it)?.name ?: "No term" },
            ) { draft = draft.copy(termId = it) }
            Pick("Category", Icons.Outlined.Category, gradeCategories, draft.category, { it }) { draft = draft.copy(category = it) }
        }
        Section { Input(weight, "Add weight (%, 100 if empty)", Icons.Outlined.Scale, KeyboardType.Decimal) { weight = it } }
        Section { Input(draft.note, "Add a note", lines = 3) { draft = draft.copy(note = it) } }
    }
}

// ---- Teacher ----

@Composable
private fun TeacherEditor(teacher: Teacher, vm: PlannerViewModel, close: () -> Unit) {
    var draft by remember { mutableStateOf(teacher) }
    val context = LocalContext.current
    fun open(uri: Uri, action: String) {
        runCatching { context.startActivity(Intent(action, uri)) }
    }
    Form(
        title(teacher, "teacher"), close,
        valid = draft.name.isNotBlank(),
        delete = if (teacher.id == 0L) null else ({
            vm.edit { removeTeacher(teacher.id) }
            close()
        }),
        save = {
            vm.edit { copy(teachers = teachers.save(draft.copy(name = draft.name.trim())) { copy(id = it) }) }
            close()
        },
    ) {
        Section { Input(draft.name, "Add a name", Icons.Outlined.Person) { draft = draft.copy(name = it) } }
        Section {
            Input(draft.phone, "Phone number", Icons.Outlined.Phone, KeyboardType.Phone) { draft = draft.copy(phone = it) }
            Input(draft.email, "Email address", Icons.Outlined.Email, KeyboardType.Email) { draft = draft.copy(email = it) }
            Input(draft.officeHours, "Office hours", Icons.Outlined.Schedule) { draft = draft.copy(officeHours = it) }
            if (draft.phone.isNotBlank()) Entry("Call", icon = Icons.Outlined.Call, onClick = { open(Uri.fromParts("tel", draft.phone, null), Intent.ACTION_DIAL) })
            if (draft.email.isNotBlank()) Entry("Send email", icon = Icons.Outlined.Send, onClick = { open(Uri.fromParts("mailto", draft.email, null), Intent.ACTION_SENDTO) })
        }
        Section { Input(draft.note, "Add a note", lines = 3) { draft = draft.copy(note = it) } }
    }
}

// ---- Attendance, term, holiday ----

@Composable
private fun AttendanceEditor(record: Attendance, vm: PlannerViewModel, close: () -> Unit) {
    var draft by remember { mutableStateOf(record) }
    Form(
        title(record, "attendance"), close, valid = true,
        delete = if (record.id == 0L) null else ({
            vm.edit { copy(attendance = attendance.remove(record.id)) }
            close()
        }),
        save = {
            vm.edit { copy(attendance = attendance.save(draft) { copy(id = it) }) }
            close()
        },
    ) {
        Section {
            Pick("Type", Icons.Outlined.EventAvailable, AttendanceType.entries, draft.type, { it.label }) { draft = draft.copy(type = it) }
            DateEntry("Date", draft.date) { draft = draft.copy(date = it) }
            SubjectPick(vm, draft.subjectId) { draft = draft.copy(subjectId = it) }
        }
        Section { Input(draft.note, "Add a note", lines = 3) { draft = draft.copy(note = it) } }
    }
}

@Composable
private fun TermEditor(term: Term, vm: PlannerViewModel, close: () -> Unit) {
    var draft by remember { mutableStateOf(term) }
    val ordered = draft.start == null || draft.end == null || draft.end!! >= draft.start!!
    Form(
        title(term, "term"), close,
        valid = draft.name.isNotBlank() && ordered,
        delete = if (term.id == 0L) null else ({
            vm.edit { removeTerm(term.id) }
            close()
        }),
        save = {
            vm.edit { copy(terms = terms.save(draft.copy(name = draft.name.trim())) { copy(id = it) }) }
            close()
        },
    ) {
        Section {
            Input(draft.name, "Title") { draft = draft.copy(name = it) }
            DateEntry("Start date", draft.start) { draft = draft.copy(start = it) }
            DateEntry("End date", draft.end) { draft = draft.copy(end = it) }
        }
        if (!ordered) Text("The term must end after it starts.", Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun HolidayEditor(holiday: Holiday, vm: PlannerViewModel, close: () -> Unit) {
    var draft by remember { mutableStateOf(holiday) }
    Form(
        title(holiday, "holiday"), close,
        valid = draft.name.isNotBlank() && draft.end >= draft.start,
        delete = if (holiday.id == 0L) null else ({
            vm.edit { copy(holidays = holidays.remove(holiday.id)) }
            close()
        }),
        save = {
            vm.edit { copy(holidays = holidays.save(draft.copy(name = draft.name.trim())) { copy(id = it) }) }
            close()
        },
    ) {
        Section {
            Input(draft.name, "Name") { draft = draft.copy(name = it) }
            DateEntry("Start date", draft.start) { draft = draft.copy(start = it, end = maxOf(draft.end, it)) }
            DateEntry("End date", draft.end) { draft = draft.copy(end = it) }
            Toggle(
                "Pushes schedule", draft.pushSchedule,
                "Push a rotation day to after your holiday instead of skipping it",
            ) { draft = draft.copy(pushSchedule = it) }
        }
    }
}
