// Home screen widgets: real scrolling lists with colored blocks, as in the reference app.
package com.example.studentplanner

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import androidx.core.graphics.ColorUtils
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

enum class WidgetKind { Combo, Day, UpNext, AgendaList, AgendaWeek }

private const val CLASS = 0
private const val TASK = 1
private const val HEAD = 2

/** One row of a widget list. */
class WItem(
    val type: Int, val title: String, val time: String = "", val room: String = "",
    val color: Int = 0, val done: Boolean = false, val id: Long = 0, val sub: String = "",
)

private fun night(context: Context) =
    context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

/** The soft block color used behind a class, lighter (or darker at night) than the subject color. */
private fun block(context: Context, base: Long?): Int {
    val color = base?.toInt() ?: 0xFF757575.toInt()
    return if (night(context)) ColorUtils.blendARGB(color, Color.BLACK, 0.45f) else ColorUtils.blendARGB(color, Color.WHITE, 0.6f)
}

private fun classItem(context: Context, planner: Planner, date: LocalDate, lesson: Lesson, withDay: Boolean): WItem {
    val subject = planner.subject(lesson.subjectId)
    val day = if (withDay) dayName(date.dayOfWeek.value) + " • " else ""
    return WItem(
        CLASS, subject?.name ?: "Class", "$day${formatTime(lesson.start)} - ${formatTime(lesson.end)}",
        lesson.room.ifEmpty { subject?.room.orEmpty() }, block(context, subject?.color),
    )
}

/** Classes still to come, today first, over the next week. */
private fun coming(planner: Planner, settings: Settings): List<Pair<LocalDate, Lesson>> {
    val now = LocalDateTime.now()
    val minutes = now.hour * 60 + now.minute
    return (0L..7L).flatMap { d ->
        val date = now.toLocalDate().plusDays(d)
        planner.lessonsOn(date, settings).filter { d > 0 || it.end > minutes }.map { date to it }
    }
}

private fun taskItem(planner: Planner, task: Task) = WItem(
    TASK, task.title, color = (planner.subject(task.subjectId)?.color ?: task.color)?.toInt() ?: 0xFF757575.toInt(),
    done = task.done, id = task.id, sub = planner.subject(task.subjectId)?.name.orEmpty(),
)

private fun widgetItems(context: Context, store: Store, kind: WidgetKind, selected: LocalDate): List<WItem> {
    val planner = store.planner
    val settings = store.settings
    val today = LocalDate.now()
    val tasks = planner.tasks.filter { !it.archived && (settings.showCompleted || !it.done) }.sortedBy { it.time ?: 0 }
    return when (kind) {
        WidgetKind.Combo -> coming(planner, settings).drop(1).map { classItem(context, planner, it.first, it.second, it.first != today) }
        WidgetKind.UpNext -> coming(planner, settings).map { classItem(context, planner, it.first, it.second, it.first != today) }
        WidgetKind.Day -> planner.lessonsOn(selected, settings).map { classItem(context, planner, selected, it, false) }
        WidgetKind.AgendaWeek -> tasks.filter { it.date == selected }.map { taskItem(planner, it) }
        WidgetKind.AgendaList -> (0L..30L).flatMap { d ->
            val date = today.plusDays(d)
            val day = tasks.filter { it.date == date || (d == 0L && !it.done && it.date < date) }
            if (day.isEmpty()) emptyList() else listOf(WItem(HEAD, dayHeader(date))) + day.map { taskItem(planner, it) }
        }
    }
}

// ---- Per-widget state: the day or week a widget is showing ----

private fun prefs(context: Context) = context.getSharedPreferences("widgets", Context.MODE_PRIVATE)
private fun selected(context: Context, id: Int): LocalDate =
    prefs(context).getLong("sel_$id", 0).let { if (it == 0L) LocalDate.now() else LocalDate.ofEpochDay(it) }

private fun select(context: Context, id: Int, date: LocalDate) = prefs(context).edit().putLong("sel_$id", date.toEpochDay()).apply()

// ---- The list behind each widget ----

class WidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Factory(
        applicationContext, WidgetKind.valueOf(intent.getStringExtra("kind")!!),
        intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0),
    )

    private class Factory(val context: Context, val kind: WidgetKind, val id: Int) : RemoteViewsFactory {
        var items = emptyList<WItem>()

        override fun onCreate() {}
        override fun onDataSetChanged() {
            items = widgetItems(context, load(context), kind, selected(context, id))
        }

        override fun onDestroy() {}
        override fun getCount() = items.size
        override fun getViewTypeCount() = 3
        override fun getItemId(position: Int) = position.toLong()
        override fun hasStableIds() = false
        override fun getLoadingView(): RemoteViews? = null

        override fun getViewAt(position: Int): RemoteViews {
            val item = items.getOrNull(position) ?: return RemoteViews(context.packageName, R.layout.widget_item_header)
            return when (item.type) {
                CLASS -> RemoteViews(context.packageName, R.layout.widget_item_class).apply {
                    setInt(R.id.i_bg, "setColorFilter", item.color)
                    setTextViewText(R.id.i_title, item.title)
                    setTextViewText(R.id.i_time, item.time)
                    setTextViewText(R.id.i_room, item.room)
                    setViewVisibility(R.id.i_room, if (item.room.isEmpty()) View.GONE else View.VISIBLE)
                    setOnClickFillInIntent(R.id.i_bg, Intent())
                }
                TASK -> RemoteViews(context.packageName, R.layout.widget_item_task).apply {
                    setTextViewText(R.id.i_title, item.title)
                    setTextViewText(R.id.i_sub, item.sub)
                    setViewVisibility(R.id.i_sub, if (item.sub.isEmpty()) View.GONE else View.VISIBLE)
                    setViewVisibility(R.id.i_dot, if (item.sub.isEmpty()) View.GONE else View.VISIBLE)
                    setInt(R.id.i_dot, "setColorFilter", item.color)
                    setImageViewResource(R.id.i_check, if (item.done) R.drawable.ic_w_check_on else R.drawable.ic_w_check_off)
                    // Tapping the circle completes the task; the template intent below handles it.
                    setOnClickFillInIntent(R.id.i_check, Intent().putExtra("task", item.id))
                }
                else -> RemoteViews(context.packageName, R.layout.widget_item_header).apply { setTextViewText(R.id.i_title, item.title) }
            }
        }
    }
}

// ---- Building and updating ----

private val widgetClasses = mapOf(
    ComboWidget::class.java to WidgetKind.Combo, DayWidget::class.java to WidgetKind.Day, UpNextWidget::class.java to WidgetKind.UpNext,
    AgendaListWidget::class.java to WidgetKind.AgendaList, AgendaWeekWidget::class.java to WidgetKind.AgendaWeek,
)

private fun broadcast(context: Context, cls: Class<*>, id: Int, action: String, value: Long = 0, mutable: Boolean = false): PendingIntent {
    val intent = Intent(context, cls).setAction(action).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id).putExtra("value", value)
        // Extras are ignored when intents are compared, so the address has to differ.
        .setData(Uri.parse("widget://$id/$action/$value"))
    val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE
    return PendingIntent.getBroadcast(context, 0, intent, flags)
}

private val dayCells = intArrayOf(R.id.w_day0, R.id.w_day1, R.id.w_day2, R.id.w_day3, R.id.w_day4, R.id.w_day5, R.id.w_day6)
private val dayNames = intArrayOf(R.id.w_day0_name, R.id.w_day1_name, R.id.w_day2_name, R.id.w_day3_name, R.id.w_day4_name, R.id.w_day5_name, R.id.w_day6_name)
private val dayNumbers = intArrayOf(R.id.w_day0_num, R.id.w_day1_num, R.id.w_day2_num, R.id.w_day3_num, R.id.w_day4_num, R.id.w_day5_num, R.id.w_day6_num)

