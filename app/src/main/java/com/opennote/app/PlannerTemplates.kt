package com.opennote.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas

/** Undated background sections; all user writing stays independent, editable pen ink. */
data class PlannerSection(val label: String, val left: Float, val top: Float, val right: Float, val bottom: Float,
    val rows: Int = 0, val columnLabels: List<String> = emptyList(), val hours: List<String> = emptyList(),
    val firstColumnFraction: Float? = null) {
    init {
        require(left >= 0f && top >= 0f && right <= 1f && bottom <= 1f && left < right && top < bottom)
        require(rows >= 0 && (hours.isEmpty() || hours.size == rows))
        require(firstColumnFraction == null || firstColumnFraction > 0f && firstColumnFraction < 1f && columnLabels.size > 1)
    }
}
data class PlannerLayout(val title: String, val dateLabel: String, val sections: List<PlannerSection>)

fun plannerLayout(template: PageTemplate, landscape: Boolean = false): PlannerLayout? {
    val days = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    return when (template) {
        PageTemplate.MONTHLY_PLANNER -> PlannerLayout("MY MONTHLY PLAN", "Month / Year:", listOf(
            PlannerSection("Priorities", .04f, .18f, .26f, .50f, rows = 5),
            PlannerSection("Notes", .04f, .54f, .26f, .95f, rows = 7),
            PlannerSection("Calendar", .29f, .18f, .96f, .95f, rows = 6, columnLabels = days)))
        PageTemplate.WEEKLY_PLANNER -> {
            val columns = if (landscape) 4 else 2
            val rows = 8 / columns
            val gap = .025f; val width = (.92f - gap * (columns - 1)) / columns
            val height = (.77f - gap * (rows - 1)) / rows
            PlannerLayout("MY WEEKLY PLAN", "Week of:", (listOf("Goals & priorities") + days).mapIndexed { index, label ->
                val x = .04f + (index % columns) * (width + gap)
                val y = .18f + (index / columns) * (height + gap)
                PlannerSection(label, x, y, x + width, y + height, rows = if (landscape) 5 else 3)
            })
        }
        PageTemplate.DAILY_PLANNER -> PlannerLayout("MY DAILY PLAN", "Date:", listOf(
            PlannerSection("Today's schedule", .04f, .18f, .65f, .95f, rows = 18,
                hours = (6..23).map { "%02d:00".format(java.util.Locale.ROOT, it) }),
            PlannerSection("Priorities", .69f, .18f, .96f, .44f, rows = 3),
            PlannerSection("Tasks", .69f, .48f, .96f, .72f, rows = 4),
            PlannerSection("Notes", .69f, .76f, .96f, .95f, rows = 3)))
        PageTemplate.HABIT_TRACKER -> PlannerLayout("MONTHLY HABIT TRACKER", "Month / Year:", listOf(
            PlannerSection("Habit tracker", .04f, .18f, .96f, .72f, rows = 12,
                columnLabels = listOf("Habit") + (1..31).map(Int::toString), firstColumnFraction = .22f),
            PlannerSection("Reflection", .04f, .76f, .96f, .95f, rows = 3)))
        PageTemplate.MEAL_PLANNER -> PlannerLayout("WEEKLY MEAL PLAN", "Week of:", listOf(
            PlannerSection("Meals", .04f, .18f, .96f, .69f, rows = 7,
                columnLabels = listOf("Day", "Breakfast", "Lunch", "Dinner"), hours = days, firstColumnFraction = .13f),
            PlannerSection("Grocery list", .04f, .73f, .55f, .95f, rows = 5),
            PlannerSection("Prep & recipes", .58f, .73f, .96f, .95f, rows = 5)))
        PageTemplate.LESSON_PLAN -> PlannerLayout("LESSON PLAN", "Date / Week:", listOf(
            PlannerSection("Lesson plan", .04f, .18f, .96f, .72f, rows = 8,
                columnLabels = listOf("Class", "Topic", "Learning outcomes"), firstColumnFraction = .14f),
            PlannerSection("Notes", .04f, .76f, .96f, .95f, rows = 3)))
        else -> null
    }
}

