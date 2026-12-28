package com.example.studentplanner

import kotlinx.serialization.json.*

/**
 * Small on-device models have little room, so they never write the whole timetable as JSON. Instead:
 * - creating: the OCR text is cut into pieces; for each the model writes one short line per class, and code builds the JSON;
 * - changing: the model writes one short command per change, and code applies them to the timetable.
 * A reply that is cut off still counts: every complete line before the cut is kept.
 */
object LocalPlan {
    private val DAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    /** About 800 characters is roughly 300 tokens, leaving room for the prompt and the answer. */
    const val PIECE = 800

    private fun dayWord(prefs: AiPrefs) =
        if (prefs.mode == RepeatMode.Rotation) "the day number, 1 to ${prefs.cycle}" else "Mon, Tue, Wed, Thu, Fri, Sat or Sun"

    fun createPrompt(prefs: AiPrefs) = """
        You turn timetable text into lines. The text was read from a picture, so it can have mistakes.
        Write one line per class, nothing else:
        day | start-end | subject | room | teacher
        day is ${dayWord(prefs)}. Times are 24-hour HH:MM, so 2.00PM is 14:00. Leave room or teacher empty when the text has none; never invent one.
        ${if (prefs.rooms) "" else "Always leave room empty. "}${if (prefs.teachers) "" else "Always leave teacher empty. "}Skip empty cells, breaks and lunch.
    """.trimIndent()

    private val DAY_ROW = Regex("^(mon|tue|wed|thu|fri|sat|sun)[a-z]*\\b", RegexOption.IGNORE_CASE)
    private val KEY = Regex("^\\s*([0-9]{2}[A-Z]{2,3}[0-9]{2,3}[A-Z]?)\\s*[-–:]\\s*([^|:]+?)\\s*\\|?\\s*:\\s*(.+)$")

    /** Subject codes explained at the bottom of a timetable: code to (name, teacher). */
    fun key(text: String): Map<String, Pair<String, String>> =
        text.lines().mapNotNull { KEY.find(it)?.destructured }.associate { (code, name, teacher) -> code to (name.trim() to teacher.trim()) }

    /** Cuts [text] into pieces. A grid with a row per day gets one piece per day, each led by the time titles. */
    fun pieces(text: String, budget: Int = PIECE): List<String> {
        val all = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val days = all.indices.filter { DAY_ROW.containsMatchIn(all[it]) && !KEY.containsMatchIn(all[it]) }
        if (days.size >= 3) {
            val head = all.subList(0, days.first()).takeLast(3).joinToString("\n").take(300)
            return days.mapIndexed { k, from ->
                var to = if (k + 1 < days.size) days[k + 1] else all.size
                all.subList(from, to).indexOfFirst { KEY.containsMatchIn(it) }.takeIf { it >= 0 }?.let { to = from + it }
                "Column titles:\n$head\n\nRow:\n" + all.subList(from, to).joinToString("\n").take(budget)
            }
        }
        val lines = all.flatMap { it.chunked(budget) }
        if (lines.sumOf { it.length + 1 } <= budget + 200) return listOf(lines.joinToString("\n")).filter { it.isNotBlank() }
        val head = lines.take(2).joinToString("\n").take(250)
        val out = mutableListOf<String>()
        var current = StringBuilder()
        for (line in lines.drop(2)) {
            if (current.isNotEmpty() && current.length + line.length > budget) { out += current.toString(); current = StringBuilder() }
            current.append(line).append('\n')
        }
        if (current.isNotEmpty()) out += current.toString()
        return out.map { "Column titles:\n$head\n\nRows:\n${it.trim()}" }
    }

    private fun day(token: String, prefs: AiPrefs): Int? {
        val t = token.trim().lowercase().removePrefix("day").trim()
        t.toIntOrNull()?.let { return it }
        return DAYS.indexOfFirst { t.startsWith(it.lowercase()) }.takeIf { it >= 0 }?.plus(1)
    }

    private fun clean(s: String) = s.trim().trim('`', '*').trim().let { if (it == "-" || it.equals("none", true) || it.equals("n/a", true)) "" else it }

    data class Row(val day: Int, val start: Int, val end: Int, val subject: String, val room: String, val teacher: String)

