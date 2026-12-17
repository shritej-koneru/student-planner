package com.example.studentplanner

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class MemoryItem(val id: Long, val text: String)

@Serializable
data class AiMemory(val enabled: Boolean = true, val items: List<MemoryItem> = emptyList())

/** What the AI is told it remembers. Empty when memory is off or has nothing in it. */
fun AiMemory.block(): String =
    if (!enabled || items.isEmpty()) ""
    else "\n\nTHINGS THE STUDENT ASKED YOU TO REMEMBER (use them when they help; the student can edit this list):\n" +
        items.joinToString("\n") { "- ${it.text}" }

/**
 * The AI's memory, kept in its own private file (not in planner.json, so not in backups or shared files).
 * One list for every chat, read when a prompt is built and changed only by the user's say-so.
 */
object AiMemoryStore {
    private var file: File? = null
    var memory by mutableStateOf(AiMemory())
        private set

    fun init(context: Context) {
        if (file != null) return
        file = File(context.filesDir, "ai-memory.json")
        memory = runCatching { Json.decodeFromString<AiMemory>(file!!.readText()) }.getOrDefault(AiMemory())
    }

    fun block() = memory.block()
    fun has(text: String) = memory.items.any { it.text.equals(text.trim(), true) }

    private fun update(next: AiMemory) {
        memory = next
        runCatching { file?.writeText(Json.encodeToString(next)) }
    }

    fun add(text: String) {
        val clean = text.trim().take(300)
        if (clean.isEmpty() || has(clean)) return
        update(memory.copy(items = memory.items + MemoryItem((memory.items.maxOfOrNull { it.id } ?: 0) + 1, clean)))
    }

    fun edit(id: Long, text: String) {
        val clean = text.trim().take(300)
        update(memory.copy(items = if (clean.isEmpty()) memory.items.filter { it.id != id } else memory.items.map { if (it.id == id) it.copy(text = clean) else it }))
    }

    fun remove(id: Long) = update(memory.copy(items = memory.items.filter { it.id != id }))
    fun clear() = update(memory.copy(items = emptyList()))
    fun setEnabled(on: Boolean) = update(memory.copy(enabled = on))
}

/** The model may end a chat answer with "REMEMBER: fact". This splits it off, so it can be offered to the user. */
fun splitRemember(reply: String): Pair<String, String?> {
    val lines = reply.trimEnd().lines()
    val last = lines.lastOrNull()?.trim().orEmpty()
    val match = Regex("(?i)^[*_ ]*remember[*_ ]*:[*_ ]*(.+)$").find(last) ?: return reply.trim() to null
    return lines.dropLast(1).joinToString("\n").trim() to match.groupValues[1].trim(' ', '*', '_').take(200)
}

/** Everything the AI remembers: view it, change it, add to it, switch it off. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemorySheet(dismiss: () -> Unit) {
    val memory = AiMemoryStore.memory
    var editing by remember { mutableStateOf<MemoryItem?>(null) }
    var adding by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }

    ModalBottomSheet(dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.navigationBarsPadding()) {
            Text("AI memory", Modifier.padding(horizontal = 24.dp, vertical = 4.dp), style = MaterialTheme.typography.titleLarge)
            Text(
                "Things the AI keeps in mind in every chat. It only remembers what you say yes to, and you can change or delete anything here. This stays on your phone and is sent to your AI provider along with your questions.",
                Modifier.padding(horizontal = 24.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = muted,
            )
            Entry("Use memory in chats", icon = Icons.Outlined.Psychology) {
                Switch(memory.enabled, { AiMemoryStore.setEnabled(it) })
            }
            LazyColumn(Modifier.heightIn(max = 380.dp)) {
                items(memory.items, key = { it.id }) { item ->
                    Entry(item.text, onClick = { editing = item }, icon = Icons.Outlined.Bookmark) {
                        IconButton({ AiMemoryStore.remove(item.id) }) { Icon(Icons.Outlined.Delete, "Forget this") }
                    }
                }
                if (memory.items.isEmpty()) item { Text("Nothing remembered yet. After an answer, the AI may ask if you want it to remember something.", Modifier.padding(24.dp), color = muted) }
            }
            Entry("Add something to remember", icon = Icons.Outlined.Add, onClick = { adding = true })
            if (memory.items.isNotEmpty()) TextButton({ clearing = true }, Modifier.padding(horizontal = 12.dp)) { Text("Forget everything") }
            Spacer(Modifier.height(16.dp))
        }
    }
    editing?.let { item -> MemoryText("Edit memory", item.text, { editing = null }) { AiMemoryStore.edit(item.id, it) } }
    if (adding) MemoryText("Remember", "", { adding = false }) { AiMemoryStore.add(it) }
    if (clearing) Confirm("Forget everything?", "All ${memory.items.size} memories will be deleted.", "Forget", { clearing = false }) { AiMemoryStore.clear() }
}

@Composable
private fun MemoryText(title: String, initial: String, dismiss: () -> Unit, save: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), placeholder = { Text("For example: I am in batch B") }, maxLines = 4) },
        confirmButton = { TextButton({ save(text); dismiss() }, enabled = text.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } },
    )
}
