package com.example.studentplanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class LogicTest {
    private val monday = LocalDate.of(2026, 12, 14)
    private val settings = Settings(showSaturday = false, showSunday = false)
    private val planner = Planner(
        timetable = TimetableConfig(anchor = monday),
        subjects = listOf(Subject(1, "Maths"), Subject(2, "Art")),
        lessons = listOf(Lesson(1, subjectId = 1, day = 1, start = 540, end = 600, room = "A1")),
        tasks = listOf(Task(1, "Sheet 3", date = monday.plusDays(1), subjectId = 1)),
        grades = listOf(
            Grade(1, 1, score = 0.5, date = monday, weight = 100.0),
            Grade(2, 1, score = 0.9, date = monday, weight = 300.0, category = "Oral"),
        ),
    )

    @Test fun averagesAreWeightedAndFilterByCategory() {
        assertEquals(0.8, planner.average(1)!!, 1e-9)
        assertEquals(0.9, planner.average(1, category = "Oral")!!, 1e-9)
        assertNull(planner.average(2))
        assertEquals(0.8, planner.overallAverage()!!, 1e-9)
    }

    @Test fun scalesConvertAndRejectOutOfRange() {
        val ten = gradeScale("10")
        assertEquals("80", gradeScale("100").format(ten.parse("8")))
        assertNull(ten.parse("85"))
        assertNull(ten.parse("NaN"))
        assertEquals(1.0, gradeScale("6-1").parse("1")!!, 1e-9) // 1 is the best grade
        assertEquals("B+", gradeScale("A-F").format(gradeScale("A-F").parse("b+")))
    }

    @Test fun savedDataLoadsBackUnchanged() {
        val store = Store(listOf(planner), settings = settings)
        assertEquals(store, Store.fromJson(store.toJson()))
    }

    @Test fun overlapsClashUnlessInDifferentWeeks() {
        assertTrue(planner.clashes(Lesson(0, 2, 1, 570, 630)))
        assertFalse(planner.clashes(Lesson(0, 2, 1, 600, 660)))
        val weekOne = planner.copy(lessons = listOf(Lesson(1, 1, 1, 540, 600, week = 1)))
        assertFalse(weekOne.clashes(Lesson(0, 2, 1, 540, 600, week = 2)))
    }

    @Test fun cycleShowsALessonOnlyInItsWeek() {
        val cycle = planner.copy(
            timetable = TimetableConfig(RepeatMode.Cycle, 2, anchor = monday),
            lessons = listOf(Lesson(1, 1, 1, week = 2)),
        )
        assertTrue(cycle.lessonsOn(monday, settings).isEmpty())
        assertEquals(1, cycle.lessonsOn(monday.plusWeeks(1), settings).size)
    }

    @Test fun rotationSkipsWeekendsAndHolidaysThatPushTheSchedule() {
        val rotation = planner.copy(timetable = TimetableConfig(RepeatMode.Rotation, 3, anchor = monday))
        assertEquals(1, rotation.rotationDay(monday, settings))
        assertEquals(3, rotation.rotationDay(monday.plusDays(2), settings))
        assertEquals(3, rotation.rotationDay(monday.plusDays(7), settings)) // 5 school days later
        assertNull(rotation.rotationDay(monday.plusDays(5), settings))
        val holiday = Holiday(1, "Break", monday.plusDays(1), monday.plusDays(1))
        assertEquals(2, rotation.copy(holidays = listOf(holiday)).rotationDay(monday.plusDays(2), settings))
        val noPush = rotation.copy(holidays = listOf(holiday.copy(pushSchedule = false)))
        assertEquals(3, noPush.rotationDay(monday.plusDays(2), settings))
    }

    @Test fun alertsCoverClassesAndTomorrowsHomework() {
        val store = Store(listOf(planner), settings = settings)
        val alerts = store.alerts(monday.atStartOfDay(), monday.atTime(23, 59))
        assertEquals(listOf(monday.atTime(8, 45), monday.atTime(16, 0)), alerts.map { it.at })
        assertEquals("1 event tomorrow", alerts[1].title)
        assertTrue(store.alerts(monday.atTime(16, 0), monday.atTime(23, 0)).isEmpty())
    }

    @Test fun removingThingsKeepsReferencesValid() {
        val left = planner.removeSubject(1)
        assertTrue(left.lessons.isEmpty() && left.grades.isEmpty())
        assertEquals(0L, left.tasks.single().subjectId)
    }

    @Test fun severalTimetablesKeepTheirOwnClasses() {
        val two = planner.addTimetable()
        assertNull(two.timetable)
        assertTrue(two.lessons.isEmpty())
        val setUp = two.copy(timetable = TimetableConfig(RepeatMode.Weekly, anchor = monday), lessons = listOf(Lesson(1, subjectId = 2, day = 2, start = 600, end = 660)))
        assertEquals(2, setUp.timetables.size)
        val back = setUp.switchTimetable(planner.timetableId)
        assertEquals(listOf(1L), back.lessons.map { it.subjectId })
        assertEquals(2, back.timetables.size)
        // Deleting a subject removes its classes from timetables that are not showing too.
        assertTrue(setUp.switchTimetable(planner.timetableId).removeSubject(2).saved.single().lessons.isEmpty())
        // Deleting the live timetable falls back to the other one.
        assertEquals(1, setUp.removeTimetable(setUp.timetableId).timetables.size)
    }

    @Test fun sharedTimetableCarriesOnlyWhatWasTicked() {
        val source = Planner(
            timetable = TimetableConfig(RepeatMode.Weekly, anchor = monday),
            subjects = listOf(Subject(1, "Maths", room = "A1", teacherId = 1, note = "mine", objective = 0.9), Subject(2, "Unused")),
            teachers = listOf(Teacher(1, "Rao", phone = "123", email = "r@x.org")),
            lessons = listOf(Lesson(1, subjectId = 1, day = 2, room = "B2", teacherId = 1, note = "bring book")),
        )
        val all = source.shareTimetable(1, ShareOptions())!!
        assertEquals(listOf("Maths"), all.subjects.map { it.name })
        assertEquals("", all.teachers.single().phone)
        assertEquals("", all.lessons.single().note)
        assertNull(all.subjects.single().objective)
        val bare = source.shareTimetable(1, ShareOptions(rooms = false, teachers = false, contacts = true))!!
        assertTrue(bare.teachers.isEmpty())
        assertEquals("", bare.lessons.single().room)
        assertEquals(0L, bare.lessons.single().teacherId)
        assertEquals(all, decodeTimetable(all.encode()))
    }

    @Test fun importAddsATimetableWithoutTouchingWhatIsThere() {
        val mine = Planner(
            timetable = TimetableConfig(RepeatMode.Weekly, anchor = monday),
            subjects = listOf(Subject(1, "Art", color = 5), Subject(2, "maths", color = 7)),
            lessons = listOf(Lesson(1, subjectId = 1)),
        )
        val theirs = SharedTimetable(
            "student-planner-timetable", "Friend", TimetableConfig(RepeatMode.Weekly, anchor = monday),
            lessons = listOf(Lesson(9, subjectId = 1, day = 99, start = -5, end = 9000), Lesson(10, subjectId = 3), Lesson(11, subjectId = 42)),
            subjects = listOf(Subject(1, "Maths", color = 1), Subject(3, "Bio", color = 2)),
        )
        val result = mine.importTimetable(theirs)
        assertEquals(listOf("Art" to 5L, "maths" to 7L, "Bio" to 2L), result.subjects.map { it.name to it.color })
        assertEquals(listOf(2L, 3L), result.lessons.map { it.subjectId }) // the unknown subject is dropped
        val first = result.lessons.first()
        assertEquals(Triple(7, 0, 1439), Triple(first.day, first.start, first.end))
        assertEquals("Friend", result.timetableName)
        assertEquals(mine.lessons, result.saved.single().lessons)
    }

    @Test(expected = Exception::class) fun otherJsonIsNotATimetable() {
        decodeTimetable(Store().toJson())
    }
}

