package com.leanbitlab.ltvl

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.leanbitlab.ltvl.data.LtvDbHelper
import com.leanbitlab.ltvl.data.PrefsStore
import com.leanbitlab.ltvl.media.PosterLoader
import com.leanbitlab.ltvl.media.BitmapMemoryCache
import com.leanbitlab.ltvl.media.IconDiskCache
import com.leanbitlab.ltvl.media.IconLoader
import com.leanbitlab.ltvl.media.WallpaperLoader
import com.leanbitlab.ltvl.system.AppRepository
import com.leanbitlab.ltvl.tenza.Ambiance
import com.leanbitlab.ltvl.system.accueillir
import com.leanbitlab.ltvl.tenza.Comptes
import com.leanbitlab.ltvl.tenza.Decor
import com.leanbitlab.ltvl.tenza.Secours
import com.leanbitlab.ltvl.tenza.Sons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi

class LtvApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Secours.installer(this)
        registerActivityLifecycleCallbacks(ecrans)
        getSharedPreferences("tenza_conscience", MODE_PRIVATE).edit().clear().apply() // 1.5.0 could keep a Gemini key there
        ContextCompat.registerReceiver(this, ecran, IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON) }, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /** One of our own screens is in front. */
    var devant = false
        private set
    private val ecrans = object : ActivityLifecycleCallbacks {
        private var resumed: Activity? = null
        override fun onActivityResumed(activity: Activity) { resumed = activity; devant = true }
        override fun onActivityPaused(activity: Activity) { if (resumed === activity) { resumed = null; devant = false } }
        override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    /** The logo shows when the launcher starts and when the box wakes up, not at every return to the home screen. */
    var introVue = false

    /** Many boxes sleep instead of switching off: the launcher stays in memory and never starts again. */
    private val ecran = object : BroadcastReceiver() {
        private val main = Handler(Looper.getMainLooper())
        private val tropTard = Runnable { introVue = true } // woke up in another app: no logo at a later return home
        override fun onReceive(context: Context, intent: Intent) {
            main.removeCallbacks(tropTard)
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                introVue = false
                if (comptes.existent) comptes.fermer() // whoever wakes it up says who they are
            } else {
                main.postDelayed(tropTard, 10_000)
                if (comptes.verrouille) accueillir(this@LtvApp)
            }
        }
    }

    @Volatile private var decor: Pair<String, Bitmap>? = null

    private fun decorKey(a: Ambiance) = resources.displayMetrics.run { "${a.id}:${widthPixels}x$heightPixels" }

    /** The city if it is in memory. Cheap. */
    fun decorPret(a: Ambiance): Bitmap? = decor?.takeIf { it.first == decorKey(a) }?.second

    /** The city of a theme. Draws it the first time: not on the main thread. */
    @Synchronized
    fun decor(a: Ambiance): Bitmap = decorPret(a) ?: resources.displayMetrics.run { Decor.dessiner(a, widthPixels, heightPixels) }
        .also { decor = decorKey(a) to it }

    val db by lazy { LtvDbHelper(this) }
    /** Set by a restore. Lives here to survive the recreate that follows; if the process dies, the picture just stays. */
    var askBackdrop = false

    val prefs by lazy { PrefsStore(this) }
    val comptes by lazy { Comptes(this).also { it.auVerrou = { accueillir(this) }; if (it.reprendre()) introVue = true } }
    val sons by lazy { Sons(this, prefs) }
    val apps by lazy { AppRepository(this, db) { icons.remove(it); iconLoader.forget(it) } }
    val icons by lazy { IconDiskCache(cacheDir) }
    val bitmaps by lazy { BitmapMemoryCache() }
    val iconLoader by lazy { IconLoader(this, bitmaps, icons, prefs) }
    val posters by lazy { PosterLoader(this, bitmaps) }
    @OptIn(ExperimentalCoroutinesApi::class)
    val iconDispatcher = Dispatchers.IO.limitedParallelism(2)
    /** Network waits must not hold up icons and the wallpaper. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val netDispatcher = Dispatchers.IO.limitedParallelism(2)
    /** Slow poster servers must not hold up the weather and updates either. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val posterDispatcher = Dispatchers.IO.limitedParallelism(2)
    /** One writer at a time, so layout edits cannot overwrite each other. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val dbDispatcher = Dispatchers.IO.limitedParallelism(1)
    val wallpaper by lazy { WallpaperLoader(filesDir, cacheDir) }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) evictBitmaps()
        // Kept (about 4 MB) while merely hidden, so the home screen returns with its picture; dropped when memory runs short.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) { wallpaper.release(); decor = null }
    }

    /** Also for the screensaver to call when it starts. */
    fun evictBitmaps() {
        bitmaps.evictAll()
    }
}
