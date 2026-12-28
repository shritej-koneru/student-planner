// Settings pages, timetable setup, help and the first-run walkthrough.
package com.example.studentplanner

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate

enum class Page(val title: String) {
    Planners("Planners"), Notifications("Notifications"), Timetable("Timetable and Calendar"), Terms("Terms"),
    Holidays("Holidays"), Backup("Backup and restore"), Look("Look and appearance"), Advanced("Advanced"),
    About("About"), Grading("Grading systems"), AI("AI"), Update("Update"), Widgets("Home screen widgets"),
}

@Composable
fun SettingsScreen(nav: Nav) {
    val rows = listOf(
        Page.Planners to Icons.Outlined.Layers, Page.Notifications to Icons.Outlined.Notifications,
        Page.Timetable to Icons.Outlined.TableChart, Page.Terms to Icons.Outlined.DateRange,
        Page.Holidays to Icons.Outlined.BeachAccess, Page.Backup to Icons.Outlined.Backup,
        Page.Look to Icons.Outlined.Palette, Page.Widgets to Icons.Outlined.Widgets, Page.AI to Icons.Outlined.AutoAwesome, Page.Update to Icons.Outlined.SystemUpdate, Page.Advanced to Icons.Outlined.Tune, Page.About to Icons.Outlined.Info,
    )
    Column(Modifier.verticalScroll(rememberScrollState()).padding(listPadding)) {
        Section {
            rows.forEach { (page, icon) -> Entry(page.title, icon = icon, onClick = { nav.push(Route.SettingsPage(page)) }) { Chevron() } }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsPage(vm: PlannerViewModel, nav: Nav, page: Page) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(page.title) },
                navigationIcon = { IconButton(nav::pop) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
        floatingActionButton = {
            when (page) {
                Page.Terms -> AddFab(label = "Add term") { nav.edit(Term()) }
                Page.Holidays -> AddFab(label = "Add holiday") { nav.edit(Holiday(start = LocalDate.now(), end = LocalDate.now().plusDays(7))) }
                else -> {}
            }
        },
    ) { inner ->
        Column(Modifier.padding(inner).verticalScroll(rememberScrollState()).padding(listPadding).fillMaxWidth()) {
            when (page) {
                Page.Planners -> Planners(vm)
                Page.Notifications -> Notifications(vm)
                Page.Timetable -> TimetableSettings(vm, nav)
                Page.Terms -> Terms(vm, nav)
                Page.Holidays -> Holidays(vm, nav)
                Page.Backup -> Backup(vm)
                Page.Look -> Look(vm)
                Page.Advanced -> Advanced(vm, nav)
                Page.About -> Section {
                    Entry("Student Planner", "Version ${Updates.current(LocalContext.current)}", icon = Icons.Outlined.Info)
                    Entry("Your data stays on this phone", "No account, no ads. AI features send only what you give them", icon = Icons.Outlined.Lock)
                }
                Page.Grading -> Grading(vm)
                Page.AI -> AiSettings()
                Page.Update -> UpdateSettings()
                Page.Widgets -> WidgetList()
            }
        }
    }
}

@Composable
private fun Planners(vm: PlannerViewModel) {
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Planner?>(null) }
    var deleting by remember { mutableStateOf<Planner?>(null) }
    val store = vm.store
    Section {
        store.planners.forEach { planner ->
            Entry(
                planner.name, "This device",
                leading = { RadioButton(planner.id == store.planner.id, null) },
                onClick = { vm.replace(store.copy(active = planner.id)) },
            ) {
                IconButton({ renaming = planner }) { Icon(Icons.Default.Edit, "Rename ${planner.name}") }
                if (store.planners.size > 1) IconButton({ deleting = planner }) { Icon(Icons.Default.Delete, "Delete ${planner.name}") }
            }
        }
        Entry("Add planner", icon = Icons.Default.Add, onClick = { adding = true })
    }
    if (adding) Prompt("New planner", "", { adding = false }) { name ->
        if (name.isNotEmpty()) {
            val planner = Planner(store.planners.nextId(), name)
            vm.replace(store.copy(planners = store.planners + planner, active = planner.id))
        }
    }
    renaming?.let { planner ->
        Prompt("Rename planner", planner.name, { renaming = null }) { name ->
            if (name.isNotEmpty()) vm.replace(store.copy(planners = store.planners.save(planner.copy(name = name)) { copy(id = it) }))
        }
    }
    deleting?.let { planner ->
        Confirm("Delete ${planner.name}?", "All its classes, events and grades are deleted.", "Delete", { deleting = null }) {
            val left = store.planners.remove(planner.id)
            vm.replace(store.copy(planners = left, active = if (store.active == planner.id) left.first().id else store.active))
        }
    }
}