class AiTest {
    private val reply = """Here you go:
```json
{"subjects":[{"name":"Physics","teacher":"Dr Rao","room":"B12"}],"teachers":["Dr Rao"],
 "classes":[{"subject":"Physics","day":1,"start":"9:00","end":"10:00","week":0},
            {"subject":"Maths","day":2,"start":"14:30","end":"15:20","teacher":"Ms Iyer","room":"A1"},
            {"subject":"Broken","day":9,"start":"09:00","end":"08:00"}],
 "notes":"Lab times unclear"}
```"""

    @Test fun aiReplyBecomesATimetable() {
        val draft = parseDraft(reply, AiPrefs("Sem 1"), LocalDate.of(2026, 12, 17))
        val t = draft.timetable
        assertEquals(listOf("Physics", "Maths"), t.subjects.map { it.name })
        assertEquals(listOf("Dr Rao", "Ms Iyer"), t.teachers.map { it.name })
        assertEquals(listOf(540, 870), t.lessons.map { it.start })
        assertEquals("B12", t.subjects[0].room)
        assertEquals("Lab times unclear", draft.notes)
        val added = Planner().importTimetable(t)
        assertEquals("Sem 1", added.timetableName)
        assertEquals(2, added.lessons.size)
    }

    @Test fun aiPreferencesLeaveThingsOut() {
        val t = parseDraft(reply, AiPrefs("x", teachers = false, rooms = false)).timetable
        assertEquals(emptyList<Teacher>(), t.teachers)
        assertEquals("", t.subjects[0].room + t.lessons[1].room)
    }

