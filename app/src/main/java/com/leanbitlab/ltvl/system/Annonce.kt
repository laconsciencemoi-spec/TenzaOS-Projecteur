package com.leanbitlab.ltvl.system

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import com.leanbitlab.ltvl.LtvApp
import com.leanbitlab.ltvl.R
import com.leanbitlab.ltvl.ui.LauncherActivity
import kotlin.concurrent.thread

private const val TACHE = 72
private const val AVIS = 73
private const val CANAL = "tenza_maj"
private const val TOUTES_LES_MS = 6 * 60 * 60 * 1000L

private fun avis(context: Context) = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
private fun version(context: Context) = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

/** Asks GitHub four times a day, also while another app is open. The question says nothing about the user. */
class AnnonceService : JobService() {
    @Volatile private var arrete = false

    override fun onStartJob(params: JobParameters): Boolean {
        thread {
            val release = latestRelease()
            if (!arrete) {
                if (release != null) runCatching { annoncerVersion(this, release) }
                jobFinished(params, release == null) // offline: sooner than the next turn
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { arrete = true; return true }
}

/** One notification per version, and none for a version put off with "Later". */
internal fun annoncerVersion(context: Context, release: Release): Boolean {
    val prefs = (context.applicationContext as LtvApp).prefs
    if (!isNewer(release.version, version(context)) || release.version == prefs.updateLater || release.version == prefs.updateNotified) return false
    val manager = avis(context)
    if (Build.VERSION.SDK_INT >= 24 && !manager.areNotificationsEnabled()) return false // told once they are allowed
    val builder = if (Build.VERSION.SDK_INT >= 26) {
        manager.createNotificationChannel(NotificationChannel(CANAL, context.getString(R.string.update_notify), NotificationManager.IMPORTANCE_HIGH))
        Notification.Builder(context, CANAL)
    } else {
        @Suppress("DEPRECATION")
        Notification.Builder(context).setPriority(Notification.PRIORITY_HIGH)
    }
    val open = Intent(context, LauncherActivity::class.java).putExtra(MISE_A_JOUR, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    manager.notify(AVIS, builder.setSmallIcon(R.drawable.ic_row_refresh)
        .setContentTitle(context.getString(R.string.update_title))
        .setContentText(context.getString(R.string.update_available, release.version))
        .setContentIntent(PendingIntent.getActivity(context, AVIS, open, PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0))
        .setAutoCancel(true).build())
    prefs.updateNotified = release.version
    return true
}

/** The home screen was opened from the notification. */
const val MISE_A_JOUR = "mise_a_jour"

fun retirerAnnonce(context: Context) = avis(context).cancel(AVIS)

/** Keeps the turn going, and removes a notification about a version that is now installed. */
fun planifierAnnonce(context: Context) {
    runCatching {
        val told = (context.applicationContext as LtvApp).prefs.updateNotified
        if (told != null && !isNewer(told, version(context))) retirerAnnonce(context)
        val jobs = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        if (jobs.allPendingJobs.none { it.id == TACHE }) jobs.schedule(JobInfo.Builder(TACHE, ComponentName(context, AnnonceService::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(TOUTES_LES_MS).setPersisted(true).build())
    }
}
