package com.leanbitlab.ltvl.ui

import com.leanbitlab.ltvl.data.AWAITING_INSTALL
import com.leanbitlab.ltvl.data.PrefsStore
import com.leanbitlab.ltvl.data.watchIntent
import com.leanbitlab.ltvl.data.visiblePrograms
import com.leanbitlab.ltvl.data.queryWatchNext
import com.leanbitlab.ltvl.data.canReadWatchNext
import com.leanbitlab.ltvl.data.WatchProgram
import android.Manifest
import android.animation.ValueAnimator
import android.media.tv.TvContract
import android.graphics.Rect
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.database.ContentObserver
import android.app.Activity
import android.content.ActivityNotFoundException
import androidx.core.content.pm.PackageInfoCompat
import android.content.BroadcastReceiver
import android.content.Context
import android.content.res.Configuration
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.provider.Settings
import android.content.pm.PackageManager
import androidx.annotation.RequiresApi
import com.leanbitlab.ltvl.data.WATCH_PERMISSION
import com.leanbitlab.ltvl.system.Garde
import com.leanbitlab.ltvl.system.MISE_A_JOUR
import com.leanbitlab.ltvl.system.planifierAnnonce
import com.leanbitlab.ltvl.system.retirerAnnonce
import com.leanbitlab.ltvl.system.WeatherReceiver
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.KeyEvent
import android.view.ViewConfiguration
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.window.OnBackInvokedDispatcher
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.os.ConfigurationCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.leanbitlab.ltvl.LtvApp
import com.leanbitlab.ltvl.R
import com.leanbitlab.ltvl.data.AppEntry
import com.leanbitlab.ltvl.data.BackupManager
import com.leanbitlab.ltvl.data.Category
import com.leanbitlab.ltvl.media.IconLoader
import com.leanbitlab.ltvl.media.replaceFile
import com.leanbitlab.ltvl.data.CategoryKind
import com.leanbitlab.ltvl.data.HomeRow
import com.leanbitlab.ltvl.data.LayoutData
import com.leanbitlab.ltvl.data.LayoutMode
import com.leanbitlab.ltvl.data.SortMode
import com.leanbitlab.ltvl.data.homeRows
import com.leanbitlab.ltvl.data.moveApp
import com.leanbitlab.ltvl.data.looseApps
import com.leanbitlab.ltvl.data.placeNewApps
import com.leanbitlab.ltvl.data.updateApp
import com.leanbitlab.ltvl.data.withDefaultCategories
import com.leanbitlab.ltvl.databinding.ActivityLauncherBinding
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.leanbitlab.ltvl.system.launchIntent
import com.leanbitlab.ltvl.system.Release
import com.leanbitlab.ltvl.system.isNewer
import com.leanbitlab.ltvl.system.latestRelease
import com.leanbitlab.ltvl.tenza.DecompteView
import com.leanbitlab.ltvl.tenza.IntroView
import com.leanbitlab.ltvl.tenza.Secours
import com.leanbitlab.ltvl.tenza.SecoursActivity
import com.leanbitlab.ltvl.tenza.SeuilActivity
import com.leanbitlab.ltvl.tenza.Son
import com.leanbitlab.ltvl.tenza.TraficView
import com.leanbitlab.ltvl.tenza.ambiance
import com.leanbitlab.ltvl.tenza.anneeMois
import com.leanbitlab.ltvl.tenza.inter
import com.leanbitlab.ltvl.tenza.nouvelAn
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// shortcut: fixed idle time, make it a setting if users ask.
private const val IDLE_SCREENSAVER_MS = 10 * 60 * 1000L
private const val AMBIENT_CHECK_MS = 1500L

class LauncherActivity : Activity(), HomeHost {
    private val app by lazy { application as LtvApp }
    private lateinit var views: ActivityLauncherBinding
    private val trafic by lazy { TraficView(this).apply { visibility = View.GONE } }
    private val categories by lazy { CategoryAdapter(this) }
    private val homeLayout by lazy { HomeLayoutManager(this, categories::firstRowBelowClock) }
    private var drawer: SettingsDrawer? = null

    override val scope = MainScope()
    override val icons get() = app.iconLoader
    override lateinit var style: CardStyle
        private set

    var layout = LayoutData(emptyList(), emptyList(), emptyList(), emptyList())
        private set

    /** Category and package being reordered with left and right. */
    override var moving: Pair<Long, String>? = null
        private set(value) {
            if (field == value) return
            field = value
            // Not a redraw, which would lose the focus.
            for (row in views.categories.children()) {
                val holder = views.categories.getChildViewHolder(row) as? AppsViewHolder ?: continue
                for (view in holder.binding.cards.children()) {
                    val card = holder.binding.cards.getChildViewHolder(view) as CardViewHolder
                    val position = card.bindingAdapterPosition
                    if (position >= 0) holder.adapter.showArrows(card, position) // else it is about to be bound
                }
            }
        }

    private fun ViewGroup.children() = (0 until childCount).map(::getChildAt)
    private var lastFocus: Pair<Long, String>? = null
    /** The focus to restore in Continue Watching, which loads after the first rows. A key press gives it up. */
    private var pendingWatch: Pair<Long, String>? = null

