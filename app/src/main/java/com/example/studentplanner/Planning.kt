// Overview, Agenda, Calendar and Timetable.
package com.example.studentplanner

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import kotlin.math.abs

// ---- Shared rows ----

fun newTask(type: TaskType, date: LocalDate, subjectId: Long = 0) = Task(type = type, date = date, subjectId = subjectId)

fun taskDial(nav: Nav, date: LocalDate) = listOf(
    DialItem("Reminder", Icons.Outlined.Notifications) { nav.edit(newTask(TaskType.Reminder, date)) },
    DialItem("Exam", Icons.Outlined.Assignment) { nav.edit(newTask(TaskType.Exam, date)) },
    DialItem("Homework", Icons.Outlined.MenuBook) { nav.edit(newTask(TaskType.Homework, date)) },
)

@Composable
fun TaskRow(vm: PlannerViewModel, nav: Nav, task: Task) {
    var menu by remember { mutableStateOf(false) }
    val planner = vm.planner
    val subject = planner.subject(task.subjectId)
    val detail = listOfNotNull(
        task.type.name,
        subject?.name,
        task.time?.let(::formatTime),
        task.category.ifEmpty { null },
        task.subtasks.takeIf { it.isNotEmpty() }?.let { list -> "${list.count { it.done }}/${list.size} subtasks" },
    ).joinToString(" · ")
    fun change(next: Task) = vm.edit { copy(tasks = tasks.save(next) { copy(id = it) }) }

    Entry(
        task.title, detail, struck = task.done,
        leading = { RadioButton(task.done, { change(task.copy(done = !task.done)) }) },
        onClick = { nav.edit(task) },
    ) {
        (subject?.color ?: task.color)?.let { Dot(it, 10) }
        Box {
            IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "Options for ${task.title}") }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Edit") }, {
                    menu = false
                    nav.edit(task)
                })
                DropdownMenuItem({ Text(if (task.archived) "Unarchive" else "Archive") }, {
                    menu = false
                    change(task.copy(archived = !task.archived))
                })
                DropdownMenuItem({ Text("Delete") }, {
                    menu = false
                    vm.edit { copy(tasks = tasks.remove(task.id)) }
                })
            }
        }
    }
}

@Composable
fun LessonRow(vm: PlannerViewModel, nav: Nav, lesson: Lesson) {
    val subject = vm.planner.subject(lesson.subjectId)
    val room = if (vm.settings.showClassrooms) lesson.room.ifEmpty { subject?.room.orEmpty() } else ""
    Entry(
        subject?.name ?: "Class",
        listOf("${formatTime(lesson.start)} → ${formatTime(lesson.end)}", room).filter { it.isNotBlank() }.joinToString(" · "),
        leading = { Dot(subject?.color, 16) },
        onClick = { nav.edit(lesson) },
    )
}

private fun Planner.visibleTasks(settings: Settings) = tasks.filter {
    (settings.showCompleted || !it.done) && (settings.showArchived || !it.archived)
}.sortedWith(compareBy<Task> { it.date }.thenBy { it.time ?: 0 })

// ---- Overview ----

