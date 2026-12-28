@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.example.studentplanner

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

// ---- Settings › AI ----

@Composable
private fun Field(
    value: String, label: String, keyboard: KeyboardType = KeyboardType.Uri,
    transformation: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null, change: (String) -> Unit,
) = OutlinedTextField(
    value, change, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    label = { Text(label) }, singleLine = true, trailingIcon = trailing, visualTransformation = transformation,
    keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
)

@Composable
fun AiSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var config by remember { mutableStateOf(AiKeys.load(context)) }
    var reveal by remember { mutableStateOf(false) }
    var status by remember(config.active) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var models by remember { mutableStateOf<List<String>?>(null) }
    fun change(next: AiConfig) {
        config = next
        AiKeys.save(context, next)
    }
    val provider = config.active
    var memory by remember { mutableStateOf(false) }
    if (memory) MemorySheet { memory = false }

    Section {
        Entry(
            "AI memory", if (!AiMemoryStore.memory.enabled) "Off" else "${AiMemoryStore.memory.items.size} remembered. View, edit or delete",
            icon = Icons.Outlined.Psychology, onClick = { memory = true },
        ) { Chevron() }
    }
    Label("AI provider")
    Section {
        AiProvider.entries.forEach {
            Entry(
                it.label, if (it == AiProvider.Local) "No key, works offline" else if (config.keys[it].isNullOrBlank()) "" else "Key added",
                leading = { RadioButton(it == provider, null) }, onClick = { change(config.copy(active = it)) },
            )
        }
    }
    Label(provider.label)
    if (provider == AiProvider.Local) LocalPanel(config) { change(it) } else
    Section {
        if (provider == AiProvider.Custom) {
            Field(config.customUrl, "Endpoint link (https://…/v1)") { change(config.copy(customUrl = it)) }
        }
        Field(
            config.keys[provider].orEmpty(), if (provider == AiProvider.Custom) "API key (if the server needs one)" else "API key",
            KeyboardType.Password,
            if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
            trailing = {
                IconButton({ reveal = !reveal }) {
                    Icon(if (reveal) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (reveal) "Hide key" else "Show key")
                }
            },
        ) { change(config.copy(keys = config.keys + (provider to it))) }
        Field(config.models[provider] ?: provider.defaultModel, "Model") { change(config.copy(models = config.models + (provider to it))) }
        Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(
                {
                    busy = true
                    status = "Asking ${provider.label}…"
                    scope.launch {
                        val asked = config
                        runCatching { withContext(Dispatchers.IO) { listModels(asked) } }
                            .onSuccess {
                                status = "Connected. ${it.size} models available."
                                models = it
                            }
                            .onFailure { status = it.message ?: "Could not connect." }
                        busy = false
                    }
                },
                enabled = !busy && config.url.isNotEmpty() && (config.key.isNotEmpty() || provider == AiProvider.Custom),
            ) { Text("Test and choose model") }
            if (busy) CircularProgressIndicator(Modifier.padding(start = 12.dp).size(20.dp), strokeWidth = 2.dp)
        }
        if (status.isNotEmpty()) Text(status, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
    }
    if (provider != AiProvider.Local) Label("Reading files")
    if (provider != AiProvider.Local) Section {
        listOf(
            Triple(Reading.Auto, "Automatic", "Send pictures. If the model can't see images, read the text on this phone instead"),
            Triple(Reading.Ocr, "Read text on this phone", "Works with any model. Only the text leaves your phone, not the picture"),
            Triple(Reading.Images, "Send the pictures", "Needs a model that can see images"),
        ).forEach { (mode, title, detail) ->
            Entry(title, detail, leading = { RadioButton(config.reading == mode, null) }, onClick = { change(config.copy(reading = mode)) })
        }
    }
    Text(
        "Keys are encrypted and stay on this phone. They are never in backups or shared files. " +
            "What you upload or ask is sent to the provider you pick, and may cost money on your key. Chat with AI also sends your timetable, homework, grades and attendance (never phone numbers or emails). " +
            "Pictures and PDFs can be read on this phone as text, so even a model without image support can create a timetable. Text from a photo can contain mistakes, so check the result.",
        Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    models?.let { all ->
        var filter by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { models = null },
            confirmButton = { TextButton({ models = null }) { Text("Close") } },
            title = { Text("Choose a model") },
            text = {
                Column {
                    OutlinedTextField(filter, { filter = it }, label = { Text("Search") }, singleLine = true)
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(all.filter { it.contains(filter, true) }) {
                            Text(
                                it,
                                Modifier.fillMaxWidth().clickable {
                                    change(config.copy(models = config.models + (provider to it)))
                                    models = null
                                }.padding(vertical = 12.dp),
                            )
                        }
                    }
                }
            },
        )
    }
}