/** Calls [request] to ask for notification permission on Android 13+. */
@Composable
private fun rememberNotificationRequest(): Pair<Boolean, () -> Unit> {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    return granted to { if (Build.VERSION.SDK_INT >= 33) launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
}

@Composable
private fun Notifications(vm: PlannerViewModel) {
    val settings = vm.settings
    val (granted, request) = rememberNotificationRequest()
    if (!granted) Section { Entry("Notifications are blocked", "Tap to allow them", icon = Icons.Outlined.NotificationsOff, onClick = request) }
    Label("Class alerts")
    Section {
        Toggle("Class alerts", settings.classAlerts, "Get notified before each class") { vm.set { copy(classAlerts = it) } }
        Pick("Notify about upcoming classes", Icons.Outlined.Timer, listOf(0, 5, 10, 15, 30, 60), settings.classMinutesBefore, { "$it minutes before" }, named = true) {
            vm.set { copy(classMinutesBefore = it) }
        }
        Toggle("Sound and vibration", settings.classSound) { vm.set { copy(classSound = it) } }
    }
    Label("Task summary")
    Section {
        Toggle("Task summary", settings.taskSummary, "Remind you of homework, exams and reminders for the next day") { vm.set { copy(taskSummary = it) } }
        Label("Days of week")
        (1..7).chunked(4).forEach { days ->
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                days.forEach { day ->
                    FilterChip(day in settings.summaryDays, {
                        vm.set { copy(summaryDays = if (day in summaryDays) summaryDays - day else summaryDays + day) }
                    }, { Text(dayName(day)) })
                }
            }
        }
        TimeEntry("Time of day", settings.summaryTime) { vm.set { copy(summaryTime = it) } }
        Toggle("Notify if there are no events", settings.notifyIfEmpty) { vm.set { copy(notifyIfEmpty = it) } }
        Toggle("Sound and vibration", settings.summarySound) { vm.set { copy(summarySound = it) } }
    }
}