    /** Reads the model's lines. Anything that is not a complete, sensible line is skipped. */
    fun parseLines(reply: String, prefs: AiPrefs): List<Row> = reply.lines().mapNotNull { raw ->
        val line = raw.trim().trimStart('-', '*', '•', ' ').replace(Regex("^\\d+[.)]\\s+(?=[A-Za-z])"), "")
        if ('|' !in line) return@mapNotNull null
        var f = line.split('|').map(::clean)
        // "day | start | end | ..." as well as "day | start-end | ...".
        if (f.size >= 4 && clock(f[1]) != null && clock(f[2]) != null && !f[2].contains('-')) f = listOf(f[0], "${f[1]}-${f[2]}") + f.drop(3)
        if (f.size < 3) return@mapNotNull null
        val times = f[1].split(Regex("\\s*[-–—]\\s*|\\s+to\\s+")).filter { it.isNotBlank() }
        if (times.size != 2) return@mapNotNull null
        val d = day(f[0], prefs) ?: return@mapNotNull null
        val s = clock(times[0]) ?: return@mapNotNull null
        val e = clock(times[1]) ?: return@mapNotNull null
        if (e <= s || f[2].isBlank()) return@mapNotNull null
        Row(d, s, e, f[2], f.getOrElse(3) { "" }, f.getOrElse(4) { "" })
    }

    private fun hhmm(m: Int) = "%02d:%02d".format(m / 60, m % 60)

    /** The same JSON a big model would write, so the rest of the app is unchanged. */
    fun toJson(rows: List<Row>, name: String, notes: String = ""): String = buildJsonObject {
        put("name", name)
        putJsonArray("classes") {
            rows.sortedWith(compareBy({ it.day }, { it.start })).forEach { r ->
                addJsonObject {
                    put("subject", r.subject); put("day", r.day); put("start", hhmm(r.start)); put("end", hhmm(r.end))
                    put("room", r.room); put("teacher", r.teacher); put("week", 0)
                }
            }
        }
        put("notes", notes)
    }.toString()

    /** Blocking. [text] is the OCR text (and the user's notes). Returns the timetable as JSON for [parseDraft]. */
    fun create(ask: (system: String, text: String) -> String, prefs: AiPrefs, text: String, notes: List<String>, progress: (String) -> Unit = {}): String {
        val extra = if (notes.isEmpty()) "" else "\nNotes from the student:\n" + notes.joinToString("\n") { "- $it" }
        val parts = pieces(text).ifEmpty { listOf("") }
        val rows = linkedMapOf<String, Row>()
        parts.forEachIndexed { i, part ->
            if (parts.size > 1) progress("Reading part ${i + 1} of ${parts.size}…")
            val reply = ask(createPrompt(prefs), (part + extra).trim())
                parseLines(reply, prefs).forEach { rows.putIfAbsent("${it.day}|${it.start}|${it.subject.lowercase()}", it) }
        }
        val codes = key(text)
        if (codes.isNotEmpty()) {
            val fixed = rows.values.map { r ->
                val hit = codes.entries.firstOrNull { r.subject.contains(it.key, true) }
                if (hit == null) r else r.copy(subject = hit.value.first, teacher = r.teacher.ifBlank { hit.value.second })
            }
            rows.clear(); fixed.forEach { rows.putIfAbsent("${it.day}|${it.start}|${it.subject.lowercase()}", it) }
        }
        if (rows.isEmpty()) return """{"classes":[],"notes":"The model could not find any classes in this file. A larger model, a clearer picture, or typing the classes may work better."}"""
        val cut = if (parts.size > 1) "Read in ${parts.size} parts. Check it against your timetable." else ""
        return toJson(rows.values.toList(), prefs.name, cut)
    }

    // ---- Changes ----