    @Test fun aiTimesWithAmPmAreRead() {
        val t = parseDraft("""{"classes":[{"subject":"A","day":1,"start":"12.10PM","end":"2.00 PM"}]}""", AiPrefs("x")).timetable
        assertEquals(730, t.lessons[0].start)
        assertEquals(840, t.lessons[0].end)
    }

    @Test fun aiTeacherListsAreSplit() {
        val t = parseDraft("""{"subjects":[{"name":"A","teacher":"Mr X/ Mrs Y"}],"teachers":["Mr X, Mrs Y"],
            "classes":[{"subject":"A","day":1,"start":"9:00","end":"10:00"}]}""", AiPrefs("x")).timetable
        assertEquals(listOf("Mr X", "Mrs Y"), t.teachers.map { it.name })
        assertEquals("Teachers: Mr X, Mrs Y", t.subjects[0].note)
    }

    @Test(expected = AiError::class) fun aiReplyWithoutClassesIsAnError() {
        parseDraft("{\"classes\":[],\"notes\":\"blurry\"}", AiPrefs("x"))
    }

    @Test fun picturesAreSentTheWayEachProviderExpects() {
        val ask = listOf(AiMessage(true, "read this", listOf("QUJD")))
        val claude = requestBody(AiConfig(AiProvider.Claude), "sys", ask).toString()
        assertTrue("\"type\":\"image\"" in claude && "\"system\":\"sys\"" in claude && "\"fallbacks\":\"default\"" in claude)
        val open = requestBody(AiConfig(AiProvider.Nvidia, models = mapOf(AiProvider.Nvidia to "m")), "sys", ask).toString()
        assertTrue("data:image/jpeg;base64,QUJD" in open && "\"role\":\"system\"" in open)
    }
}

class AiEditTest {
    private val t = parseDraft(
        """{"subjects":[{"name":"Maths","teacher":"Mr X","room":"A1"},{"name":"Art"}],"teachers":["Mr X"],
            "classes":[{"subject":"Maths","day":1,"start":"09:00","end":"10:00","room":"A1"},
                       {"subject":"Art","day":2,"start":"11:00","end":"12:00"}]}""",
        AiPrefs("Sem 1", mode = RepeatMode.Cycle, cycle = 2), LocalDate.of(2026, 1, 5),
    ).timetable
    private val planner = Planner().importTimetable(t)

    @Test fun currentTimetableRoundTripsThroughTheAiFormat() {
        val back = parseDraft(planner.toAiJson(), AiPrefs("x", RepeatMode.Cycle, 2)).timetable
        assertEquals(planner.lessons.map { Triple(it.day, it.start, it.end) }, back.lessons.map { Triple(it.day, it.start, it.end) })
        assertEquals(listOf("Maths", "Art"), back.subjects.map { it.name })
    }

