@file:OptIn(ExperimentalMaterial3Api::class)

package com.example.studentplanner

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Today
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

enum class Screen(val title: String, val icon: ImageVector) {
    Overview("Overview", Icons.Outlined.Home),
    Agenda("Agenda", Icons.Outlined.Book),
    Calendar("Calendar", Icons.Outlined.CalendarToday),
    Timetable("Timetable", Icons.Outlined.TableChart),
    Grades("Grades", Icons.Outlined.EmojiEvents),
    Subjects("Subjects", Icons.Outlined.School),
    Attendance("Attendance", Icons.Outlined.EventAvailable),
    Teachers("Teachers", Icons.Outlined.Person),
    Recordings("Recordings", Icons.Outlined.Mic),
    Help("Help and feedback", Icons.Outlined.HelpOutline),
    Settings("Settings", Icons.Outlined.Settings),
}

sealed interface Route {
    data class Tab(val screen: Screen) : Route
    data class Edit(val item: Item) : Route
    data class SubjectDetail(val id: Long) : Route
    data class SettingsPage(val page: Page) : Route
    data object Pictures : Route
    data class TimetableSetup(val id: Long? = null) : Route
    data class Ai(val creating: Boolean) : Route
    data object AiTasks : Route
}

class Nav(start: Screen) {
    private val stack = mutableStateListOf<Route>(Route.Tab(start))
    val current get() = stack.last()
    val canPop get() = stack.size > 1
    val depth get() = stack.size

    fun push(route: Route) = stack.add(route)
    fun edit(item: Item) = push(Route.Edit(item))
    fun pop() {
        if (canPop) stack.removeAt(stack.lastIndex)
    }

    fun tab(screen: Screen) {
        stack.clear()
        stack.add(Route.Tab(screen))
    }
}

/** State shared by screens that should survive moving between them. */
class UiState {
    var date by mutableStateOf(LocalDate.now())
    var term by mutableStateOf(0L)
}

class MainActivity : ComponentActivity() {
    private val vm by viewModels<PlannerViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        schedule(this, vm.store)
        setContent {
            // The recording service saves on its own, even with this screen closed.
            LaunchedEffect(Recorder.saved) { vm.reload() }
            PlannerTheme(vm.settings) {
                Surface(Modifier.fillMaxSize()) {
                    if (vm.settings.onboarded) App(vm) else Onboarding(vm)
                }
            }
        }
    }
}

