package com.leanbitlab.ltvl.tenza

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.leanbitlab.ltvl.R
import com.leanbitlab.ltvl.system.launchIntent
import com.leanbitlab.ltvl.ui.LauncherActivity

/** Counts crashes in a row. A home screen that crashes at every start would lock the user out of the projector. */
object Secours {
    private const val CLE = "plantages"
    private const val STABLE_MS = 60_000L

    private fun prefs(context: Context) = context.getSharedPreferences("tenza_secours", Context.MODE_PRIVATE)

    fun actif(context: Context) = prefs(context).getInt(CLE, 0) >= 2

    fun oublier(context: Context) { prefs(context).edit().remove(CLE).commit() }

    fun noter(context: Context) { prefs(context).run { edit().putInt(CLE, getInt(CLE, 0) + 1).commit() } } // commit: the process is about to end

    private class Garde(val app: Application, val next: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            runCatching { noter(app) }
            next?.uncaughtException(t, e)
        }
    }

    fun installer(app: Application) {
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(Garde(app, (old as? Garde)?.next ?: old))
    }

    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** The full home screen is up: after a minute without a crash the count starts again. */
    fun surveiller(context: Context) {
        val app = context.applicationContext
        main.removeCallbacksAndMessages(null)
        main.postDelayed({ oublier(app) }, STABLE_MS)
    }
}

/** A plain list that needs nothing of the rest of the launcher: no database, pictures or theme. */
class SecoursActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val entries = ArrayList<Pair<String, () -> Unit>>()
        entries += getString(R.string.safe_retry) to {
            Secours.oublier(this)
            open(Intent(this, LauncherActivity::class.java))
            finish()
        }
        entries += getString(R.string.safe_other_home) to { open(Intent(Settings.ACTION_HOME_SETTINGS), Intent(Settings.ACTION_SETTINGS)) }
        entries += getString(R.string.android_settings) to { open(Intent(Settings.ACTION_SETTINGS)) }
        try {
            val found = listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER).flatMap {
                @Suppress("DEPRECATION")
                packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(it), 0)
            }.filter { it.activityInfo.packageName != packageName }.distinctBy { it.activityInfo.packageName }
            entries += found.map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }.sortedBy { it.first.lowercase() }
                .map { (label, name) -> label to { launchIntent(packageManager, name)?.let { open(it) }; Unit } }
        } catch (e: RuntimeException) {
            Log.w("Secours", "No app list", e)
        }
        val pad = (32 * resources.displayMetrics.density).toInt()
        val list = ListView(this).apply {
            adapter = ArrayAdapter(this@SecoursActivity, android.R.layout.simple_list_item_1, entries.map { it.first })
            setOnItemClickListener { _, _, at, _ -> entries[at].second() }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(TextView(this@SecoursActivity).apply { setText(R.string.safe_title); textSize = 22f })
            addView(TextView(this@SecoursActivity).apply { setText(R.string.safe_text); textSize = 15f; setPadding(0, pad / 4, 0, pad / 2) })
            addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        })
        list.requestFocus()
        list.visibility = View.VISIBLE
    }

    private fun open(vararg intents: Intent) {
        for (intent in intents) if (runCatching { startActivity(intent) }.isSuccess) return
    }

    @Deprecated("Deprecated in Java")
    @Suppress("GestureBackNavigation", "MissingSuperCall")
    override fun onBackPressed() = Unit // this is the home screen
}