/** Shown as a settings page and as the sheet behind the timetable's overflow button. */
@Composable
fun TimetableSettings(vm: PlannerViewModel, nav: Nav) {
    val context = LocalContext.current
    val settings = vm.settings
    val planner = vm.planner
    var menu by remember { mutableStateOf<Pair<Long, String>?>(null) }
    var sharing by remember { mutableStateOf<Long?>(null) }
    var deleting by remember { mutableStateOf<Pair<Long, String>?>(null) }
    var incoming by remember { mutableStateOf<SharedTimetable?>(null) }
    var message by remember { mutableStateOf("") }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        message = ""
        incoming = runCatching { readTimetable(context, uri) }
            .onFailure { message = "That file is not a shared timetable" }
            .getOrNull()
    }

    Label("Timetables")
    Section {
        planner.timetables.forEach { (id, name) ->
            val current = id == planner.timetableId && planner.timetable != null
            Entry(
                name,
                leading = {
                    Icon(
                        if (current) Icons.Default.CheckCircle else Icons.Outlined.Circle, if (current) "Default" else null,
                        tint = if (current) MaterialTheme.colorScheme.primary else muted,
                    )
                },
                onClick = { vm.edit { switchTimetable(id) } },
            ) {
                IconButton({ menu = id to name }) { Icon(Icons.Default.MoreVert, "Options for $name") }
            }
        }
        Entry("Add Timetable", icon = Icons.Default.AddCircle, onClick = {
            nav.push(Route.TimetableSetup(NEW_TIMETABLE))
        })
        Entry("Import timetable", "Add one from a shared file", icon = Icons.Outlined.FileDownload, onClick = {
            open.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
        })
    }
    if (message.isNotEmpty()) Text(message, Modifier.padding(8.dp), color = MaterialTheme.colorScheme.primary)

    Label("Layout")
    Section {
        Row(Modifier.fillMaxWidth()) {
            listOf(Triple("Week", false, Icons.Outlined.CalendarViewWeek), Triple("Day", true, Icons.Outlined.CalendarViewDay)).forEach { (title, day, icon) ->
                val selected = settings.dayLayout == day
                val tint = if (selected) MaterialTheme.colorScheme.primary else muted
                Column(
                    Modifier.weight(1f).clickable(onClickLabel = "Use $title layout") { vm.set { copy(dayLayout = day) } }.padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(icon, null, Modifier.size(64.dp), tint = tint)
                    FilterChip(
                        selected, { vm.set { copy(dayLayout = day) } }, { Text(title) },
                        shape = CircleShape,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    )
                }
            }
        }
    }

    Label("Calendar")
    Section {
        Entry("Holidays", onClick = { nav.push(Route.SettingsPage(Page.Holidays)) }) { Chevron() }
        Pick("Start of week", Icons.Outlined.Today, (0..7).toList(), settings.weekStart, { if (it == 0) "Automatic" else dayName(it) }, named = true) {
            vm.set { copy(weekStart = it) }
        }
    }
    Label("Advanced")
    Section {
        Toggle("Show classrooms", settings.showClassrooms) { vm.set { copy(showClassrooms = it) } }
        Toggle("Show Saturday", settings.showSaturday) { vm.set { copy(showSaturday = it) } }
        Toggle("Show Sunday", settings.showSunday) { vm.set { copy(showSunday = it) } }
    }
    Section {
        TimeEntry("Default class start time", settings.defaultStart) { vm.set { copy(defaultStart = it) } }
        Pick("Default class duration", Icons.Outlined.Timelapse, listOf(30, 40, 45, 50, 55, 60, 75, 90, 120), settings.defaultDuration, { "$it minutes" }, named = true) {
            vm.set { copy(defaultDuration = it) }
        }
        Pick("Rotation days", Icons.Outlined.Repeat, listOf(false, true), settings.letteredDays, { if (it) "Lettered" else "Numbered" }, named = true) {
            vm.set { copy(letteredDays = it) }
        }
    }

    menu?.let { (id, name) ->
        Dialog({ menu = null }) {
            Section {
                Entry("Set as default", icon = Icons.Default.CheckCircle, onClick = {
                    menu = null
                    vm.edit { switchTimetable(id) }
                })
                Entry("Share", icon = Icons.Outlined.GroupAdd, onClick = {
                    menu = null
                    sharing = id
                })
                Entry("Edit", icon = Icons.Outlined.Edit, onClick = {
                    menu = null
                    nav.push(Route.TimetableSetup(id))
                })
                Entry("Delete", icon = Icons.Outlined.Delete, onClick = {
                    menu = null
                    deleting = id to name
                })
            }
        }
    }
    sharing?.let { ShareSheet(vm, it) { sharing = null } }
    deleting?.let { (id, name) ->
        Confirm("Delete $name?", "Its classes are deleted.", "Delete", { deleting = null }) { vm.edit { removeTimetable(id) } }
    }
    incoming?.let { shared ->
        Confirm(
            "Import ${shared.name}?",
            "Adds ${shared.lessons.size} classes as a new timetable. Nothing you already have is changed.",
            "Import", { incoming = null },
        ) {
            vm.edit { importTimetable(shared) }
            message = "Imported ${shared.name}"
        }
    }
}

@Composable
private fun Terms(vm: PlannerViewModel, nav: Nav) {
    Text("Configure your terms or give them custom names (optional)", Modifier.padding(8.dp), color = muted)
    Section {
        if (vm.planner.terms.isEmpty()) Entry("No terms", placeholder = true)
        vm.planner.terms.forEach { term ->
            val dates = listOfNotNull(term.start?.let(::formatDate), term.end?.let(::formatDate)).joinToString(" – ")
            Entry(term.name, dates.ifEmpty { "Not set" }, icon = Icons.Outlined.DateRange, onClick = { nav.edit(term) })
        }
    }
}

