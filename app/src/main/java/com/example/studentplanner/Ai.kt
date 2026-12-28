package com.example.studentplanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.time.LocalDate
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

// ---- Providers and keys ----

/** [url] is the API root. All but Claude speak the OpenAI chat format. */
enum class AiProvider(val label: String, val url: String, val defaultModel: String = "") {
    OpenAI("ChatGPT (OpenAI)", "https://api.openai.com/v1"),
    Claude("Claude (Anthropic)", "https://api.anthropic.com/v1", "claude-opus-5-5"),
    Nvidia("NVIDIA", "https://integrate.api.nvidia.com/v1", "nvidia/nemotron-3.5-super-vl-120b-a12b"),
    Gemini("Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai"),
    Custom("Custom endpoint", ""),
    Local("On this phone (offline)", ""),
}

@Serializable
data class AiConfig(
    val active: AiProvider = AiProvider.OpenAI,
    val keys: Map<AiProvider, String> = emptyMap(),
    val models: Map<AiProvider, String> = emptyMap(),
    val customUrl: String = "",
    val reading: Reading = Reading.Auto,
) {
    val key get() = keys[active].orEmpty().trim()
    val localModel get() = LocalModel.entries.firstOrNull { it.name == models[AiProvider.Local] } ?: LocalModel.Qwen
    val model get() = if (active == AiProvider.Local) localModel.label else models[active]?.trim().orEmpty().ifEmpty { active.defaultModel }
    val url get() = if (active == AiProvider.Custom) {
        customUrl.trim().trimEnd('/').removeSuffix("/chat/completions")
    } else active.url

    /** A custom server may not want a key; the others always do. */
    val ready get() = if (active == AiProvider.Local) Local.app?.let { Local.has(it, localModel) } == true else url.isNotEmpty() && model.isNotEmpty() && (key.isNotEmpty() || active == AiProvider.Custom)
}

/**
 * Keys live apart from planner.json, so backups and shared files never carry them, and are
 * encrypted with a key that cannot leave this phone.
 */
object AiKeys {
    private const val ALIAS = "ai-keys"

    private fun secret(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
            generateKey()
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences("ai", Context.MODE_PRIVATE)

    fun load(context: Context): AiConfig = runCatching {
        val bytes = Base64.decode(prefs(context).getString("config", null)!!, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, bytes, 0, 12))
        Json.decodeFromString<AiConfig>(cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString())
    }.getOrDefault(AiConfig())

    fun save(context: Context, config: AiConfig) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secret())
        val bytes = cipher.iv + cipher.doFinal(Json.encodeToString(config).toByteArray())
        prefs(context).edit().putString("config", Base64.encodeToString(bytes, Base64.NO_WRAP)).apply()
    }
}

// ---- Talking to the provider ----

/** [images] are base64 JPEGs. */
data class AiMessage(val fromUser: Boolean, val text: String, val images: List<String> = emptyList())

open class AiError(message: String) : Exception(message)

/** The model answered in words instead of a timetable; show them as a chat message, not an error. */
class AiNote(message: String) : AiError(message)

private val claudeWithFallback = listOf("claude-opus-5", "claude-sonnet-5-5", "claude-fable-5")

fun requestBody(config: AiConfig, system: String, messages: List<AiMessage>): JsonObject = buildJsonObject {
    val claude = config.active == AiProvider.Claude
    put("model", config.model)
    if (claude) {
        put("max_tokens", 16000)
        put("system", system)
        if (claudeWithFallback.any { config.model.startsWith(it) }) put("fallbacks", "default")
    }
    // NVIDIA cuts replies off early unless told otherwise; OpenAI's newer models reject the field.
    if (config.active == AiProvider.Nvidia) put("max_tokens", 32768)
    putJsonArray("messages") {
        if (!claude) addJsonObject { put("role", "system"); put("content", system) }
        for (message in messages) addJsonObject {
            put("role", if (message.fromUser) "user" else "assistant")
            if (message.images.isEmpty()) put("content", message.text)
            else putJsonArray("content") {
                for (data in message.images) addJsonObject {
                    if (claude) {
                        put("type", "image")
                        putJsonObject("source") { put("type", "base64"); put("media_type", "image/jpeg"); put("data", data) }
                    } else {
                        put("type", "image_url")
                        putJsonObject("image_url") { put("url", "data:image/jpeg;base64,$data") }
                    }
                }
                addJsonObject { put("type", "text"); put("text", message.text) }
            }
        }
    }
}

