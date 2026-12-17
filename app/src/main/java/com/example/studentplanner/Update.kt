package com.example.studentplanner

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

const val REPO = "shritej-koneru/student-planner"

@Serializable private class GhAsset(val name: String, val size: Long = 0, @SerialName("browser_download_url") val url: String)
@Serializable private class GhRelease(@SerialName("tag_name") val tag: String, val body: String? = null, val assets: List<GhAsset> = emptyList())

class Release(val version: String, val notes: String, val url: String, val size: Long)

/** True when [latest] (like "v1.2") is a higher version than [current] (like "1.0"). */
fun isNewer(latest: String, current: String): Boolean {
    fun parts(s: String) = s.trimStart('v', 'V').split('.', '-').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
    val a = parts(latest)
    val b = parts(current)
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }
        if (x != y) return x > y
    }
    return false
}

/** Looks for a newer release of this app on GitHub, downloads its APK and hands it to the Android installer. */
object Updates {
    enum class Status { Idle, Checking, UpToDate, Available, Failed }

    var status by mutableStateOf(Status.Idle); private set
    var release by mutableStateOf<Release?>(null); private set
    var progress by mutableStateOf<Float?>(null); private set
    var downloaded by mutableStateOf<File?>(null); private set
    var error by mutableStateOf(""); private set
    /** The "update available" popup; Ignore only hides it for this run. */
    var popup by mutableStateOf(false)

    fun current(c: Context) = c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "0"
    private fun dir(c: Context) = File(c.cacheDir, "update")

    suspend fun check(c: Context, popupIfNew: Boolean = false) {
        status = Status.Checking
        error = ""
        try {
            val found = withContext(Dispatchers.IO) { latest() }
            release = found?.takeIf { isNewer(it.version, current(c)) }
            status = if (release != null) Status.Available else Status.UpToDate
            if (release != null && popupIfNew) popup = true
        } catch (e: Exception) {
            status = Status.Failed
            error = "Couldn't reach GitHub. Check your internet connection and try again."
        }
    }

    private fun latest(): Release? {
        val http = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
        http.connectTimeout = 15_000
        http.readTimeout = 15_000
        http.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (http.responseCode == 404) return null // no release published yet
            val gh = Json { ignoreUnknownKeys = true }.decodeFromString<GhRelease>(http.inputStream.bufferedReader().readText())
            val apk = gh.assets.firstOrNull { it.name.endsWith(".apk") } ?: return null
            return Release(gh.tag, gh.body.orEmpty().trim(), apk.url, apk.size)
        } finally {
            http.disconnect()
        }
    }

    suspend fun download(c: Context) {
        val r = release ?: return
        progress = 0f
        error = ""
        try {
            val file = withContext(Dispatchers.IO) {
                dir(c).apply { deleteRecursively(); mkdirs() }
                val target = File(dir(c), "student-planner-${r.version}.apk")
                val part = File(dir(c), "download.part")
                val http = URL(r.url).openConnection() as HttpURLConnection
                http.connectTimeout = 15_000
                http.readTimeout = 30_000
                http.inputStream.use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(32 * 1024)
                        var done = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (r.size > 0) progress = done.toFloat() / r.size
                        }
                    }
                }
                http.disconnect()
                if (r.size > 0 && part.length() != r.size) error("incomplete")
                val info = c.packageManager.getPackageArchiveInfo(part.path, 0)
                if (info?.packageName != c.packageName) error("not this app")
                part.renameTo(target)
                target
            }
            downloaded = file
        } catch (e: Exception) {
            error = "The download didn't finish. Try again."
            dir(c).deleteRecursively()
        }
        progress = null
    }

    /** Opens the Android installer. Returns false when the user must first allow installs from this app. */
    fun install(c: Context): Boolean {
        val file = downloaded ?: return true
        if (!c.packageManager.canRequestPackageInstalls()) {
            c.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return false
        }
        val uri = FileProvider.getUriForFile(c, "${c.packageName}.files", file)
        c.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return true
    }

    fun deleteDownload(c: Context) {
        dir(c).deleteRecursively()
        downloaded = null
    }

    /** On start: a downloaded APK that is no longer newer than the installed app (it was installed) is deleted. */
    fun cleanUp(c: Context) {
        val me = current(c)
        dir(c).listFiles()?.forEach { f ->
            val v = c.packageManager.getPackageArchiveInfo(f.path, 0)?.versionName
            if (v == null || !isNewer(v, me)) f.delete()
        }
    }
}

@Composable
fun UpdateSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status = Updates.status
    val release = Updates.release
    var needAllow by remember { mutableStateOf(false) }

    Section {
        Entry("Student Planner", "Installed version ${Updates.current(context)}", icon = Icons.Outlined.Info)
        Entry(
            "GitHub repository", REPO, icon = Icons.Outlined.Code,
            onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/$REPO")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
        )
    }
    Label("Updates")
    Section {
        when (status) {
            Updates.Status.Checking -> Entry("Checking for updates…", icon = Icons.Outlined.Sync) { CircularProgressIndicator(Modifier.size(24.dp)) }
            Updates.Status.UpToDate -> Entry("You're up to date", "This is the newest version", icon = Icons.Outlined.CheckCircle)
            Updates.Status.Failed -> Entry("Couldn't check", Updates.error, icon = Icons.Outlined.ErrorOutline)
            Updates.Status.Available -> Entry("Version ${release?.version?.trimStart('v', 'V')} is available", "A newer version of Student Planner is on GitHub", icon = Icons.Outlined.SystemUpdate)
            Updates.Status.Idle -> Entry("Check GitHub for a newer version", icon = Icons.Outlined.SystemUpdate)
        }
        if (status != Updates.Status.Checking) Entry("Check for updates", icon = Icons.Outlined.Refresh, onClick = { scope.launch { Updates.check(context) } })
    }

    if (status == Updates.Status.Available && release != null) {
        if (release.notes.isNotBlank()) {
            Label("What's new")
            Section { Text(release.notes.take(1200), Modifier.padding(16.dp)) }
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val progress = Updates.progress
            when {
                progress != null -> {
                    LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
                    Text("Downloading… ${(progress * 100).toInt()}%")
                }
                Updates.downloaded != null -> {
                    Button({ needAllow = !Updates.install(context) }, Modifier.fillMaxWidth()) { Text("Install update") }
                    OutlinedButton({ Updates.deleteDownload(context) }, Modifier.fillMaxWidth()) { Text("Delete downloaded file") }
                    if (needAllow) Text("Allow Student Planner to install apps in the settings that just opened, come back and tap Install again.")
                }
                else -> {
                    val mb = if (release.size > 0) " (${"%.1f".format(release.size / 1048576.0)} MB)" else ""
                    Button({ scope.launch { Updates.download(context) } }, Modifier.fillMaxWidth()) { Text("Download update$mb") }
                    if (Updates.error.isNotEmpty()) Text(Updates.error, color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