private fun buildViews(context: Context, store: Store, cls: Class<*>, kind: WidgetKind, id: Int): RemoteViews {
    val today = LocalDate.now()
    val sel = selected(context, id)
    val planner = store.planner
    val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    val adapter = Intent(context, WidgetService::class.java).putExtra("kind", kind.name).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        .setData(Uri.parse("widget://$id/${kind.name}"))

    if (kind == WidgetKind.Combo) {
        val views = RemoteViews(context.packageName, R.layout.widget_combo)
        val next = coming(planner, store.settings).firstOrNull()
        val subject = next?.let { planner.subject(it.second.subjectId) }
        views.setInt(R.id.c_block, "setColorFilter", (subject?.color ?: 0xFF0B57D0).toInt())
        views.setTextViewText(R.id.c_title, if (next == null) "No classes" else subject?.name ?: "Class")
        views.setTextViewText(
            R.id.c_time,
            next?.let { (if (it.first == today) "Today" else dayName(it.first.dayOfWeek.value)) + " • ${formatTime(it.second.start)} - ${formatTime(it.second.end)}" }.orEmpty(),
        )
        views.setTextViewText(R.id.c_room, next?.second?.room?.ifEmpty { subject?.room.orEmpty() }.orEmpty())
        views.setRemoteAdapter(R.id.widget_list, adapter)
        views.setEmptyView(R.id.widget_list, R.id.widget_empty)
        views.setOnClickPendingIntent(R.id.widget_root, open)
        views.setPendingIntentTemplate(R.id.widget_list, open)
        return views
    }

    val views = RemoteViews(context.packageName, R.layout.widget_list)
    views.setRemoteAdapter(R.id.widget_list, adapter)
    views.setEmptyView(R.id.widget_list, R.id.widget_empty)
    views.setOnClickPendingIntent(R.id.w_add, open)
    views.setOnClickPendingIntent(R.id.w_refresh, broadcast(context, cls, id, "refresh"))
    views.setViewVisibility(R.id.w_prev, View.GONE)
    views.setViewVisibility(R.id.w_next, View.GONE)
    // Tapping a task's circle completes it; tapping a class opens the app.
    views.setPendingIntentTemplate(R.id.widget_list, if (kind == WidgetKind.AgendaList || kind == WidgetKind.AgendaWeek) broadcast(context, cls, id, "toggle", mutable = true) else open)

    when (kind) {
        WidgetKind.Day -> {
            views.setTextViewText(R.id.widget_title, dayName(sel.dayOfWeek.value) + " • " + if (sel == today) "Today" else shortDate(sel))
            views.setViewVisibility(R.id.w_prev, View.VISIBLE)
            views.setViewVisibility(R.id.w_next, View.VISIBLE)
            views.setOnClickPendingIntent(R.id.w_prev, broadcast(context, cls, id, "move", -1))
            views.setOnClickPendingIntent(R.id.w_next, broadcast(context, cls, id, "move", 1))
        }
        WidgetKind.UpNext -> {
            views.setTextViewText(R.id.widget_title, "Up Next")
            val all = planner.lessonsOn(today, store.settings)
            val now = LocalDateTime.now().let { it.hour * 60 + it.minute }
            views.setTextViewText(R.id.widget_footer, "${all.count { it.end <= now }} / ${all.size} today")
            views.setViewVisibility(R.id.widget_footer, if (all.isEmpty()) View.GONE else View.VISIBLE)
        }
        WidgetKind.AgendaList -> views.setTextViewText(R.id.widget_title, "Agenda")
        WidgetKind.AgendaWeek -> {
            views.setTextViewText(R.id.widget_title, sel.format(DateTimeFormatter.ofPattern("MMM yyyy")))
            views.setViewVisibility(R.id.w_prev, View.VISIBLE)
            views.setViewVisibility(R.id.w_next, View.VISIBLE)
            views.setOnClickPendingIntent(R.id.w_prev, broadcast(context, cls, id, "move", -7))
            views.setOnClickPendingIntent(R.id.w_next, broadcast(context, cls, id, "move", 7))
            views.setViewVisibility(R.id.w_strip, View.VISIBLE)
            val busy = planner.tasks.filter { !it.done && !it.archived }.map { it.date }.toSet()
            weekOf(sel, store.settings).forEachIndexed { i, date ->
                views.setTextViewText(dayNames[i], date.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()))
                val label = if (date in busy) "${date.dayOfMonth}•" else "${date.dayOfMonth}"
                views.setTextViewText(dayNumbers[i], label)
                val picked = date == sel
                views.setInt(dayNumbers[i], "setBackgroundResource", if (picked) R.drawable.widget_selected else 0)
                views.setTextColor(dayNumbers[i], if (picked) Color.WHITE else if (night(context)) 0xFFE3E2E9.toInt() else 0xFF1A1B20.toInt())
                views.setOnClickPendingIntent(dayCells[i], broadcast(context, cls, id, "pick", date.toEpochDay()))
            }
        }
        else -> {}
    }
    return views
}

fun updateWidgets(context: Context) {
    val manager = AppWidgetManager.getInstance(context) ?: return
    var store: Store? = null
    for ((cls, kind) in widgetClasses) {
        val ids = manager.getAppWidgetIds(ComponentName(context, cls))
        if (ids.isEmpty()) continue
        val current = store ?: load(context).also { store = it }
        ids.forEach { manager.updateAppWidget(it, buildViews(context, current, cls, kind, it)) }
        manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_list)
    }
}

abstract class PlannerWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = updateWidgets(context)

    override fun onDeleted(context: Context, ids: IntArray) {
        prefs(context).edit().apply { ids.forEach { remove("sel_$it") } }.apply()
    }

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)
        val value = intent.getLongExtra("value", 0)
        when (intent.action) {
            "refresh" -> {}
            "move" -> select(context, id, selected(context, id).plusDays(value))
            "pick" -> select(context, id, LocalDate.ofEpochDay(value))
            "toggle" -> {
                val task = intent.getLongExtra("task", 0)
                val store = load(context)
                save(context, store.update { copy(tasks = tasks.map { if (it.id == task) it.copy(done = !it.done) else it }) })
                return // save() already refreshed every widget
            }
            else -> return super.onReceive(context, intent)
        }
        updateWidgets(context)
    }
}

class ComboWidget : PlannerWidget()
class DayWidget : PlannerWidget()
class UpNextWidget : PlannerWidget()
class AgendaListWidget : PlannerWidget()
class AgendaWeekWidget : PlannerWidget()
