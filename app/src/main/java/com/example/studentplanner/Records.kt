// Grades, Subjects, Attendance, Teachers and Recordings.
package com.example.studentplanner

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle

private val PlannerViewModel.scale get() = gradeScale(settings.gradingSystem)

/** Full-width term selector that sits at the bottom, left of the add button. */
@Composable
private fun BoxScope.TermBar(vm: PlannerViewModel, ui: UiState) {
    var open by remember { mutableStateOf(false) }
    val planner = vm.planner
    Box(Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 16.dp, end = 88.dp)) {
        Surface(
            { open = true }, Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.CalendarMonth, null)
                Text(planner.term(ui.term)?.name ?: "All terms", Modifier.padding(start = 12.dp).weight(1f))
                Icon(Icons.Default.ArrowDropDown, null)
            }
        }
        DropdownMenu(open, { open = false }) {
            (listOf(0L) + planner.terms.map { it.id }).forEach { id ->
                DropdownMenuItem({ Text(planner.term(id)?.name ?: "All terms") }, {
                    ui.term = id
                    open = false
                })
            }
        }
    }
}

// ---- Grades ----

private var gradeSort by mutableStateOf("Date")

@Composable
fun GradesOptions(nav: Nav) {
    var sort by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    IconButton({ sort = true }) { Icon(Icons.AutoMirrored.Filled.Sort, "Sort") }
    IconButton({ more = true }) { Icon(Icons.Default.MoreVert, "More options") }
    DropdownMenu(sort, { sort = false }) {
        listOf("Date", "Grade").forEach {
            DropdownMenuItem({ Text("Sort by ${it.lowercase()}") }, {
                gradeSort = it
                sort = false
            })
        }
    }
    DropdownMenu(more, { more = false }) {
        DropdownMenuItem({ Text("Grading systems") }, {
            more = false
            nav.push(Route.SettingsPage(Page.Grading))
        })
    }
}

fun newGrade(ui: UiState, subjectId: Long) = Grade(subjectId = subjectId, date = LocalDate.now(), termId = ui.term)

@Composable
private fun GradeRow(vm: PlannerViewModel, nav: Nav, grade: Grade) {
    Entry(
        listOf(grade.category, shortDate(grade.date)).joinToString(" · "),
        listOfNotNull("Weight ${grade.weight.toString().removeSuffix(".0")}%", grade.note.ifEmpty { null }).joinToString(" · "),
        onClick = { nav.edit(grade) },
    ) { Text(vm.scale.format(grade.score), style = MaterialTheme.typography.titleMedium) }
}

@Composable
fun GradesScreen(vm: PlannerViewModel, nav: Nav, ui: UiState) {
    val planner = vm.planner
    val grades = planner.grades.filter { ui.term == 0L || it.termId == ui.term }
    var needSubject by remember { mutableStateOf(false) }

    WithFab({
        AddFab(label = "Add grade") {
            if (planner.subjects.isEmpty()) needSubject = true else nav.edit(newGrade(ui, planner.subjects.first().id))
        }
    }) {
        Box(Modifier.fillMaxSize()) {
        LazyColumn(contentPadding = listPadding, modifier = Modifier.fillMaxSize()) {
            if (grades.isEmpty()) item { Empty(Icons.Outlined.EmojiEvents, "No grades", "Grades you add will show up here") }
            else item {
                Section {
                    Entry("Your average", icon = Icons.Default.ShowChart) {
                        Text(vm.scale.format(planner.overallAverage(ui.term)), style = MaterialTheme.typography.headlineSmall)
                    }
                }
            }
            items(planner.subjects.filter { subject -> grades.any { it.subjectId == subject.id } }, key = { it.id }) { subject ->
                val own = grades.filter { it.subjectId == subject.id }
                    .let { list -> if (gradeSort == "Date") list.sortedByDescending { it.date } else list.sortedByDescending { it.score } }
                Section {
                    Entry(subject.name, leading = { Dot(subject.color, 16) }) {
                        Text(vm.scale.format(planner.average(subject.id, ui.term)), fontWeight = FontWeight.Bold)
                    }
                    own.forEach { GradeRow(vm, nav, it) }
                }
            }
        }
        TermBar(vm, ui)
        }
    }
    if (needSubject) NeedSubject(nav) { needSubject = false }
}

