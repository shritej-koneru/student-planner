package com.example.studentplanner

import org.junit.Assert.*
import org.junit.Test

class LocalPlanTest {
    private val prefs = AiPrefs("T")

    @Test fun linesBecomeClassesAndSkipJunk() {
        val reply = """
            Here you go:
            Mon | 09:00-10:00 | Maths | R3 | Mr Rao
            - Tue | 2.00PM - 3.00PM | Physics | - |
            Wed | 09:00 | 10:00 | Chem | Lab | Dr K
            Fri | 10:00-
        """.trimIndent()
        val rows = LocalPlan.parseLines(reply, prefs)
        assertEquals(3, rows.size)
        assertEquals(14 * 60, rows[1].start)
        assertEquals("", rows[1].room)
        assertEquals("Dr K", rows[2].teacher)
        val draft = parseDraft(LocalPlan.toJson(rows, "T"), prefs)
        assertEquals(3, draft.timetable.lessons.size)
        assertEquals(setOf("Maths", "Physics", "Chem"), draft.timetable.subjects.map { it.name }.toSet())
    }

    @Test fun longTextIsCutIntoPiecesThatKeepTheColumnTitles() {
        val text = "Day | 9-10 | 10-11\n" + (1..60).joinToString("\n") { "Row$it | Subject$it | Other$it" }
        val parts = LocalPlan.pieces(text, 300)
        assertTrue(parts.size > 3)
        assertTrue(parts.all { it.contains("Day | 9-10") && it.length < 600 })
        assertEquals(1, LocalPlan.pieces("Mon | Maths", 300).size)
    }

    @Test fun createAsksPerPieceAndKeepsCompleteLinesOfACutReply() {
        val text = "Day | 9-10\n" + (1..200).joinToString("\n") { "Row $it | Maths" }
        var calls = 0
        val json = LocalPlan.create({ _, _ -> calls++; "Mon | 0${calls}:00-0${calls}:50 | Subj$calls | A | B\nTue | 09:0" }, prefs, text, emptyList())
        assertTrue(calls > 1)
        assertEquals(calls, parseDraft(json, prefs).timetable.lessons.size)
    }

    @Test fun commandsChangeOnlyWhatTheyName() {
        val base = LocalPlan.toJson(LocalPlan.parseLines("Mon | 09:00-10:00 | Maths | R1 | A\nTue | 10:00-11:00 | Art | R2 | B", prefs), "T")
        val out = LocalPlan.applyCommands(base, "MOVE 1 | Fri | 14:00-15:00\nROOM 2 | Studio\nADD | Wed | 08:00-09:00 | Lab | L1 | C", prefs)
        val lessons = parseDraft(out, prefs).timetable.lessons
        assertEquals(3, lessons.size)
        assertTrue(lessons.any { it.day == 5 && it.start == 14 * 60 })
        assertTrue(lessons.any { it.room == "Studio" })
        val gone = parseDraft(LocalPlan.applyCommands(base, "REMOVE 1", prefs), prefs).timetable.lessons
        assertEquals(1, gone.size)
    }

    @Test fun unclearRequestKeepsTheTimetableAndExplains() {
        val base = LocalPlan.toJson(LocalPlan.parseLines("Mon | 09:00-10:00 | Maths | R1 | A", prefs), "T")
        val note = runCatching { parseDraft(LocalPlan.applyCommands(base, "SAY Which class do you mean?", prefs), prefs) }.exceptionOrNull()
        assertTrue(note is AiNote)
        assertEquals("Which class do you mean?", note?.message)
    }
}

class LocalPlanGridTest {
    private val prefs = AiPrefs("T")
    private val ocr = """
        Timetable for III B.Tech
        Day/ Time 9.30AM 10.20AM | 11.10AM
        Monday | LE | 23CS385 CNS Lab | 24CS306
        Tuesday | ICP Lab | T&P | 24CS306
        Wednesday | PE | 24CS305 | 24CS306
        24CS305-Machine Learning | : Mrs T Raja
        24CS306-Cryptography & Network Security | :Mr K Siva
    """.trimIndent()

    @Test fun aGridIsCutPerDayWithTheTimeTitles() {
        val parts = LocalPlan.pieces(ocr)
        assertEquals(3, parts.size)
        assertTrue(parts.all { it.contains("Day/ Time 9.30AM") })
        assertTrue(parts[0].contains("Monday") && !parts[0].contains("Tuesday"))
        assertFalse(parts[2].contains("Machine Learning"))
    }

    @Test fun codesBecomeNamesAndTeachersFromTheKey() {
        assertEquals("Machine Learning" to "Mrs T Raja", LocalPlan.key(ocr)["24CS305"])
        val json = LocalPlan.create({ _, part -> if (part.contains("Wednesday")) "Wed | 10:20-11:10 | 24CS305 | |" else "" }, prefs, ocr, emptyList())
        val c = parseDraft(json, prefs).timetable
        assertEquals("Machine Learning", c.subjects.single().name)
        assertEquals("Mrs T Raja", c.teachers.single().name)
    }
}
