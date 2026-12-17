package com.example.studentplanner

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Photo or PDF in, a checklist of homework and exams out. Nothing is added until the user presses Add. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiTasksScreen(vm: PlannerViewModel, nav: Nav) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val config = remember { AiKeys.load(context) }
    var file by remember { mutableStateOf<AiFile?>(null) }
    var note by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<FoundTask>>(emptyList()) }
    var remark by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        reading = true; message = null
        scope.launch {
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Picture"
            runCatching { withContext(Dispatchers.IO) { readAiFile(context, uri, name) } }
                .onSuccess { file = it; found = emptyList() }
                .onFailure {
                    android.util.Log.w("StudentPlanner", "Could not read the picked file", it)
                    message = "That file could not be read. Pick an image or a PDF."
                }
            reading = false
        }
    }

    fun find() {
        val picked = file ?: return
        busy = true; message = null; found = emptyList()
        val subjects = vm.planner.subjects
        job = scope.launch {
            try {
                val prompt = tasksSystemPrompt(subjects) + AiMemoryStore.block()
                val text = "Here is my picture." + if (note.isNotBlank()) "\nMy note: ${note.trim()}" else ""
                val reply = withContext(Dispatchers.IO) { askAi(config, prompt, listOf(AiMessage(true, text, picked.pages))) }
                val (list, remarks) = parseTasks(reply, subjects)
                found = list; remark = remarks
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: AiError) {
                message = e.message
            } catch (e: Exception) {
                message = e.message ?: "Something went wrong."
            }
            busy = false
        }
    }

    val chosen = found.count { it.selected }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Homework from a photo") },
                navigationIcon = { IconButton(nav::pop) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = { IconButton({ nav.push(Route.SettingsPage(Page.AI)) }) { Icon(Icons.Outlined.Settings, "AI settings") } },
            )
        },
        bottomBar = {
            if (found.isNotEmpty()) Button(
                {
                    vm.edit {
                        // A subject the picture named that the planner doesn't have yet is created, so the task is filed under it.
                        found.filter { it.selected }.fold(this) { planner, f ->
                            val name = f.subjectName.trim()
                            var next = planner
                            var subjectId = f.subjectId
                            if (subjectId == 0L && name.isNotEmpty()) {
                                subjectId = next.subjects.firstOrNull { it.name.equals(name, true) }?.id ?: run {
                                    next = next.copy(subjects = next.subjects.save(Subject(name = name, color = colorPack[next.subjects.size * 3 % colorPack.size][1])) { copy(id = it) })
                                    next.subjects.last().id
                                }
                            }
                            next.copy(tasks = next.tasks.save(f.toTask().copy(subjectId = subjectId)) { copy(id = it) })
                        }
                    }
                    nav.pop()
                },
                Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp), enabled = chosen > 0,
            ) { Text(if (chosen == 1) "Add 1 task" else "Add $chosen tasks") }
        },
    ) { inner ->
        LazyColumn(Modifier.padding(inner).fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (!config.ready) item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Choose an AI provider and add its key first. To read a picture, pick a model that can see images.")
                    Button({ nav.push(Route.SettingsPage(Page.AI)) }) { Text("Open AI settings") }
                }
            }
            if (config.ready) item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "Take or pick a photo of a homework list, assignment sheet, diary page or exam schedule. I will list what is due; you choose what to add.",
                        color = muted,
                    )
                    FilledTonalButton({ picker.launch(arrayOf("image/*", "application/pdf")) }, Modifier.fillMaxWidth(), enabled = !busy && !reading) {
                        Icon(Icons.Outlined.AddPhotoAlternate, null); Spacer(Modifier.width(8.dp))
                        Text(if (reading) "Reading…" else if (file == null) "Choose photo or PDF" else "Choose another")
                    }
                    file?.let {
                        AssistChip({}, { Text("${it.name} · ${it.pages.size} page${if (it.pages.size == 1) "" else "s"}") }, leadingIcon = { Icon(Icons.Outlined.Image, null, Modifier.size(18.dp)) })
                    }
                    OutlinedTextField(
                        note, { note = it }, Modifier.fillMaxWidth(), label = { Text("Note (optional)") },
                        placeholder = { Text("For example: only Maths and Physics") }, maxLines = 3,
                    )
                    if (busy) Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp)); Text("Reading your picture. This can take a minute.", Modifier.weight(1f))
                        TextButton({ job?.cancel(); busy = false }) { Text("Stop") }
                    } else Button(::find, Modifier.fillMaxWidth(), enabled = file != null && !reading) { Text(if (found.isEmpty()) "Find homework and exams" else "Find again") }
                    message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (found.isNotEmpty() && remark.isNotBlank()) Text("Check this: $remark", color = muted)
                }
            }
            itemsIndexed(found) { index, item ->
                val subject = vm.planner.subject(item.subjectId)?.name ?: item.subjectName.takeIf { it.isNotEmpty() }?.let { "$it (new subject)" } ?: "No subject"
                Entry(
                    item.title,
                    listOfNotNull(item.type.name, subject, item.time?.let(::formatTime), item.note.ifEmpty { null }).joinToString(" · "),
                    leading = { Checkbox(item.selected, { found = found.toMutableList().also { it[index] = item.copy(selected = !item.selected) } }) },
                    onClick = {
                        // Tap to cycle Homework, Exam, Reminder.
                        val next = TaskType.entries[(item.type.ordinal + 1) % TaskType.entries.size]
                        found = found.toMutableList().also { it[index] = item.copy(type = next) }
                    },
                ) {
                    val picker = LocalContext.current
                    TextButton({
                        android.app.DatePickerDialog(picker, { _, y, m, d ->
                            found = found.toMutableList().also { it[index] = item.copy(date = java.time.LocalDate.of(y, m + 1, d), guessed = false) }
                        }, item.date.year, item.date.monthValue - 1, item.date.dayOfMonth).show()
                    }) {
                        Text(if (item.guessed) "Pick date" else item.date.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM")), color = if (item.guessed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                    }
                }
            }
            if (found.isNotEmpty()) item { Text("Tap a task to switch between homework, exam and reminder. Tap the date to change it.", Modifier.padding(16.dp), color = muted) }
        }
    }
}