@Composable
fun OverviewScreen(vm: PlannerViewModel, nav: Nav) {
    val planner = vm.planner
    val today = LocalDate.now()
    val week = List(7) { today.plusDays(it.toLong()) }
    val open = planner.tasks.filter { !it.done && !it.archived }
    val counts = week.map { day -> open.count { it.date == day } }

    WithFab({ SpeedDial(taskDial(nav, today)) }) {
        LazyColumn(contentPadding = listPadding, modifier = Modifier.fillMaxSize()) {
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(Screen.Timetable, Screen.Agenda, Screen.Calendar, Screen.Subjects, Screen.Grades).forEach {
                        AssistChip({ nav.tab(it) }, { Text(it.title) }, leadingIcon = { Icon(it.icon, null, Modifier.size(18.dp)) })
                    }
                }
                Section {
                    CardHeader(Icons.Default.ShowChart, "Weekly report")
                    val total = counts.sum()
                    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            // Open tasks per day: up on a day with a task, back down after its deadline; done tasks don't count.
                            LineChart(counts)
                            Row { week.forEach { Text(dayName(it.dayOfWeek.value).take(1), Modifier.weight(1f), textAlign = TextAlign.Center, color = muted, fontSize = 12.sp) } }
                        }
                        Column(Modifier.padding(start = 16.dp)) {
                            Text(
                                if (total == 0) "No upcoming events" else if (total == 1) "1 event" else "$total events",
                                fontWeight = FontWeight.Bold,
                            )
                            Text(if (total == 0) "Enjoy your week" else "Next 7 days", color = muted, fontSize = 13.sp)
                        }
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Entry("Show more", icon = Icons.AutoMirrored.Filled.ArrowForward, onClick = { nav.tab(Screen.Agenda) })
                }
            }
            items(week) { date ->
                val tasks = planner.visibleTasks(vm.settings).filter { !it.done && (it.date == date || (date == today && it.date < today)) }
                val lessons = planner.lessonsOn(date, vm.settings)
                if (date == today || tasks.isNotEmpty() || lessons.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 20.dp, bottom = 4.dp), verticalAlignment = Alignment.Bottom) {
                        Text(
                            when (date) {
                                today -> "Today"
                                today.plusDays(1) -> "Tomorrow"
                                else -> dayName(date.dayOfWeek.value, TextStyle.FULL)
                            },
                            Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium,
                        )
                        Text(date.format(DateTimeFormatter.ofPattern("MMM d, yyyy")), color = muted)
                    }
                    Section {
                        CardHeader(Icons.Outlined.MenuBook, "Pending events")
                        if (tasks.isEmpty()) Entry("There are no events", "You can add new events with the button in the bottom right corner")
                        tasks.forEach { TaskRow(vm, nav, it) }
                    }
                    if (date == today || lessons.isNotEmpty()) Section {
                        CardHeader(Icons.Outlined.TableChart, "Daily schedule")
                        if (lessons.isEmpty()) Entry("There are no classes", "Tap to open the timetable", onClick = { nav.tab(Screen.Timetable) })
                        lessons.forEach { LessonRow(vm, nav, it) }
                    }
                }
            }
        }
    }
}

@Composable
private fun LineChart(values: List<Int>) {
    val color = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(72.dp).padding(vertical = 6.dp)) {
        val step = size.width / values.size
        val top = maxOf(values.max(), 1)
        val points = values.mapIndexed { i, v -> Offset(step * i + step / 2, size.height * (1 - v.toFloat() / top)) }
        val line = Path().apply {
            moveTo(points[0].x, points[0].y)
            points.zipWithNext { a, b ->
                val mid = (a.x + b.x) / 2
                cubicTo(mid, a.y, mid, b.y, b.x, b.y)
            }
        }
        val fill = Path().apply {
            addPath(line)
            lineTo(points.last().x, size.height)
            lineTo(points.first().x, size.height)
            close()
        }
        points.forEach { drawLine(color.copy(alpha = 0.15f), Offset(it.x, 0f), Offset(it.x, size.height)) }
        drawPath(fill, color.copy(alpha = 0.2f))
        drawPath(line, color, style = Stroke(2.dp.toPx()))
        points.forEach { drawCircle(color, 3.dp.toPx(), it) }
    }
}

// ---- Week strip (agenda and timetable) ----

/** Swipe left or right to move; screen readers get the same two moves as actions. */
private fun Modifier.swipe(what: String, key: Any, step: (Long) -> Unit) = pointerInput(key) {
    var total = 0f
    detectHorizontalDragGestures(
        onDragStart = { total = 0f },
        onDragEnd = { if (abs(total) > 60.dp.toPx()) step(if (total < 0) 1 else -1) },
    ) { _, amount -> total += amount }
}.semantics {
    customActions = listOf(
        CustomAccessibilityAction("Previous $what") { step(-1); true },
        CustomAccessibilityAction("Next $what") { step(1); true },
    )
}

@Composable
private fun WeekStrip(vm: PlannerViewModel, ui: UiState, start: Int = 8, end: Int = 8, label: (LocalDate) -> String? = { null }) {
    val week = weekOf(ui.date, vm.settings)
    Row(Modifier.fillMaxWidth().swipe("week", ui.date) { ui.date = ui.date.plusWeeks(it) }.padding(start = start.dp, end = end.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        week.filter { vm.settings.isSchoolDay(it) }.forEach { date ->
            Column(
                Modifier.weight(1f).clickable { ui.date = date }.padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(dayName(date.dayOfWeek.value).take(1), fontSize = 12.sp, color = muted)
                DayNumber(date, date == ui.date)
                label(date)?.let { Text(it, fontSize = 10.sp, color = muted) }
            }
        }
    }
}

@Composable
private fun DayNumber(date: LocalDate, selected: Boolean) {
    Box(
        Modifier.size(32.dp).clip(CircleShape)
            .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "${date.dayOfMonth}",
            color = when {
                selected -> MaterialTheme.colorScheme.onPrimary
                date == LocalDate.now() -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onBackground
            },
            fontWeight = if (date == LocalDate.now()) FontWeight.Bold else null,
        )
    }
}

