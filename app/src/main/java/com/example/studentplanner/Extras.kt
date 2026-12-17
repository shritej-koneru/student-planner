// Background recording, home screen widgets, attachment files, zip backups and the picture gallery.
@file:OptIn(ExperimentalMaterial3Api::class)

package com.example.studentplanner

import android.app.*
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.BitmapFactory
import android.graphics.Color as AColor
import android.graphics.drawable.Icon as AIcon
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.provider.OpenableColumns
import android.text.SpannableStringBuilder
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.widget.RemoteViews
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.graphics.ColorUtils
import java.io.File
import java.io.OutputStream
import java.net.URLConnection
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

// ---- Attachments live in the app's own folder, so backups can include them ----

private fun attachmentDir(context: Context) = File(context.filesDir, "attachments")

fun attachmentFile(context: Context, attachment: Attachment) = File(attachmentDir(context), attachment.uri)

/** Copies a picked file into the app and returns how to refer to it, or null if it could not be read. */
fun copyAttachment(context: Context, uri: Uri): Attachment? {
    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "Attachment"
    val file = File(attachmentDir(context).apply { mkdirs() }, "${System.currentTimeMillis()}_${name.replace('/', '_')}")
    return try {
        context.contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } }
        Attachment(name, file.name)
    } catch (e: Exception) {
        file.delete()
        null
    }
}

fun openAttachment(context: Context, attachment: Attachment) {
    val file = attachmentFile(context, attachment).takeIf { it.exists() } ?: return
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, URLConnection.guessContentTypeFromName(attachment.name) ?: "*/*")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { context.startActivity(view) }
}

private val imageTypes = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic")
fun Attachment.isPicture() = name.substringAfterLast('.').lowercase() in imageTypes

@Composable
fun PicturesScreen(vm: PlannerViewModel, nav: Nav) {
    val context = LocalContext.current
    val pictures = vm.planner.tasks.flatMap { task -> task.attachments.filter { it.isPicture() }.map { task to it } }
        .filter { attachmentFile(context, it.second).exists() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Picture attachments") },
                navigationIcon = { IconButton(nav::pop) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { inner ->
        if (pictures.isEmpty()) Box(Modifier.padding(inner)) { Empty(Icons.Outlined.Image, "No pictures", "Pictures you attach to events will show up here") }
        else LazyVerticalGrid(
            GridCells.Adaptive(110.dp), Modifier.padding(inner), contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(pictures) { (task, picture) ->
                // ponytail: decodes on the main thread at a quarter size; fine for a few dozen photos.
                val bitmap = remember(picture) {
                    BitmapFactory.decodeFile(attachmentFile(context, picture).path, BitmapFactory.Options().apply { inSampleSize = 4 })
                }
                Column(Modifier.clickable { openAttachment(context, picture) }) {
                    if (bitmap != null) Image(
                        bitmap.asImageBitmap(), picture.name, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)),
                        contentScale = ContentScale.Crop,
                    )
                    Text(task.title, Modifier.padding(top = 4.dp), maxLines = 1, style = MaterialTheme.typography.bodySmall, color = muted)
                }
            }
        }
    }
}

// ---- Backup: a zip with the data and the files ----

fun writeBackup(context: Context, store: Store, out: OutputStream) = ZipOutputStream(out).use { zip ->
    zip.putNextEntry(ZipEntry("planner.json"))
    zip.write(store.toJson().toByteArray())
    zip.closeEntry()
    for (dir in listOf("recordings", "attachments")) {
        File(context.filesDir, dir).listFiles()?.forEach { file ->
            zip.putNextEntry(ZipEntry("$dir/${file.name}"))
            file.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
    }
}

/** A backup read from a picked file, ready to apply once the user confirms. */
class Backup(val store: Store, private val copy: File) {
    fun apply(context: Context) {
        val zip = runCatching { ZipFile(copy) }.getOrNull() ?: return // older backups are plain json
        zip.use {
            for (dir in listOf("recordings", "attachments")) File(context.filesDir, dir).deleteRecursively()
            it.entries().asSequence().filter { e -> !e.isDirectory }.forEach { e ->
                val dir = e.name.substringBefore('/')
                if (dir != "recordings" && dir != "attachments") return@forEach
                // Only the file name is used, so a crafted entry cannot write outside the app folder.
                val target = File(File(context.filesDir, dir).apply { mkdirs() }, File(e.name).name)
                it.getInputStream(e).use { input -> target.outputStream().use { out -> input.copyTo(out) } }
            }
        }
    }
}

/** Throws when the file is not a Student Planner backup. */
fun readBackup(context: Context, uri: Uri): Backup {
    val copy = File(context.cacheDir, "restore.tmp")
    context.contentResolver.openInputStream(uri)!!.use { input -> copy.outputStream().use { input.copyTo(it) } }
    val text = runCatching { ZipFile(copy).use { zip -> zip.getInputStream(zip.getEntry("planner.json")).readBytes() } }
        .getOrElse { copy.readBytes() }
    return Backup(Store.fromJson(String(text)), copy)
}

// ---- Recording keeps going with the screen off ----

object Recorder {
    var active by mutableStateOf(false)
    var failed by mutableStateOf(false)

    /** Counts finished recordings so the open app knows to reload what the service saved. */
    var saved by mutableIntStateOf(0)
}

class RecorderService : Service() {
    private var recorder: MediaRecorder? = null
    private var file: File? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") finish() else if (recorder == null) start()
        return START_NOT_STICKY
    }

    private fun start() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("recording", "Recording", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1, Intent(this, RecorderService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, "recording")
            .setSmallIcon(R.drawable.ic_stat).setContentTitle("Recording lecture").setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(AIcon.createWithResource(this, R.drawable.ic_stat), "Stop", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(1, notification)

        val target = File(File(filesDir, "recordings").apply { mkdirs() }, "${System.currentTimeMillis()}.m4a")
        val next = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
        try {
            next.setAudioSource(MediaRecorder.AudioSource.MIC)
            next.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            next.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            next.setOutputFile(target.path)
            next.prepare()
            next.start()
            recorder = next
            file = target
            Recorder.failed = false
            Recorder.active = true
        } catch (e: Exception) {
            next.release()
            target.delete()
            Recorder.failed = true
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun finish() {
        val active = recorder
        val target = file
        recorder = null
        file = null
        Recorder.active = false
        if (active != null && target != null) {
            // stop() throws when nothing was captured; drop that file.
            val ok = runCatching { active.stop() }.isSuccess
            active.release()
            if (ok) {
                val name = "Lecture " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("d MMM, HH:mm"))
                val store = load(this)
                save(this, store.update { copy(recordings = recordings.save(Recording(name = name, file = target.name, date = LocalDate.now())) { copy(id = it) }) })
                Recorder.saved++
            } else target.delete()
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (recorder != null) finish()
        super.onDestroy()
    }
}