@Composable
private fun NeedSubject(nav: Nav, dismiss: () -> Unit) = Confirm(
    "Add a subject first", "Grades belong to a subject.", "Add subject", dismiss,
) { nav.edit(Subject()) }

// ---- Subjects ----

@Composable
fun SubjectsScreen(vm: PlannerViewModel, nav: Nav, ui: UiState) {
    val planner = vm.planner
    val subjects = planner.subjects.filter { ui.term == 0L || it.termIds.isEmpty() || ui.term in it.termIds }
    var deleting by remember { mutableStateOf<Subject?>(null) }

    WithFab({
        SpeedDial(
            listOfNotNull(
                DialItem("Subject", Icons.Outlined.School) { nav.edit(Subject(color = colorPack[planner.subjects.size * 3 % colorPack.size][1])) },
                planner.subjects.firstOrNull()?.let { first -> DialItem("Grade", Icons.Outlined.EmojiEvents) { nav.edit(newGrade(ui, first.id)) } },
            )
        )
    }) {
        Box(Modifier.fillMaxSize()) {
            LazyColumn(contentPadding = listPadding, modifier = Modifier.fillMaxSize()) {
                if (subjects.isEmpty()) item { Empty(Icons.Outlined.School, "No subjects", "Subjects you add will show up here") }
                items(subjects, key = { it.id }) { subject ->
                    val next = planner.nextClass(subject.id, LocalDateTime.now(), vm.settings)
                    var menu by remember { mutableStateOf(false) }
                    Section {
                        Entry(
                            subject.name,
                            "Next classes\n" + (next?.let { "${dayName(it.first.dayOfWeek.value, TextStyle.FULL)} • ${formatTime(it.second.start)}" } ?: "None"),
                            leading = {
                                Surface(shape = CircleShape, color = Color(subject.color)) {
                                    Icon(Icons.Outlined.School, null, Modifier.padding(6.dp).size(18.dp), tint = Color.White)
                                }
                            },
                            onClick = { nav.push(Route.SubjectDetail(subject.id)) },
                        ) {
                            Text(planner.average(subject.id, ui.term)?.let { vm.scale.format(it) }.orEmpty(), fontWeight = FontWeight.Bold)
                            Box {
                                IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "Options for ${subject.name}") }
                                DropdownMenu(menu, { menu = false }) {
                                    DropdownMenuItem({ Text("Edit") }, {
                                        menu = false
                                        nav.edit(subject)
                                    })
                                    DropdownMenuItem({ Text("Delete") }, {
                                        menu = false
                                        deleting = subject
                                    })
                                }
                            }
                        }
                    }
                }
            }
            TermBar(vm, ui)
        }
    }
    deleting?.let { subject ->
        Confirm("Delete ${subject.name}?", "Its classes and grades are deleted too.", "Delete", { deleting = null }) {
            vm.edit { removeSubject(subject.id) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubjectDetail(vm: PlannerViewModel, nav: Nav, ui: UiState, id: Long) {
    val planner = vm.planner
    val subject = planner.subject(id)
    if (subject == null) {
        LaunchedEffect(Unit) { nav.pop() }
        return
    }
    val average = planner.average(id, ui.term)
    var objective by remember { mutableStateOf(false) }
    val teacher = planner.teacher(subject.teacherId)
    val lessons = planner.lessons.filter { it.subjectId == id }.sortedWith(compareBy<Lesson> { it.day }.thenBy { it.start })
    val rotation = planner.timetable?.mode == RepeatMode.Rotation
    val upcoming = planner.tasks.filter { it.subjectId == id && !it.done && !it.archived }.sortedBy { it.date }
    val grades = planner.grades.filter { it.subjectId == id && (ui.term == 0L || it.termId == ui.term) }.sortedByDescending { it.date }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(subject.name) },
                navigationIcon = { IconButton(nav::pop) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = { IconButton({ nav.edit(subject) }) { Icon(Icons.Default.Edit, "Edit subject") } },
            )
        },
        floatingActionButton = {
            SpeedDial(
                listOf(
                    DialItem("Class", Icons.Outlined.TableChart) {
                        if (planner.timetable == null) nav.push(Route.TimetableSetup())
                        else nav.edit(Lesson(subjectId = id, start = vm.settings.defaultStart, end = vm.settings.defaultStart + vm.settings.defaultDuration))
                    },
                    DialItem("Homework", Icons.Outlined.MenuBook) { nav.edit(newTask(TaskType.Homework, LocalDate.now(), id)) },
                    DialItem("Grade", Icons.Outlined.EmojiEvents) { nav.edit(newGrade(ui, id)) },
                )
            )
        },
    ) { inner ->
        Box(Modifier.padding(inner).fillMaxSize()) {
        LazyColumn(contentPadding = listPadding, modifier = Modifier.fillMaxSize()) {
            item {
                Section {
                    val info = listOfNotNull(
                        subject.room.ifEmpty { null }?.let { Icons.Outlined.LocationOn to it },
                        teacher?.let { Icons.Outlined.Person to it.name },
                        subject.note.ifEmpty { null }?.let { Icons.Outlined.Notes to it },
                    )
                    if (info.isEmpty()) Entry("No information", placeholder = true)
                    info.forEach { Entry(it.second, icon = it.first) }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Entry("Edit", icon = Icons.AutoMirrored.Filled.ArrowForward, onClick = { nav.edit(subject) })
                }
                Section {
                    Label("Your average")
                    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                        Box(contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(
                                progress = { (average ?: 0.0).toFloat().coerceIn(0f, 1f) }, color = Color(subject.color),
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest, strokeWidth = 8.dp, modifier = Modifier.size(96.dp),
                            )
                            Text(vm.scale.format(average), style = MaterialTheme.typography.titleLarge)
                        }
                        gradeCategories.take(2).forEach { category ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(vm.scale.format(planner.average(id, ui.term, category)), style = MaterialTheme.typography.titleMedium)
                                Text(category, color = muted, fontSize = 13.sp)
                            }
                        }
                    }
                    Column(Modifier.fillMaxWidth().clickable { objective = true }.padding(16.dp)) {
                        LinearProgressIndicator(
                            progress = { (average ?: 0.0).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(10.dp),
                            color = Color(subject.color), trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        )
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Your average: ${vm.scale.format(average)}", color = muted, fontSize = 13.sp)
                            Text("Your objective: ${vm.scale.format(subject.objective)}", color = muted, fontSize = 13.sp)
                        }
                        Text("Edit objective", Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.primary)
                    }
                    grades.forEach { GradeRow(vm, nav, it) }
                }
                Section {
                    Label("Weekly schedule")
                    if (!rotation) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        (1..7).forEach { day ->
                            val on = lessons.any { it.day == day }
                            Surface(shape = CircleShape, color = if (on) Color(subject.color) else Color.Transparent) {
                                Text(dayName(day).take(1), Modifier.padding(horizontal = 11.dp, vertical = 7.dp), color = if (on) Color.White else muted)
                            }
                        }
                    }
                    if (lessons.isEmpty()) Entry("No classes", placeholder = true)
                    lessons.forEach {
                        val day = if (rotation) rotationName(it.day, vm.settings) else dayName(it.day)
                        Entry("$day · ${formatTime(it.start)} → ${formatTime(it.end)}", it.room, onClick = { nav.edit(it) })
                    }
                }
                if (upcoming.isNotEmpty()) Section {
                    Label("Upcoming")
                    upcoming.forEach { TaskRow(vm, nav, it) }
                }
            }
        }
        TermBar(vm, ui)
        }
    }

    if (objective) Prompt(
        "Your objective", subject.objective?.let { vm.scale.format(it) }.orEmpty(), { objective = false },
        if (vm.scale.letters) KeyboardType.Text else KeyboardType.Decimal,
    ) { text ->
        val next = vm.scale.parse(text)
        if (next != null || text.isEmpty()) vm.edit {
            copy(subjects = subjects.save(subject.copy(objective = next)) { copy(id = it) })
        }
    }
}

