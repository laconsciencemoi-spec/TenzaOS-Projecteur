package com.leanbitlab.ltvl.ui

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.leanbitlab.ltvl.LtvApp
import com.leanbitlab.ltvl.R
import com.leanbitlab.ltvl.data.PrefsStore
import com.leanbitlab.ltvl.tenza.AMBIANCES
import com.leanbitlab.ltvl.tenza.IntroView
import com.leanbitlab.ltvl.tenza.Secours
import com.leanbitlab.ltvl.tenza.SecoursActivity
import com.leanbitlab.ltvl.tenza.Son
import com.leanbitlab.ltvl.tenza.inter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/** What TenzaOS adds. The screens are also written to app/build/rendu, to look at without a projector. */
@RunWith(RobolectricTestRunner::class)
@Config(application = LtvApp::class, qualifiers = "fr-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TenzaTest {
    private val app = RuntimeEnvironment.getApplication() as LtvApp
    private val prefs = PrefsStore(app)

    private fun install(name: String, label: String, color: Int, tv: Boolean) {
        val packages = shadowOf(app.packageManager)
        packages.installPackage(PackageInfo().apply {
            packageName = name
            @Suppress("DEPRECATION")
            versionCode = 1
            applicationInfo = ApplicationInfo().apply { packageName = name; nonLocalizedLabel = label; flags = ApplicationInfo.FLAG_INSTALLED }
        })
        val main = ComponentName(name, "$name.Main")
        packages.addOrUpdateActivity(ActivityInfo().apply { packageName = name; this.name = main.className; if (tv) banner = BANNER })
        packages.addIntentFilterForActivity(main, IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(if (tv) Intent.CATEGORY_LEANBACK_LAUNCHER else Intent.CATEGORY_LAUNCHER)
        })
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; inter(app, 700) }
        if (tv) {
            val banner = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
            Canvas(banner).run {
                paint.shader = LinearGradient(0f, 0f, 320f, 180f, color, Color.BLACK, Shader.TileMode.CLAMP)
                drawRoundRect(0f, 0f, 320f, 180f, 33f, 33f, paint) // drawn in software, where Android does not clip to the outline
                paint.shader = null
                paint.color = Color.WHITE
                paint.textSize = 44f
                drawText(label, 160f, 106f, paint)
            }
            packages.addDrawableResolution(name, BANNER, BitmapDrawable(app.resources, banner))
        }
        val icon = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
        Canvas(icon).run {
            paint.color = color
            drawCircle(96f, 96f, 92f, paint)
            paint.color = Color.WHITE
            paint.textSize = 100f
            drawText(label.take(1), 96f, 132f, paint)
        }
        packages.setApplicationIcon(name, BitmapDrawable(app.resources, icon))
    }

    private fun wait(until: () -> Boolean = { false }) {
        for (i in 0 until 60) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(40))
            if (i > 12 && until()) return
            Thread.sleep(25)
        }
    }

    private fun save(view: View, name: String): Bitmap {
        val image = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        view.rootView.draw(Canvas(image))
        val dir = File(System.getProperty("user.dir"), "build/rendu").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return image
    }

    private fun home(): LauncherActivity {
        listOf(Triple("Vidéos", 0xFFE53935, true), Triple("Cinéma", 0xFF5E35B1, true), Triple("Musique", 0xFF1DB954, true), Triple("Photos", 0xFF1E88E5, true),
            Triple("Séries", 0xFFD81B60, true), Triple("Radio", 0xFFFB8C00, true), Triple("Navigateur", 0xFF039BE5, false), Triple("Fichiers", 0xFFFFB300, false),
            Triple("Miracast", 0xFF00897B, false), Triple("Jeux", 0xFF8E24AA, false), Triple("Réglages", 0xFF546E7A, false),
        ).forEachIndexed { i, (label, color, tv) -> install("demo.a$i", label, color.toInt(), tv) }
        val activity = Robolectric.buildActivity(LauncherActivity::class.java).setup().get()
        wait { app.decorPret(activity.style.ambiance) != null && activity.layout.apps.size == 11 }
        wait()
        return activity
    }

    private fun card(activity: LauncherActivity, at: Int): View {
        val rows = activity.findViewById<RecyclerView>(R.id.categories)
        val row = (0 until rows.childCount).map { rows.getChildViewHolder(rows.getChildAt(it)) }.filterIsInstance<AppsViewHolder>().first()
        return row.binding.cards.getChildAt(at)
    }

    private fun items(activity: LauncherActivity) = activity.findViewById<ViewGroup>(R.id.drawer_items).run { (0 until childCount).map(::getChildAt) }
    private fun label(row: View) = ((row as? TextView) ?: (row as? ViewGroup)?.getChildAt(0) as? TextView)?.text?.toString().orEmpty()
    private fun click(activity: LauncherActivity, text: Int) = items(activity).first { label(it).startsWith(activity.getString(text)) }.performClick()

    @Test
    fun theHomeInTheFourThemes() {
        app.introVue = true
        val activity = home()
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
        wait()
        val pictures = AMBIANCES.map { a ->
            prefs.ambianceId = a.id
            activity.restyle()
            wait { app.decorPret(a) != null }
            wait()
            card(activity, 1).requestFocusFromTouch()
            wait()
            assertEquals("%06X".format(a.actif and 0xFFFFFF), prefs.accentColor)
            save(activity.window.decorView, "accueil_${a.id}")
        }
        assertEquals(4, pictures.map { it.getPixel(960, 20) }.distinct().size)
        prefs.appsAtBottom = true
        prefs.ambianceId = AMBIANCES[0].id
        activity.restyle()
        wait { app.decorPret(AMBIANCES[0]) != null }
        wait()
        card(activity, 2).requestFocusFromTouch()
        wait()
        save(activity.window.decorView, "accueil_grande_horloge")
    }

    @Test
    fun theAtelierChangesTheTheme() {
        app.introVue = true
        val activity = home()
        activity.toggleDrawer()
        wait()
        save(activity.window.decorView, "atelier")
        click(activity, R.string.appearance)
        wait()
        save(activity.window.decorView, "atelier_apparence")
        click(activity, R.string.tenza_ambiance)
        assertTrue(items(activity).map(::label).containsAll(AMBIANCES.map { it.nom }))
        items(activity).first { label(it) == "Nuit émeraude" }.performClick()
        assertEquals("nuit_emeraude", prefs.ambianceId)
        assertEquals("nuit_emeraude", activity.style.ambiance.id)
    }

    private fun key(activity: LauncherActivity, code: Int) {
        shadowOf(activity).setCurrentFocus(activity.window.decorView.findFocus()) // Robolectric does not follow the focus itself
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
    }

    @Test
    fun everyActionHasItsSound() {
        app.introVue = true
        val activity = home()
        val pool = shadowOf(app.sons.pool!!)
        fun heard(son: Son, act: () -> Unit) {
            pool.clearPlayed()
            act()
            assertEquals("$son", Son.entries.filter { pool.wasResourcePlayed(it.res) }, listOf(son))
        }
        fun silent(act: () -> Unit) {
            pool.clearPlayed()
            act()
            assertEquals(emptyList<Son>(), Son.entries.filter { pool.wasResourcePlayed(it.res) })
        }
        card(activity, 0).requestFocusFromTouch()
        wait()
        silent { key(activity, KeyEvent.KEYCODE_DPAD_RIGHT) } // not decoded yet
        Son.entries.forEach { pool.notifyResourceLoaded(it.res, true) }
        shadowOf(Looper.getMainLooper()).idle()
        card(activity, 0).requestFocusFromTouch()
        wait()
        heard(Son.SURVOL) { key(activity, KeyEvent.KEYCODE_DPAD_RIGHT) }
        assertTrue(card(activity, 1).isFocused)
        card(activity, 0).requestFocusFromTouch()
        wait()
        heard(Son.BUTEE) { key(activity, KeyEvent.KEYCODE_DPAD_LEFT) }
        assertTrue(card(activity, 0).isFocused)
        heard(Son.LANCEMENT) { key(activity, KeyEvent.KEYCODE_DPAD_CENTER) }
        heard(Son.OUVERTURE) { key(activity, KeyEvent.KEYCODE_MENU) }
        heard(Son.VALIDATION) { key(activity, KeyEvent.KEYCODE_DPAD_CENTER) } // a page of the Atelier
        @Suppress("DEPRECATION")
        heard(Son.RETOUR) { activity.onBackPressed() }
        @Suppress("DEPRECATION")
        heard(Son.FERMETURE) { activity.onBackPressed() }
        prefs.keyClick = false
        card(activity, 0).requestFocusFromTouch()
        wait()
        silent { key(activity, KeyEvent.KEYCODE_DPAD_RIGHT) }
        prefs.keyClick = true
        prefs.sons = "off"
        silent { key(activity, KeyEvent.KEYCODE_DPAD_RIGHT); key(activity, KeyEvent.KEYCODE_MENU) }
        prefs.sons = "normal"
        click(activity, R.string.appearance)
        click(activity, R.string.tenza_sounds)
        wait()
        save(activity.window.decorView, "atelier_sons")
        assertTrue(items(activity).map(::label).any { it.startsWith(activity.getString(R.string.tenza_sound_start)) })
        assertFalse(card(activity, 0).isSoundEffectsEnabled) // no Android click on top of ours
    }

    @Test
    fun aNewVersionIsOfferedOnTheHome() {
        app.introVue = true
        val activity = home()
        activity.announce(com.leanbitlab.ltvl.system.Release("9.0.0", "https://localhost/none.apk"))
        wait()
        save(activity.window.decorView, "mise_a_jour")
        click(activity, R.string.update_later)
        assertEquals("9.0.0", prefs.updateLater)
        activity.announce(com.leanbitlab.ltvl.system.Release("9.0.0", "https://localhost/none.apk"))
        click(activity, R.string.update_now) // not allowed to install yet: opens the permission screen
        assertEquals(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, shadowOf(activity).nextStartedActivity.action)
        assertTrue(items(activity).any { label(it) == activity.getString(R.string.allow_installs) })
    }

    @Test
    fun theStartupSoundWaitsForASlowBoxAndComesBackAfterSleep() {
        val controller = Robolectric.buildActivity(LauncherActivity::class.java).setup().windowFocusChanged(true)
        val activity = controller.get()
        val root = activity.findViewById<ViewGroup>(R.id.root)
        fun intro() = (0 until root.childCount).map(root::getChildAt).filterIsInstance<IntroView>().singleOrNull()
        val pool = shadowOf(app.sons.pool!!)
        fun heard() = pool.wasResourcePlayed(Son.DEMARRAGE.res)
        val main = shadowOf(Looper.getMainLooper())
        main.idleFor(Duration.ofMillis(3000)) // longer than the old limit, and the sound is still not decoded
        assertFalse(heard())
        assertEquals(0f, intro()!!.temps)
        pool.notifyResourceLoaded(Son.DEMARRAGE.res, true)
        main.idle()
        assertTrue(heard())
        main.idleFor(Duration.ofSeconds(4))
        assertEquals(null, intro())

        fun sleep(wakeInOtherApp: Boolean) {
            pool.clearPlayed()
            controller.pause().stop().windowFocusChanged(false)
            app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            main.idle()
            app.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
            main.idleFor(Duration.ofSeconds(if (wakeInOtherApp) 11 else 0))
            controller.start().resume().windowFocusChanged(true)
            main.idleFor(Duration.ofSeconds(8))
        }
        sleep(wakeInOtherApp = false)
        assertTrue(heard())
        assertEquals(null, intro())
        sleep(wakeInOtherApp = true)
        assertFalse(heard())
        pool.clearPlayed()
        controller.pause().resume() // an ordinary return home
        main.idleFor(Duration.ofSeconds(8))
        assertFalse(heard())
        activity.rejouerIntro()
        main.idleFor(Duration.ofSeconds(8))
        assertTrue(heard())
    }

    @Test
    fun onlyTheUsefulSocketsAreShown() {
        fun e(id: String, on: Boolean?, parent: String? = null, passthrough: Boolean = true) = com.leanbitlab.ltvl.tenza.Entree(id, id, on, parent, passthrough)
        fun ids(all: List<com.leanbitlab.ltvl.tenza.Entree>, hidden: Set<String> = emptySet(), every: Boolean = false) = com.leanbitlab.ltvl.tenza.entreesUtiles(all, hidden, every).map { it.id }
        val box = listOf(e("H1", true), e("H2", false), e("H3", false), e("console", true, "H1"), e("tuner", true, passthrough = false))
        assertEquals(listOf("H1"), ids(box)) // the console on H1 is not a second socket
        assertEquals(listOf("H1", "H2", "H3"), ids(box, every = true))
        assertEquals(listOf("H2", "H3"), ids(box, setOf("H1"))) // nothing left with a device: the rest, rather than an empty list
        assertEquals(listOf("H1", "H2"), ids(listOf(e("H1", null), e("H2", null)))) // Android does not know
        assertTrue(com.leanbitlab.ltvl.tenza.nomVideo("com.x.hdmiin/com.x.Main"))
        assertFalse(com.leanbitlab.ltvl.tenza.nomVideo("com.netflix.ninja/.MainActivity"))
    }

    @Test
    fun aSocketThatCannotOpenSaysWhatToDo() {
        val socket = com.leanbitlab.ltvl.tenza.Entree("a.b/.Hdmi/HW1", "HDMI 1", true)
        val screen = Robolectric.buildActivity(com.leanbitlab.ltvl.tenza.EntreeActivity::class.java, com.leanbitlab.ltvl.tenza.EntreeActivity.intention(app, socket)).setup().get()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(8))
        save(screen.window.decorView, "hdmi_aide")
        val found = ArrayList<View>()
        screen.window.decorView.findViewsWithText(found, app.getString(R.string.input_hide), View.FIND_VIEWS_WITH_TEXT)
        found.single().performClick()
        assertEquals(setOf("a.b/.Hdmi/HW1"), prefs.entreesMasquees)
        assertTrue(screen.isFinishing)
    }

    @Test
    fun theInputsPageOpensInTheAtelier() {
        app.introVue = true
        val activity = home()
        key(activity, KeyEvent.KEYCODE_MENU)
        click(activity, R.string.status_bar)
        click(activity, R.string.input_page)
        wait()
        save(activity.window.decorView, "atelier_entrees")
        click(activity, R.string.input_state)
        wait()
        save(activity.window.decorView, "atelier_etat_entrees")
        assertTrue(items(activity).any { label(it) == activity.getString(R.string.input_none) })
    }

    @Test
    fun thePlayerThatPlaysIsShownFirst() {
        val (playing, paused, stopped) = listOf(android.media.session.PlaybackState.STATE_PLAYING, android.media.session.PlaybackState.STATE_PAUSED, android.media.session.PlaybackState.STATE_STOPPED)
        fun pick(vararg states: Int?) = com.leanbitlab.ltvl.tenza.choisirLecteur(states.toList())
        assertEquals(1, pick(paused, playing))
        assertEquals(1, pick(stopped, paused))
        assertEquals(-1, pick(stopped, null))
        assertEquals("3:05", com.leanbitlab.ltvl.tenza.duree(185_900))
        assertEquals("1:00:09", com.leanbitlab.ltvl.tenza.duree(3_609_000))
    }

    @Test
    fun thePlayerShowsTheSong() {
        org.robolectric.shadows.ShadowInstrumentation.getInstrumentation().setInTouchMode(false) // a remote, not a finger
        val screen = Robolectric.buildActivity(com.leanbitlab.ltvl.tenza.LecteurActivity::class.java).setup().get()
        fun shown(text: String) = ArrayList<View>().also { screen.window.decorView.findViewsWithText(it, text, View.FIND_VIEWS_WITH_TEXT) }.any { it.isShown }
        val description = View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION
        fun button(id: Int) = ArrayList<View>().also { screen.window.decorView.findViewsWithText(it, app.getString(id), description) }.firstOrNull { it.isShown }
        save(screen.window.decorView, "lecteur_vide")
        val cover = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFD81B60.toInt()) }
        screen.afficher(com.leanbitlab.ltvl.tenza.Morceau("Chanson d’exemple", "Artiste d’exemple", "Musique", cover, true, 200_000, 65_000))
        shadowOf(Looper.getMainLooper()).idle()
        save(screen.window.decorView, "lecteur")
        assertTrue(shown("Chanson d’exemple"))
        assertTrue(shown("1:05 / 3:20"))
        assertTrue(button(R.string.music_pause)!!.isFocused)
        screen.afficher(com.leanbitlab.ltvl.tenza.Morceau("Radio", "", "Radio", null, false, precedent = false, suivant = false))
        shadowOf(Looper.getMainLooper()).idle()
        save(screen.window.decorView, "lecteur_radio")
        assertEquals(null, button(R.string.music_next))
        assertTrue(button(R.string.music_play) != null)
    }

    @Test
    fun theSongShowsInTheStatusBar() {
        app.introVue = true
        val activity = home()
        val bar = LauncherActivity::class.java.getDeclaredField("statusBar").apply { isAccessible = true }.get(activity) as StatusBar
        bar.showMusic(com.leanbitlab.ltvl.tenza.Morceau("Une chanson avec un titre vraiment très long", "Artiste d’exemple", "Musique", null, true))
        wait()
        bar.showMusic(com.leanbitlab.ltvl.tenza.Morceau("Une chanson avec un titre vraiment très long", "Artiste d’exemple", "Musique", null, true))
        shadowOf(Looper.getMainLooper()).idle()
        save(activity.window.decorView, "accueil_musique")
        val left = activity.findViewById<ViewGroup>(R.id.status_left)
        val chip = (0 until left.childCount).map { left.getChildAt(it) as TextView }.single { it.text.startsWith("Une chanson") }
        assertTrue(chip.isShown)
        chip.performClick()
        assertEquals(com.leanbitlab.ltvl.tenza.LecteurActivity::class.java.name, shadowOf(activity).nextStartedActivity.component!!.className)
    }

    @Test
    fun theLogoShowsOnceAndLeaves() {
        val activity = Robolectric.buildActivity(LauncherActivity::class.java).create().get()
        val root = activity.findViewById<ViewGroup>(R.id.root)
        fun intro() = (0 until root.childCount).map(root::getChildAt).filterIsInstance<IntroView>().singleOrNull()
        val view = intro()!!
        IntroView(activity, AMBIANCES[0]).run { // one that nothing animates
            layout(0, 0, 1920, 1080)
            temps = 0.7f
            save(this, "logo")
        }
        assertEquals(root, view.parent)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(13))
        assertEquals(null, intro())
        val again = Robolectric.buildActivity(LauncherActivity::class.java).setup().get().findViewById<ViewGroup>(R.id.root)
        assertFalse((0 until again.childCount).any { again.getChildAt(it) is IntroView })
    }

    @Test
    fun theVeilleuseShowsTheCityBehindTheClock() {
        val screen = Robolectric.buildActivity(OledScreensaverActivity::class.java).setup().get()
        val clock = screen.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        wait { clock.background is android.graphics.drawable.LayerDrawable }
        assertTrue(clock.background is android.graphics.drawable.LayerDrawable)
        assertNotEquals(Color.BLACK, save(clock, "veilleuse").getPixel(960, 20))
    }

    @Test
    fun twoCrashesInARowOpenTheSafeMode() {
        Secours.noter(app)
        assertFalse(Secours.actif(app))
        Secours.noter(app)
        val controller = Robolectric.buildActivity(LauncherActivity::class.java).create()
        assertTrue(controller.get().isFinishing)
        assertEquals(SecoursActivity::class.java.name, shadowOf(controller.get()).nextStartedActivity.component!!.className)
        controller.destroy() // must not crash either
        install("demo.x", "Vidéos", Color.RED, true)
        val safe = Robolectric.buildActivity(SecoursActivity::class.java).setup().get()
        wait()
        save(safe.window.decorView, "secours")
        fun find(v: View): ListView? = v as? ListView ?: (v as? ViewGroup)?.run { (0 until childCount).firstNotNullOfOrNull { find(getChildAt(it)) } }
        val list = find(safe.window.decorView)!!
        assertEquals("Vidéos", list.adapter.getItem(3))
        list.performItemClick(list.getChildAt(0), 0, 0)
        assertFalse(Secours.actif(app))
        assertEquals(LauncherActivity::class.java.name, shadowOf(safe).nextStartedActivity.component!!.className)
    }

    @Test
    fun aMinuteWithoutACrashClearsTheCount() {
        Secours.noter(app)
        Robolectric.buildActivity(LauncherActivity::class.java).create()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61))
        Secours.noter(app)
        assertFalse(Secours.actif(app))
    }

    @Test
    fun aNewVersionIsToldOnce() {
        val app = org.robolectric.RuntimeEnvironment.getApplication() as LtvApp
        val shown = org.robolectric.Shadows.shadowOf(app.getSystemService(android.content.Context.NOTIFICATION_SERVICE) as android.app.NotificationManager)
        fun tell(version: String) = com.leanbitlab.ltvl.system.annoncerVersion(app, com.leanbitlab.ltvl.system.Release(version, "https://localhost/none.apk"))
        org.junit.Assert.assertFalse(tell("1.0.0")) // older than this one
        app.prefs.updateLater = "9.0.0"
        org.junit.Assert.assertFalse(tell("9.0.0"))
        org.junit.Assert.assertTrue(tell("9.1.0"))
        org.junit.Assert.assertFalse(tell("9.1.0"))
        val note = shown.allNotifications.single()
        assertEquals("La version 9.1.0 est disponible.", note.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString())
        val open = org.robolectric.Shadows.shadowOf(note.contentIntent).savedIntent
        app.prefs.updateChecked = 5
        org.robolectric.Robolectric.buildActivity(LauncherActivity::class.java, open).create()
        assertEquals(0, app.prefs.updateChecked) // asked again at once, also if put off
        assertEquals(null, app.prefs.updateLater)
        val jobs = app.getSystemService(android.content.Context.JOB_SCHEDULER_SERVICE) as android.app.job.JobScheduler
        repeat(2) { com.leanbitlab.ltvl.system.planifierAnnonce(app) }
        assertEquals(1, jobs.allPendingJobs.size)
    }
}

private const val BANNER = 77
