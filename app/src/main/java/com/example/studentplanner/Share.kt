// Sharing one timetable as a JSON file, with the parts the sender chooses, and reading such a file back.
@file:UseSerializers(DateSerializer::class)
@file:OptIn(ExperimentalMaterial3Api::class)

package com.example.studentplanner

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

internal const val SHARED_MARKER = "student-planner-timetable"
private const val MAX_BYTES = 2_000_000

@Serializable
data class SharedTimetable(
    val format: String,
    val name: String,
    val config: TimetableConfig,
    val lessons: List<Lesson>,
    val subjects: List<Subject>,
    val teachers: List<Teacher> = emptyList(),
    val holidays: List<Holiday> = emptyList(),
)

/** The optional parts. Class times, the repeat setup and subjects always go: classes mean nothing without them. */
data class ShareOptions(
    val rooms: Boolean = true,
    val teachers: Boolean = true,
    val contacts: Boolean = false,
    val notes: Boolean = false,
    val holidays: Boolean = false,
)

private val json = Json {
    ignoreUnknownKeys = true
    prettyPrint = true
    encodeDefaults = true
}

fun Planner.shareTimetable(id: Long, options: ShareOptions): SharedTimetable? {
    val (name, config, own) = if (id == timetableId) {
        Triple(timetableName, timetable ?: return null, lessons)
    } else {
        val other = saved.firstOrNull { it.id == id } ?: return null
        Triple(other.name, other.config, other.lessons)
    }
    val used = subjects.filter { s -> own.any { it.subjectId == s.id } }
    val teacherIds = if (options.teachers) (used.map { it.teacherId } + own.map { it.teacherId }).toSet() else emptySet()
    return SharedTimetable(
        format = SHARED_MARKER,
        name = name,
        config = config,
        lessons = own.map {
            it.copy(
                room = if (options.rooms) it.room else "",
                teacherId = if (options.teachers) it.teacherId else 0,
                note = if (options.notes) it.note else "",
            )
        },
        // Objectives and term choices are personal and never leave the phone.
        subjects = used.map {
            it.copy(
                room = if (options.rooms) it.room else "",
                teacherId = if (options.teachers) it.teacherId else 0,
                note = if (options.notes) it.note else "",
                termIds = emptyList(), objective = null,
            )
        },
        teachers = teachers.filter { it.id in teacherIds }.map {
            Teacher(
                it.id, it.name,
                phone = if (options.contacts) it.phone else "",
                email = if (options.contacts) it.email else "",
                officeHours = if (options.contacts) it.officeHours else "",
                note = if (options.notes) it.note else "",
            )
        },
        holidays = if (options.holidays) holidays else emptyList(),
    )
}

/**
 * Adds a shared timetable as a new one and shows it. Subjects and teachers that already exist
 * (same name) are reused as they are; nothing already in the planner is changed or removed.
 */
fun Planner.importTimetable(shared: SharedTimetable): Planner {
    var allTeachers = teachers
    val teacherIds = shared.teachers.associate { theirs ->
        val id = allTeachers.firstOrNull { it.name.equals(theirs.name, true) }?.id
            ?: allTeachers.nextId().also { allTeachers = allTeachers + theirs.copy(id = it) }
        theirs.id to id
    }
    var allSubjects = subjects
    val subjectIds = shared.subjects.associate { theirs ->
        val id = allSubjects.firstOrNull { it.name.equals(theirs.name, true) }?.id
            ?: allSubjects.nextId().also {
                allSubjects = allSubjects + theirs.copy(id = it, teacherId = teacherIds[theirs.teacherId] ?: 0, termIds = emptyList())
            }
        theirs.id to id
    }
    var allHolidays = holidays
    shared.holidays.forEach { theirs ->
        if (allHolidays.none { it.name == theirs.name && it.start == theirs.start && it.end == theirs.end }) {
            allHolidays = allHolidays + theirs.copy(id = allHolidays.nextId())
        }
    }
    // The file comes from someone else, so keep every number inside what the screens can draw.
    val config = shared.config.copy(cycle = shared.config.cycle.coerceIn(2, 10))
    val incoming = shared.lessons.filter { it.subjectId in subjectIds }.mapIndexed { i, it ->
        val start = it.start.coerceIn(0, 24 * 60 - 2)
        it.copy(
            id = i + 1L, subjectId = subjectIds.getValue(it.subjectId), teacherId = teacherIds[it.teacherId] ?: 0,
            day = it.day.coerceIn(1, if (config.mode == RepeatMode.Rotation) config.cycle else 7),
            start = start, end = it.end.coerceIn(start + 1, 24 * 60 - 1), week = it.week.coerceIn(0, 4),
        )
    }
    val name = shared.name.trim().take(60).ifEmpty { "Timetable" }
    return addTimetable().copy(
        timetable = config, timetableName = name, lessons = incoming,
        subjects = allSubjects, teachers = allTeachers, holidays = allHolidays,
    )
}

