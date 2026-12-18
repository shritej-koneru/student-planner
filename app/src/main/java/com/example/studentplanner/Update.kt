package com.example.studentplanner

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL

const val REPO = "shritej-koneru/student-planner"

@Serializable private class GhRelease(@SerialName("tag_name") val tag: String, val body: String? = null, @SerialName("html_url") val page: String)

class Release(val version: String, val notes: String, val page: String)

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

/** Looks for a newer release of this app on GitHub. Installing is left to the browser and Android, so the app needs no install permission. */
object Updates {
    enum class Status { Idle, Checking, UpToDate, Available, Failed }

    var status by mutableStateOf(Status.Idle); private set
    var release by mutableStateOf<Release?>(null); private set
    var error by mutableStateOf(""); private set
    /** The "update available" popup; Ignore only hides it for this run. */
    var popup by mutableStateOf(false)

    fun current(c: Context) = c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "0"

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
            return Release(gh.tag, gh.body.orEmpty().trim(), gh.page)
        } finally {
            http.disconnect()
        }
    }

    /** Opens the release page in the browser, where the APK can be downloaded and opened. */
    fun open(c: Context, release: Release) =
        c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.page)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
fun UpdateSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status = Updates.status
    val release = Updates.release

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
            Button({ Updates.open(context, release) }, Modifier.fillMaxWidth()) { Text("Download update") }
            Text("This opens the GitHub release in your browser. Download student-planner.apk there and open it to update.", color = muted)
        }
    }
}