// ---- The AI chat screen ----

sealed interface ChatItem {
    data class Bot(val text: String) : ChatItem
    data class User(val text: String) : ChatItem
    data class Failed(val text: String) : ChatItem
    class Preview(val draft: AiDraft, added: Boolean = false) : ChatItem {
        var added by mutableStateOf(added)
    }
    /** The AI suggests keeping a fact; [status] is "pending" until the user answers, then "yes" or "no". */
    class Remember(val text: String, status: String = "pending") : ChatItem {
        var status by mutableStateOf(status)
    }
}

@Serializable private class SavedItem(
    val kind: String, val text: String = "", val draft: SharedTimetable? = null, val added: Boolean = false,
    val subjectLinks: Map<Long, Long> = emptyMap(), val teacherLinks: Map<Long, Long> = emptyMap(),
    val status: String = "",
)
@Serializable private class SavedTurn(val user: Boolean, val text: String)
@Serializable private class Saved(
    val items: List<SavedItem>, val history: List<SavedTurn>, val system: String?, val target: Long?,
    val prefs: AiPrefs?, val notes: List<String>, val title: String = "",
)

private val saver = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/**
 * One conversation. It lives with the app and is saved in [store], so it survives leaving the screen
 * and closing the app. Pictures are not saved: the model's own answers carry what it read from them.
 */
class AiSession(private val scope: CoroutineScope, val creating: Boolean, private val store: File, val id: String) {
    val items = mutableStateListOf<ChatItem>()
    /** Files attached and not yet sent. They go with the next message, whatever kind of chat this is. */
    val files = mutableStateListOf<AiFile>()
    var prefs by mutableStateOf<AiPrefs?>(null)

    /** The timetable being changed: set when editing one, and once a design has been added. */
    var target by mutableStateOf<Long?>(null)
    var busy by mutableStateOf(false)
        private set
    private var job: Job? = null
    private var system: String? = null

    /** Turns the model has answered. A failed or stopped request is not added, so turns stay in pairs. */
    private val history = mutableListOf<AiMessage>()
    val notes = mutableStateListOf<String>()

    /** True once there is a design to change. */
    val designed get() = creating && history.isNotEmpty()
    val editing get() = target != null

    init {
        runCatching {
            val saved = saver.decodeFromString<Saved>(store.readText())
            saved.items.forEach {
                items += when (it.kind) {
                    "bot" -> ChatItem.Bot(it.text)
                    "user" -> ChatItem.User(it.text)
                    "failed" -> ChatItem.Failed(it.text)
                    "remember" -> ChatItem.Remember(it.text, it.status.ifEmpty { "pending" })
                    else -> ChatItem.Preview(AiDraft(it.draft ?: return@forEach, it.text, it.subjectLinks, it.teacherLinks), it.added)
                }
            }
            saved.history.forEach { history += AiMessage(it.user, it.text) }
            system = saved.system; target = saved.target; prefs = saved.prefs; notes += saved.notes
        }
        if (items.isEmpty()) greet()
    }

    private fun greet() {
        items += ChatItem.Bot(
            if (creating) "Hi! Upload a screenshot or PDF of your timetable, or type your classes below. " +
                "I'll ask how you want it, then design it for you to check. You can also change the timetable you already have."
            else "Hi! Ask me about your timetable, homework, exams, grades or attendance. For example: what's due before Friday, or what do I need in Physics?"
        )
    }

    /** What the chat list shows: the first thing you said. */
    val title get() = (items.firstOrNull { it is ChatItem.User } as? ChatItem.User)?.text?.take(60) ?: "New chat"

    fun cancel() { job?.cancel() }