// ---- Agenda ----

@Composable
fun AgendaOptions(vm: PlannerViewModel, nav: Nav) {
    var open by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }
    IconButton({ open = true }) { Icon(Icons.Default.Tune, "Agenda settings") }
    Box {
        IconButton({ more = true }) { Icon(Icons.Default.MoreVert, "More options") }
        DropdownMenu(more, { more = false }) {
            DropdownMenuItem({ Text("Picture attachments") }, {
                more = false
                nav.push(Route.Pictures)
            })
        }
    }
    if (!open) return
    val settings = vm.settings
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Settings") },
        text = {
            Column {
                Label("Layout")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!settings.agendaBoard, { vm.set { copy(agendaBoard = false) } }, { Text("List") })
                    FilterChip(settings.agendaBoard, { vm.set { copy(agendaBoard = true) } }, { Text("Board") })
                }
                Label("View")
                Toggle("Upcoming classes", settings.agendaClasses) { vm.set { copy(agendaClasses = it) } }
                Label("Filter")
                Toggle("Completed", settings.showCompleted) { vm.set { copy(showCompleted = it) } }
                Toggle("Archived", settings.showArchived) { vm.set { copy(showArchived = it) } }
            }
        },
        confirmButton = { TextButton({ open = false }) { Text("Done") } },
        dismissButton = {
            TextButton({ vm.set { copy(agendaBoard = false, agendaClasses = false, showCompleted = true, showArchived = false) } }) { Text("Reset all") }
        },
    )
}

@Composable
fun AgendaScreen(vm: PlannerViewModel, nav: Nav, ui: UiState) {
    val planner = vm.planner
    val tasks = planner.visibleTasks(vm.settings)
    val today = LocalDate.now()
    val overdue = tasks.filter { it.date < today && !it.done }

    WithFab({ SpeedDial(taskDial(nav, ui.date)) }) {
        Column {
            WeekStrip(vm, ui)
            if (vm.settings.agendaBoard) {
                val columns = listOf(
                    "Overdue" to overdue,
                    "Today" to tasks.filter { it.date == today },
                    "Tomorrow" to tasks.filter { it.date == today.plusDays(1) },
                    "Next 7 days" to tasks.filter { it.date > today.plusDays(1) && it.date <= today.plusDays(7) },
                    "Later" to tasks.filter { it.date > today.plusDays(7) },
                )
                Row(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
                    columns.forEach { (title, list) ->
                        Column(Modifier.width(280.dp).padding(horizontal = 4.dp).verticalScroll(rememberScrollState()).padding(bottom = 96.dp)) {
                            Label("$title (${list.size})")
                            list.forEach { Section { TaskRow(vm, nav, it) } }
                        }
                    }
                }
            } else LazyColumn(
                contentPadding = PaddingValues(bottom = 96.dp),
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest),
            ) {
                if (ui.date == today && overdue.isNotEmpty()) item {
                    Column {
                        Label("Overdue")
                        overdue.forEach { TaskRow(vm, nav, it) }
                    }
                }
                items((0L..29L).map(ui.date::plusDays)) { date ->
                    val due = tasks.filter { it.date == date }
                    val lessons = if (vm.settings.agendaClasses) planner.lessonsOn(date, vm.settings) else emptyList()
                    Column {
                        Text(
                            dayHeader(date), Modifier.padding(horizontal = 16.dp, vertical = 12.dp), fontWeight = FontWeight.Bold,
                            color = if (due.isEmpty() && lessons.isEmpty()) muted.copy(alpha = 0.6f) else muted,
                        )
                        due.forEach { TaskRow(vm, nav, it) }
                        lessons.forEach { LessonRow(vm, nav, it) }
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    }
                }
            }
        }
    }
}

// ---- Calendar ----