    @Test fun replacingKeepsNameDateAndColoursAndDoesNotAddTimetables() {
        val edited = parseDraft(
            """{"classes":[{"subject":"Maths","day":5,"start":"13:00","end":"14:00"}],"notes":"moved"}""",
            AiPrefs(planner.timetableName, RepeatMode.Cycle, 2), known = planner,
        )
        val after = planner.replaceTimetable(planner.timetableId, edited)
        assertEquals(1, after.timetables.size)
        assertEquals(planner.timetableName, after.timetableName)
        assertEquals(planner.timetable!!.anchor, after.timetable!!.anchor)
        assertEquals(listOf(5), after.lessons.map { it.day })
        assertEquals(planner.subjects.first { it.name == "Maths" }.color, after.subject(after.lessons[0].subjectId)!!.color)
    }

    @Test fun wordsInsteadOfAJsonTimetableAreANote() {
        val e = runCatching { parseDraft("Which class do you mean?", AiPrefs("x")) }.exceptionOrNull()
        assertTrue(e is AiNote && e.message == "Which class do you mean?")
        assertTrue(runCatching { parseDraft("""{"classes":[],"notes":"Which day?"}""", AiPrefs("x")) }.exceptionOrNull() is AiNote)
    }
}

class AiEditTeachersTest {
    private val planner = Planner().importTimetable(
        parseDraft(
            """{"subjects":[{"name":"Maths","teacher":"Mr X","room":"A1"}],"teachers":[{"name":"Mr X","phone":"111"}],
                "classes":[{"subject":"Maths","day":1,"start":"09:00","end":"10:00"}]}""",
            AiPrefs("Sem 1"), LocalDate.of(2026, 1, 5),
        ).timetable
    )

    private fun apply(reply: String) = planner.replaceTimetable(planner.timetableId, parseDraft(reply, AiPrefs("Sem 1"), known = planner))

    @Test fun contactsAreAddedWithoutWipingWhatIsThere() {
        val id = planner.teachers[0].id
        val after = apply("""{"subjects":[{"id":${planner.subjects[0].id},"name":"Maths","teacher":"Mr X"}],
            "teachers":[{"id":$id,"name":"Mr X","phone":"","email":"x@school.org","officeHours":"Mon 2pm"}],
            "classes":[{"subject":"Maths","day":1,"start":"09:00","end":"10:00"}]}""")
        assertEquals(1, after.teachers.size)
        assertEquals(listOf("111", "x@school.org", "Mon 2pm"), after.teachers[0].let { listOf(it.phone, it.email, it.officeHours) })
    }

    @Test fun renamingKeepsTheSameSubjectAndTeacher() {
        val after = apply("""{"name":"Autumn","subjects":[{"id":${planner.subjects[0].id},"name":"Algebra","teacher":"Dr Y","color":"#FF0000"}],
            "teachers":[{"id":${planner.teachers[0].id},"name":"Dr Y"}],
            "classes":[{"subject":"Algebra","day":2,"start":"10:00","end":"11:30"}]}""")
        assertEquals("Autumn", after.timetableName)
        assertEquals(listOf("Algebra"), after.subjects.map { it.name })
        assertEquals(planner.subjects[0].id, after.subjects[0].id)
        assertEquals(0xFFFF0000, after.subjects[0].color)
        assertEquals(listOf("Dr Y"), after.teachers.map { it.name })
        assertEquals("111", after.teachers[0].phone)
        assertEquals(listOf(2 to 600), after.lessons.map { it.day to it.start })
    }

    @Test fun aNewTeacherAndAClassTeacherChange() {
        val after = apply("""{"teachers":[{"name":"Ms New","phone":"999"}],
            "classes":[{"subject":"Maths","day":1,"start":"09:00","end":"10:00","teacher":"Ms New"}]}""")
        assertEquals(listOf("Mr X", "Ms New"), after.teachers.map { it.name })
        assertEquals("Ms New", after.teacher(after.lessons[0].teacherId)!!.name)
    }
}

class AiTasksTest {
    private val today = LocalDate.of(2026, 12, 17)
    private val subjects = listOf(Subject(1, "Physics"), Subject(2, "Maths"))