    fun save() {
        // A chat with only the greeting in it is not kept.
        if (items.size <= 1) { store.delete(); return }
        runCatching {
            store.writeText(saver.encodeToString(Saved(
                items.map {
                    when (it) {
                        is ChatItem.Bot -> SavedItem("bot", it.text)
                        is ChatItem.User -> SavedItem("user", it.text)
                        is ChatItem.Failed -> SavedItem("failed", it.text)
                        is ChatItem.Remember -> SavedItem("remember", it.text, status = it.status)
                        is ChatItem.Preview -> SavedItem("preview", it.draft.notes, it.draft.timetable, it.added, it.draft.subjectLinks, it.draft.teacherLinks)
                    }
                },
                history.map { SavedTurn(it.fromUser, it.text) }, system, target, prefs, notes.toList(), title,
            )))
        }
    }

    fun attach(picked: AiFile) {
        val room = MAX_PAGES - files.sumOf { it.pages.size }
        val used = picked.pages.take(maxOf(room, 0))
        if (used.isEmpty()) {
            items += ChatItem.Failed("I can read $MAX_PAGES pages at a time and that many are attached already. Send your message first, then attach more.")
            save()
            return
        }
        val skipped = picked.skipped + picked.pages.size - used.size
        files += AiFile(picked.name, used, skipped)
        if (!designed) history.clear()
        items += ChatItem.User("📎 ${picked.name}" + if (used.size > 1) " (${used.size} pages)" else "")
        items += ChatItem.Bot(
            (if (skipped > 0) "I can read $MAX_PAGES pages at a time, so the last $skipped are left out. " else "Got it. ") +
                when {
                    !creating -> "Now ask your question about it."
                    designed || editing -> "Tell me what to change or add using it."
                    else -> "Check the choices below, then press Create timetable."
                }
        )
        save()
    }

    private fun pagesToSend() = files.flatMap { it.pages }

    /** [local], when given, replaces the single request to the model (the on-device model works in small steps). */
    private fun run(config: AiConfig, system: String, turn: AiMessage, local: (() -> String)? = null, answer: (String) -> ChatItem) {
        busy = true
        job = scope.launch {
            try {
                val raw = withContext(Dispatchers.IO) { local?.invoke() ?: askAi(config, system, history + turn) }
                // In Chat with AI the model may end with "REMEMBER: fact"; that is offered to the user, not shown as text.
                val (reply, fact) = if (creating) raw to null else splitRemember(raw)
                val item = try { answer(reply) } catch (e: AiNote) { ChatItem.Bot(e.message.orEmpty()) }
                // Before a first design, a wordy answer is not kept, so Create can be pressed again with the file.
                if (item is ChatItem.Preview || creating.not() || editing) {
                    history += turn
                    history += AiMessage(false, reply)
                }
                items += item
                if (turn.images.isNotEmpty()) files.clear()
                if (fact != null && AiMemoryStore.memory.enabled && !AiMemoryStore.has(fact)) items += ChatItem.Remember(fact)
            } catch (e: AiError) {
                items += ChatItem.Failed(e.message.orEmpty())
            }
            busy = false
            save()
        }
    }

    /** Blocking. Reads the pictures as text, then asks the on-device model piece by piece. */
    private fun localCreate(config: AiConfig, prefs: AiPrefs, pages: List<String>, typed: List<String>): String {
        val text = if (pages.isEmpty()) typed.joinToString("\n") else Ocr.read(pages)
        val notes = if (pages.isEmpty()) emptyList() else typed
        return LocalPlan.create({ system, part -> askAi(config, system, listOf(AiMessage(true, part))) }, prefs, text, notes)
    }

    private fun localChange(config: AiConfig, prefs: AiPrefs, base: String, request: String, pages: List<String>): String {
        val extra = if (pages.isEmpty()) "" else "\nText from the attached file:\n" + Ocr.read(pages).take(1200)
        val reply = askAi(config, LocalPlan.changePrompt(prefs, base), listOf(AiMessage(true, request + extra)))
        return LocalPlan.applyCommands(base, reply, prefs)
    }

    fun stop() {
        job?.cancel()
        busy = false
        items += ChatItem.Bot("Stopped.")
        save()
    }