@Composable
private fun App(vm: PlannerViewModel) {
    val nav = remember { Nav(Screen.entries.firstOrNull { it.name == vm.settings.startTab } ?: Screen.Overview) }
    val ui = remember { UiState() }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val chats = remember { mutableMapOf<Boolean, AiChats>() }
    remember { AiMemoryStore.init(context) }
    // On start: tidy up an installed update's leftover file, then look for a newer release.
    LaunchedEffect(Unit) {
        Updates.cleanUp(context)
        Updates.check(context, popupIfNew = true)
    }
    if (Updates.popup) AlertDialog(
        onDismissRequest = { Updates.popup = false },
        title = { Text("Update available") },
        text = { Text("Student Planner ${Updates.release?.version?.trimStart('v', 'V')} is available. You have ${Updates.current(context)}.") },
        confirmButton = { TextButton({ Updates.popup = false; nav.push(Route.SettingsPage(Page.Update)) }) { Text("Show update") } },
        dismissButton = { TextButton({ Updates.popup = false }) { Text("Ignore") } },
    )
    BackHandler(enabled = nav.canPop) { nav.pop() }

    // Deeper screens slide in from the right and back out again; side menu screens cross-fade.
    AnimatedContent(
        nav.depth to nav.current,
        transitionSpec = {
            val from = initialState.first
            val to = targetState.first
            val move = when {
                to > from -> slideInHorizontally { it / 4 } + fadeIn() togetherWith fadeOut()
                to < from -> fadeIn() togetherWith slideOutHorizontally { it / 4 } + fadeOut()
                else -> fadeIn() togetherWith fadeOut()
            }
            move.apply { targetContentZIndex = to.toFloat() }
        },
        label = "screen",
    ) { (_, route) ->
        // A screen on its way out must not take a second tap, or Save could run twice.
        val leaving = transition.targetState == EnterExitState.PostExit
        Surface(
            Modifier.fillMaxSize().pointerInput(leaving) {
                if (leaving) awaitPointerEventScope {
                    while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            }
        ) {
            when (route) {
                is Route.Tab -> Shell(vm, nav, ui, route.screen)
                is Route.Edit -> Editor(route.item, vm, fromPhoto = { nav.pop(); nav.push(Route.AiTasks) }, close = nav::pop)
                is Route.SubjectDetail -> SubjectDetail(vm, nav, ui, route.id)
                is Route.SettingsPage -> SettingsPage(vm, nav, route.page)
                Route.Pictures -> PicturesScreen(vm, nav)
                is Route.TimetableSetup -> TimetableSetup(vm, route.id, nav::pop)
                Route.AiTasks -> AiTasksScreen(vm, nav)
                is Route.Ai -> AiScreen(vm, nav, chats.getOrPut(route.creating) { AiChats(scope, route.creating, java.io.File(context.filesDir, "ai-chats")) })
            }
        }
    }
}

/** Share and overflow, as on the reference app's timetable. */
@Composable
private fun TimetableActions(vm: PlannerViewModel, nav: Nav) {
    var sharing by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    var ai by remember { mutableStateOf(false) }
    Box {
        IconButton({ ai = true }) { Icon(Icons.Outlined.AutoAwesome, "AI") }
        DropdownMenu(ai, { ai = false }) {
            listOf(
                Triple("Create timetable with AI", Icons.Outlined.AutoAwesome, true),
                Triple("Chat with AI", Icons.Outlined.Forum, false),
            ).forEach { (title, icon, creating) ->
                DropdownMenuItem({ Text(title) }, {
                    ai = false
                    nav.push(Route.Ai(creating))
                }, leadingIcon = { Icon(icon, null) })
            }
        }
    }
    IconButton({ if (vm.planner.timetable == null) options = true else sharing = true }) { Icon(Icons.Outlined.GroupAdd, "Share timetable") }
    IconButton({ options = true }) { Icon(Icons.Default.MoreVert, "Timetable settings") }
    if (sharing) ShareSheet(vm, vm.planner.timetableId) { sharing = false }
    if (options) ModalBottomSheet(onDismissRequest = { options = false }, modifier = Modifier.statusBarsPadding(), sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 12.dp)) {
            Text("Settings", Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleLarge)
            TimetableSettings(vm, nav)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Shell(vm: PlannerViewModel, nav: Nav, ui: UiState, screen: Screen) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    BackHandler(enabled = screen != Screen.Overview) { nav.tab(Screen.Overview) }
    BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }

    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = drawer.isOpen,
        drawerContent = {
            ModalDrawerSheet {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp)) {
                    Text(
                        "Student Planner", Modifier.padding(16.dp),
                        style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary,
                    )
                    HorizontalDivider()
                    Screen.entries.forEach {
                        if (it == Screen.Grades || it == Screen.Help) HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        NavigationDrawerItem(
                            label = { Text(it.title) },
                            icon = { Icon(it.icon, null) },
                            selected = it == screen,
                            onClick = {
                                scope.launch {
                                    drawer.close()
                                    nav.tab(it)
                                }
                            },
                        )
                    }
                }
            }
        },
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            when (screen) {
                                Screen.Agenda, Screen.Timetable -> ui.date.format(DateTimeFormatter.ofPattern("MMMM"))
                                Screen.Calendar -> ui.date.format(DateTimeFormatter.ofPattern("MMMM yyyy"))
                                else -> screen.title
                            }
                        )
                    },
                    navigationIcon = {
                        IconButton({ scope.launch { drawer.open() } }) { Icon(Icons.Default.Menu, "Menu") }
                    },
                    actions = {
                        if (screen == Screen.Agenda || screen == Screen.Calendar || screen == Screen.Timetable) {
                            IconButton({ ui.date = LocalDate.now() }) { Icon(Icons.Default.Today, "Today") }
                        }
                        when (screen) {
                            Screen.Agenda -> AgendaOptions(vm, nav)
                            Screen.Timetable -> TimetableActions(vm, nav)
                            Screen.Grades -> GradesOptions(nav)
                            else -> {}
                        }
                    },
                )
            },
        ) { inner ->
            Box(Modifier.padding(inner)) {
                when (screen) {
                    Screen.Overview -> OverviewScreen(vm, nav)
                    Screen.Agenda -> AgendaScreen(vm, nav, ui)
                    Screen.Calendar -> CalendarScreen(vm, nav, ui)
                    Screen.Timetable -> TimetableScreen(vm, nav, ui)
                    Screen.Grades -> GradesScreen(vm, nav, ui)
                    Screen.Subjects -> SubjectsScreen(vm, nav, ui)
                    Screen.Attendance -> AttendanceScreen(vm, nav)
                    Screen.Teachers -> TeachersScreen(vm, nav)
                    Screen.Recordings -> RecordingsScreen(vm)
                    Screen.Help -> HelpScreen()
                    Screen.Settings -> SettingsScreen(nav)
                }
            }
        }
    }
}