// ---- Attendance ----

@Composable
fun AttendanceScreen(vm: PlannerViewModel, nav: Nav) {
    val planner = vm.planner
    val records = planner.attendance.sortedByDescending { it.date }
    WithFab({ AddFab(label = "Add attendance") { nav.edit(Attendance(date = LocalDate.now())) } }) {
        LazyColumn(contentPadding = listPadding, modifier = Modifier.fillMaxSize()) {
            if (records.isEmpty()) item {
                Empty(Icons.Outlined.EventAvailable, "No attendance", "Record when you were absent, arrived late or left early")
            } else item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    AttendanceType.entries.forEach { type ->
                        AssistChip({}, { Text("${type.label}: ${records.count { it.type == type }}") })
                    }
                }
            }
            items(records, key = { it.id }) { record ->
                val subject = planner.subject(record.subjectId)
                Section {
                    Entry(
                        record.type.label,
                        listOfNotNull(formatDate(record.date), subject?.name, record.note.ifEmpty { null }).joinToString(" · "),
                        leading = { Dot(subject?.color, 16) },
                        onClick = { nav.edit(record) },
                    )
                }
            }
        }
    }
}

// ---- Teachers ----

@Composable
fun TeachersScreen(vm: PlannerViewModel, nav: Nav) {
    val teachers = vm.planner.teachers.sortedBy { it.name.lowercase() }
    WithFab({ AddFab(label = "Add teacher") { nav.edit(Teacher()) } }) {
        LazyColumn(contentPadding = listPadding, modifier = Modifier.fillMaxSize()) {
            if (teachers.isEmpty()) item { Empty(Icons.Outlined.Person, "No teachers", "Teachers and their contact info will show up here") }
            items(teachers, key = { it.id }) { teacher ->
                Section {
                    Entry(
                        teacher.name,
                        listOf(teacher.email, teacher.phone, teacher.officeHours).filter { it.isNotBlank() }.joinToString(" · "),
                        icon = Icons.Outlined.Person, onClick = { nav.edit(teacher) },
                    )
                }
            }
        }
    }
}