    /** Builds a new timetable from the file and notes. */
    fun create(config: AiConfig, prefs: AiPrefs, known: Planner) {
        val text = buildString {
            append(if (files.isEmpty()) "There is no file. Build the timetable from my description." else "Here is my timetable.")
            if (notes.isNotEmpty()) append("\nMy notes:\n" + notes.joinToString("\n") { "- $it" })
        }
        val prompt = (createSystemPrompt(prefs) + AiMemoryStore.block()).also { system = it }
        val pages = pagesToSend(); val typed = notes.toList()
        val onDevice: () -> String = { localCreate(config, prefs, pages, typed) }
        val local = if (config.active == AiProvider.Local) onDevice else null
        run(config, prompt, AiMessage(true, text, pagesToSend()), local) { ChatItem.Preview(parseDraft(it, prefs, known = known)) }
    }

    /** Starts changing the timetable the planner already has. */
    fun startEdit(planner: Planner) {
        val config = planner.timetable ?: return
        history.clear(); files.clear()
        target = planner.timetableId
        prefs = AiPrefs(planner.timetableName, config.mode, config.cycle, config.periods)
        system = editSystemPrompt(prefs!!, planner.toAiJson()) + AiMemoryStore.block()
        items += ChatItem.User("Edit \"${planner.timetableName}\"")
        items += ChatItem.Bot("What should I change? For example: move Maths to Friday, add a lab on Monday at 2 pm, change a room, or remove a subject. I'll show the result before anything is saved.")
        save()
    }

    /** A change to the design on screen, or to the timetable being edited. */
    fun requestChange(config: AiConfig, text: String, known: Planner) {
        val prefs = prefs ?: return
        items += ChatItem.User(text)
        val prompt = system ?: (createSystemPrompt(prefs) + AiMemoryStore.block()).also { system = it }
        val attached = if (files.isEmpty()) "" else "\nI attached another file. Use it for this change."
        val pages = pagesToSend()
        // The on-device model writes short commands, not the whole timetable.
        val base = history.lastOrNull { !it.fromUser && it.text.contains("\"classes\":[{") }?.text ?: if (editing) known.toAiJson() else null
        val local = if (config.active == AiProvider.Local && base != null) ({ localChange(config, prefs, base, text, pages) }) else null
        run(config, prompt, AiMessage(true, "Change request: $text$attached\nReply with the whole updated timetable as JSON.", pages), local) {
            ChatItem.Preview(parseDraft(it, prefs, known = known))
        }
        save()
    }

    fun ask(config: AiConfig, context: String, question: String) {
        items += ChatItem.User(question)
        run(config, chatSystemPrompt(context + AiMemoryStore.block()), AiMessage(true, question, pagesToSend())) { ChatItem.Bot(it) }
        save()
    }

    fun note(text: String) {
        notes += text
        items += ChatItem.User(text)
        items += ChatItem.Bot("Noted. Press Create timetable to build a new timetable from this, or keep telling me more.")
        save()
    }
}

class ChatEntry(val id: String, val title: String, val modified: Long)

/** All the saved chats of one kind. Each is its own file, so any can be reopened, and a request keeps running if you switch away. */
class AiChats(private val scope: CoroutineScope, val creating: Boolean, private val dir: File) {
    private val prefix = if (creating) "create" else "ask"
    private val open = mutableMapOf<String, AiSession>()
    var current by mutableStateOf(start())
        private set

    private fun file(id: String) = File(dir, "$prefix-$id.json")
    private fun session(id: String) = open.getOrPut(id) { AiSession(scope, creating, file(id), id) }
    private fun newId() = System.currentTimeMillis().toString()

    private fun start(): AiSession {
        dir.mkdirs()
        // The single history of the first version becomes one chat in the list.
        File(dir.parentFile, "ai-chat-$prefix.json").takeIf { it.exists() }?.renameTo(file("first"))
        val latest = dir.listFiles { f -> f.name.startsWith("$prefix-") }?.maxByOrNull { it.lastModified() }
        return session(latest?.nameWithoutExtension?.removePrefix("$prefix-") ?: newId())
    }

    fun newChat() { current = session(newId()) }
    fun select(id: String) { current = session(id) }