@Composable
private fun Holidays(vm: PlannerViewModel, nav: Nav) {
    if (vm.planner.holidays.isEmpty()) Empty(Icons.Outlined.BeachAccess, "No holidays", "Classes are hidden during holidays")
    else Section {
        vm.planner.holidays.sortedBy { it.start }.forEach {
            Entry(it.name, "${formatDate(it.start)} – ${formatDate(it.end)}", icon = Icons.Outlined.BeachAccess, onClick = { nav.edit(it) })
        }
    }
}

@Composable
private fun Backup(vm: PlannerViewModel) {
    val context = LocalContext.current
    var message by remember { mutableStateOf("") }
    var restoring by remember { mutableStateOf<Backup?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        message = runCatching { writeBackup(context, vm.store, context.contentResolver.openOutputStream(uri, "wt")!!) }
            .fold({ "Backup saved" }, { "Backup failed: ${it.message}" })
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // Read it fully before asking, so a wrong file can never replace good data.
        restoring = runCatching { readBackup(context, uri) }
            .onFailure { message = "That file is not a Student Planner backup" }
            .getOrNull()
    }
    Section {
        Entry("Backup now", "Save everything, including recordings and attachments, to a file", icon = Icons.Outlined.Backup, onClick = {
            save.launch("student-planner-${LocalDate.now()}.zip")
        })
        Entry("Restore from backup", "Restoring overwrites your local data", icon = Icons.Outlined.Restore, onClick = {
            open.launch(arrayOf("application/zip", "application/json", "application/octet-stream"))
        })
    }
    Text("Save the file to Google Drive or another cloud app to keep a copy off this phone.", Modifier.padding(8.dp), color = muted)
    if (message.isNotEmpty()) Text(message, Modifier.padding(8.dp), color = MaterialTheme.colorScheme.primary)
    restoring?.let { backup ->
        Confirm("Restore this backup?", "Restoring from a previous backup will overwrite your local data.", "Restore", { restoring = null }) {
            backup.apply(context)
            vm.replace(backup.store)
            message = "Backup restored"
        }
    }
}