// ---- Recordings ----

fun recordingFile(context: android.content.Context, recording: Recording) =
    File(File(context.filesDir, "recordings"), recording.file)

@Composable
fun RecordingsScreen(vm: PlannerViewModel) {
    val context = LocalContext.current
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(0L) }
    var renaming by remember { mutableStateOf<Recording?>(null) }

    fun stopPlaying() {
        player?.release()
        player = null
        playing = 0
    }

    // The service keeps recording with the screen off; it saves the file itself when stopped.
    fun startRecording() {
        stopPlaying()
        Recorder.failed = false
        context.startForegroundService(Intent(context, RecorderService::class.java))
    }

    fun stopRecording() {
        context.startService(Intent(context, RecorderService::class.java).setAction("stop"))
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording() else Recorder.failed = true
    }
    DisposableEffect(Unit) { onDispose { stopPlaying() } }

    val recordings = vm.planner.recordings.sortedByDescending { it.id }
    WithFab({
        AddFab(if (Recorder.active) Icons.Default.Stop else Icons.Default.Mic, if (Recorder.active) "Stop" else "Record") {
            when {
                Recorder.active -> stopRecording()
                context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> startRecording()
                else -> permission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }) {
        LazyColumn(contentPadding = listPadding, modifier = Modifier.fillMaxSize()) {
            if (Recorder.active) item { Section { Entry("Recording…", "It keeps going if you leave the app", icon = Icons.Default.Mic) } }
            if (Recorder.failed) item { Section { Entry("Could not record", "Allow microphone access in Android settings") } }
            if (recordings.isEmpty() && !Recorder.active) item { Empty(Icons.Outlined.Mic, "No recordings", "Recordings will show up here") }
            items(recordings, key = { it.id }) { recording ->
                Section {
                    Entry(
                        recording.name, formatDate(recording.date),
                        leading = {
                            IconButton({
                                if (playing == recording.id) stopPlaying()
                                else if (!Recorder.active) {
                                    stopPlaying()
                                    runCatching {
                                        MediaPlayer().apply {
                                            setDataSource(recordingFile(context, recording).path)
                                            setOnCompletionListener { stopPlaying() }
                                            prepare()
                                            start()
                                        }
                                    }.onSuccess {
                                        player = it
                                        playing = recording.id
                                    }
                                }
                            }) { Icon(if (playing == recording.id) Icons.Default.Stop else Icons.Default.PlayArrow, "Play ${recording.name}") }
                        },
                        onClick = { renaming = recording },
                    ) {
                        IconButton({
                            if (playing == recording.id) stopPlaying()
                            recordingFile(context, recording).delete()
                            vm.edit { copy(recordings = this.recordings.remove(recording.id)) }
                        }) { Icon(Icons.Default.Delete, "Delete ${recording.name}") }
                    }
                }
            }
        }
    }
    renaming?.let { recording ->
        Prompt("Rename recording", recording.name, { renaming = null }) { name ->
            if (name.isNotEmpty()) vm.edit { copy(recordings = this.recordings.save(recording.copy(name = name)) { copy(id = it) }) }
        }
    }
}