    fun delete(id: String) {
        open.remove(id)?.cancel()
        file(id).delete()
        if (current.id == id) newChat()
    }

    /** Saved chats, newest first. */
    fun entries(): List<ChatEntry> = (dir.listFiles { f -> f.name.startsWith("$prefix-") }.orEmpty()).mapNotNull { f ->
        val title = runCatching {
            saver.decodeFromString<Saved>(f.readText()).let { saved -> saved.title.ifBlank { saved.items.firstOrNull { it.kind == "user" }?.text.orEmpty().take(60) } }
        }.getOrNull() ?: return@mapNotNull null
        ChatEntry(f.nameWithoutExtension.removePrefix("$prefix-"), title.ifBlank { "Chat" }, f.lastModified())
    }.sortedByDescending { it.modified }
}

private fun fileName(context: android.content.Context, uri: Uri): String =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Timetable file"

@Composable
fun AiScreen(vm: PlannerViewModel, nav: Nav, chats: AiChats) {
    val session = chats.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val config = remember { AiKeys.load(context) }
    val list = rememberLazyListState()
    val focus = remember { FocusRequester() }
    var input by remember(session) { mutableStateOf("") }
    var reading by remember { mutableStateOf(false) }
    var showChats by remember { mutableStateOf(false) }
    var showMemory by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ChatEntry?>(null) }
    if (session.prefs == null) session.prefs = AiPrefs("Timetable ${vm.planner.timetables.size + 1}")

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        reading = true
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { readAiFile(context, uri, fileName(context, uri)) } }
                .onSuccess(session::attach)
                .onFailure {
                    android.util.Log.w("StudentPlanner", "Could not read the picked file", it)
                    session.items += ChatItem.Failed("That file could not be read. Pick an image or a PDF.")
                }
            reading = false
        }
    }
    val pick = { picker.launch(arrayOf("image/*", "application/pdf")) }

    fun send(text: String) {
        val message = text.trim()
        if (message.isEmpty() || session.busy) return
        input = ""
        when {
            !session.creating -> session.ask(config, vm.planner.describeForAi(vm.settings), message)
            session.designed || session.editing -> session.requestChange(config, message, vm.planner)
            else -> session.note(message)
        }
    }

    // Keep the newest message or card in view.
    LaunchedEffect(session.items.size, session.busy) { list.animateScrollToItem(session.items.size) }
    val newest = session.items.lastOrNull { it is ChatItem.Preview }

    if (showMemory) MemorySheet { showMemory = false }
    if (showChats) ModalBottomSheet({ showChats = false }) {
        val entries = remember(showChats, session.items.size) { chats.entries() }
        Text("Chats", Modifier.padding(horizontal = 24.dp, vertical = 4.dp), style = MaterialTheme.typography.titleLarge)
        Entry("New chat", icon = Icons.Outlined.Add, onClick = { chats.newChat(); showChats = false })
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            items(entries, key = { it.id }) { entry ->
                Entry(
                    entry.title,
                    android.text.format.DateUtils.getRelativeTimeSpanString(entry.modified).toString() + if (entry.id == session.id) " · open now" else "",
                    leading = { RadioButton(entry.id == session.id, null) },
                    onClick = { chats.select(entry.id); showChats = false },
                ) { IconButton({ deleting = entry }) { Icon(Icons.Outlined.Delete, "Delete chat") } }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
    deleting?.let { entry ->
        Confirm("Delete this chat?", "\"${entry.title}\" will be removed. Your timetables are not changed.", "Delete", { deleting = null }) {
            chats.delete(entry.id)
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (session.creating) "Create with AI" else "Chat with AI") },
                navigationIcon = { IconButton(nav::pop) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    if (session.items.size > 1) IconButton({ chats.newChat() }) { Icon(Icons.Outlined.Add, "New chat") }
                    IconButton({ showMemory = true }) { Icon(Icons.Outlined.Psychology, "AI memory") }
                    IconButton({ showChats = true }) { Icon(Icons.Outlined.History, "Chat history") }
                    IconButton({ nav.push(Route.SettingsPage(Page.AI)) }) { Icon(Icons.Outlined.Settings, "AI settings") }
                },
            )
        },
        bottomBar = {
            if (config.ready) Column(Modifier.navigationBarsPadding().imePadding()) {
              if (session.files.isNotEmpty()) FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                  session.files.toList().forEach { f ->
                      InputChip(
                          true, { session.files.remove(f) }, { Text(f.name.take(26)) },
                          leadingIcon = { Icon(Icons.Outlined.AttachFile, null, Modifier.size(18.dp)) },
                          trailingIcon = { Icon(Icons.Outlined.Close, "Remove ${f.name}", Modifier.size(18.dp)) },
                      )
                  }
              }
              Row(
                Modifier.fillMaxWidth().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                IconButton(pick, enabled = !session.busy) { Icon(Icons.Outlined.AttachFile, "Attach file") }
                OutlinedTextField(
                    input, { input = it }, Modifier.weight(1f).focusRequester(focus),
                    placeholder = {
                        Text(
                            if (!session.creating) "Ask a question"
                            else if (session.designed || session.editing) "What should change?" else "Add a note or describe classes"
                        )
                    },
                    shape = RoundedCornerShape(24.dp), maxLines = 4,
                )
                IconButton({ send(input) }, enabled = input.isNotBlank() && !session.busy) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
              }
            }
        },
    ) { inner ->
        LazyColumn(Modifier.padding(inner).fillMaxSize(), list, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(session.items) { item ->
                when (item) {
                    is ChatItem.Bot -> Bubble(item.text, false)
                    is ChatItem.User -> Bubble(item.text, true)
                    is ChatItem.Failed -> Bubble(item.text, false, error = true)
                    is ChatItem.Remember -> RememberCard(item) {
                        if (it) AiMemoryStore.add(item.text)
                        item.status = if (it) "yes" else "no"
                        session.save()
                    }
                    is ChatItem.Preview -> DraftCard(
                        item, latest = item === newest,
                        updating = session.target?.let { id -> vm.planner.timetables.firstOrNull { it.first == id }?.second },
                        add = {
                            vm.edit { importTimetable(item.draft.timetable) }
                            session.target = vm.planner.timetableId
                            item.added = true
                            session.items += ChatItem.Bot("Added. \"${vm.planner.timetableName}\" is now your current timetable. Tell me if you want to change anything else.")
                            session.save()
                        },
                        update = {
                            val id = session.target ?: return@DraftCard
                            vm.edit { replaceTimetable(id, item.draft) }
                            session.target = vm.planner.timetableId
                            item.added = true
                            session.items += ChatItem.Bot("Updated \"${vm.planner.timetableName}\". Tell me if you want to change anything else.")
                            session.save()
                        },
                        change = { focus.requestFocus() },
                        open = { nav.tab(Screen.Timetable) },
                    )
                }
            }
            item {
                when {
                    !config.ready -> Section {
                        Entry("Set up AI first", "Pick a provider, add your key and choose a model", icon = Icons.Outlined.Key)
                        Button({ nav.push(Route.SettingsPage(Page.AI)) }, Modifier.padding(horizontal = 16.dp)) { Text("Open AI settings") }
                    }
                    session.busy || reading -> Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(
                            if (reading) "Reading the file…" else if (session.creating) "Working on your timetable… this can take a few minutes." else "Thinking…",
                            Modifier.padding(horizontal = 12.dp).weight(1f),
                        )
                        if (session.busy) TextButton(session::stop) { Text("Stop") }
                    }
                    session.creating && session.editing && !session.designed -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Add a class: ", "Move a class: ", "Change the room of ", "Remove all ", "Swap ").forEach {
                            SuggestionChip({ input = it; focus.requestFocus() }, { Text(it.trim().trimEnd(':')) })
                        }
                    }
                    session.creating && !session.designed -> Setup(session, config, pick, vm.planner)
                    !session.creating -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("What's due this week?", "What's next today?", "What's my average?", "What do I need in an exam to reach my goal?", "How many classes have I missed?", "When am I free this week?").forEach {
                            SuggestionChip({ send(it) }, { Text(it) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RememberCard(item: ChatItem.Remember, answer: (Boolean) -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Psychology, null, Modifier.padding(end = 8.dp))
                Text(
                    when (item.status) {
                        "yes" -> "Remembered: ${item.text}"
                        "no" -> "Not saved: ${item.text}"
                        else -> "Remember this? ${item.text}"
                    },
                    Modifier.weight(1f),
                )
            }
            if (item.status == "pending") Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ answer(true) }) { Text("Remember") }
                OutlinedButton({ answer(false) }) { Text("No") }
            }
        }
    }
}

