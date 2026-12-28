package com.leanbitlab.ltvl.system

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.core.content.ContextCompat
import com.leanbitlab.ltvl.LtvApp
import com.leanbitlab.ltvl.R
import com.leanbitlab.ltvl.tenza.Comptes

/** True if the app now in front must close: only what the user can open, not keyboards, dialogs of the system and other home screens. */
fun doitFermer(context: Context, name: String, comptes: Comptes): Boolean {
    if (comptes.permis(name)) return false
    if (comptes.estReglage(name)) return true
    if (launchIntent(context.packageManager, name) == null) return false
    val keyboards = ContextCompat.getSystemService(context, InputMethodManager::class.java)?.enabledInputMethodList.orEmpty()
    if (keyboards.any { it.packageName == name }) return false
    @Suppress("DEPRECATION")
    return context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0).none { it.activityInfo.packageName == name }
}

fun estAccueil(context: Context) =
    context.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
        ?.activityInfo?.packageName == context.packageName

/** "Usage access" in the settings of Android: tells which app is in front. */
fun accesUsage(context: Context): Boolean {
    val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
    @Suppress("DEPRECATION")
    return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
}

/** Android 10 and later let only the home app, or one drawn over the others, come to the front by itself. */
fun peutRevenir(context: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || estAccueil(context) || Settings.canDrawOverlays(context)

/**
 * Closes blocked apps without the accessibility service, which Android 13 and later refuse to apps that do not come from a store.
 * Every second it asks which app came to the front last. Nothing is stored or sent.
 */
class Garde : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var depuis = 0L
    private var devant: String? = null
    private val ronde = object : Runnable {
        override fun run() {
            if (!utile(this@Garde)) return stopSelf()
            regarder()
            main.postDelayed(this, RONDE_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Refused after a restart in the background: then it lives only as long as the home screen's process.
        runCatching {
            val note = avis()
            if (Build.VERSION.SDK_INT >= 34) startForeground(AVIS, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(AVIS, note)
        }
        main.removeCallbacks(ronde)
        main.post(ronde)
        return START_STICKY
    }

    override fun onDestroy() {
        main.removeCallbacks(ronde)
        super.onDestroy()
    }

    private fun regarder() {
        if (ContextCompat.getSystemService(this, PowerManager::class.java)?.isInteractive == false) return
        val now = System.currentTimeMillis()
        // The first time, and after the clock was changed, look further back. Otherwise overlap a little: events can arrive late.
        val from = if (depuis == 0L || now < depuis) now - PASSE_MS else depuis - 2 * RONDE_MS
        depuis = now
        val events = runCatching { (getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager).queryEvents(from, now + RONDE_MS) }.getOrNull()
        val event = UsageEvents.Event()
        while (events != null && events.hasNextEvent()) {
            events.getNextEvent(event)
            @Suppress("DEPRECATION") // the same value as ACTIVITY_RESUMED, which Android 10 added
            if (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) devant = event.packageName
        }
        val app = application as LtvApp
        val name = devant ?: return
        // One of our screens is already in front, and the event that says so is on its way.
        if (!app.devant && doitFermer(this, name, app.comptes)) accueillir(this)
    }

    private fun avis(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(NotificationChannel(CANAL, getString(R.string.parental), NotificationManager.IMPORTANCE_MIN))
            Notification.Builder(this, CANAL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder.setSmallIcon(R.drawable.ic_group_accounts).setContentTitle(getString(R.string.parental_on)).setOngoing(true).build()
    }

    companion object {
        private const val AVIS = 71
        const val CANAL = "tenza_garde"
        private const val RONDE_MS = 1000L
        private const val PASSE_MS = 10 * 60_000L

        fun utile(context: Context) = (context.applicationContext as LtvApp).comptes.existent && accesUsage(context)

        /** From a screen of ours: Android starts such a service only then. It stops by itself. */
        fun ajuster(context: Context) {
            if (utile(context)) runCatching { context.startService(Intent(context, Garde::class.java)) } // not startForegroundService: that one crashes the app if the notice is refused
        }
    }
}