@Composable
private fun Look(vm: PlannerViewModel) {
    val settings = vm.settings
    if (Build.VERSION.SDK_INT >= 31) Section {
        Toggle("Use system colors", settings.systemColors) { vm.set { copy(systemColors = it) } }
    }
    Section {
        themes.forEachIndexed { i, (name, color) ->
            Entry(name, leading = { Dot(color, 20) }, onClick = { vm.set { copy(theme = i, systemColors = false) } }) {
                if (settings.theme == i && !settings.systemColors) Icon(Icons.Default.CheckCircle, "Selected", tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun Advanced(vm: PlannerViewModel, nav: Nav) {
    val settings = vm.settings
    Section {
        Pick(
            "Tab at launch", Icons.Outlined.Home, Screen.entries.take(8).map { it.name }, settings.startTab, { it }, named = true,
        ) { vm.set { copy(startTab = it) } }
        Entry(
            "Grading systems", gradeScale(settings.gradingSystem).name,
            icon = Icons.Outlined.EmojiEvents, onClick = { nav.push(Route.SettingsPage(Page.Grading)) },
        ) { Chevron() }
    }
}

@Composable
private fun Grading(vm: PlannerViewModel) {
    var asking by remember { mutableStateOf<GradeScale?>(null) }
    val selected = gradeScale(vm.settings.gradingSystem)
    Section {
        gradeScales.forEach { scale ->
            Entry(
                scale.name, if (scale.letters) "Modifiers allowed (+ or -)" else "Decimals allowed",
                leading = { RadioButton(scale == selected, null) },
                onClick = { if (scale != selected) asking = scale },
            )
        }
    }
    asking?.let { scale ->
        Confirm("Do you want to select this grading system?", "Your grades will be converted automatically", "Select", { asking = null }) {
            vm.set { copy(gradingSystem = scale.key) }
        }
    }
}

// ---- Timetable setup ----

private const val NEW_TIMETABLE = -1L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimetableSetup(vm: PlannerViewModel, id: Long?, close: () -> Unit) {
    // Null is the live timetable; an id can also name one that is set aside, edited in place.
    val other = vm.planner.saved.firstOrNull { it.id == id }
    val new = id == NEW_TIMETABLE // added on Save, so backing out leaves nothing behind
    val old = if (new) null else other?.config ?: vm.planner.timetable
    var mode by remember { mutableStateOf(old?.mode ?: RepeatMode.Weekly) }
    var cycle by remember { mutableStateOf(old?.cycle ?: 2) }
    var periods by remember { mutableStateOf(old?.periods ?: false) }
    var anchor by remember { mutableStateOf(old?.anchor ?: LocalDate.now()) }
    var name by remember { mutableStateOf(if (new) "Timetable ${vm.planner.timetables.size + 1}" else other?.name ?: vm.planner.timetableName) }
    val orphaned = old != null && old.mode != mode && (other?.lessons ?: vm.planner.lessons).isNotEmpty()

    @Composable
    fun Choice(title: String, selected: Boolean, detail: String = "", onClick: () -> Unit) =
        Entry(title, detail, leading = { RadioButton(selected, null) }, onClick = onClick)

    Form(
        "Timetable", close, valid = true, delete = null,
        save = {
            val length = if (mode == RepeatMode.Cycle) cycle.coerceIn(2, 4) else cycle
            val config = TimetableConfig(mode, length, periods, anchor)
            vm.edit {
                if (new) addTimetable().let { it.copy(timetable = config, timetableName = name.trim().ifEmpty { it.timetableName }) }
                else if (other == null) copy(timetable = config, timetableName = name.trim().ifEmpty { timetableName })
                else copy(saved = saved.map { if (it.id == other.id) it.copy(config = config, name = name.trim().ifEmpty { it.name }) else it })
            }
            close()
        },
    ) {
        Section { Input(name, "Timetable name") { name = it } }
        Label("Timetable is repeated")
        Section {
            Choice("Every week", mode == RepeatMode.Weekly) { mode = RepeatMode.Weekly }
            Choice("Every 2, 3, or 4 weeks", mode == RepeatMode.Cycle) {
                mode = RepeatMode.Cycle
                cycle = cycle.coerceIn(2, 4)
            }
            Choice("Numbered or lettered day", mode == RepeatMode.Rotation) { mode = RepeatMode.Rotation }
        }
        if (mode != RepeatMode.Weekly) Section {
            val cycleMode = mode == RepeatMode.Cycle
            Pick(
                if (cycleMode) "Weeks in the cycle" else "Rotation days", Icons.Outlined.Repeat,
                if (cycleMode) (2..4).toList() else (2..10).toList(), cycle, { if (cycleMode) "$it weeks" else "$it days" },
            ) { cycle = it }
            DateEntry(if (cycleMode) "Week 1 starts" else "Day 1 is", anchor) { anchor = it }
        }
        Label("Time of classes")
        Section {
            Choice("Recommended", !periods, "e.g. 8:00 → 9:00") { periods = false }
            Choice("Period", periods, "e.g. 2nd period → 4th period") { periods = true }
        }
        if (orphaned) Text(
            "Check your classes after saving: their days may no longer mean the same thing.",
            Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error,
        )
    }
}

// ---- Widgets ----

/** All the widgets in one place: some launchers only show one at a time, so they are easy to miss. */
@Composable
private fun WidgetList() {
    val context = LocalContext.current
    val manager = AppWidgetManager.getInstance(context)
    val canPin = manager.isRequestPinAppWidgetSupported
    Section {
        listOf(
            Triple("Timetable Combo", "Your next class and today's timetable", ComboWidget::class.java),
            Triple("Timetable Day", "One day's classes, with arrows to change day", DayWidget::class.java),
            Triple("Timetable Up Next", "The classes coming up", UpNextWidget::class.java),
            Triple("Agenda List", "Homework, exams and reminders", AgendaListWidget::class.java),
            Triple("Agenda Week", "A week of your agenda", AgendaWeekWidget::class.java),
        ).forEach { (name, detail, widget) ->
            Entry(name, detail) {
                if (canPin) TextButton({ manager.requestPinAppWidget(ComponentName(context, widget), null, null) }) { Text("Add") }
            }
        }
    }
    if (!canPin) Text("This home screen can't add widgets from an app. Long-press it, choose Widgets, then Student Planner.", Modifier.padding(12.dp))
}

// ---- Help ----

@Composable
fun HelpScreen() {
    val context = LocalContext.current
    Column(Modifier.verticalScroll(rememberScrollState()).padding(listPadding)) {
        Label("Getting started")
        Section {
            Entry("Add homework, exams or reminders", "Tap + on Overview, Agenda or Calendar")
            Entry("Build your timetable", "Open Timetable, tap + and create it, then add classes")
            Entry("Several timetables", "Settings › Timetable and Calendar › Add Timetable. Pick the one to use from the timetable screen")
            Entry("Track grades", "Add a subject, then add grades to it. Pick the scale in Settings › Advanced")
            Entry("Record lectures", "Recordings keeps recording while the screen is off. Stop it from the notification or the app")
            Entry("Home screen widgets", "Settings › Home screen widgets, then tap Add")
            Entry("Keep your data safe", "Settings › Backup and restore saves everything to one file")
        }
        Label("Feedback")
        Section {
            Entry("Send feedback", "Opens your email app", icon = Icons.Outlined.Email, onClick = {
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).putExtra(Intent.EXTRA_SUBJECT, "Student Planner feedback")
                    )
                }
            })
        }
    }
}

// ---- First run ----

@Composable
fun Onboarding(vm: PlannerViewModel) {
    var step by remember { mutableStateOf(0) }
    var editing by remember { mutableStateOf<Item?>(null) }
    val nav = remember { Nav(Screen.Overview) }
    val (granted, request) = rememberNotificationRequest()
    BackHandler(enabled = step > 0) { step-- }

    // The terms step opens the ordinary term form.
    editing?.let { item ->
        Editor(item, vm) { editing = null }
        BackHandler { editing = null }
        return
    }
    fun finish() = vm.set { copy(onboarded = true) }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp).verticalScroll(rememberScrollState())) {
        val (icon, title, text) = when (step) {
            0 -> Triple(Icons.Outlined.Book, "Student Planner", "Welcome! We will walk you through how to configure the app for the first time.")
            1 -> Triple(Icons.Outlined.Tune, "Choose your settings", "Set things up now, or get going fast with the recommended settings. You can change them at any time.")
            2 -> Triple(Icons.Outlined.DateRange, "Terms", "Configure your terms or give them custom names (optional)")
            3 -> Triple(Icons.Outlined.Notifications, "Notifications", "Get reminders for classes, homework and exams")
            else -> Triple(Icons.Outlined.CheckCircle, "You're all set", "Add your subjects and timetable to get started.")
        }
        Icon(icon, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
        Text(title, Modifier.padding(top = 24.dp), style = MaterialTheme.typography.headlineMedium)
        Text(text, Modifier.padding(vertical = 16.dp), color = muted)
        when (step) {
            2 -> Section {
                vm.planner.terms.forEach { term -> Entry(term.name, onClick = { editing = term }) }
                Entry("Add new term", icon = Icons.Default.Add, onClick = { editing = Term(name = "Term ${vm.planner.terms.size + 1}") })
            }
            3 -> {
                Notifications(vm)
                if (!granted) Button(request, Modifier.padding(top = 8.dp)) { Text("Allow notifications") }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (step == 1) TextButton({ finish() }) { Text("Configure later") }
            Button({ if (step == 4) finish() else step++ }) {
                Text(
                    when (step) {
                        0 -> "Let's get started"
                        1 -> "Configure now"
                        4 -> "Finish"
                        else -> "Next"
                    }
                )
            }
        }
    }
}