    private var packageReceiver: BroadcastReceiver? = null
    private val clockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            updateClock()
            planifierDecompte()
            statusBar.refresh() // data usage changes while we sit here
            if (app.prefs.timeBasedWallpaper && app.wallpaper.name(true) != wallpaperShown) loadWallpaper() // day turned to night
        }
    }
    private lateinit var statusBar: StatusBar
    private val handler = Handler(Looper.getMainLooper())

    /** The logo, in place but not started: its first image hides the home screen while it loads. */
    private var intro: IntroView? = null
    private var introEnCours = false
    private val lancerIntro = Runnable { lancerIntro() }

    // --- Accounts

    /** Without a session the home screen shows only its background, and the login screen opens over it. */
    private fun verrouiller() {
        val locked = app.comptes.verrouille
        (views.statusBar.parent as View).visibility = if (locked) View.INVISIBLE else View.VISIBLE
        if (!locked) return
        moving = null
        closeDrawer()
        lastFocus = null
        if (!introEnCours) startActivity(SeuilActivity.intention(this))
    }

    /** The settings of another account, or changed on another device: this screen is made again with them, once nobody is in the middle of something. */
    private fun reprendreProfil(): Boolean {
        if (!app.profilNeuf || introEnCours || decompte != null || enAttente != null || moving != null || drawer?.isOpen == true) return false
        app.profilNeuf = false
        lastFocus = null
        recreate()
        return true
    }
    private val surProfil: () -> Unit = { if (resumed) reprendreProfil() }

    /** For the Atelier: another account takes over. */
    fun verrouillerMaintenant() = verrouiller()

    private var enAttente: (() -> Unit)? = null
    /** The parent's password was typed just now: it holds until the next return to the home screen. */
    private var passeNeuf = false
    private var passeUtilise = false

    /** Does it at once, or after the parent's password if the account has rules. */
    fun avecParent(action: () -> Unit) {
        if (app.comptes.restreint) demanderMotDePasse(action) else action()
    }

    private fun demanderMotDePasse(action: () -> Unit) {
        enAttente = action
        @Suppress("DEPRECATION")
        startActivityForResult(SeuilActivity.intention(this, SeuilActivity.DEMANDE), REQUEST_PARENT)
    }

    private fun autorise(intent: Intent): Boolean {
        if (!app.comptes.existent) return true
        val target = intent.component?.packageName ?: intent.`package` ?: packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName ?: return true
        return app.comptes.permis(target)
    }

    private fun montrerIntro() {
        if (app.introVue) return
        app.introVue = true
        if (app.prefs.intro) rejouerIntro()
    }

    /** Also for the Atelier, to hear the startup sound again. */
    fun rejouerIntro() {
        if (intro != null) return
        introEnCours = true
        intro = IntroView(this, ambiance(app.prefs.ambianceId)).also {
            it.fin = { introEnCours = false; if (resumed && !reprendreProfil()) { verrouiller(); planifierDecompte(); showNotice() } }
            views.root.addView(it, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        // Behind the boot animation nobody would see or hear it: it starts once the window is in front.
        if (hasWindowFocus()) lancerIntro() else handler.postDelayed(lancerIntro, INTRO_AU_PLUS_TARD_MS)
    }

    private fun lancerIntro() {
        handler.removeCallbacks(lancerIntro)
        val vue = intro ?: return
        intro = null
        app.sons.avecDemarrage { vue.jouer() }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && intro != null) {
            handler.removeCallbacks(lancerIntro)
            // Just after power on, the sound output of a box is often not awake yet.
            handler.postDelayed(lancerIntro, if (SystemClock.elapsedRealtime() < 120_000) 1200 else 150)
        }
    }

    // --- The last minute of the year

    private var decompte: DecompteView? = null
    private val lancerDecompte = Runnable { planifierDecompte() }

    /** Counts down the last minute of the year on the home screen. Asked again at every return, every minute and every change of the clock. */
    private fun planifierDecompte() {
        handler.removeCallbacks(lancerDecompte)
        val now = app.heure()
        val cible = nouvelAn(now)
        val reste = cible - now
        views.root.keepScreenOn = decompte != null || reste in 0..VEILLEE_MS // the TV's own screensaver would hide it
        if (!resumed || reste <= -DecompteView.FETE_MS || cible == app.decompteVu || decompte?.essai == false) return
        if (reste > DecompteView.DUREE_MS) {
            if (reste <= VEILLEE_MS) handler.postDelayed(lancerDecompte, reste - DecompteView.DUREE_MS)
            return
        }
        // Someone is typing, or has not said who they are: it joins the countdown afterwards.
        if (introEnCours || app.comptes.verrouille || enAttente != null || currentFocus is EditText) return
        montrerDecompte(cible, anneeMois(cible).first, false)
    }

    /** For the Atelier, in December: the same minute, right now. */
    fun essayerDecompte() {
        val now = app.heure()
        if (decompte == null) montrerDecompte(now + DecompteView.DUREE_MS, anneeMois(now).first + 1, true)
    }

    private fun montrerDecompte(cible: Long, annee: Int, essai: Boolean) {
        retirerDecompte() // a trial gives way to the real one
        val vue = DecompteView(this, ambiance(app.prefs.ambianceId), cible, annee, essai) { app.heure() }
        decompte = vue
        moving = null
        closeDrawer()
        handler.removeCallbacks(idle)
        vue.seconde = { if (it == 0) app.sons.jouer(Son.DEMARRAGE) else if (it <= 10) app.sons.jouer(Son.VALIDATION) }
        vue.fin = ::finirDecompte
        views.root.keepScreenOn = true
        views.root.addView(vue, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        (views.statusBar.parent as View).animate().alpha(0f).setDuration(500).start() // only the city stays behind
    }

    private fun retirerDecompte() {
        val vue = decompte ?: return
        decompte = null
        vue.fin = null
        views.root.removeView(vue)
        (views.statusBar.parent as View).run { animate().cancel(); alpha = 1f }
    }

    /** It ended, or Back was pressed. */
    private fun finirDecompte() {
        decompte?.let { if (!it.essai && it.cible - app.heure() <= DecompteView.DUREE_MS) app.decompteVu = it.cible } // else the clock was set back
        retirerDecompte()
        resetIdle()
        planifierDecompte()
        if (decompte == null && resumed && !reprendreProfil()) showNotice()
    }

    private val idle = Runnable { startActivity(Intent(this, OledScreensaverActivity::class.java)) }

    /** A TV may accept the request and then refuse to run the chosen screensaver: we would still have the focus. */
    private val ambientCheck = Runnable { if (hasWindowFocus()) idle.run() }

    override fun attachBaseContext(base: Context) {
        val tag = PrefsStore(base).appLanguage
        if (tag.isNotEmpty()) applyOverrideConfiguration(Configuration().apply { setLocale(Locale.forLanguageTag(tag)) })
        super.attachBaseContext(base)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) depuisAnnonce(intent)
        if (Secours.actif(this)) { // it crashed at its last starts
            startActivity(Intent(this, SecoursActivity::class.java))
            finish()
            return
        }
        Secours.surveiller(this)
        app.surProfil = surProfil
        views = ActivityLauncherBinding.inflate(layoutInflater)
        setContentView(views.root)
        views.clock.inter(600)
        val screen = resources.displayMetrics.heightPixels
        views.root.addView(trafic, 1, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (screen * TraficView.PART).toInt())
            .apply { topMargin = (screen * TraficView.HAUT).toInt() })
        montrerIntro()
        // The picker can outlive this process.
        savedInstanceState?.getString("pictureTarget")?.let { pictureTarget = it }
        bannerFor = savedInstanceState?.getString("bannerFor")
        savedInstanceState?.getString("focusName")?.let { lastFocus = savedInstanceState.getLong("focusRow") to it }
        pendingWatch = lastFocus?.takeIf { it.first == WATCH_ROW_ID }
        style = cardStyle(app.prefs)
        statusBar = StatusBar(this, views.statusLeft, views.statusRight)
        // A chip that changes width leaves the clock more or less room.
        for (beside in listOf(views.statusLeft, statusBar.weather)) beside.addOnLayoutChangeListener { v, l, _, r, _, oldL, _, oldR, _ ->
            if (r - l != oldR - oldL) v.post { updateClock() }
        }
        views.root.viewTreeObserver.addOnGlobalFocusChangeListener { _, focus ->
            applyStatusBarVisibility(focus)
            if (focus != null) views.categories.post { showBigClockAbove(focus) }
        }
        applyStatusBarVisibility(null)
        views.categories.layoutManager = homeLayout
        views.categories.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = fadeClocks()
        })
        views.categories.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fadeClocks() }
        views.categories.itemAnimator = null
        views.categories.isFocusable = false // only cards take focus: a list is an invisible stop
        views.categories.adapter = categories
        scope.launch {
            reload() // first frame from the database
            sync()
            noticesReady = true
            showNotice()
        }
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { handleBack() }
        }
        packageReceiver = app.apps.watch {
            // A store updating many apps sends a burst: one scan covers it.
            if (syncQueued) return@watch
            syncQueued = true
            scope.launch {
                delay(500)
                syncQueued = false
                sync(onlyIfChanged = true)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("pictureTarget", pictureTarget)
        outState.putString("bannerFor", bannerFor)
        (focusedCard() ?: lastFocus)?.let { (row, name) ->
            outState.putLong("focusRow", row)
            outState.putString("focusName", name)
        }
    }

    private var syncQueued = false

    private var watching: List<WatchProgram> = emptyList()

    private val watchObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = loadWatching()
    }

    override fun onStart() {
        super.onStart()
        // Before the first frame, or the gradient shows until the picture is loaded again.
        app.wallpaper.cached(app.prefs.timeBasedWallpaper)?.let(views.wallpaper::setImageBitmap)
        focusAnimator()?.resume()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(this, clockReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        updateClock()
        statusBar.start()
    }

    override fun onResume() {
        super.onResume()
        if (passeNeuf) {
            passeNeuf = false
        } else {
            if (app.comptes.passe) {
                app.comptes.passe = false
                closeDrawer()
            }
            if (reprendreProfil()) return
        }
        passeUtilise = false
        montrerIntro() // the box woke up
        verrouiller()
        Garde.ajuster(this)
        planifierAnnonce(this)
        loadWallpaper()
        render() // icons were dropped while hidden
        observeWatchNext()
        loadWatching()
        drawer?.refresh()
        resetIdle()
        resumed = true
        planifierDecompte()
        showNotice()
        lookForUpdate()
    }

    override fun onPause() {
        resumed = false
        handler.removeCallbacks(lancerDecompte)
        retirerDecompte() // the return takes it up where the clock is
        drawer?.applyAccent() // a colour picked but not yet applied must survive leaving or recreating the activity
        app.nuage.demander(1000)
        handler.removeCallbacks(idle)
        super.onPause()
    }

    /** The breathing ring of the focused card, which would otherwise keep running behind other apps. */
    private fun focusAnimator() = currentFocus?.findViewById<View>(R.id.ring)?.getTag(R.id.ring) as? ValueAnimator

    override fun onStop() {
        focusAnimator()?.pause()
        unregisterReceiver(clockReceiver)
        statusBar.stop()
        contentResolver.unregisterContentObserver(watchObserver) // a no-op if never registered
        views.wallpaper.setImageDrawable(null)
        dropPictures(views.categories) // onResume draws the rows again
        super.onStop()
    }

    override fun onDestroy() {
        if (app.surProfil === surProfil) app.surProfil = null
        packageReceiver?.let(app.apps::unwatch)
        scope.cancel()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        depuisAnnonce(intent)
        moving = null
        // Home pressed while already on the home screen: go to the top. Coming back from an app keeps its card focused.
        goToTop = intent.flags and Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT == 0
        if (goToTop) { lastFocus = null; pendingWatch = null }
        closeDrawer()
    }

    private var goToTop = false

    /** A card has had focus, so a focused status chip is the user's choice and not the initial state. */
    private var cardsFocused = false

    override fun onUserInteraction() {
        resetIdle()
        trafic.reveiller()
    }

    private fun resetIdle() {
        handler.removeCallbacks(idle)
        handler.postDelayed(idle, IDLE_SCREENSAVER_MS)
    }

    /** Brings the database in line with the installed apps, then redraws. */
    suspend fun sync(onlyIfChanged: Boolean = false) {
        val changed = withContext(app.dbDispatcher) {
            val known = app.db.apps().mapTo(HashSet()) { it.packageName }
            val changed = app.apps.refresh()
            val data = app.db.readLayout()
            when {
                data.apps.isEmpty() -> Unit
                data.categories.isEmpty() && !app.prefs.defaultsCreated -> {
                    app.db.replaceLayout(data.withDefaultCategories())
                    app.prefs.defaultsCreated = true
                }
                app.prefs.autoAddNewApps && known.isNotEmpty() -> {
                    val new = data.apps.map { it.packageName }.filterNot { it in known }
                    if (new.isNotEmpty()) app.db.replaceLayout(data.placeNewApps(new))
                }
            }
            changed
        }
        if (onlyIfChanged && !changed) return
        style = cardStyle(app.prefs)
        reload()
    }

    private suspend fun reload() {
        val stored = withContext(app.dbDispatcher) { app.db.readLayout() }
        // A restored app has no card before the first scan either.
        layout = stored.copy(apps = stored.apps.filterNot { it.versionCode == AWAITING_INSTALL || it.packageName in app.apps.disabled })
        loaded = true
        if (layout.apps.none { it.packageName == moving?.second }) moving = null // uninstalled while being moved
        render()
        drawer?.refresh() // its page shows what changed
    }

    /** Applies a layout change and redraws. */
    fun edit(change: (LayoutData) -> LayoutData) { editJob(change) }

    private fun editJob(change: (LayoutData) -> LayoutData) = scope.launch {
        withContext(app.dbDispatcher) { app.db.replaceLayout(change(app.db.readLayout())) }
        reload()
    }

    private var moveJob: Job? = null

    /** After a preference changed. */
    fun restyle() {
        style = cardStyle(app.prefs)
        // Card views keep their old decoration until rebound.
        views.categories.adapter = categories
        render()
        updateClock()
        applyStatusBarVisibility(currentFocus)
        statusBar.refresh()
        loadWallpaper()
    }

    private var loaded = false

    /** The home rows, then a row with the apps that are in no category, so that none is lost. */
    private fun allRows(): List<HomeRow> {
        val loose = layout.looseApps()
        if (loose.isEmpty()) return layout.homeRows()
        val all = Category(-1, getString(R.string.all_apps), CategoryKind.CUSTOM, LayoutMode.GRID, SortMode.ALPHABETICAL, 6, 110, 0)
        return layout.homeRows() + HomeRow.Apps(all, loose)
    }

    private fun render() {
        if (!loaded) return // onResume comes before the database is read
        // While a card is being moved it is the focus target, whatever the previous redraw left focused.
        var focus = if (goToTop) null else moving ?: focusedCard() ?: lastFocus
        val onChip = cardsFocused && !goToTop && views.statusBar.hasFocus()
        val hadFocus = drawer?.isOpen != true && !onChip
        goToTop = false
        var rows = allRows()
        val shown = visiblePrograms(
            if (app.comptes.restreint) watching.filter { app.comptes.permis(it.packageName) } else watching,
            app.prefs.hiddenWatchPackages + layout.apps.filter { it.isHidden }.map { it.packageName },
            app.prefs.hiddenWatchIds, app.prefs.watchHideAt, app.prefs.watchMax,
        )
        if (app.prefs.showContinueWatching && shown.isNotEmpty()) {
            rows = rows.toMutableList()
                .apply { add(app.prefs.watchOrder.coerceIn(0, size), HomeRow.Watch(shown)) }
            pendingWatch?.let {
                focus = it
                if (drawer?.isOpen == true) lastFocus = it // a notice came first: closing it goes there
            }
            pendingWatch = null
        }
        if (app.prefs.appsAtBottom && rows.any { it !is HomeRow.Gap }) rows = listOf(HomeRow.Clock) + rows
        categories.submit(rows)
        if (hadFocus) views.categories.post { restoreFocus(focus) }
    }

    private fun focusedCard(): Pair<Long, String>? {
        val card = currentFocus ?: return null
        val cards = card.parent as? RecyclerView ?: return null
        val watch = cards.adapter as? WatchCardAdapter
        if (watch != null) {
            val at = cards.getChildAdapterPosition(card)
            return if (at == RecyclerView.NO_POSITION) null else WATCH_ROW_ID to watch.getItemId(at).toString()
        }
        val adapter = cards.adapter as? AppCardAdapter ?: return null
        val position = cards.getChildAdapterPosition(card)
        if (position == RecyclerView.NO_POSITION) return null
        val name = layout.apps.firstOrNull { it.packageName.hashCode().toLong() == adapter.getItemId(position) }
        return name?.let { adapter.category.id to it.packageName }
    }

    private fun restoreFocus(focus: Pair<Long, String>?) {
        val rows = categories.rows
        val row = rows.indexOfFirst {
            (it is HomeRow.Apps && it.category.id == focus?.first && it.apps.isNotEmpty()) || (it is HomeRow.Watch && focus?.first == WATCH_ROW_ID)
        }.takeIf { it >= 0 } ?: categories.firstCardRow()
        if (row < 0) return
        views.categories.scrollToPosition(if (focus == null || row == categories.firstRowBelowClock()) 0 else row) // a leading spacer or clock belongs to the top
        views.categories.post {
            val holder = views.categories.findViewHolderForAdapterPosition(row)
            val (cards, found) = when (holder) {
                is AppsViewHolder -> holder.binding.cards to focus?.second?.let(holder.adapter::positionOf)
                is WatchViewHolder -> holder.binding.cards to focus?.second?.let(holder.adapter::positionOf)
                else -> return@post
            }
            val position = found?.coerceAtLeast(0) ?: 0
            cards.scrollToPosition(position)
            cards.post {
                if (cards.findViewHolderForAdapterPosition(position)?.itemView?.requestFocusFromTouch() == true) cardsFocused = true // also after a touch or mouse
            }
        }
    }

    override suspend fun loadIcon(app: AppEntry) =
        withContext(this.app.iconDispatcher) { this@LauncherActivity.app.iconLoader.load(app) }

    override fun open(app: AppEntry) {
        if (!this@LauncherActivity.app.comptes.permis(app.packageName)) return demanderMotDePasse { open(app) }
        val intent = launchIntent(packageManager, app.packageName)
        // No intent: the app was disabled or removed since the last sync, so say so instead of doing nothing.
        if (intent == null) { failed(); return }
        if (!tryStart(intent)) return
        this@LauncherActivity.app.sons.jouer(Son.LANCEMENT)
        rememberCard()
        val now = System.currentTimeMillis()
        edit { data -> data.updateApp(app.packageName) { it.copy(lastLaunched = now) } }
    }

    override fun showActions(app: AppEntry, category: Category) = avecParent { showAppActions(this, app, category) }

    override val showProgress get() = app.prefs.watchProgress
    override val watchCardHeight get() = app.prefs.watchCardHeight
    override val showPercentage get() = app.prefs.watchPercentage
    override val showDescription get() = app.prefs.watchDescription

    override suspend fun loadPoster(program: WatchProgram, width: Int, height: Int): Bitmap? =
        withContext(app.posterDispatcher) { app.posters.load(program, width, height) { isActive } }

    override fun cachedPoster(program: WatchProgram, width: Int, height: Int) = app.posters.cached(program, width, height)

    override fun open(program: WatchProgram) {
        if (!app.comptes.permis(program.packageName)) return demanderMotDePasse { open(program) }
        val intent = watchIntent(program.intentUri)
        rememberCard()
        if (intent == null || !startQuietly(intent)) openApp(program.packageName) else app.sons.jouer(Son.LANCEMENT)
    }

    private fun openApp(packageName: String) {
        val entry = layout.apps.firstOrNull { it.packageName == packageName }
        if (entry != null) open(entry) else failed()
    }

    /** While the drawer is open, openDrawer has already stored the card. */
    private fun rememberCard() {
        if (drawer?.isOpen != true) lastFocus = focusedCard()
    }

    override fun showActions(program: WatchProgram) {
        if (app.comptes.restreint) return avecParent { showActions(program) }
        val appName = layout.apps.firstOrNull { it.packageName == program.packageName }?.displayName ?: program.packageName
        val percent = if (program.progress > 0) "${(program.progress * 100).toInt()}%" else null
        val entries = listOf<Pair<String, () -> Unit>>(
            getString(R.string.play_resume) to { open(program) },
            getString(R.string.open_app, appName) to { openApp(program.packageName) },
            getString(R.string.app_info) to {
                tryStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", program.packageName, null)))
            },
            getString(R.string.watch_remove) to {
                app.prefs.hiddenWatchIds += program.id.toString()
                render()
            },
            getString(R.string.watch_hide_app) to {
                app.prefs.hideWatchPackage(program.packageName)
                render()
            },
        )
        menu(this, program.title, entries,
            listOfNotNull(appName, percent, program.description.takeIf { it.isNotBlank() }).joinToString("\n"))
    }

    /** Names of the home rows without Continue Watching, for choosing where it goes. */
    fun rowNames(): List<String> = allRows().mapNotNull {
        when (it) {
            is HomeRow.Apps -> it.category.name
            is HomeRow.Gap -> getString(R.string.spacer)
            HomeRow.Clock, is HomeRow.Watch -> null
        }
    }

    private var watchJob: Job? = null

    /** Again at every resume: the permission can be granted without the activity being stopped. */
    private fun observeWatchNext() {
        contentResolver.unregisterContentObserver(watchObserver) // a no-op if never registered
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && canReadWatchNext(this) &&
            packageManager.resolveContentProvider(TvContract.AUTHORITY, 0) != null // some boxes have none, and registering would throw
        ) {
            contentResolver.registerContentObserver(TvContract.WatchNextPrograms.CONTENT_URI, true, watchObserver)
        }
    }

    fun loadWatching() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        watchJob?.cancel() // an older result must not replace a newer one, or fill a row that was turned off
        if (!app.prefs.showContinueWatching || !canReadWatchNext(this)) {
            if (watching.isNotEmpty()) { watching = emptyList(); render() }
            return
        }
        watchJob = scope.launch {
            val found = withContext(app.iconDispatcher) { queryWatchNext(applicationContext) } // a slow TV provider must not block layout writes
            if (found != watching) {
                watching = found
                render()
            }
        }
    }

    private var explained = false

    @RequiresApi(23)
    fun requestWatchAccess() {
        explained = shouldShowRequestPermissionRationale(WATCH_PERMISSION)
        requestPermissions(arrayOf(WATCH_PERMISSION), REQUEST_WATCH)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        if (requestCode != REQUEST_WATCH) return
        // Refused for good: Android showed no question, so only the app's settings page can still allow it.
        if (Build.VERSION.SDK_INT >= 23 && results.firstOrNull() == PackageManager.PERMISSION_DENIED &&
            !explained && !shouldShowRequestPermissionRationale(WATCH_PERMISSION)) {
            Toast.makeText(this, R.string.permission_required, Toast.LENGTH_LONG).show()
            tryStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
        loadWatching()
        drawer?.refresh()
    }

    fun startMoving(categoryId: Long, packageName: String) {
        moving = categoryId to packageName
        Toast.makeText(this, R.string.move_hint, Toast.LENGTH_LONG).show()
    }

    fun uninstall(packageName: String) {
        tryStart(Intent(Intent.ACTION_DELETE, Uri.fromParts("package", packageName, null)))
    }

    fun tryStart(vararg intents: Intent): Boolean = intents.any { startQuietly(it) } || failed()

    /** For callers with a fallback, which reports the failure if it fails too. */
    private fun startQuietly(intent: Intent): Boolean = try {
        if (autorise(intent)) {
            startActivity(intent)
            passeUtilise = app.comptes.passe
        } else {
            demanderMotDePasse { startQuietly(intent) }
        }
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private fun failed(): Boolean {
        app.sons.jouer(Son.ERREUR)
        Toast.makeText(this, R.string.cannot_open, Toast.LENGTH_SHORT).show()
        return false
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (app.comptes.verrouille) return true // the login screen is on its way
        // Under the countdown nothing can be opened by accident. Back leaves it, and the volume still works.
        if (decompte != null && (!event.isSystem || event.keyCode == KeyEvent.KEYCODE_MENU)) return true
        val down = event.action == KeyEvent.ACTION_DOWN
        val code = event.keyCode
        if (down) {
            pendingWatch = null
            handler.removeCallbacks(ambientCheck) // not in onUserInteraction: starting the screensaver calls that too
        }
        // Cards run right to left in Arabic and Hebrew, and the drawer sits on the right.
        val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val startKey = if (rtl) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        val endKey = if (rtl) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        moving?.let { (categoryId, packageName) ->
            val step = when (code) {
                startKey -> -1
                endKey -> 1
                KeyEvent.KEYCODE_DPAD_UP -> -rowStep(categoryId)
                KeyEvent.KEYCODE_DPAD_DOWN -> rowStep(categoryId)
                else -> null
            }
            if (step != null) {
                // A held key repeats faster than the layout is saved: without the check the card runs on after the key is let go.
                if (down && step != 0 && (event.repeatCount == 0 || moveJob?.isActive != true)) {
                    moveJob = editJob { it.moveApp(categoryId, packageName, step, app.apps.disabled) }
                    app.sons.jouer(Son.SURVOL)
                }
                return true
            }
            if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                if (!down) {
                    moving = null
                    app.sons.jouer(Son.VALIDATION)
                }
                return true
            }
        }
        val open = drawer?.isOpen == true
        val arrow = code in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT
        if (down && event.repeatCount == 0) {
            when {
                code == KeyEvent.KEYCODE_MENU -> {
                    if (open) closeDrawer() else avecParent(::openDrawer)
                    return true
                }
                open && code == endKey && currentFocus !is GradientSlider && currentFocus !is EditText -> {
                    closeDrawer()
                    return true
                }
            }
        }
        // Touch mode (a phone) leaves nothing focused, so the first arrow would otherwise do nothing.
        if (arrow && currentFocus == null && !open) {
            if (down) { if (categories.firstCardRow() < 0) revealStatusBar() else restoreFocus(lastFocus) }
            return true
        }
        val before = currentFocus
        val sounds = app.sons.demandes
        val handled = super.dispatchKeyEvent(event)
        if (down && arrow && handled && app.sons.demandes == sounds) app.sons.jouer(Son.SURVOL)
        // A press that opened something has made its own sound. A long press opened its menu when the key went down.
        val press = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
        if (press && !down && handled && app.sons.demandes == sounds &&
            event.eventTime - event.downTime < ViewConfiguration.getLongPressTimeout()) app.sons.jouer(Son.VALIDATION)
        // A hidden bar cannot be reached by focus search: Up at the top brings it back.
        if (down && !handled && code == KeyEvent.KEYCODE_DPAD_UP && !open && views.statusBar.visibility == View.GONE && inFirstCardRow(before)) {
            revealStatusBar()
            app.sons.jouer(Son.SURVOL)
            return true // or the system searches on from the chip
        }
        if (down && arrow && !handled && before != null && before === currentFocus) {
            if (moveFocus(before, code)) {
                app.sons.jouer(Son.SURVOL)
                return true
            }
            app.sons.butee(event.repeatCount)
        }
        return handled
    }

    /** What the system does with an arrow nobody handled, without its own click. False at an edge. */
    private fun moveFocus(from: View, code: Int): Boolean {
        val direction = when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT
            else -> View.FOCUS_RIGHT
        }
        val next = from.focusSearch(direction) ?: return false
        if (next === from) return false
        val area = Rect()
        from.getFocusedRect(area)
        (window.decorView as ViewGroup).run {
            offsetDescendantRectToMyCoords(from, area)
            offsetRectIntoDescendantCoords(next, area)
        }
        return next.requestFocus(direction, area)
    }

    /** How far Up and Down move an app: one row of a grid. 0 in a single row, where they do nothing. */
    private fun rowStep(categoryId: Long) =
        layout.categories.firstOrNull { it.id == categoryId && it.layoutMode == LayoutMode.GRID }?.gridColumns ?: 0

    private fun inFirstCardRow(card: View?): Boolean {
        val row = card?.let(views.categories::findContainingItemView) ?: return false
        val first = categories.firstCardRow()
        return first >= 0 && views.categories.getChildAdapterPosition(row) == first
    }

    private fun revealStatusBar() {
        views.statusBar.visibility = View.VISIBLE
        statusBar.focusFirst()
    }

    /** On the home screen Back only leaves move mode or the drawer. */
    private fun handleBack() {
        if (app.comptes.verrouille) return
        when {
            decompte != null -> {
                app.sons.jouer(Son.RETOUR)
                finirDecompte()
            }
            moving != null -> {
                moving = null
                app.sons.jouer(Son.RETOUR)
            }
            drawer?.isOpen == true && drawer?.back() == true -> app.sons.jouer(Son.RETOUR)
            drawer?.isOpen == true -> closeDrawer()
            app.prefs.backAction == "CLOCK" -> startActivity(Intent(this, OledScreensaverActivity::class.java))
            app.prefs.backAction == "SCREENSAVER" -> startAmbient()
        }
    }

    /** The TV's own screensaver if it can be started, else ours. */
    private fun startAmbient() {
        val sleep = listOf("com.google.android.tv.settings", "com.android.tv.settings")
            .map { Intent("com.google.android.pano.action.SLEEP").setPackage(it).addCategory(Intent.CATEGORY_DEFAULT) }
        val dream = Intent(Intent.ACTION_MAIN).setClassName("com.android.systemui", "com.android.systemui.Somnambulator")
        val target = (if (app.comptes.restreint) emptyList() else sleep + dream).firstOrNull { packageManager.resolveActivity(it, 0) != null }
        handler.removeCallbacks(ambientCheck)
        if (target != null && startQuietly(target)) handler.postDelayed(ambientCheck, AMBIENT_CHECK_MS) else idle.run()
    }

    /** With auto-hide the bar shows only while focus is inside it. */
    private fun applyStatusBarVisibility(focus: View?) {
        var inside = false
        var view: View? = focus
        while (view != null && !inside) {
            inside = view === views.statusBar
            view = view.parent as? View
        }
        views.statusBar.visibility = if (!app.prefs.autoHideStatusBar || inside) View.VISIBLE else View.GONE
    }

    // Only reached before Android 13: newer versions use the callback registered in onCreate,
    // which lint does not see.
    @Suppress("GestureBackNavigation")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = handleBack()

    fun toggleDrawer() = if (drawer?.isOpen == true) closeDrawer() else avecParent(::openDrawer)

    private fun openDrawer() {
        moving = null
        lastFocus = focusedCard() ?: lastFocus // just after a redraw nothing has focus yet
        val opening = drawer?.isOpen != true // asked first: a new drawer is visible at once
        val current = drawer ?: SettingsDrawer(this, views.drawerStub.inflate() as ViewGroup).also { drawer = it }
        views.dim.setOnClickListener { closeDrawer() }
        views.categories.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        current.open()
        if (!opening) return
        app.sons.jouer(Son.OUVERTURE)
        val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        current.root.run {
            translationX = (if (rtl) 38 else -38) * resources.displayMetrics.density
            alpha = 0f
            animate().alpha(1f).translationX(0f).setDuration(200).setInterpolator(DecelerateInterpolator()).withLayer().start()
        }
    }

    /** A menu shown in the settings drawer: long-press actions, notices and offers. */
    fun showMenu(title: CharSequence, entries: List<Pair<CharSequence, () -> Unit>>, message: CharSequence?, icons: List<android.graphics.drawable.Drawable?>?) {
        val wasOpen = drawer?.isOpen == true
        if (!wasOpen) openDrawer()
        drawer?.menu(title, entries, message, icons, root = !wasOpen)
    }

    /** The layer behind the drawer: a tap on it closes the drawer. Clear where the home is the preview. */
    fun dimHome(dark: Boolean) {
        views.dim.setBackgroundColor(if (dark) 0x59000000 else Color.TRANSPARENT)
        views.dim.visibility = View.VISIBLE
    }

    fun closeDrawer() {
        views.dim.visibility = View.GONE
        if (drawer?.isOpen != true) return
        app.sons.jouer(Son.FERMETURE)
        drawer?.applyAccent()
        drawer?.root?.visibility = View.GONE
        if (!passeUtilise) app.comptes.passe = false // an app opened from here keeps it until the return
        views.categories.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        restoreFocus(lastFocus)
        app.nuage.demander()
        if (app.profilNeuf) handler.post(surProfil)
        if (decompte == null) handler.post(lancerDecompte) // it may have waited for the end of a text
    }

    /** The language chosen in the app, which can differ from the system's. */
    val locale: Locale get() = ConfigurationCompat.getLocales(resources.configuration)[0] ?: Locale.getDefault()

    override var clock = "" to ""
        private set

    private fun updateClock() {
        val now = Date()
        fun format(pattern: String) =
            runCatching { SimpleDateFormat(pattern, locale).format(now) }.getOrDefault("")
        val shown = (if (app.prefs.showTime) format(app.prefs.timeFormat) else "") to (if (app.prefs.showDate) format(app.prefs.dateFormat) else "")
        if (shown != clock) {
            clock = shown
            if (categories.firstRowBelowClock() > 0) categories.notifyItemChanged(0)
        }
        views.clock.textSize = app.prefs.clockSize.toFloat()
        views.clock.text = listOf(shown.second, shown.first).filter { it.isNotEmpty() }.joinToString("   ")
        views.clock.visibility = if (views.clock.text.isEmpty()) View.GONE else View.VISIBLE
        // Shrinks to one line when many chips are on, instead of wrapping and pushing the apps down.
        val bar = views.statusBar
        val weather = statusBar.weather.let { if (it.visibility == View.VISIBLE) it.width + (it.layoutParams as ViewGroup.MarginLayoutParams).run { marginStart + marginEnd } else 0 }
        val free = bar.width - bar.paddingStart - bar.paddingEnd - views.statusLeft.width - weather - views.clock.paddingStart - views.clock.paddingEnd
        val wanted = views.clock.paint.measureText(views.clock.text.toString())
        if (free > 0 && wanted > free) views.clock.setTextSize(TypedValue.COMPLEX_UNIT_PX, views.clock.textSize * free / wanted) // no widths before the first layout
    }

    /** Going back up to the first row brings the big clock back, unless that would push the focused card off the screen. */
    private fun showBigClockAbove(card: View) {
        val row = views.categories.findContainingItemView(card) ?: return
        if (views.categories.getChildAdapterPosition(row) != categories.firstRowBelowClock() || !views.categories.canScrollVertically(-1)) return
        if ((card.parent as View).top + card.bottom <= row.height - homeLayout.overflow) views.categories.smoothScrollToPosition(0)
    }

    /** The small clock takes over while the big one is scrolled away, and the next rows appear as they come up instead of being cut off below the first. */
    private fun fadeClocks() {
        val on = categories.firstRowBelowClock() > 0
        val distance = 40 * resources.displayMetrics.density
        val end = views.categories.height - views.categories.paddingBottom
        for (i in 0 until views.categories.childCount) views.categories.getChildAt(i).let { it.alpha = if (on) ((end - it.top) / distance).coerceIn(0f, 1f) else 1f }
        val row = if (on) homeLayout.findViewByPosition(0) as? ViewGroup else null
        val top = row?.let { r -> (0 until r.childCount).map(r::getChildAt).firstOrNull { it.visibility == View.VISIBLE }?.let { r.top + it.top } }
        val big = if (top == null) 0f else (1 + top / distance).coerceIn(0f, 1f)
        row?.alpha = big
        views.clock.alpha = 1 - big
    }

    private var wallpaperJob: Job? = null
    private var wallpaperShown = ""

    private fun loadWallpaper() {
        val backdrop = BACKDROPS.find { it.id == app.prefs.gradientId } ?: BACKDROPS.first()
        val timeBased = app.prefs.timeBasedWallpaper
        val scene = style.ambiance.takeIf { backdrop.id == VILLE }
        val ready = scene?.let(app::decorPret)
        fun city(image: Bitmap) = BitmapDrawable(resources, image)
        var gradient: Drawable = when {
            ready != null -> city(ready)
            scene != null -> GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(scene.zenith, scene.horizon))
            else -> backdrop.drawable(resources.displayMetrics)
        }
        trafic.visibility = if (scene != null && app.prefs.decorAnime && !app.wallpaper.exists(timeBased)) View.VISIBLE else View.GONE
        trafic.ambiance = style.ambiance
        // With a picture, whatever is on the screen stays until it is loaded: no flash of the gradient at the start.
        if (!app.wallpaper.exists(timeBased)) views.root.background = gradient
        wallpaperShown = app.wallpaper.name(timeBased)
        wallpaperJob?.cancel() // an older, slower load must not replace this one
        wallpaperJob = scope.launch {
            val bitmap = withContext(app.iconDispatcher) { app.wallpaper.load(timeBased) }
            if (bitmap == null && scene != null && ready == null) gradient = city(withContext(app.iconDispatcher) { app.decor(scene) })
            views.wallpaper.setImageBitmap(bitmap)
            // A picture covers the whole screen: do not paint the gradient under it on every frame.
            views.root.background = if (bitmap == null || bitmap.hasAlpha()) gradient else null
        }
    }

    fun backup() = BackupManager(this, app.db)

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQUEST_PARENT) {
            val action = enAttente
            enAttente = null
            if (resultCode != RESULT_OK || action == null || app.comptes.session == null) return
            app.comptes.passe = true
            passeNeuf = true
            action()
            return
        }
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        if (requestCode == REQUEST_EXPORT) export(uri)
        if (requestCode == REQUEST_PICTURE) setPicture(uri)
        if (requestCode == REQUEST_BANNER) bannerFor?.let { setBanner(it, uri) }
        if (requestCode == REQUEST_RESTORE) {
            confirmRestore { contentResolver.openInputStream(uri) ?: throw java.io.IOException("Cannot open") }
        }
    }

    /** A gradient replaces any picture, which would otherwise stay on top of it. */
    fun setBackdrop(id: String) {
        File(filesDir, "wallpaper").delete() // the day and night pictures stay for when that mode is turned on again
        app.prefs.gradientId = id
        app.prefs.timeBasedWallpaper = false
        app.wallpaper.release()
        loadWallpaper()
    }

    private var bannerFor: String? = null

    fun pickBanner(packageName: String) {
        bannerFor = packageName
        val pick = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
        @Suppress("DEPRECATION")
        try {
            startActivityForResult(pick, REQUEST_BANNER)
        } catch (_: ActivityNotFoundException) {
            failed()
        }
    }

    /** Blocks. Copies the picked picture to [to], and throws if it cannot be shown. */
    private fun copyPicture(uri: Uri, to: File): Bitmap {
        (contentResolver.openInputStream(uri) ?: throw java.io.IOException("Cannot open"))
            .use { input -> to.outputStream().use { input.copyTo(it) } }
        return IconLoader.decode(to) ?: throw java.io.IOException("Not an image")
    }

    private fun setBanner(packageName: String, uri: Uri) {
        scope.launch {
            val saved = withContext(app.iconDispatcher) {
                runCatching {
                    val target = File(filesDir, "custom_banner_${packageName.replace(Regex("[^a-zA-Z0-9._-]"), "_")}.png")
                    replaceFile(target, cacheDir) { part ->
                        val bitmap = copyPicture(uri, part)
                        check(part.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) })
                    }
                    app.prefs.setCustomBanner(packageName, target.path)
                }
            }
            if (saved.isFailure) failed() else bannersChanged(packageName)
        }
    }

    fun hasCustomBanner(packageName: String) = app.prefs.customBanner(packageName) != null

    fun clearBanner(packageName: String) {
        // Only our own copy: the stored path is a setting, never trusted to point elsewhere.
        app.prefs.customBanner(packageName)?.let { File(it).takeIf { f -> f.canonicalFile.parentFile == filesDir.canonicalFile }?.delete() }
        app.prefs.setCustomBanner(packageName, null)
        bannersChanged(packageName)
    }

    private fun bannersChanged(packageName: String) {
        app.iconLoader.forget(packageName)
        restyle() // rebinds every card
    }

    /** The wallpaper file the next picked picture is saved as: "wallpaper", "wallpaper_day" or "wallpaper_night". */
    private var pictureTarget = "wallpaper"

    fun pickPicture(target: String) {
        pictureTarget = target
        val pick = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
        @Suppress("DEPRECATION")
        try {
            startActivityForResult(pick, REQUEST_PICTURE)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.cannot_open, Toast.LENGTH_LONG).show()
        }
    }

    private fun setPicture(uri: Uri) {
        val target = pictureTarget
        scope.launch {
            val result = withContext(app.iconDispatcher) {
                runCatching { replaceFile(File(filesDir, target), cacheDir) { copyPicture(uri, it).recycle() } }
            }
            if (result.isFailure) { failed(); return@launch } // the old picture and mode stay
            if (target == "wallpaper") app.prefs.timeBasedWallpaper = false
            app.wallpaper.release()
            loadWallpaper()
        }
    }

    private fun export(uri: Uri) {
        scope.launch {
            val result = withContext(app.dbDispatcher) {
                runCatching {
                    (contentResolver.openOutputStream(uri) ?: throw java.io.IOException("Cannot write"))
                        .use { backup().export(it) }
                }
            }
            val message = if (result.isSuccess) R.string.export_done else R.string.export_failed
            Toast.makeText(this@LauncherActivity, message, Toast.LENGTH_LONG).show()
        }
    }

    fun backupDir(): File = getExternalFilesDir(null) ?: filesDir

    fun pickBackup() {
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(pick, REQUEST_RESTORE)
        } catch (_: ActivityNotFoundException) {
            // Many TVs have no file picker: offer the files in the app's own folder.
            val files = backupDir().listFiles { f -> f.name.endsWith(".json") }.orEmpty().sortedByDescending { it.name }
            if (files.isEmpty()) {
                Toast.makeText(this, getString(R.string.no_backups, backupDir().path), Toast.LENGTH_LONG).show()
            } else {
                val entries = files.map { file -> file.name to { confirmRestore { file.inputStream() } } }
                val open = drawer?.takeIf { it.isOpen }
                if (open != null) open.pick(getString(R.string.restore_backup), entries) else menu(this, getString(R.string.restore_backup), entries)
            }
        }
    }

    private var resumed = false
    private var noticesReady = false

    /** One at a time, and only where it can be seen: a notice counts as shown from then on. */
    private fun showNotice() {
        if (!noticesReady || !resumed || introEnCours || decompte != null || app.comptes.verrouille || app.comptes.restreint || drawer?.isOpen == true || moving != null) return
        if (!offerBackdrop() && !offerImport() && !showWhatsNewIfDue()) demanderAvis()
    }

    /** Android 13 and later ask the user before an app shows a notification. Once: the Atelier has it afterwards. */
    private fun demanderAvis() {
        if (Build.VERSION.SDK_INT < 33 || app.prefs.notifyAsked) return
        app.prefs.notifyAsked = true
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFY)
    }

    /** Opened from the notification: the question comes back, even if the version had been put off. */
    private fun depuisAnnonce(intent: Intent?) {
        if (intent?.getBooleanExtra(MISE_A_JOUR, false) != true) return
        intent.removeExtra(MISE_A_JOUR)
        app.prefs.updateChecked = 0
        app.prefs.updateLater = null
    }

    /** A restored gradient would stay behind the picture of this TV: ask which one to keep. */
    private fun offerBackdrop(): Boolean {
        val backdrop = BACKDROPS.find { it.id == app.prefs.gradientId }
        val ask = app.askBackdrop && !app.prefs.timeBasedWallpaper && app.wallpaper.exists(false)
        app.askBackdrop = false
        if (!ask || backdrop == null) return false
        menu(this, getString(R.string.background), listOf(getString(R.string.picture) to {}, backdrop.name to { setBackdrop(backdrop.id) }))
        return true
    }

    private var updateJob: Job? = null

    /** Twice a day at most. The notice waits for a quiet home screen: never over the drawer, a moved app or another app. */
    private fun lookForUpdate() {
        val now = System.currentTimeMillis()
        if (app.comptes.verrouille || app.comptes.restreint) return // a parent decides
        if (updateJob?.isActive == true || now - app.prefs.updateChecked in 0 until UPDATE_EVERY_MS) return
        updateJob = scope.launch {
            val release = withContext(app.netDispatcher) { latestRelease() } ?: return@launch // offline: asked again at the next return
            app.prefs.updateChecked = now
            val current = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
            if (!isNewer(release.version, current) || release.version == app.prefs.updateLater) return@launch
            if (!resumed || decompte != null || drawer?.isOpen == true || moving != null || app.comptes.verrouille) { app.prefs.updateChecked = 0; return@launch }
            announce(release)
        }
    }

    internal fun announce(release: Release) {
        app.prefs.updateNotified = release.version // told here: no notification for the same version
        retirerAnnonce(this)
        menu(this, getString(R.string.update_title),
        listOf(getString(R.string.update_now) to {
            if (drawer?.isOpen != true) openDrawer()
            drawer?.updateNow(release)
        }, getString(R.string.update_later) to { app.prefs.updateLater = release.version }),
        getString(R.string.update_available, release.version) + "\n" + getString(R.string.update_keeps))
    }

    /** Once per update, and never on a fresh install. The build is recorded at once, so it shows only once. */
    private fun showWhatsNewIfDue(): Boolean {
        val build = currentBuild()
        val last = app.prefs.lastSeenBuild
        app.prefs.lastSeenBuild = build
        if (last == null || last >= build) return false // null: a fresh install
        showWhatsNew()
        return true
    }

    fun whatsNewNotes() = runCatching { assets.open("whats_new.txt").bufferedReader().use { it.readText() } }.getOrNull()
        ?.lines()?.map { it.trim().trimStart('-', '*', '•').trim() }?.filter { it.isNotEmpty() }?.takeIf { it.isNotEmpty() }

    private fun showWhatsNew() {
        val notes = whatsNewNotes() ?: return
        menu(this, "${getString(R.string.whats_new)} (v${packageManager.getPackageInfo(packageName, 0).versionName})",
            listOf(getString(R.string.got_it) to {}), notes.joinToString("\n") { "•  $it" })
    }

    private fun currentBuild() = PackageInfoCompat.getLongVersionCode(packageManager.getPackageInfo(packageName, 0))

    /** A separately installed Flutter app cannot be read, so offer its backup once. Returns true if it did. */
    private fun offerImport(): Boolean {
        if (app.prefs.importOffered || layout.apps.none { it.packageName.startsWith(FLUTTER_ID) }) return false
        app.prefs.importOffered = true
        menu(this, getString(R.string.restore_backup),
            listOf(getString(R.string.restore_backup) to { pickBackup() }, getString(android.R.string.cancel) to {}),
            getString(R.string.import_offer))
        return true
    }

    private fun confirmRestore(open: () -> java.io.InputStream) = menu(this, getString(R.string.restore_backup),
        listOf(getString(R.string.restore_backup) to { restore(open) }, getString(android.R.string.cancel) to {}),
        getString(R.string.restore_confirm))

    fun restore(open: () -> java.io.InputStream) {
        scope.launch {
            val result = withContext(app.dbDispatcher) {
                runCatching { open().use { backup().import(it) } }
            }
            val message = if (result.isSuccess) R.string.restore_done else R.string.restore_failed
            Toast.makeText(this@LauncherActivity, message, Toast.LENGTH_LONG).show()
            if (result.isSuccess) {
                app.prefs.defaultsCreated = true
                app.askBackdrop = true
                if (app.prefs.place != null) WeatherReceiver.clear(this@LauncherActivity)
                recreate() // applies the language and Continue Watching too; onCreate scans the apps
            }
        }
    }
}

private const val INTRO_AU_PLUS_TARD_MS = 5000L
/** From 11 p.m. on December 31 the screen stays on while the home screen is shown. */
private const val VEILLEE_MS = 60 * 60 * 1000L
private const val UPDATE_EVERY_MS = 12 * 60 * 60 * 1000L
const val REQUEST_RESTORE = 1
const val REQUEST_WATCH = 2
private const val REQUEST_NOTIFY = 6
private const val FLUTTER_ID = "com.leanbitlab.ltvL"
const val REQUEST_EXPORT = 2
const val REQUEST_PICTURE = 3
const val REQUEST_BANNER = 4
private const val REQUEST_PARENT = 5