    @Test fun readsTasksAndMatchesSubjects() {
        val (found, notes) = parseTasks(
            """Sure! {"tasks":[
              {"title":"Physics: Ex 5.2 Q1-6","type":"homework","subject":"physics","date":"2026-12-19"},
              {"title":"Unit test","type":"exam","subject":"Chemistry","date":"2026-12-22","time":"09:30"},
              {"title":"Bring ruler","type":"reminder","date":""}],"notes":"Third has no date"}""",
            subjects, today,
        )
        assertEquals(3, found.size)
        assertEquals(1L, found[0].subjectId); assertEquals("Ex 5.2 Q1-6", found[0].title)
        assertEquals(LocalDate.of(2026, 12, 19), found[0].date)
        assertEquals(TaskType.Exam, found[1].type); assertEquals(570, found[1].time); assertEquals("Chemistry", found[1].subjectName)
        assertTrue(found[2].guessed); assertEquals(today, found[2].date)
        assertEquals("Third has no date", notes)
        assertEquals(RemindMode.None, found[2].toTask().remind)
    }

    @Test fun wordyAnswerAndEmptyListAreNotes() {
        assertTrue(runCatching { parseTasks("I cannot see a picture.", subjects, today) }.exceptionOrNull() is AiNote)
        assertEquals("Blurry", (runCatching { parseTasks("""{"tasks":[],"notes":"Blurry"}""", subjects, today) }.exceptionOrNull() as AiNote).message)
    }
}

class AiChatContextTest {
    private val today = LocalDate.of(2026, 12, 17)
    private val planner = Planner(
        subjects = listOf(Subject(1, "Physics", objective = 0.6)),
        teachers = listOf(Teacher(1, "Dr Rao", phone = "98765", email = "rao@x.org")),
        tasks = listOf(
            Task(1, "Ex 5.2", TaskType.Homework, LocalDate.of(2026, 12, 19), 1),
            Task(2, "Old", TaskType.Homework, LocalDate.of(2026, 12, 10), 1),
            Task(3, "Finished", TaskType.Homework, LocalDate.of(2026, 12, 16), 1, done = true),
        ),
        grades = listOf(Grade(1, 1, 0.5, LocalDate.of(2026, 12, 1), category = "Written", weight = 30.0, note = "secret note")),
        attendance = listOf(Attendance(1, AttendanceType.Absent, LocalDate.of(2026, 12, 2), 1)),
    )

    @Test fun includesHomeworkGradesAndAttendanceButNoContactsOrNotes() {
        val text = planner.describeForAi(Settings(gradingSystem = "100"), today)
        assertTrue(text, "2026-12-19 (sat) homework: Ex 5.2 [Physics]" in text)
        assertTrue("OVERDUE" in text)
        assertTrue("DONE IN THE LAST 2 WEEKS" in text && "Finished" in text)
        assertTrue("Physics: average 50 from 1 grade(s), total weight 30" in text)
        assertTrue("goal 60" in text)
        assertTrue("Physics: 1 absent" in text)
        assertFalse("98765" in text || "rao@x.org" in text || "secret note" in text)
    }

    @Test fun worksWithoutATimetable() {
        assertTrue("TIMETABLE: not set up yet." in Planner().describeForAi(Settings(), today))
    }
}

class AiMemoryTest {
    @Test fun splitsTheRememberLineOffTheAnswer() {
        val (text, fact) = splitRemember("Your average is 54.\n\nREMEMBER: The student wants 65 in Physics.")
        assertEquals("Your average is 54.", text)
        assertEquals("The student wants 65 in Physics.", fact)
        assertEquals(null, splitRemember("Nothing is due.").second)
        assertEquals("**Remember:** I am in batch B".let { splitRemember("ok\n$it").second }, "I am in batch B")
    }

    @Test fun memoryBlockOnlyWhenOnAndNotEmpty() {
        val items = listOf(MemoryItem(1, "I am in batch B"))
        assertTrue("- I am in batch B" in AiMemory(true, items).block())
        assertEquals("", AiMemory(false, items).block())
        assertEquals("", AiMemory(true).block())
    }
}

class UpdateTest {
    @Test fun comparesVersions() {
        assertTrue(isNewer("v1.1", "1.0"))
        assertTrue(isNewer("v2.0", "1.9.9"))
        assertTrue(isNewer("1.0.1", "1.0"))
        assertFalse(isNewer("v1.0", "1.0"))
        assertFalse(isNewer("v0.9", "1.0"))
    }
}