    private fun JsonObject.str(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()

    /** The numbered classes of [json], as the model sees them. */
    fun numbered(json: String, prefs: AiPrefs): String {
        val classes = (Json.parseToJsonElement(json) as JsonObject)["classes"]?.jsonArray.orEmpty().map { it.jsonObject }
        return classes.mapIndexed { i, c ->
            val d = c["day"]?.jsonPrimitive?.intOrNull ?: 0
            val day = if (prefs.mode == RepeatMode.Rotation) "Day $d" else DAYS.getOrElse(d - 1) { "?" }
            "${i + 1}. $day ${c.str("start")}-${c.str("end")} ${c.str("subject")} | ${c.str("room")} | ${c.str("teacher")}"
        }.joinToString("\n")
    }

    fun changePrompt(prefs: AiPrefs, json: String) = """
        You change a student's timetable. The classes are numbered:
        ${numbered(json, prefs)}
        Reply with one command per line, nothing else:
        MOVE n | day | start-end
        ROOM n | room
        TEACHER n | name
        SUBJECT n | new subject name
        ADD | day | start-end | subject | room | teacher
        REMOVE n
        n is a class number. day is ${dayWord(prefs)}. Times are 24-hour HH:MM.
        If the request is a question or unclear, reply with one line: SAY and your answer in one sentence.
    """.trimIndent()

    /** Applies the model's commands to [json]. Returns the new JSON, or a "classes empty" JSON carrying a note when there is nothing to apply. */
    fun applyCommands(json: String, reply: String, prefs: AiPrefs): String {
        val root = Json.parseToJsonElement(json) as JsonObject
        val classes = root["classes"]?.jsonArray.orEmpty().map { it.jsonObject.toMutableMap() }.toMutableList()
        val removed = mutableSetOf<Int>()
        var changes = 0
        var say = ""
        fun text(v: String) = JsonPrimitive(v)
        fun at(n: String): MutableMap<String, JsonElement>? = n.trim().toIntOrNull()?.let { classes.getOrNull(it - 1) }
        fun time(range: String): Pair<Int, Int>? {
            val t = range.split(Regex("\\s*[-–—]\\s*|\\s+to\\s+")).filter { it.isNotBlank() }
            if (t.size != 2) return null
            val s = clock(t[0]) ?: return null
            val e = clock(t[1]) ?: return null
            return if (e > s) s to e else null
        }
        for (raw in reply.lines()) {
            val line = raw.trim().trimStart('-', '*', '•', ' ').trim('`')
            val verb = line.substringBefore(' ').uppercase().trimEnd(':')
            val f = line.substringAfter(' ', "").split('|').map(::clean)
            when (verb) {
                "SAY" -> say = line.substringAfter(' ', "").trim()
                "MOVE" -> { // MOVE n | day | start-end
                    val c = at(f.getOrElse(0) { "" }); val d = f.getOrNull(1)?.let { day(it, prefs) }; val t = f.getOrNull(2)?.let(::time)
                    if (c != null && d != null && t != null) { c["day"] = JsonPrimitive(d); c["start"] = text(hhmm(t.first)); c["end"] = text(hhmm(t.second)); changes++ }
                }
                "ROOM" -> at(f.getOrElse(0) { "" })?.let { it["room"] = text(f.getOrElse(1) { "" }); changes++ }
                "TEACHER" -> at(f.getOrElse(0) { "" })?.let { it["teacher"] = text(f.getOrElse(1) { "" }); changes++ }
                "SUBJECT" -> at(f.getOrElse(0) { "" })?.let { c -> f.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { c["subject"] = text(it); changes++ } }
                "REMOVE" -> f.getOrElse(0) { "" }.trim().toIntOrNull()?.takeIf { it in 1..classes.size }?.let { removed += it - 1; changes++ }
                "ADD" -> { // ADD | day | start-end | subject | room | teacher  (the text after ADD begins with "|")
                    val g = line.substringAfter('|', "").split('|').map(::clean)
                    val d = g.getOrNull(0)?.let { day(it, prefs) }; val t = g.getOrNull(1)?.let(::time)
                    if (d != null && t != null && g.getOrElse(2) { "" }.isNotBlank()) {
                        classes += mutableMapOf<String, JsonElement>(
                            "subject" to text(g[2]), "day" to JsonPrimitive(d), "start" to text(hhmm(t.first)), "end" to text(hhmm(t.second)),
                            "room" to text(g.getOrElse(3) { "" }), "teacher" to text(g.getOrElse(4) { "" }), "week" to JsonPrimitive(0),
                        )
                        changes++
                    }
                }
            }
        }
        if (changes == 0) {
            val note = say.ifBlank { "I could not turn that into a change. Try wording it like \"move Maths to Friday 14:00\" or \"change the Physics room to B2\"." }
            return buildJsonObject { putJsonArray("classes") {}; put("notes", note) }.toString()
        }
        val kept = classes.filterIndexed { i, _ -> i !in removed }
        val out = root.toMutableMap()
        out["classes"] = JsonArray(kept.map { JsonObject(it) })
        out["notes"] = text("Applied $changes change${if (changes == 1) "" else "s"}.")
        return JsonObject(out).toString()
    }
}
