package com.example.studentplanner

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

private fun dataFile(context: Context) = AtomicFile(File(context.filesDir, "planner.json"))

fun load(context: Context): Store {
    val file = dataFile(context)
    if (!file.baseFile.exists()) return Store()
    return try {
        Store.fromJson(String(file.readFully()))
    } catch (e: Exception) {
        // Keep the unreadable file so the next save does not destroy it.
        file.baseFile.copyTo(File(file.baseFile.path + ".bad"), overwrite = true)
        Store()
    }
}

// ponytail: rewrites the whole file on the main thread; move to Room if it grows past a few hundred KB.
fun save(context: Context, store: Store) {
    val file = dataFile(context)
    val out = file.startWrite()
    try {
        out.write(store.toJson().toByteArray())
        file.finishWrite(out)
    } catch (e: Exception) {
        file.failWrite(out)
        throw e
    }
    schedule(context, store)
    updateWidgets(context)
}

class PlannerViewModel(app: Application) : AndroidViewModel(app) {
    var store by mutableStateOf(load(app))
        private set

    val planner get() = store.planner
    val settings get() = store.settings

    fun replace(next: Store) {
        store = next
        save(getApplication(), next)
    }

    /** Picks up what the recording service saved while this screen was open. */
    fun reload() {
        store = load(getApplication())
    }

    fun edit(change: Planner.() -> Planner) = replace(store.update(change))
    fun set(change: Settings.() -> Settings) = replace(store.copy(settings = store.settings.change()))
}

// ---- Notifications ----

private fun millis(time: LocalDateTime) = time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

/** Sets one alarm for the next notification; the receiver chains the following one. */
fun schedule(context: Context, store: Store, after: LocalDateTime = LocalDateTime.now()) {
    val alarms = context.getSystemService(AlarmManager::class.java)
    val next = store.alerts(after, after.plusDays(30)).firstOrNull()
    val intent = Intent(context, AlarmReceiver::class.java).putExtra("at", next?.at?.toString())
    val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    // Inexact on purpose: needs no exact-alarm permission. Delivery can be a few minutes late.
    if (next == null) alarms.cancel(pending) else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis(next.at), pending)
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val store = load(context)
        val now = LocalDateTime.now()
        val due = intent.getStringExtra("at")?.let(LocalDateTime::parse)
        if (due != null) {
            val until = maxOf(now, due)
            store.alerts(due.minusSeconds(1), until).forEach { post(context, store.settings, it) }
            schedule(context, store, until)
        } else schedule(context, store) // boot, clock change or app update
        updateWidgets(context)
    }

    private fun post(context: Context, settings: Settings, alert: Alert) {
        val sound = if (alert.isClass) settings.classSound else settings.summarySound
        val id = (if (alert.isClass) "class" else "tasks") + if (sound) "" else "_silent"
        val name = (if (alert.isClass) "Class alerts" else "Task reminders") + if (sound) "" else " (silent)"
        val importance = if (sound) NotificationManager.IMPORTANCE_DEFAULT else NotificationManager.IMPORTANCE_LOW
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(id, name, importance))
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        manager.notify(
            alert.hashCode(),
            Notification.Builder(context, id)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(alert.title)
                .setContentText(alert.text)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }
}
