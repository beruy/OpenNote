package com.opennote.app

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class PlannerTemplateTest {
    @Test fun monthlyCalendarHasSixUndatedWeeksAndSpaceForPriorities() {
        val layout = plannerLayout(PageTemplate.MONTHLY_PLANNER)!!
        val calendar = layout.sections.single { it.columnLabels.isNotEmpty() }
        assertEquals(6, calendar.rows)
        assertEquals(listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"), calendar.columnLabels)
        assertEquals(setOf("Priorities", "Notes", "Calendar"), layout.sections.map { it.label }.toSet())
    }
    @Test fun weeklyCardsKeepEveryDayInBothOrientationsWithoutOverlap() {
        listOf(false, true).forEach { landscape ->
            val sections = plannerLayout(PageTemplate.WEEKLY_PLANNER, landscape)!!.sections
            assertEquals(8, sections.size)
            assertEquals(8, sections.map { it.label }.distinct().size)
            sections.forEachIndexed { i, a -> sections.drop(i + 1).forEach { b ->
                assertFalse(a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top)
            } }
        }
    }
    @Test fun dailyScheduleHasHourlySlotsAndSeparateNotesAndTasks() {
        val layout = plannerLayout(PageTemplate.DAILY_PLANNER)!!
        val schedule = layout.sections.single { it.hours.isNotEmpty() }
        assertEquals(18, schedule.rows)
        assertEquals("06:00", schedule.hours.first()); assertEquals("23:00", schedule.hours.last())
        assertEquals(setOf("Priorities", "Tasks", "Notes"), layout.sections.filter { it.hours.isEmpty() }.map { it.label }.toSet())
        assertTrue(layout.sections.filter { it.hours.isEmpty() }.all { it.left > schedule.right })
    }
    @Test fun newTemplatesDoNotRenumberOlderPaperAndRoundTripWithHandwriting() {
        val original = listOf("BLANK", "LINED", "GRID", "DOTTED", "CORNELL", "MUSIC", "HEXAGON", "ISOMETRIC", "LEGAL", "ENGINEERING", "CORNELL_B", "MUSIC_LARGE", "TABLATURE")
        assertEquals(original, PageTemplate.entries.take(original.size).map { it.name })
        listOf(PageTemplate.MONTHLY_PLANNER, PageTemplate.WEEKLY_PLANNER, PageTemplate.DAILY_PLANNER,
            PageTemplate.HABIT_TRACKER, PageTemplate.MEAL_PLANNER, PageTemplate.LESSON_PLAN).forEach { template ->
            val ink = Ink(listOf(InkPoint(.2f, .3f), InkPoint(.3f, .35f)), 0xff884422.toInt(), 4f)
            val page = NoteDocument(template = template).add(ink)
            val bytes = ByteArrayOutputStream().also { NoteCodec.write(page, it) }.toByteArray()
            val loaded = NoteCodec.read(ByteArrayInputStream(bytes))
            assertEquals(template, loaded.template); assertEquals(ink, loaded.strokes.single())
            assertEquals(InkTool.PEN, loaded.strokes.single().tool)
        }
    }

    @Test fun habitAndMealLayoutsHaveDistinctWritableSections() {
        val habit = plannerLayout(PageTemplate.HABIT_TRACKER)!!.sections.first()
        assertEquals(listOf("Habit") + (1..31).map(Int::toString), habit.columnLabels)
        assertEquals(12, habit.rows)
        assertTrue(habit.firstColumnFraction!! > 1f / habit.columnLabels.size)
        val meal = plannerLayout(PageTemplate.MEAL_PLANNER)!!.sections
        assertEquals(listOf("Day", "Breakfast", "Lunch", "Dinner"), meal.first().columnLabels)
        assertEquals(7, meal.first().hours.size)
        assertEquals(listOf("Meals", "Grocery list", "Prep & recipes"), meal.map { it.label })
    }

    @Test fun lessonPlanHasClassTopicAndOutcomeColumns() {
        val sections = plannerLayout(PageTemplate.LESSON_PLAN)!!.sections
        assertEquals(listOf("Class", "Topic", "Learning outcomes"), sections.first().columnLabels)
        assertEquals(8, sections.first().rows)
        assertEquals(listOf("Lesson plan", "Notes"), sections.map { it.label })
    }
}