internal fun DrawScope.drawPlannerTemplate(template: PageTemplate, view: PageViewport, paper: PaperStyle): Boolean {
    val layout = plannerLayout(template, view.pageSize.width > view.pageSize.height) ?: return false
    val width = view.pageSize.width * view.scale
    val height = view.pageSize.height * view.scale
    val unit = minOf(width, height)
    val line = (unit * .0012f * paper.lineWidth).coerceAtLeast(.6f)
    val ruling = Color(paper.rulingColor)
    val lightPaper = ((paper.color shr 16 and 255) + (paper.color shr 8 and 255) + (paper.color and 255)) > 384
    fun labelChannel(channel: Int) = if (lightPaper) (channel * .55f).toInt() else (channel + (255 - channel) * .78f).toInt()
    val labelColor = (0xff shl 24) or (labelChannel(paper.rulingColor shr 16 and 255) shl 16) or
        (labelChannel(paper.rulingColor shr 8 and 255) shl 8) or labelChannel(paper.rulingColor and 255)
    fun point(x: Float, y: Float) = Offset(view.left + x * width, view.top + y * height)
    fun text(label: String, x: Float, baseline: Float, fontSize: Float, maximumWidth: Float, bold: Boolean = false) {
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = labelColor; textSize = fontSize
            typeface = android.graphics.Typeface.create("sans-serif", if (bold) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
        var shown = label
        while (paint.measureText(shown) > maximumWidth && paint.textSize > unit * .009f) paint.textSize *= .92f
        val count = paint.breakText(shown, true, maximumWidth, null)
        if (count < shown.length) shown = shown.take((count - 1).coerceAtLeast(0)) + "…"
        drawContext.canvas.nativeCanvas.drawText(shown, view.left + x * width, view.top + baseline * height, paint)
    }
    drawRoundRect(ruling.copy(alpha = .12f), point(.04f, .035f), Size(width * .92f, height * .07f),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(unit * .012f))
    text(layout.title, .06f, .082f, unit * .033f, width * .88f, true)
    text(layout.dateLabel, .04f, .145f, unit * .019f, width * .35f)
    drawLine(ruling, point(.28f, .15f), point(.70f, .15f), line)
    layout.sections.forEach { section ->
        val sectionWidth = section.right - section.left
        val header = minOf(.045f, (section.bottom - section.top) * .21f)
        val contentTop = section.top + header
        val contentHeight = section.bottom - contentTop
        val corner = androidx.compose.ui.geometry.CornerRadius(unit * .01f)
        drawRoundRect(ruling.copy(alpha = .08f), point(section.left, section.top), Size(sectionWidth * width, header * height), cornerRadius = corner)
        drawRoundRect(ruling, point(section.left, section.top), Size(sectionWidth * width, (section.bottom - section.top) * height), cornerRadius = corner, style = Stroke(line))
        if (section.columnLabels.isNotEmpty()) {
            val columns = section.columnLabels.size
            val firstWidth = section.firstColumnFraction?.let { sectionWidth * it } ?: sectionWidth / columns
            val otherWidth = if (columns > 1) (sectionWidth - firstWidth) / (columns - 1) else firstWidth
            section.columnLabels.forEachIndexed { column, label ->
                val columnWidth = if (column == 0) firstWidth else otherWidth
                val x = section.left + if (column == 0) 0f else firstWidth + (column - 1) * otherWidth
                text(label, x + minOf(.006f, columnWidth * .12f), section.top + header * .70f,
                    minOf(unit * .017f, columnWidth * width * .46f), columnWidth * width * .86f, true)
                if (column > 0) drawLine(ruling, point(x, section.top), point(x, section.bottom), line)
            }
        } else text(section.label, section.left + .012f, section.top + header * .70f, unit * .020f, sectionWidth * width * .88f, true)
        drawLine(ruling, point(section.left, contentTop), point(section.right, contentTop), line)
        if (section.rows > 0) {
            val rowHeight = contentHeight / section.rows
            repeat(section.rows) { row ->
                val y = contentTop + row * rowHeight
                if (row > 0) drawLine(ruling.copy(alpha = if (section.columnLabels.isNotEmpty()) 1f else .55f),
                    point(section.left, y), point(section.right, y), line)
                if (section.hours.isNotEmpty()) text(section.hours[row], section.left + .010f, y + rowHeight * .63f,
                    minOf(unit * .018f, rowHeight * height * .45f), sectionWidth * width * ((section.firstColumnFraction ?: .17f) - .02f))
            }
            if (section.hours.isNotEmpty() && section.columnLabels.isEmpty()) drawLine(ruling.copy(alpha = .55f), point(section.left + sectionWidth * .17f, contentTop),
                point(section.left + sectionWidth * .17f, section.bottom), line)
        }
    }
    return true
}