private fun JsonElement?.string() = (this as? JsonPrimitive)?.contentOrNull

/** The answer's text, or an [AiError] saying why there is none. */
fun replyText(provider: AiProvider, response: JsonObject): String {
    val text: String
    val stop: String?
    if (provider == AiProvider.Claude) {
        stop = response["stop_reason"].string()
        text = (response["content"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            .filter { it["type"].string() == "text" }.joinToString("") { it["text"].string().orEmpty() }
    } else {
        val choice = (response["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
        stop = choice?.get("finish_reason").string()
        text = (choice?.get("message") as? JsonObject)?.get("content").string().orEmpty()
    }
    if (stop == "refusal" || stop == "content_filter") throw AiError("The model declined to answer this.")
    if (stop == "max_tokens" || stop == "length") throw AiError("The answer was too long and got cut off. Try a smaller file.")
    if (text.isBlank()) throw AiError("The model sent an empty answer. Try another model.")
    return text.trim()
}

/** Blocking: call it off the main thread. */
private fun http(config: AiConfig, path: String, body: JsonObject?): JsonObject {
    val connection = URL(config.url + path).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 20_000
        connection.readTimeout = 420_000
        // A redirect would hand the key to another host.
        connection.instanceFollowRedirects = false
        if (config.active == AiProvider.Claude) {
            connection.setRequestProperty("x-api-key", config.key)
            connection.setRequestProperty("anthropic-version", "2026-10-21")
            if (body?.containsKey("fallbacks") == true) {
                connection.setRequestProperty("anthropic-beta", "server-side-fallback-2026-07-01")
            }
        } else if (config.key.isNotEmpty()) {
            connection.setRequestProperty("Authorization", "Bearer ${config.key}")
        }
        if (body != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        val json = runCatching { Json.parseToJsonElement(text) as JsonObject }.getOrNull()
        if (code !in 200..299) {
            val detail = (json?.get("error") as? JsonObject)?.get("message").string()
                ?: json?.get("detail").string() ?: text.take(200)
            if (code == 400 && listOf("multimodal", "image_url", "image input", "images are not", "vision", "does not support image").any { detail.contains(it, true) }) throw NoImages()
            val why = when (code) {
                401, 403 -> "The API key was rejected."
                404 -> "That address or model was not found."
                413 -> "The file is too large for this model."
                429 -> "Too many requests, or no credit left on this key."
                502, 503 -> "The provider's server is busy or down right now. Wait a minute and try again."
                504 -> "The provider took too long to answer. Try again, or use a smaller file."
                else -> "The provider returned error $code."
            }
            throw Busy("$why ${detail.take(300)}".trim(), code == 502 || code == 503)
        }
        return json ?: throw AiError("The reply was not understood. Check the endpoint address.")
    } catch (e: java.io.IOException) {
        throw AiError("Could not reach ${URL(config.url).host}. ${e.message.orEmpty()}")
    } finally {
        connection.disconnect()
    }
}

/** The chosen model can't take images or PDF pages. */
private class NoImages : AiError("This model can't read images.")
/** A provider error; [again] marks the ones worth retrying (server busy or down). */
private class Busy(message: String, val again: Boolean) : AiError(message)

fun askAi(config: AiConfig, system: String, messages: List<AiMessage>): String {
    if (config.active == AiProvider.Local) return Local.ask(Local.app!!, config.localModel, system, messages)
    val path = if (config.active == AiProvider.Claude) "/messages" else "/chat/completions"
    // "Read text on this phone": pictures never leave the phone, only their text does.
    var send = if (config.reading == Reading.Ocr) Ocr.convert(messages) else messages
    var wait = 0
    while (true) {
        try {
            return replyText(config.active, http(config, path, requestBody(config, system, send)))
        } catch (e: NoImages) {
            // The model can't see pictures: read them on the phone and send the text instead.
            if (config.reading == Reading.Images || send !== messages) {
                throw AiError("${config.model} can't read images. In Settings > AI, set Reading files to \"Read text on this phone\", or choose a model that can see images.")
            }
            send = Ocr.convert(messages)
        } catch (e: Busy) {
            // A busy server (502/503) answers fast and often recovers within seconds: retry up to three times. A 504 already waited a long time, so it is not repeated.
            if (!e.again || wait >= 3) throw e
            Thread.sleep(longArrayOf(5_000L, 15_000L, 30_000L)[wait++])
        }
    }
}

fun listModels(config: AiConfig): List<String> {
    val response = http(config, if (config.active == AiProvider.Claude) "/models?limit=100" else "/models", null)
    return (response["data"] as? JsonArray).orEmpty()
        .mapNotNull { (it as? JsonObject)?.get("id").string()?.removePrefix("models/") }.sorted()
}

// ---- Screenshots and PDFs become JPEG pages, which every provider accepts ----

const val MAX_PAGES = 6
private const val LONG_SIDE = 2000

data class AiFile(val name: String, val pages: List<String>, val skipped: Int = 0)

private fun Bitmap.jpeg(): String {
    val out = ByteArrayOutputStream()
    compress(Bitmap.CompressFormat.JPEG, 85, out)
    return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
}

private fun readImage(context: Context, uri: Uri): Bitmap {
    if (Build.VERSION.SDK_INT >= 28) {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val scale = LONG_SIDE.toFloat() / maxOf(info.size.width, info.size.height)
            if (scale < 1) decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
    val options = BitmapFactory.Options().apply {
        inSampleSize = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / LONG_SIDE)
    }
    return context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, options)!! }
}

/** Blocking. Throws when the file is neither a readable image nor a PDF. */
fun readAiFile(context: Context, uri: Uri, name: String): AiFile {
    if (context.contentResolver.getType(uri) != "application/pdf" && !name.endsWith(".pdf", true)) {
        return AiFile(name, listOf(readImage(context, uri).jpeg()))
    }
    // PdfRenderer needs a seekable file, which a picked document may not be.
    val copy = File.createTempFile("ai-upload", ".pdf", context.cacheDir)
    try {
        context.contentResolver.openInputStream(uri)!!.use { input -> copy.outputStream().use { input.copyTo(it) } }
        android.os.ParcelFileDescriptor.open(copy, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { file ->
            PdfRenderer(file).use { pdf ->
                val pages = (0 until minOf(pdf.pageCount, MAX_PAGES)).map { index ->
                    pdf.openPage(index).use { page ->
                        val scale = LONG_SIDE.toFloat() / maxOf(page.width, page.height)
                        val bitmap = Bitmap.createBitmap((page.width * scale).toInt(), (page.height * scale).toInt(), Bitmap.Config.ARGB_8888)
                        Canvas(bitmap).drawColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap.jpeg().also { bitmap.recycle() }
                    }
                }
                return AiFile(name, pages, pdf.pageCount - pages.size)
            }
        }
    } finally {
        copy.delete()
    }
}

// ---- Prompts, and turning the answer into a timetable ----

/** What the user chose before asking for a timetable. */
@Serializable
data class AiPrefs(
    val name: String,
    val mode: RepeatMode = RepeatMode.Weekly,
    val cycle: Int = 2,
    val periods: Boolean = false,
    val teachers: Boolean = true,
    val rooms: Boolean = true,
)

private fun dayRules(prefs: AiPrefs) = when (prefs.mode) {
        RepeatMode.Weekly -> "\"day\" is 1 for Monday to 7 for Sunday. Always set \"week\" to 0."
        RepeatMode.Cycle -> "The timetable repeats every ${prefs.cycle} weeks. \"day\" is 1 for Monday to 7 for Sunday. " +
            "\"week\" is 1 to ${prefs.cycle} for a class that only happens in that week, 0 for every week."
        RepeatMode.Rotation -> "The school uses ${prefs.cycle} rotating days. \"day\" is the rotation day, 1 to ${prefs.cycle}. Set \"week\" to 0."
}

fun createSystemPrompt(prefs: AiPrefs): String {
    val days = dayRules(prefs)
    return """
        You read school and college timetables and turn them into data. The user sends pictures of a
        timetable, a written description, or both, sometimes with notes such as which batch or group
        they are in; include only the classes that apply to them.
        Reply with one JSON object and nothing else:
        {"subjects":[{"name":"","teacher":"","room":""}],"teachers":["full name"],
         "classes":[{"subject":"","day":1,"start":"09:00","end":"10:00","room":"","teacher":"","week":0}],
         "notes":"anything you were unsure about or left out, in one or two plain sentences"}
        $days
        Times are 24-hour HH:MM, so 2.00PM is "14:00". Every class's "subject" must match a name in "subjects".
        Include every filled cell of the grid, including labs, electives, training, placement and
        activity slots, even when the key does not explain them; keep their short name then. A cell
        merged across several time columns is one class from the start of the first column it covers
        to the end of the last one. Check each day's cells against the column borders.
        Expand short codes into full names when the timetable has a key for them. List a teacher or
        room only if it is in what you were given; never invent one. Skip only empty cells, breaks and lunch.
        If there is no timetable to read, reply {"classes":[],"notes":"why"}.
    """.trimIndent()
}

/** For changing a timetable that already exists: the model gets it as data and sends it all back. */
fun editSystemPrompt(prefs: AiPrefs, current: String) = """
    You edit a student's timetable. The current timetable is this JSON:
    $current
    "subjects" and "teachers" have an "id". Each time the user asks for a change, apply it and reply with
    one JSON object and nothing else: the complete updated timetable in exactly the same format (every
    class, subject and teacher, not only the changed ones), with "notes" saying in one short sentence what
    you changed. Keep everything they did not mention exactly as it is, and keep the "id" of every subject
    and teacher that already exists. A new subject or teacher has no "id". You can change anything in it:
    class days and times, rooms, which teacher takes a class or subject, subject names and colours
    ("#RRGGBB"), teacher names and their phone, email and office hours, add or remove classes, subjects and
    teachers, and the timetable's "name". A class refers to its subject and teacher by name. Only set a
    phone, email, room or teacher the user gave you; never invent one. ${dayRules(prefs)} Times are 24-hour HH:MM.
    If the request is unclear, or is a question and not a change, do not change anything: reply
    {"classes":[],"notes":"your question or answer in plain words"}.
""".trimIndent()

/** The timetable in the format the model reads and writes, with the ids that let its changes land on the right records. */
fun Planner.toAiJson(): String = buildJsonObject {
    fun hhmm(m: Int) = "%02d:%02d".format(m / 60, m % 60)
    val used = subjects.filter { s -> lessons.any { it.subjectId == s.id } }
    put("name", timetableName)
    putJsonArray("subjects") {
        used.forEach { s ->
            addJsonObject {
                put("id", s.id); put("name", s.name); put("teacher", teacher(s.teacherId)?.name.orEmpty())
                put("room", s.room); put("color", "#%06X".format(s.color and 0xFFFFFF))
            }
        }
    }
    putJsonArray("teachers") {
        teachers.filter { t -> used.any { it.teacherId == t.id } || lessons.any { it.teacherId == t.id } }.forEach { t ->
            addJsonObject { put("id", t.id); put("name", t.name); put("phone", t.phone); put("email", t.email); put("officeHours", t.officeHours) }
        }
    }
    putJsonArray("classes") {
        lessons.sortedWith(compareBy({ it.day }, { it.start })).forEach { l ->
            val s = subject(l.subjectId)
            addJsonObject {
                put("subject", s?.name.orEmpty()); put("day", l.day); put("start", hhmm(l.start)); put("end", hhmm(l.end))
                put("room", l.room.ifBlank { s?.room.orEmpty() }); put("teacher", teacher(l.teacherId.takeIf { it > 0 } ?: s?.teacherId ?: 0)?.name.orEmpty())
                put("week", l.week)
            }
        }
    }
}.toString()

private fun Teacher.mergedWith(ai: Teacher) = copy(
    name = ai.name.ifBlank { name }, phone = ai.phone.ifBlank { phone },
    email = ai.email.ifBlank { email }, officeHours = ai.officeHours.ifBlank { officeHours },
)

/**
 * Applies the AI's version to timetable [id]: its classes replace the old ones, and the subjects and teachers
 * it changed are updated in place. Keeps the timetable's repeat setup and start date. A blank value from the
 * AI never wipes something already there.
 */
fun Planner.replaceTimetable(id: Long, draft: AiDraft): Planner {
    val base = if (id == timetableId) this else switchTimetable(id)
    if (base.timetable == null) return base.importTimetable(draft.timetable)
    val shared = draft.timetable
    var allTeachers = base.teachers
    val teacherIds = shared.teachers.associate { ai ->
        val real = draft.teacherLinks[ai.id]?.takeIf { r -> allTeachers.any { it.id == r } }
            ?: allTeachers.firstOrNull { it.name.equals(ai.name, true) }?.id
        if (real != null) allTeachers = allTeachers.map { if (it.id == real) it.mergedWith(ai) else it }
        ai.id to (real ?: allTeachers.nextId().also { allTeachers = allTeachers + ai.copy(id = it) })
    }
    var allSubjects = base.subjects
    val subjectIds = shared.subjects.associate { ai ->
        val real = draft.subjectLinks[ai.id]?.takeIf { r -> allSubjects.any { it.id == r } }
            ?: allSubjects.firstOrNull { it.name.equals(ai.name, true) }?.id
        val teacher = teacherIds[ai.teacherId]
        if (real != null) allSubjects = allSubjects.map {
            if (it.id != real) it else it.copy(
                name = ai.name.ifBlank { it.name }, room = ai.room.ifBlank { it.room }, color = ai.color,
                teacherId = teacher ?: it.teacherId, note = ai.note.ifBlank { it.note },
            )
        }
        ai.id to (real ?: allSubjects.nextId().also { allSubjects = allSubjects + ai.copy(id = it, teacherId = teacher ?: 0, termIds = emptyList()) })
    }
    val days = if (base.timetable.mode == RepeatMode.Rotation) base.timetable.cycle else 7
    val lessons = shared.lessons.filter { it.subjectId in subjectIds }.mapIndexed { i, it ->
        val start = it.start.coerceIn(0, 24 * 60 - 2)
        it.copy(
            id = i + 1L, subjectId = subjectIds.getValue(it.subjectId), teacherId = teacherIds[it.teacherId] ?: 0,
            day = it.day.coerceIn(1, days), start = start, end = it.end.coerceIn(start + 1, 24 * 60 - 1), week = it.week.coerceIn(0, 4),
        )
    }
    return base.copy(
        timetableName = shared.name.trim().take(60).ifEmpty { base.timetableName },
        lessons = lessons, subjects = allSubjects, teachers = allTeachers,
    )
}

/**
 * The designed timetable, plus the model's remarks. Ids are local to the draft. The links say which draft
 * subjects and teachers are ones the planner already has (draft id to planner id).
 */
data class AiDraft(
    val timetable: SharedTimetable, val notes: String,
    val subjectLinks: Map<Long, Long> = emptyMap(), val teacherLinks: Map<Long, Long> = emptyMap(),
)

internal fun clock(text: String?): Int? {
    val (h, m, half) = Regex("(\\d{1,2})[:.](\\d{2})\\s*([AaPp])?").find(text ?: return null)?.destructured ?: return null
    // Asked for 24-hour times, but some models copy "2.00PM" from the picture.
    val hour = if (half.isEmpty()) h.toInt() else h.toInt() % 12 + if (half.equals("p", true)) 12 else 0
    return (hour * 60 + m.toInt()).takeIf { hour < 24 && m.toInt() < 60 }
}

private fun hexColor(text: String): Long? =
    Regex("#?([0-9a-fA-F]{6})").matchEntire(text.trim())?.let { 0xFF000000 or it.groupValues[1].toLong(16) }

/** [known] is the planner an edit is for: it lets a changed name, colour or contact land on the record it came from. */
fun parseDraft(reply: String, prefs: AiPrefs, today: LocalDate = LocalDate.now(), known: Planner? = null): AiDraft {
    // Models like to wrap JSON in a sentence or a code fence.
    val root = runCatching {
        Json.parseToJsonElement(reply.substring(reply.indexOf('{'), reply.lastIndexOf('}') + 1)) as JsonObject
    }.getOrElse {
        // JSON that stops half-way means the model ran out of room (common with small on-device models).
        if ('{' in reply) throw AiNote("The answer was cut off or was not a valid timetable, so nothing was changed. A small model may not have room for this file: try a larger model, a smaller file, or type the classes instead.")
        throw AiNote(reply.trim().take(600))
    }
    val notes = root["notes"].string().orEmpty()
    fun objects(key: String) = (root[key] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
    fun JsonObject.text(key: String) = get(key).string()?.trim().orEmpty()

    val teachers = mutableListOf<Teacher>()
    val teacherLinks = mutableMapOf<Long, Long>()
    fun people(text: String) = text.split('/', ',', ';').map { it.trim() }.filter { it.isNotEmpty() }
    fun addTeacher(name: String, about: JsonObject? = null): Long {
        val at = teachers.indexOfFirst { it.name.equals(name, true) }
        val given = Teacher(
            0, name, about?.text("phone").orEmpty(), about?.text("email").orEmpty(), about?.text("officeHours").orEmpty(),
        )
        if (at >= 0) {
            teachers[at] = teachers[at].mergedWith(given)
            return teachers[at].id
        }
        val real = about?.get("id").string()?.toLongOrNull()?.let { known?.teacher(it) }
            ?: known?.teachers?.firstOrNull { it.name.equals(name, true) }
        return given.copy(id = teachers.nextId()).also {
            teachers += it
            if (real != null) teacherLinks[it.id] = real.id
        }.id
    }
    // "A/ B/ C" is three people. A class holds one teacher, so this returns the first.
    fun teacherId(text: String): Long = if (!prefs.teachers) 0 else people(text).map { addTeacher(it) }.firstOrNull() ?: 0
    if (prefs.teachers) (root["teachers"] as? JsonArray).orEmpty().forEach {
        val about = it as? JsonObject
        val name = (it.string() ?: about?.text("name")).orEmpty().trim()
        if (about != null && name.isNotEmpty()) addTeacher(name, about) else people(name).forEach { one -> addTeacher(one) }
    }

    val colors = colorPack.map { it[1] }
    val subjects = mutableListOf<Subject>()
    val subjectLinks = mutableMapOf<Long, Long>()
    fun subject(name: String, about: JsonObject?): Long {
        subjects.firstOrNull { it.name.equals(name, true) }?.let { return it.id }
        val real = about?.get("id").string()?.toLongOrNull()?.let { known?.subject(it) }
            ?: known?.subjects?.firstOrNull { it.name.equals(name, true) }
        val teacher = about?.text("teacher").orEmpty()
        return Subject(
            subjects.nextId(), name,
            // A subject the planner already has keeps its colour unless the model was told to change it.
            about?.text("color")?.let(::hexColor) ?: real?.color ?: colors[(subjects.size * 5) % colors.size],
            if (prefs.rooms) about?.text("room").orEmpty() else "", teacherId(teacher),
            note = if (prefs.teachers && people(teacher).size > 1) "Teachers: " + people(teacher).joinToString(", ") else "",
        ).also {
            subjects += it
            if (real != null) subjectLinks[it.id] = real.id
        }.id
    }

    val described = objects("subjects").associateBy { it.text("name").lowercase() }
    val days = if (prefs.mode == RepeatMode.Rotation) prefs.cycle else 7
    val lessons = objects("classes").mapNotNull { item ->
        val name = item.text("subject")
        val start = clock(item.text("start")) ?: return@mapNotNull null
        val end = clock(item.text("end")) ?: return@mapNotNull null
        val day = item["day"].string()?.toIntOrNull() ?: return@mapNotNull null
        if (name.isEmpty() || end <= start || day !in 1..days) return@mapNotNull null
        val id = subject(name, described[name.lowercase()])
        Lesson(
            subjectId = id, day = day, start = start, end = end,
            room = if (prefs.rooms) item.text("room") else "",
            teacherId = teacherId(item.text("teacher")),
            week = if (prefs.mode == RepeatMode.Cycle) (item["week"].string()?.toIntOrNull() ?: 0).takeIf { it in 1..prefs.cycle } ?: 0 else 0,
        )
    }.sortedWith(compareBy({ it.day }, { it.start })).mapIndexed { i, it -> it.copy(id = i + 1L) }

    if (lessons.isEmpty()) throw if (notes.isNotBlank()) AiNote(notes.take(600)) else AiError("No classes were found.")
    val config = TimetableConfig(prefs.mode, prefs.cycle, prefs.periods, today)
    val name = root.text("name").ifEmpty { prefs.name }.trim().ifEmpty { "AI timetable" }
    return AiDraft(SharedTimetable(SHARED_MARKER, name, config, lessons, subjects, teachers), notes, subjectLinks, teacherLinks)
}

/**
 * What chat is told about the planner: timetable, homework and exams, grades and attendance. No phone numbers,
 * emails, grade notes or recordings. Long lists are cut to the most useful part so the question stays cheap.
 */
fun Planner.describeForAi(settings: Settings, today: LocalDate = LocalDate.now()): String {
    val scale = gradeScale(settings.gradingSystem)
    fun score(fraction: Double?) = scale.format(fraction)
    val out = mutableListOf("Today is ${today.dayOfWeek.name.lowercase()} $today.")

    val config = timetable
    if (config == null) out += "TIMETABLE: not set up yet."
    else {
        val lines = lessons.sortedWith(compareBy({ it.day }, { it.start })).map { lesson ->
            val subject = subject(lesson.subjectId)
            val day = if (config.mode == RepeatMode.Rotation) "Day ${lesson.day}" else dayName(lesson.day)
            val week = if (lesson.week > 0) " (week ${lesson.week} only)" else ""
            val room = lesson.room.ifBlank { subject?.room.orEmpty() }
            val teacher = teacher(lesson.teacherId.takeIf { it > 0 } ?: subject?.teacherId ?: 0)?.name
            "$day$week ${hhmm(lesson.start)}-${hhmm(lesson.end)} ${subject?.name ?: "Class"}" +
                (if (room.isNotBlank()) ", room $room" else "") + (if (teacher != null) ", $teacher" else "")
        }
        val now = when (config.mode) {
            RepeatMode.Rotation -> "rotation day ${rotationDay(today, settings)}"
            RepeatMode.Cycle -> "week ${cycleWeek(today)} of ${config.cycle}"
            RepeatMode.Weekly -> "a weekly timetable"
        }
        out += "TIMETABLE \"$timetableName\" (today is $now):\n" + lines.joinToString("\n").ifEmpty { "No classes yet." }
        val upcoming = holidays.filter { it.end >= today }.joinToString("; ") { "${it.name} ${it.start} to ${it.end}" }
        if (upcoming.isNotEmpty()) out += "HOLIDAYS: $upcoming"
    }

    fun name(id: Long) = subject(id)?.name ?: "no subject"
    val open = tasks.filter { !it.done && !it.archived }.sortedWith(compareBy({ it.date }, { it.time ?: 0 }))
    val taskLine = { t: Task ->
        val late = if (t.date < today) " OVERDUE" else ""
        "${t.date} (${t.date.dayOfWeek.name.take(3).lowercase()}) ${t.type.name.lowercase()}: ${t.title} [${name(t.subjectId)}]" +
            (t.time?.let { " at ${hhmm(it)}" } ?: "") + late + (if (t.note.isNotBlank()) " - ${t.note.take(80)}" else "")
    }
    out += "HOMEWORK, EXAMS AND REMINDERS NOT DONE (${open.size}):\n" + open.take(80).joinToString("\n", transform = taskLine).ifEmpty { "None." }
    val finished = tasks.filter { it.done && it.date >= today.minusDays(14) }.sortedByDescending { it.date }
    if (finished.isNotEmpty()) out += "DONE IN THE LAST 2 WEEKS:\n" + finished.take(20).joinToString("\n", transform = taskLine)

    out += "SUBJECTS: " + subjects.joinToString("; ") { s ->
        s.name + (teacher(s.teacherId)?.let { " (${it.name})" } ?: "") +
            (s.objective?.let { ", the student's goal ${score(it)}" } ?: "")
    }.ifEmpty { "none" }

    val gradeLines = subjects.mapNotNull { s ->
        val own = grades.filter { it.subjectId == s.id }.sortedBy { it.date }
        if (own.isEmpty()) return@mapNotNull null
        "${s.name}: average ${score(average(s.id))} from ${own.size} grade(s), total weight ${own.sumOf { it.weight }.let { w -> if (w % 1.0 == 0.0) w.toLong().toString() else w.toString() }}:\n" +
            own.takeLast(25).joinToString("\n") { g ->
                "  ${g.date} ${g.category} ${score(g.score)} (weight ${g.weight.let { w -> if (w % 1.0 == 0.0) w.toLong().toString() else w.toString() }})"
            }
    }
    out += "GRADES (scale: ${scale.name}; best ${scale.format(1.0)}, worst ${scale.format(0.0)}; overall average ${score(overallAverage())}):\n" +
        gradeLines.joinToString("\n").ifEmpty { "No grades yet." } +
        "\nNo pass mark is stored; use the student's goal if one is shown, otherwise say what you assumed."

    val absences = attendance.groupBy { it.subjectId }.map { (id, list) ->
        "${name(id)}: " + list.groupingBy { it.type.label.lowercase() }.eachCount().entries.joinToString(", ") { "${it.value} ${it.key}" }
    }
    out += "ATTENDANCE (only absences, late arrivals and early leaves are recorded): " + absences.joinToString("; ").ifEmpty { "none recorded" }
    return out.joinToString("\n\n")
}

private fun hhmm(minutes: Int) = "%02d:%02d".format(minutes / 60, minutes % 60)

fun chatSystemPrompt(context: String) =
    "You are the assistant in a student's planner app. Answer questions about their timetable, homework and exams, " +
        "grades and attendance below, briefly and in plain text without markdown. Work out dates from today's date " +
        "(\"before Friday\" means up to and including the day before that Friday) and do arithmetic carefully, showing the " +
        "key numbers. For \"what grade do I need\" questions, use the weights shown and the goal or pass mark the student " +
        "gave; if none is known, say what you assumed or ask for it. If the answer is not in the data, say so. You " +
        "cannot change anything: a new timetable is made from \"Create timetable with AI\", and homework can be added " +
        "from a photo in the New homework form.\n\n" +
        "If the student tells you something lasting worth keeping in mind (a goal, a pass mark, which batch or group " +
        "they are in, how they like answers), answer as usual and then end with one extra last line: " +
        "REMEMBER: followed by the fact in one short sentence. Do this at most once per answer, never for ordinary " +
        "questions or one-off details, and never for something already listed under the things to remember.\n\n$context"

// ---- Homework and exams from a photo ----

/** One task the AI found, before the user has accepted it. [guessed] means no usable date was in the picture. */
data class FoundTask(
    val title: String, val type: TaskType, val date: LocalDate, val subjectId: Long = 0, val subjectName: String = "",
    val time: Int? = null, val note: String = "", val guessed: Boolean = false, val selected: Boolean = true,
)

fun tasksSystemPrompt(subjects: List<Subject>, today: LocalDate = LocalDate.now()): String = """
    You read pictures and PDFs of homework, assignment lists, exam schedules, notice boards and diary pages and turn
    them into tasks for a student's planner. Today is $today, a ${today.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH)}.
    The student's subjects: ${subjects.joinToString(", ") { it.name }.ifEmpty { "none yet" }}.
    Reply with one JSON object and nothing else:
    {"tasks":[{"title":"","type":"homework","subject":"","date":"YYYY-MM-DD","time":"HH:MM","note":""}],
     "notes":"anything you were unsure about, in one or two plain sentences"}
    "type" is "homework" for work to hand in or do, "exam" for a test or exam, "reminder" for anything else to remember.
    "date" is the due date or exam date, worked out from today when the picture says things like "next Monday" or
    "Fri". If the picture shows no date, leave "date" empty. "time" is optional, 24-hour, only for an exam or a timed
    item that shows one. Use one of the student's subject names for "subject" when it fits, otherwise the subject as written.
    Keep each title short and specific (what to do, with page or exercise numbers). Put extra detail in "note", but do not repeat the date, the subject or the title there.
    Include only what is written; never invent a task. If there is nothing to read, reply {"tasks":[],"notes":"why"}.
""".trimIndent()

fun parseTasks(reply: String, subjects: List<Subject>, today: LocalDate = LocalDate.now()): Pair<List<FoundTask>, String> {
    val root = runCatching {
        Json.parseToJsonElement(reply.substring(reply.indexOf('{'), reply.lastIndexOf('}') + 1)) as JsonObject
    }.getOrElse {
        // JSON that stops half-way means the model ran out of room (common with small on-device models).
        if ('{' in reply) throw AiNote("The answer was cut off or was not a valid timetable, so nothing was changed. A small model may not have room for this file: try a larger model, a smaller file, or type the classes instead.")
        throw AiNote(reply.trim().take(600))
    }
    val notes = root["notes"].string().orEmpty()
    val found = (root["tasks"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { item ->
        fun text(key: String) = item[key].string()?.trim().orEmpty()
        val subject = text("subject")
        // The subject is shown beside the title, so "Physics Ex 5.2" becomes "Ex 5.2".
        val title = text("title").let { t -> if (subject.isNotEmpty() && t.startsWith(subject, true)) t.drop(subject.length).trimStart(' ', ':', '-', '–') else t }
            .ifEmpty { text("title") }.ifEmpty { return@mapNotNull null }
        val type = TaskType.entries.firstOrNull { it.name.equals(text("type"), true) } ?: TaskType.Homework
        val date = runCatching { LocalDate.parse(text("date")) }.getOrNull()
        val match = subjects.firstOrNull { it.name.equals(subject, true) }
        FoundTask(
            title.take(120), type, date ?: today, match?.id ?: 0, subject.takeIf { match == null }.orEmpty(),
            if (type == TaskType.Homework) null else clock(text("time")), text("note").take(300), guessed = date == null,
        )
    }
    if (found.isEmpty()) throw if (notes.isNotBlank()) AiNote(notes.take(600)) else AiError("No homework or exams were found.")
    return found to notes
}

fun FoundTask.toTask() = Task(
    title = title, type = type, date = date, subjectId = subjectId, time = time, note = note,
    remind = if (type == TaskType.Reminder) RemindMode.None else RemindMode.DayBefore,
)