@Composable
fun CalendarScreen(vm: PlannerViewModel, nav: Nav, ui: UiState) {
    val planner = vm.planner
    val selected = ui.date
    val month = YearMonth.from(selected)
    val first = firstDayOfWeek(vm.settings)
    val blanks = (month.atDay(1).dayOfWeek.value - first.value + 7) % 7
    val cells: List<LocalDate?> = List(blanks) { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
    val visible = planner.visibleTasks(vm.settings)
    val tasks = visible.filter { it.date == selected }
    val lessons = planner.lessonsOn(selected, vm.settings)

    WithFab({ SpeedDial(taskDial(nav, selected)) }) {
        LazyColumn(contentPadding = listPadding, modifier = Modifier.fillMaxSize()) {
            item {
                Column(Modifier.swipe("month", selected) { ui.date = selected.plusMonths(it) }) {
                    Row { (0L..6L).forEach { Text(dayName(first.plus(it).value).take(1), Modifier.weight(1f), textAlign = TextAlign.Center, color = muted, fontSize = 12.sp) } }
                    cells.chunked(7).forEach { week ->
                        Row {
                            week.forEach { date ->
                                if (date == null) Spacer(Modifier.weight(1f))
                                else Column(Modifier.weight(1f).height(46.dp).clickable { ui.date = date }, horizontalAlignment = Alignment.CenterHorizontally) {
                                    DayNumber(date, date == selected)
                                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                        visible.filter { it.date == date }.take(3).forEach { Dot(planner.subject(it.subjectId)?.color ?: it.color, 6) }
                                        if (planner.holidayOn(date) != null) Text("•", color = MaterialTheme.colorScheme.error, fontSize = 10.sp)
                                    }
                                }
                            }
                            repeat(7 - week.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                planner.holidayOn(selected)?.let { Section { Entry(it.name, "Holiday", icon = Icons.Outlined.BeachAccess) } }
                Section {
                    CountHeader(tasks.size, "Your events", shortDate(selected))
                    if (tasks.isEmpty()) Entry("No events", placeholder = true)
                    tasks.forEach { TaskRow(vm, nav, it) }
                }
                if (lessons.isNotEmpty()) Section {
                    CountHeader(lessons.size, "Your classes")
                    lessons.forEach { LessonRow(vm, nav, it) }
                }
            }
        }
    }
}

// ---- Timetable ----

private const val HOUR = 80 // dp per hour, as in the reference app

/** Switches between timetables; only shown once there is more than one. */
@Composable
private fun TimetablePicker(vm: PlannerViewModel) {
    val planner = vm.planner
    if (planner.timetables.size < 2) return
    var open by remember { mutableStateOf(false) }
    Box(Modifier.padding(start = 12.dp)) {
        AssistChip({ open = true }, { Text(planner.timetableName) }, leadingIcon = { Icon(Icons.Outlined.TableChart, null, Modifier.size(18.dp)) })
        DropdownMenu(open, { open = false }) {
            planner.timetables.forEach { (id, name) ->
                DropdownMenuItem({ Text(name) }, {
                    open = false
                    vm.edit { switchTimetable(id) }
                })
            }
        }
    }
}

private const val CENTER_PAGE = 2000

@Composable
fun TimetableScreen(vm: PlannerViewModel, nav: Nav, ui: UiState) {
    val planner = vm.planner
    val settings = vm.settings
    var ask by remember { mutableStateOf(false) }
    fun datesOf(date: LocalDate) = if (settings.dayLayout) listOf(date) else weekOf(date, settings).filter { settings.isSchoolDay(it) }
    val all = datesOf(ui.date).flatMap { planner.lessonsOn(it, settings) }
    val first = 0
    val last = 24
    val now = LocalTime.now()

    fun addClass() {
        if (planner.timetable == null) ask = true
        else nav.edit(
            Lesson(
                subjectId = planner.subjects.firstOrNull()?.id ?: 0,
                day = planner.rotationDay(ui.date, settings)
                    ?: if (planner.timetable?.mode == RepeatMode.Rotation) 1 else ui.date.dayOfWeek.value,
                start = settings.defaultStart,
                end = minOf(settings.defaultStart + settings.defaultDuration, 24 * 60 - 1),
            )
        )
    }

    WithFab({ AddFab(label = "Add class") { addClass() } }) {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f))) {
                TimetablePicker(vm)
                WeekStrip(vm, ui, start = 36, end = 0) { date -> planner.rotationDay(date, settings)?.let { rotationName(it, settings) } }
            }
            val scroll = rememberScrollState()
            val density = LocalDensity.current
            LaunchedEffect(ui.date, planner.timetableId) {
                // Open near the first class of the week, or an hour before now.
                val from = all.minOfOrNull { it.start }?.div(60) ?: maxOf(now.hour - 1, 0)
                scroll.scrollTo(with(density) { (maxOf(from - 1, 0) * HOUR).dp.roundToPx() })
            }
            val line = MaterialTheme.colorScheme.outlineVariant
            // Page CENTER is the week (or day) the screen opened on; each swipe is one week (one day in day layout).
            val base = remember { ui.date }
            val unit = if (settings.dayLayout) java.time.temporal.ChronoUnit.DAYS else java.time.temporal.ChronoUnit.WEEKS
            fun startOf(date: LocalDate) = if (settings.dayLayout) date else weekOf(date, settings).first()
            fun pageOf(date: LocalDate) = CENTER_PAGE + unit.between(startOf(base), startOf(date)).toInt()
            val pager = rememberPagerState(CENTER_PAGE) { CENTER_PAGE * 2 }
            // A swipe moves the selected date by the same number of weeks...
            LaunchedEffect(pager.settledPage) {
                val move = pager.settledPage - pageOf(ui.date)
                if (move != 0) ui.date = if (settings.dayLayout) ui.date.plusDays(move.toLong()) else ui.date.plusWeeks(move.toLong())
            }
            // ...and the week strip, the Today button and the other screens move the pager.
            LaunchedEffect(ui.date) {
                val target = pageOf(ui.date)
                if (pager.currentPage != target) pager.animateScrollToPage(target)
            }
            Row(Modifier.verticalScroll(scroll).padding(bottom = 96.dp)) {
                Column(Modifier.width(36.dp)) {
                    (first until last).forEach {
                        Text(
                            if (it == 0) "" else formatTime(it * 60).replace(":00", "").replace(Regex("\\s"), "\n").lowercase(),
                            Modifier.height(HOUR.dp).padding(top = 0.dp).offset(y = (-8).dp).fillMaxWidth(),
                            fontSize = 11.sp, lineHeight = 12.sp, color = muted, textAlign = TextAlign.Center,
                        )
                    }
                }
                HorizontalPager(pager, Modifier.weight(1f).height(((last - first) * HOUR).dp), key = { it }) { page ->
                    val shown = startOf(base).let { if (settings.dayLayout) it.plusDays((page - CENTER_PAGE).toLong()) else it.plusWeeks((page - CENTER_PAGE).toLong()) }
                    val columns = datesOf(shown)
                    val today = LocalDate.now()
                    Box(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxSize()) {
                        columns.forEach { date ->
                            val lessons = planner.lessonsOn(date, settings)
                            Box(Modifier.weight(1f).height(((last - first) * HOUR).dp).background(if (date == today) MaterialTheme.colorScheme.primary.copy(alpha = 0.06f) else Color.Transparent)) {
                        Canvas(Modifier.fillMaxSize()) {
                            repeat(last - first) {
                                drawLine(line.copy(alpha = 0.7f), Offset(0f, it * HOUR.dp.toPx()), Offset(size.width, it * HOUR.dp.toPx()), 1.dp.toPx())
                                drawLine(line.copy(alpha = 0.3f), Offset(0f, (it + 0.5f) * HOUR.dp.toPx()), Offset(size.width, (it + 0.5f) * HOUR.dp.toPx()), 1.dp.toPx())
                            }
                            drawLine(line.copy(alpha = 0.7f), Offset(0f, 0f), Offset(0f, size.height), 1.dp.toPx())
                        }
                        lessons.forEach { lesson ->
                            val subject = planner.subject(lesson.subjectId)
                            Column(
                                Modifier
                                    .offset(y = (lesson.start * HOUR / 60).dp)
                                    .fillMaxWidth()
                                    .height(((lesson.end - lesson.start) * HOUR / 60).dp)
                                    .padding(1.5.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(subject?.color ?: 0xFF757575))
                                    .clickable { nav.edit(lesson) }
                                    .padding(horizontal = 5.dp, vertical = 4.dp)
                            ) {
                                Text(subject?.name ?: "Class", color = Color.White, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text("${formatTime(lesson.start)} - ${formatTime(lesson.end)}", color = Color.White.copy(alpha = 0.9f), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (settings.showClassrooms) {
                                    Text(lesson.room.ifEmpty { subject?.room.orEmpty() }, color = Color.White.copy(alpha = 0.9f), fontSize = 10.sp, maxLines = 1)
                                }
                            }
                        }
                        }
                            }
                        }
                    // The blue "now" line runs across the whole week, with its dot on today's column.
                    val at = columns.indexOf(today)
                    if (at >= 0) {
                        val primary = MaterialTheme.colorScheme.primary
                        val y = ((now.hour * 60 + now.minute) * HOUR / 60f).dp
                        Canvas(Modifier.fillMaxSize()) {
                            val x = size.width / columns.size * at
                            drawLine(primary, Offset(0f, y.toPx()), Offset(size.width, y.toPx()), 2.dp.toPx())
                            drawCircle(primary, 5.dp.toPx(), Offset(x, y.toPx()))
                        }
                    }
                    }
                }
            }
        }
    }

    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text("No timetables") },
        text = { Text("Create a timetable and start planning your day") },
        confirmButton = {
            TextButton({
                ask = false
                nav.push(Route.TimetableSetup())
            }) { Text("Create timetable") }
        },
        dismissButton = { TextButton({ ask = false }) { Text("Cancel") } },
    )
}