@Composable
private fun Bubble(text: String, mine: Boolean, error: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Surface(
            Modifier.widthIn(max = 300.dp), shape = RoundedCornerShape(18.dp),
            color = if (error) colors.errorContainer else if (mine) colors.primary else colors.surfaceContainerHighest,
            contentColor = if (error) colors.onErrorContainer else if (mine) colors.onPrimary else colors.onSurface,
        ) { Text(text, Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) }
    }
}

@Composable
private fun <T> Choices(title: String, options: List<Pair<T, String>>, selected: T, pick: (T) -> Unit) {
    Text(title, Modifier.padding(start = 16.dp, top = 8.dp), style = MaterialTheme.typography.labelLarge)
    FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) -> FilterChip(value == selected, { pick(value) }, { Text(label) }) }
    }
}

/** The questions asked before anything is created. */
@Composable
private fun Setup(session: AiSession, config: AiConfig, pick: () -> Unit, planner: Planner) {
    val prefs = session.prefs ?: return
    if (session.files.isEmpty() && session.notes.isEmpty()) {
        Button(pick, Modifier.fillMaxWidth()) {
            Icon(Icons.Outlined.UploadFile, null)
            Text("Upload screenshot or PDF", Modifier.padding(start = 8.dp))
        }
        if (planner.timetable != null) OutlinedButton({ session.startEdit(planner) }, Modifier.fillMaxWidth()) {
            Icon(Icons.Outlined.EditNote, null)
            Text("Edit \"${planner.timetableName}\" with AI", Modifier.padding(start = 8.dp))
        }
        return
    }
    Section {
        Field(prefs.name, "Timetable name", KeyboardType.Text) { session.prefs = prefs.copy(name = it) }
        Choices(
            "It repeats",
            listOf(RepeatMode.Weekly to "Every week", RepeatMode.Cycle to "2–4 weeks", RepeatMode.Rotation to "Numbered days"),
            prefs.mode,
        ) { session.prefs = prefs.copy(mode = it, cycle = if (it == RepeatMode.Rotation) 6 else 2) }
        if (prefs.mode != RepeatMode.Weekly) {
            val rotation = prefs.mode == RepeatMode.Rotation
            Choices(
                if (rotation) "How many days" else "How many weeks",
                (2..if (rotation) 10 else 4).map { it to "$it" }, prefs.cycle,
            ) { session.prefs = prefs.copy(cycle = it) }
        }
        Choices("Class times as", listOf(false to "Clock times", true to "Periods"), prefs.periods) { session.prefs = prefs.copy(periods = it) }
        Toggle("Include teachers", prefs.teachers) { session.prefs = prefs.copy(teachers = it) }
        Toggle("Include classrooms", prefs.rooms) { session.prefs = prefs.copy(rooms = it) }
        Button(
            {
                session.items += ChatItem.User("Create timetable")
                session.create(config, prefs, planner)
            },
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        ) { Text("Create timetable") }
        if (planner.timetable != null) TextButton({ session.startEdit(planner) }, Modifier.padding(horizontal = 8.dp)) {
            Text("Edit \"${planner.timetableName}\" instead")
        }
        Text(
            (if (config.reading == Reading.Ocr) "Reads ${if (session.files.isNotEmpty()) "your file on this phone and sends its text" else "nothing from a file;"} and your notes to " else "Sends ${if (session.files.isNotEmpty()) "your file and notes" else "your notes"} to ") + "${config.active.label} (${config.model}).",
            Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** The designed timetable: a day at a time, with the subjects and teachers it will add. */
@Composable
private fun DraftCard(
    item: ChatItem.Preview, latest: Boolean, updating: String?,
    add: () -> Unit, update: () -> Unit, change: () -> Unit, open: () -> Unit,
) {
    val timetable = item.draft.timetable
    val days = timetable.lessons.map { it.day }.distinct().sorted()
    var day by remember(timetable) { mutableIntStateOf(days.first()) }
    fun label(day: Int) = if (timetable.config.mode == RepeatMode.Rotation) "Day $day" else dayName(day)
    val teachers = timetable.teachers.associateBy { it.id }
    val subjects = timetable.subjects.associateBy { it.id }
    Section {
        Text(timetable.name, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.titleLarge)
        Text(
            "${timetable.lessons.size} classes · ${subjects.size} subjects · ${teachers.size} teachers",
            Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            days.forEach { FilterChip(it == day, { day = it }, { Text(label(it)) }) }
        }
        timetable.lessons.filter { it.day == day }.forEach { lesson ->
            val subject = subjects.getValue(lesson.subjectId)
            val detail = listOf(
                lesson.room.ifBlank { subject.room },
                teachers[lesson.teacherId.takeIf { it > 0 } ?: subject.teacherId]?.name.orEmpty(),
                if (lesson.week > 0) "week ${lesson.week}" else "",
            ).filter { it.isNotBlank() }.joinToString(" · ")
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp).clip(RoundedCornerShape(12.dp))
                    .background(Color(subject.color)).padding(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(subject.name, color = Color.White, fontWeight = FontWeight.Bold)
                    if (detail.isNotEmpty()) Text(detail, color = Color.White, style = MaterialTheme.typography.bodySmall)
                }
                Text("${formatTime(lesson.start)}\n${formatTime(lesson.end)}", color = Color.White, style = MaterialTheme.typography.bodySmall)
            }
        }
        Label("Subjects")
        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            timetable.subjects.forEach {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Dot(it.color)
                    Text(it.name, Modifier.padding(start = 6.dp))
                }
            }
        }
        if (teachers.isNotEmpty()) {
            Label("Teachers")
            Text(teachers.values.joinToString(", ") { it.name }, Modifier.padding(horizontal = 16.dp))
        }
        if (item.draft.notes.isNotBlank()) {
            Label("Check this")
            Text(item.draft.notes, Modifier.padding(horizontal = 16.dp))
        }
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (!latest) Text("An earlier version", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else if (item.added) Button(open, Modifier.fillMaxWidth()) { Text("Open timetable") }
            else {
                if (updating != null) {
                    Button(update, Modifier.fillMaxWidth()) { Text("Update \"$updating\"") }
                    OutlinedButton(add, Modifier.fillMaxWidth()) { Text("Add as a new timetable") }
                } else Button(add, Modifier.fillMaxWidth()) { Text("Add to my timetables") }
                OutlinedButton(change, Modifier.fillMaxWidth()) { Text("Change something") }
            }
        }
    }
}

