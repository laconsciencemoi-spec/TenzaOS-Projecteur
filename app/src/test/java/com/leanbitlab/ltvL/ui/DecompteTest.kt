package com.leanbitlab.ltvl.ui

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.leanbitlab.ltvl.LtvApp
import com.leanbitlab.ltvl.R
import com.leanbitlab.ltvl.tenza.DecompteView
import com.leanbitlab.ltvl.tenza.Son
import com.leanbitlab.ltvl.tenza.anneeMois
import com.leanbitlab.ltvl.tenza.nouvelAn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration
import java.util.Calendar
import java.util.GregorianCalendar

/** The last minute of the year, with a clock that the tests set. */
@RunWith(RobolectricTestRunner::class)
@Config(application = LtvApp::class, qualifiers = "fr-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DecompteTest {
    private val app = RuntimeEnvironment.getApplication() as LtvApp

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int = 0) = GregorianCalendar(year, month, day, hour, minute, second).timeInMillis

    private fun setClock(time: Long) {
        val from = SystemClock.uptimeMillis()
        app.heure = { time + SystemClock.uptimeMillis() - from }
    }

    private fun pass(seconds: Double) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis((seconds * 1000).toLong()))

    /** Until so many seconds are left in the year. The animations of the tests also move the clock a little. */
    private fun passUntil(left: Double) {
        val midnight = at(2027, Calendar.JANUARY, 1, 0, 0)
        while (midnight - app.heure() > left * 1000) pass(((midnight - app.heure()) / 1000.0 - left).coerceIn(0.01, 0.5))
        pass(0.04)
    }

    private fun install() {
        val packages = shadowOf(app.packageManager)
        packages.installPackage(PackageInfo().apply {
            packageName = "demo.a"
            applicationInfo = ApplicationInfo().apply { packageName = "demo.a"; nonLocalizedLabel = "Vidéos"; flags = ApplicationInfo.FLAG_INSTALLED }
        })
        packages.addOrUpdateActivity(ActivityInfo().apply { packageName = "demo.a"; name = "demo.a.Main" })
        packages.addIntentFilterForActivity(ComponentName("demo.a", "demo.a.Main"), IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER) })
    }

    private fun home(): ActivityController<LauncherActivity> {
        install()
        app.introVue = true
        val controller = Robolectric.buildActivity(LauncherActivity::class.java).setup()
        for (i in 0 until 60) {
            if (controller.get().layout.apps.isNotEmpty() && app.decorPret(controller.get().style.ambiance) != null) break
            pass(0.04)
            Thread.sleep(25)
        }
        return controller
    }

    private fun LauncherActivity.countdown() = findViewById<ViewGroup>(R.id.root).run { (0 until childCount).map(::getChildAt).filterIsInstance<DecompteView>().singleOrNull() }
    private fun LauncherActivity.menu() = findViewById<View>(R.id.status_bar).parent as View
    private fun LauncherActivity.press(code: Int) = listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).forEach { dispatchKeyEvent(KeyEvent(it, code)) }

    private fun save(view: View, name: String) {
        val image = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        view.rootView.draw(Canvas(image))
        val dir = File(System.getProperty("user.dir"), "build/rendu").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun theTargetIsTheMidnightOfDecember31() {
        val midnight = at(2027, Calendar.JANUARY, 1, 0, 0)
        assertEquals(midnight, nouvelAn(at(2026, Calendar.DECEMBER, 31, 0, 0)))
        assertEquals(midnight, nouvelAn(at(2026, Calendar.DECEMBER, 31, 23, 59, 59)))
        assertEquals(midnight, nouvelAn(at(2027, Calendar.JANUARY, 1, 0, 0, 10)))
        assertEquals(midnight, nouvelAn(at(2027, Calendar.JULY, 14, 23, 59)))
        assertEquals(at(2026, Calendar.JANUARY, 1, 0, 0), nouvelAn(at(2026, Calendar.DECEMBER, 30, 23, 59)))
        assertEquals(at(2028, Calendar.JANUARY, 1, 0, 0), nouvelAn(at(2027, Calendar.DECEMBER, 31, 12, 0))) // next year too
        assertEquals(2027 to Calendar.JANUARY, anneeMois(midnight))
    }

    @Test
    fun theMinuteIsCountedOnTheHomeAndThenLeaves() {
        setClock(at(2026, Calendar.DECEMBER, 31, 23, 58, 30))
        val activity = home().get()
        val root = activity.findViewById<ViewGroup>(R.id.root)
        val pool = shadowOf(app.sons.pool!!)
        Son.entries.forEach { pool.notifyResourceLoaded(it.res, true) }
        assertNull(activity.countdown())
        assertTrue(root.keepScreenOn)
        passUntil(60.5)
        assertNull(activity.countdown())
        passUntil(59.8)
        val view = activity.countdown()!!
        assertEquals(60, view.nombre)
        passUntil(41.7)
        assertEquals(42, view.nombre)
        assertEquals(0f, activity.menu().alpha)
        save(view, "decompte_42")

        // The keys cannot open what is hidden, and the volume still works.
        while (shadowOf(activity).nextStartedActivity != null) Unit
        activity.press(KeyEvent.KEYCODE_DPAD_CENTER)
        activity.press(KeyEvent.KEYCODE_MENU)
        pass(0.1)
        assertNull(shadowOf(activity).nextStartedActivity)
        assertNotNull(activity.countdown())

        assertFalse(pool.wasResourcePlayed(Son.VALIDATION.res)) // silent until the last ten
        passUntil(6.8)
        assertEquals(7, view.nombre)
        save(view, "decompte_07")
        assertTrue(pool.wasResourcePlayed(Son.VALIDATION.res))
        assertFalse(pool.wasResourcePlayed(Son.DEMARRAGE.res))
        while (view.nombre > 0) pass(0.05)
        assertTrue(pool.wasResourcePlayed(Son.DEMARRAGE.res))
        assertEquals(0.0, (app.heure() - at(2027, Calendar.JANUARY, 1, 0, 0)).toDouble(), 100.0)
        pass(0.3)
        save(view, "decompte_00")
        pass(3.0)
        save(view, "decompte_fete")
        pass(17.0)
        assertNull(activity.countdown())
        assertEquals(1f, activity.menu().alpha)
        assertFalse(root.keepScreenOn)
        pass(120.0)
        assertNull(activity.countdown())
    }

    @Test
    fun backClosesItForGood() {
        setClock(at(2026, Calendar.DECEMBER, 31, 23, 59, 20))
        val controller = home()
        val activity = controller.get()
        assertTrue(activity.countdown()!!.nombre in 30..40) // came home in the middle of the minute
        activity.press(KeyEvent.KEYCODE_BACK)
        @Suppress("DEPRECATION")
        if (activity.countdown() != null) activity.onBackPressed() // from Android 13 the system calls the app instead
        assertNull(activity.countdown())
        assertEquals(1f, activity.menu().alpha)
        controller.pause().resume()
        pass(5.0)
        assertNull(activity.countdown())
    }

    @Test
    fun anotherAppHidesItAndTheReturnTakesItUp() {
        setClock(at(2026, Calendar.DECEMBER, 31, 23, 58, 50))
        val controller = home()
        controller.pause()
        passUntil(29.6)
        assertNull(controller.get().countdown())
        controller.resume()
        pass(0.1)
        assertEquals(30, controller.get().countdown()!!.nombre)
        controller.pause()
        assertNull(controller.get().countdown())
        pass(60.0)
        controller.resume() // half a minute late: nothing left to show
        pass(1.0)
        assertNull(controller.get().countdown())
    }

    @Test
    fun nothingShowsOnAnotherNightOrWithoutASession() {
        setClock(at(2026, Calendar.DECEMBER, 30, 23, 58, 55))
        val other = home()
        assertFalse(other.get().findViewById<View>(R.id.root).keepScreenOn)
        pass(30.0)
        assertNull(other.get().countdown())
        other.pause().stop().destroy()

        val id = app.comptes.creer("Parent")!!
        assertNull(app.comptes.definirMotDePasse(id, "secret-parent"))
        app.comptes.fermer()
        assertTrue(app.comptes.verrouille)
        setClock(at(2026, Calendar.DECEMBER, 31, 23, 58, 55))
        val locked = home()
        pass(20.0)
        assertNull(locked.get().countdown())
    }

    @Test
    fun aClockSetBackDoesNotUseItUp() {
        setClock(at(2026, Calendar.DECEMBER, 31, 23, 59, 30))
        val activity = home().get()
        assertNotNull(activity.countdown())
        setClock(at(2026, Calendar.DECEMBER, 31, 22, 59, 30)) // an hour too early, then put right
        pass(0.2)
        assertNull(activity.countdown())
        setClock(at(2026, Calendar.DECEMBER, 31, 23, 58, 50))
        app.sendBroadcast(Intent(Intent.ACTION_TIME_CHANGED))
        pass(15.0)
        assertNotNull(activity.countdown())
    }

    @Test
    fun theVeilleuseMakesRoomForIt() {
        setClock(at(2026, Calendar.DECEMBER, 31, 23, 0))
        val night = Robolectric.buildActivity(OledScreensaverActivity::class.java).setup().get()
        pass(58 * 60.0)
        assertFalse(night.isFinishing)
        pass(61.0)
        assertTrue(night.isFinishing)
        setClock(at(2026, Calendar.DECEMBER, 30, 23, 58))
        val other = Robolectric.buildActivity(OledScreensaverActivity::class.java).setup().get()
        pass(180.0)
        assertFalse(other.isFinishing)
    }

    @Test
    fun theAtelierCanTryItInDecember() {
        setClock(at(2026, Calendar.DECEMBER, 31, 20, 0))
        val activity = home().get()
        fun items() = activity.findViewById<ViewGroup>(R.id.drawer_items).run { (0 until childCount).map(::getChildAt) }
        fun find(text: Int) = items().firstOrNull { (it as? TextView)?.text?.toString()?.startsWith(activity.getString(text)) == true }
        fun open() { activity.toggleDrawer(); pass(0.1); find(R.string.appearance)!!.performClick(); pass(0.1) }
        open()
        find(R.string.countdown_try)!!.performClick()
        pass(1.0)
        val view = activity.countdown()!!
        assertTrue(view.essai)
        assertEquals(60, view.nombre)
        save(view, "decompte_essai")
        pass(81.0)
        assertNull(activity.countdown())
        assertEquals(0L, app.decompteVu) // the real one still comes
        setClock(at(2027, Calendar.JANUARY, 2, 20, 0))
        open()
        assertNull(find(R.string.countdown_try))
    }

    @Test
    fun theRealOneReplacesATrial() {
        setClock(at(2026, Calendar.DECEMBER, 31, 23, 58, 30))
        val activity = home().get()
        activity.essayerDecompte()
        pass(1.0)
        assertTrue(activity.countdown()!!.essai)
        passUntil(58.6)
        assertFalse(activity.countdown()!!.essai)
        assertEquals(59, activity.countdown()!!.nombre)
    }
}