fun SharedTimetable.encode(): String = json.encodeToString(this)

/** Throws when the text is not a shared timetable. */
fun decodeTimetable(text: String): SharedTimetable =
    json.decodeFromString<SharedTimetable>(text).also { require(it.format == SHARED_MARKER) }

fun readTimetable(context: Context, uri: Uri): SharedTimetable {
    val bytes = context.contentResolver.openInputStream(uri)!!.use { input ->
        val buffer = ByteArray(MAX_BYTES + 1)
        var size = 0
        while (size < buffer.size) {
            val read = input.read(buffer, size, buffer.size - size)
            if (read < 0) break
            size += read
        }
        require(size <= MAX_BYTES)
        buffer.copyOf(size)
    }
    return decodeTimetable(bytes.decodeToString())
}

private fun send(context: Context, shared: SharedTimetable) {
    val dir = File(context.cacheDir, "share").apply { mkdirs() }
    val file = File(dir, shared.name.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().ifEmpty { "timetable" } + ".json")
    file.writeText(shared.encode())
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val intent = Intent(Intent.ACTION_SEND).setType("application/json")
        .putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TITLE, file.name)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    intent.clipData = android.content.ClipData.newRawUri(file.name, uri)
    context.startActivity(Intent.createChooser(intent, "Share ${shared.name}"))
}

/** Lets the sender tick what goes into the file. */
@Composable
fun ShareSheet(vm: PlannerViewModel, id: Long, dismiss: () -> Unit) {
    val context = LocalContext.current
    var options by remember { mutableStateOf(ShareOptions()) }
    val planner = vm.planner
    val shared = planner.shareTimetable(id, options) ?: return dismiss()

    @Composable
    fun Part(title: String, detail: String, checked: Boolean, enabled: Boolean = true, change: (Boolean) -> Unit = {}) =
        Row(
            Modifier.fillMaxWidth().clickable(enabled) { change(!checked) }.padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(title)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = muted)
            }
            Checkbox(checked, change.takeIf { enabled }, enabled = enabled)
        }

    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 12.dp)) {
            Text("Share ${shared.name}", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleLarge)
            Label("Always included")
            Section {
                Part("Class times", "${shared.lessons.size} classes and how they repeat", true, enabled = false)
                Part("Subjects", "${shared.subjects.size} names and colors. Classes need them.", true, enabled = false)
            }
            Label("You choose")
            Section {
                Part("Classrooms", "Where each class is", options.rooms) { options = options.copy(rooms = it) }
                Part("Teacher names", "Who teaches each class", options.teachers) { options = options.copy(teachers = it) }
                Part("Teacher contacts", "Phone, email and office hours", options.teachers && options.contacts, enabled = options.teachers) {
                    options = options.copy(contacts = it)
                }
                Part("Notes", "Notes on classes, subjects and teachers", options.notes) { options = options.copy(notes = it) }
                Part("Holidays", "${planner.holidays.size} in this planner", options.holidays) { options = options.copy(holidays = it) }
            }
            Text("Homework, grades and attendance are never shared.", Modifier.padding(12.dp), color = muted)
            Button({
                send(context, shared)
                dismiss()
            }, Modifier.fillMaxWidth().padding(bottom = 16.dp)) { Text("Share file") }
        }
    }
}