/** Choosing, downloading and deleting the models that run on the phone. */
@Composable
private fun LocalPanel(config: AiConfig, change: (AiConfig) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableStateOf(0) } // re-reads what is on disk after a download or delete
    Section {
        LocalModel.entries.forEach { model ->
            val done = remember(tick, Local.progress[model]) { Local.has(context, model) }
            val percent = Local.progress[model]
            Entry(
                model.label,
                when {
                    percent != null -> "Downloading… $percent%"
                    done -> "Downloaded. ${model.note}"
                    else -> "${"%.1f".format(model.mb / 1000.0)} GB download. ${model.note}"
                },
                leading = { RadioButton(config.localModel == model, null) },
                onClick = { change(config.copy(models = config.models + (AiProvider.Local to model.name))) },
            ) {
                when {
                    percent != null -> TextButton({ Local.cancel() }) { Text("Pause") }
                    done -> IconButton({ Local.delete(context, model); tick++ }) { Icon(Icons.Outlined.Delete, "Delete ${model.label}") }
                    else -> TextButton({
                        scope.launch { withContext(Dispatchers.IO) { Local.download(context, model) }; tick++ }
                    }) { Text(if (java.io.File(Local.file(context, model).path + ".part").exists()) "Resume" else "Download") }
                }
            }
        }
        if (Local.failure.isNotEmpty()) Text(Local.failure, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    Text(
        "Runs on this phone with no internet and no key. Downloading needs Wi-Fi and storage space; the file stays on this phone and can be deleted here. " +
            "It is slower and less accurate than online models, and a photo or PDF is first read as text on the phone. Close other apps if it runs out of memory.",
        Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
