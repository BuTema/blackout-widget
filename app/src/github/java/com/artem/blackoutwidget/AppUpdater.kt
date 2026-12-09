package com.artem.blackoutwidget

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Build installed by hand from GitHub: finds out whether the "Latest build" release is newer than this
 * build, and downloads and starts the installer for it. Every CI build replaces that release and names its
 * commit in the notes ("Automatic build of abc1234"), which is compared with the commit this app was built from.
 */
object AppUpdater {
    const val enabled = true

    private const val RELEASE = "https://api.github.com/repos/BuTema/blackout-widget/releases/tags/latest"
    private const val APK = "blackout-widget.apk"
    private const val CHECK_EVERY_MS = 60L * 60L * 1000L
    private const val MIME = "application/vnd.android.package-archive"

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("updates", Context.MODE_PRIVATE)

    /** The newer build, or null when this one is the latest, was postponed, or GitHub cannot be reached. */
    suspend fun check(ctx: Context): UpdateInfo? = withContext(Dispatchers.IO) {
        val current = BuildConfig.COMMIT
        if (current == "dev") return@withContext null // a local build has nothing to compare with
        val p = prefs(ctx)
        val now = System.currentTimeMillis()
        if (now - p.getLong("checked", 0L) >= CHECK_EVERY_MS) {
            try {
                val found = fetchLatest()
                if (found != null) {
                    p.edit().putString("build", found.info.build).putString("url", found.info.url)
                        .putInt("number", found.info.number ?: 0).putLong("checked", now).also { saveNotes(it, found) }.apply()
                }
            } catch (e: Exception) {
                // Offline or rate-limited: keep what was found last time and try again later.
            }
        }
        val build = p.getString("build", null)
        val url = p.getString("url", null)
        val number = p.getInt("number", 0).takeIf { it > 0 }
        if (build == null || url == null || build == p.getString("dismissed", null)) return@withContext null
        val info = UpdateInfo(build, url, number, storedNotes(ctx, p))
        if (isNewer(info)) info else null
    }

    /** The check behind the button in Settings: asks GitHub now and tells a failure apart from "up to date". */
    suspend fun checkNow(ctx: Context): UpdateResult = withContext(Dispatchers.IO) {
        val current = BuildConfig.COMMIT
        val p = prefs(ctx)
        val found = try {
            fetchLatest()
        } catch (e: Exception) {
            null
        } ?: return@withContext UpdateResult(null, failed = true)
        p.edit().putString("build", found.info.build).putString("url", found.info.url).putInt("number", found.info.number ?: 0)
            .putLong("checked", System.currentTimeMillis()).remove("dismissed").also { saveNotes(it, found) }.apply()
        val withNotes = UpdateInfo(found.info.build, found.info.url, found.info.number, storedNotes(ctx, p))
        UpdateResult(if (current == "dev" || !isNewer(withNotes)) null else withNotes)
    }

    /**
     * Newer means a higher build number than this one (the number of the CI run, which is also the version code),
     * so a release that is older or the same never prompts; without a number in the notes the commits are compared.
     */
    private fun isNewer(info: UpdateInfo): Boolean =
        if (info.number != null) info.number > BuildConfig.VERSION_CODE else info.build != BuildConfig.COMMIT

    /** The release notes carry the changelog of every language in hidden blocks: <!--CHANGELOG:uk ... -->. */
    private val NOTES = Regex("<!--CHANGELOG:(\\w+)\\R(.*?)-->", RegexOption.DOT_MATCHES_ALL)

    private fun saveNotes(editor: android.content.SharedPreferences.Editor, found: Found) {
        for (language in L10n.SUPPORTED) editor.putString("notes_$language", found.notes[language].orEmpty())
    }

    /** A release found on GitHub with the changelog text of each language. */
    private class Found(val info: UpdateInfo, val notes: Map<String, String>)

    /** What is new since this build, in the language chosen in the app. */
    private fun storedNotes(ctx: Context, p: android.content.SharedPreferences): String =
        Changelog.newerThan(p.getString("notes_" + L10n.current(ctx), "").orEmpty(), BuildConfig.VERSION_CODE)

    private fun fetchLatest(): Found? {
        val connection = URL(RELEASE).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.setRequestProperty("User-Agent", "blackout-widget")
            if (connection.responseCode != 200) return null
            val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val build = Regex("build of ([0-9a-f]{7,40})").find(json.optString("body"))?.groupValues?.get(1) ?: return null
            val number = Regex("run (\\d+)").find(json.optString("body"))?.groupValues?.get(1)?.toIntOrNull()
            val notes = NOTES.findAll(json.optString("body")).associate { it.groupValues[1] to it.groupValues[2] }
            val assets = json.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                if (asset.optString("name") == APK) {
                    return Found(UpdateInfo(build.take(7), asset.getString("browser_download_url"), number), notes)
                }
            }
            return null
        } finally {
            connection.disconnect()
        }
    }

    fun dismiss(ctx: Context, info: UpdateInfo) {
        prefs(ctx).edit().putString("dismissed", info.build).apply()
    }

    /**
     * Downloads the APK and, when it is done, opens the system installer for it. Only one download runs at a time
     * ([UpdateState.download] is active until it ends), and its progress is published there.
     */
    fun install(ctx: Context, info: UpdateInfo) {
        val app = ctx.applicationContext
        if (UpdateState.download.value.active) return
        if (!app.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(app, R.string.update_allow, Toast.LENGTH_LONG).show()
            app.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + app.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        }
        val manager = app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val request = DownloadManager.Request(Uri.parse(info.url))
            .setTitle(app.getString(R.string.app_name))
            .setMimeType(MIME)
            // Progress while downloading only: no "download complete" notification, the installer opens by itself.
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            .setDestinationInExternalFilesDir(app, Environment.DIRECTORY_DOWNLOADS, "blackout-widget-${info.build}.apk")
        val id = manager.enqueue(request)
        UpdateState.download.value = DownloadState(active = true, progress = null)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L) != id) return
                app.unregisterReceiver(this)
                val file = manager.getUriForDownloadedFile(id) ?: return
                app.startActivity(
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(file, MIME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION),
                )
            }
        }
        ContextCompat.registerReceiver(app, receiver, IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE), ContextCompat.RECEIVER_EXPORTED)
        // Progress for the bar; the receiver above starts the installer, this only watches and unlocks the buttons.
        CoroutineScope(Dispatchers.IO).launch {
            var failed = true
            while (true) {
                val cursor = manager.query(DownloadManager.Query().setFilterById(id))
                var status = -1
                var done = 0L
                var total = 0L
                cursor?.use {
                    if (it.moveToFirst()) {
                        status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                        done = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                        total = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                    }
                }
                if (status == DownloadManager.STATUS_SUCCESSFUL) {
                    failed = false
                    break
                }
                // Gone (cancelled in the system downloads) or failed.
                if (status == -1 || status == DownloadManager.STATUS_FAILED) break
                UpdateState.download.value = DownloadState(true, if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null)
                delay(300)
            }
            UpdateState.download.value = DownloadState()
            if (failed) {
                try {
                    app.unregisterReceiver(receiver)
                } catch (e: IllegalArgumentException) {
                    // already unregistered
                }
                withContext(Dispatchers.Main) { Toast.makeText(app, R.string.update_download_failed, Toast.LENGTH_LONG).show() }
            }
        }
    }
}
