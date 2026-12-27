package com.leanbitlab.ltvl.system

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import com.leanbitlab.ltvl.media.openHttp
import com.leanbitlab.ltvl.media.readCapped
import com.leanbitlab.ltvl.media.replaceFile
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** Where the versions of TenzaOS Projecteur are published. */
const val DEPOT = "laconsciencemoi-spec/TenzaOS-Projecteur"

private const val MAX_JSON = 1024 * 1024
private const val MAX_APK = 100L * 1024 * 1024

class Release(val version: String, val apkUrl: String)

/** True if [latest] (a tag such as "v1.0.1") is a higher version than [current]. */
internal fun isNewer(latest: String, current: String): Boolean {
    fun parts(v: String) = v.trimStart('v', 'V').substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
    val a = parts(latest)
    val b = parts(current)
    for (i in 0 until maxOf(a.size, b.size)) {
        val diff = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
        if (diff != 0) return diff > 0
    }
    return '-' !in latest && '-' in current // the final version after its beta
}

/** The answer of GitHub, or null if it holds no app. */
internal fun readRelease(json: String): Release? = runCatching {
    val release = JSONObject(json)
    val assets = release.getJSONArray("assets")
    (0 until assets.length()).map(assets::getJSONObject).firstOrNull { it.getString("name").endsWith(".apk") }
        ?.let { Release(release.getString("tag_name").trimStart('v', 'V'), it.getString("browser_download_url")) }
}.getOrNull()

/** Blocks: run off the main thread. Null if the check failed. */
fun latestRelease(): Release? = runCatching {
    val conn = openHttp("https://api.github.com/repos/$DEPOT/releases/latest") ?: return null
    try { conn.readCapped(MAX_JSON)?.let(::readRelease) } finally { conn.disconnect() }
}.getOrNull()

/** Blocks. Downloads to the cache, reporting percent; a failed download leaves no file. */
fun download(context: Context, release: Release, onProgress: (Int) -> Unit): File? = runCatching {
    val dir = File(context.cacheDir, "updates").apply { mkdirs() }
    File(dir, "update.apk").also { apk -> replaceFile(apk, dir) { part -> fetch(release.apkUrl, part, onProgress) } }
}.getOrNull()

private fun fetch(address: String, part: File, onProgress: (Int) -> Unit) {
    val conn = openHttp(address) ?: throw IOException("No answer")
    try {
        val total = conn.contentLength.toLong()
        part.outputStream().use { out ->
            conn.inputStream.use { input ->
                val buffer = ByteArray(16 * 1024)
                var done = 0L
                var last = -1
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    done += n
                    if (done > MAX_APK) throw IOException("Too large")
                    val percent = if (total > 0) (done * 100 / total).toInt() else 0
                    if (percent != last) onProgress(percent).also { last = percent }
                }
            }
        }
        check(total < 0 || part.length() == total) { "Got ${part.length()} of $total bytes" }
    } finally {
        conn.disconnect()
    }
}

/**
 * Blocks. Hands the file to Android, which refuses it unless it has the signature of the installed app.
 * The first time Android asks the user; from Android 12 on, an app may then replace itself without a question.
 * False if the file is not a newer TenzaOS or could not be handed over.
 */
fun install(context: Context, apk: File): Boolean = runCatching {
    val packages = context.packageManager
    val info = packages.getPackageArchiveInfo(apk.path, 0) ?: return false
    if (info.packageName != context.packageName) return false
    if (PackageInfoCompat.getLongVersionCode(info) <= PackageInfoCompat.getLongVersionCode(packages.getPackageInfo(context.packageName, 0))) return false
    val installer = packages.packageInstaller
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
        setAppPackageName(context.packageName)
        setSize(apk.length())
        if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
    }
    val id = installer.createSession(params)
    try {
        installer.openSession(id).use { session ->
            session.openWrite("tenzaos", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0 // Android adds the result to it
            session.commit(PendingIntent.getBroadcast(context, id, Intent(context, InstallReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or mutable).intentSender)
        }
    } catch (e: Exception) {
        runCatching { installer.abandonSession(id) }
        throw e
    }
    true
}.getOrDefault(false)

/** What Android answers to [install]. A success is never seen here: the app has been replaced and starts again. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val ask = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                runCatching { context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { onFailed?.invoke() }
            }
            else -> onFailed?.invoke()
        }
    }

    companion object {
        /** Set by the page that shows the progress. Main thread. */
        var onFailed: (() -> Unit)? = null
    }
}
