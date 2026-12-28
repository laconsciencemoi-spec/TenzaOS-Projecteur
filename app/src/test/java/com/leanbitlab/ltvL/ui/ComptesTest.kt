package com.leanbitlab.ltvl.ui

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.widget.EditText
import com.leanbitlab.ltvl.LtvApp
import com.leanbitlab.ltvl.R
import com.leanbitlab.ltvl.system.Garde
import com.leanbitlab.ltvl.system.LauncherAccessibilityService
import com.leanbitlab.ltvl.tenza.Comptes
import com.leanbitlab.ltvl.tenza.Refus
import com.leanbitlab.ltvl.tenza.Regles
import com.leanbitlab.ltvl.tenza.SeuilActivity
import com.leanbitlab.ltvl.tenza.refus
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/** Accounts and parental control. The screens are also written to app/build/rendu. */
@RunWith(RobolectricTestRunner::class)
@Config(application = LtvApp::class, qualifiers = "fr-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComptesTest {
    private val app = RuntimeEnvironment.getApplication() as LtvApp
    private val comptes get() = app.comptes

    private fun install(name: String, label: String, action: String = Intent.ACTION_MAIN) {
        val packages = shadowOf(app.packageManager)
        packages.installPackage(PackageInfo().apply {
            packageName = name
            applicationInfo = ApplicationInfo().apply { packageName = name; nonLocalizedLabel = label; flags = ApplicationInfo.FLAG_INSTALLED }
        })
        val main = ComponentName(name, "$name.Main")
        packages.addOrUpdateActivity(ActivityInfo().apply { packageName = name; this.name = main.className })
        packages.addIntentFilterForActivity(main, IntentFilter(action).apply { addCategory(if (action == Intent.ACTION_MAIN) Intent.CATEGORY_LAUNCHER else Intent.CATEGORY_DEFAULT) })
    }

    private fun wait(until: () -> Boolean) {
        for (i in 0 until 80) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(40))
            if (until()) return
            Thread.sleep(25)
        }
    }

    private fun save(view: View, name: String) {
        val image = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        view.rootView.draw(Canvas(image))
        val dir = File(System.getProperty("user.dir"), "build/rendu").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun View.shown(text: String) = ArrayList<View>().also { findViewsWithText(it, text, View.FIND_VIEWS_WITH_TEXT) }.filter { it.isShown }
    private fun View.press(text: String) { shown(text).first { it.isClickable }.performClick(); shadowOf(Looper.getMainLooper()).idle() }
    private fun View.fields(): List<EditText> = if (this is EditText) listOf(this) else (this as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { g.getChildAt(it).fields() } }.orEmpty()

    /** A parent (administrator) and a child with rules. */
    private fun family(): Pair<String, String> {
        val parent = comptes.creer("Parent")!!
        assertNull(comptes.definirMotDePasse(parent, "secret-parent"))
        val child = comptes.creer("Enfant")!!
        assertNull(comptes.definirMotDePasse(child, "secret-enfant"))
        comptes.changerRegles(child) { it.copy(actif = true, permises = setOf("demo.a")) }
        return parent to child
    }

    @Test
    fun theRulesSayWhenItIsOver() {
        val r = Regles(actif = true, minutes = 60, nuitDe = 21 * 60, nuitA = 7 * 60)
        assertNull(refus(r, 59 * 60_000L, 18 * 60, false))
        assertEquals(Refus.TEMPS, refus(r, 60 * 60_000L, 18 * 60, false))
        assertEquals(Refus.NUIT, refus(r, 0, 21 * 60, false))
        assertEquals(Refus.NUIT, refus(r, 0, 6 * 60 + 59, false)) // the night goes past midnight
        assertNull(refus(r, 0, 7 * 60, false))
        assertNull(refus(r, 99 * 60_000L, 23 * 60, true)) // a parent gave more time
        assertEquals(Refus.TEMPS, refus(r.copy(actif = false), 99 * 60_000L, 18 * 60, false)) // the limit does not need the parental control
        assertNull(refus(Regles(), 99 * 60_000L, 23 * 60, false))
    }

    @Test
    fun passwordsFollowTheRulesOfTheGame() {
        var now = 1_800_000_000_000
        val c = Comptes(app) { now }
        val id = c.creer(" Sevy ")!!
        assertTrue(c.trouver(id)!!.admin)
        assertNull(c.creer("sevy")) // the same name in other letters
        assertEquals(R.string.password_length, c.definirMotDePasse(id, "abc"))
        assertEquals(R.string.password_same_key, c.definirMotDePasse(id, "aaaaaaa"))
        val other = c.creer("Personne")!!
        assertFalse(c.trouver(other)!!.admin)
        assertEquals(R.string.password_is_name, c.definirMotDePasse(other, "PERSONNE"))
        assertNull(c.definirMotDePasse(id, "Bon mot 1"))
        assertFalse(app.getSharedPreferences("tenza_comptes", 0).all.toString().contains("Bon mot 1"))
        assertFalse(c.verifier(id, ""))
        repeat(5) { assertFalse(c.verifier(id, "faux")) }
        assertEquals(5 * 60_000L, c.attente(id))
        assertFalse(c.verifier(id, "Bon mot 1")) // not even the right one while waiting
        assertFalse(Comptes(app) { now }.verifier(id, "Bon mot 1")) // nor after a restart
        for (minutes in listOf(10, 20, 40, 80, 120, 120)) { // every five mistakes, twice as long
            now += c.attente(id) + 1
            repeat(4) { assertFalse(c.verifier(id, "faux")); assertEquals(0L, c.attente(id)) }
            assertFalse(c.verifier(id, "faux"))
            assertEquals(minutes * 60_000L, c.attente(id))
        }
        val code = c.nouveauSecours(id)
        repeat(4) { assertFalse(c.verifierSecours(id, "ABCD")) }
        assertTrue(c.verifierSecours(id, code)) // still opens a blocked account
        assertEquals(0L, c.attente(id))
        assertTrue(c.verifier(id, "Bon mot 1"))
        assertNull(c.definirMotDePasse(other, "Bon mot 2"))
        repeat(5) { c.verifier(other, "faux") }
        assertTrue(c.attente(other) > 0)
        c.debloquer(other) // by the administrator
        assertTrue(c.verifier(other, "Bon mot 2"))
        assertTrue(c.verifierSecours(id, code.lowercase().replace("-", " ")))
        c.nouveauSecours(id)
        assertFalse(c.verifierSecours(id, code))
        assertFalse(c.supprimer(id)) // the administrator stays
        assertTrue(c.supprimer(other))
        assertFalse(c.verifier(other, "x")) // gone
    }

    @Test
    fun theLoginScreenAsksForThePassword() {
        org.robolectric.shadows.ShadowInstrumentation.getInstrumentation().setInTouchMode(false) // a remote, not a finger
        val (parent, _) = family()
        comptes.creer("un.pseudo.vraiment.tres.long@exemple.fr")
        val screen = Robolectric.buildActivity(SeuilActivity::class.java).setup().get()
        val view = screen.window.decorView
        wait { view.findFocus() != null }
        save(view, "seuil")
        assertTrue(view.shown("Enfant").isNotEmpty())
        assertTrue(view.findFocus()!!.isClickable) // the remote starts on an account
        @Suppress("DEPRECATION") screen.onBackPressed()
        assertFalse(screen.isFinishing)
        ArrayList<View>().also { view.findViewsWithText(it, "Parent", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION) }.first { it.isClickable }.performClick()
        view.fields().single().setText("faux-mot")
        view.press("Entrer")
        assertTrue(view.shown("Ce n’est pas le bon").isNotEmpty())
        assertTrue(view.shown("Encore 4 essais").isNotEmpty())
        repeat(4) { view.fields().single().setText("faux-mot"); view.press("Entrer") }
        assertTrue(view.shown("Réessaie dans 5 min").isNotEmpty())
        save(view, "seuil_mot_de_passe")
        comptes.debloquer(parent)
        assertTrue(comptes.verrouille)
        view.fields().single().setText("secret-parent")
        view.press("Entrer")
        assertEquals(parent, comptes.session)
        assertTrue(screen.isFinishing)
    }

    @Test
    fun theFirstAccountGetsAPasswordAndARescueCode() {
        val screen = Robolectric.buildActivity(SeuilActivity::class.java, SeuilActivity.intention(app, SeuilActivity.NOUVEAU)).setup().get()
        val view = screen.window.decorView
        view.fields().single().setText("Sevy")
        view.press("OK")
        view.fields().let { (a, b) -> a.setText("un-bon-mot"); b.setText("un-autre") }
        view.press("OK")
        assertTrue(view.shown("sont différents").isNotEmpty())
        view.fields().let { (a, b) -> a.setText("un-bon-mot"); b.setText("un-bon-mot") }
        view.press("OK")
        save(view, "seuil_code")
        view.press("C’est noté")
        assertTrue(screen.isFinishing)
        assertTrue(comptes.admin!!.run { protege && secours && nom == "Sevy" })
    }

    @Test
    fun anAccountWithoutPasswordIsNotLeftBehind() {
        val controller = Robolectric.buildActivity(SeuilActivity::class.java, SeuilActivity.intention(app, SeuilActivity.NOUVEAU)).setup()
        val view = controller.get().window.decorView
        view.fields().single().setText("Sevy")
        view.press("OK")
        assertTrue(comptes.existent)
        @Suppress("DEPRECATION") controller.get().onBackPressed()
        controller.pause().stop().destroy()
        assertFalse(comptes.existent) // or anyone could become the administrator
    }

    @Test
    fun aChildOpensOnlyWhatIsAllowed() {
        app.introVue = true
        install("demo.a", "Dessins")
        install("demo.b", "Interdite")
        install("demo.reglages", "Réglages", Settings.ACTION_SETTINGS)
        val (parent, child) = family()
        val controller = Robolectric.buildActivity(LauncherActivity::class.java).setup()
        val home = controller.get()
        assertEquals(SeuilActivity::class.java.name, shadowOf(home).nextStartedActivity.component!!.className) // locked at the start
        assertFalse(home.findViewById<View>(R.id.categories).isShown)
        controller.pause()
        comptes.ouvrir(child)
        controller.resume()
        wait { home.layout.apps.size >= 2 }
        assertTrue(home.findViewById<View>(R.id.categories).isShown)
        fun entry(name: String) = home.layout.apps.first { it.packageName == name }
        home.open(entry("demo.a"))
        assertEquals("demo.a", shadowOf(home).nextStartedActivity.component!!.packageName)
        home.open(entry("demo.b"))
        val asked = shadowOf(home).nextStartedActivity
        assertEquals(SeuilActivity::class.java.name, asked.component!!.className)
        home.tryStart(Intent(Settings.ACTION_SETTINGS))
        assertEquals(SeuilActivity::class.java.name, shadowOf(home).nextStartedActivity.component!!.className)
        home.toggleDrawer()
        val forDrawer = shadowOf(home).nextStartedActivityForResult
        assertEquals(SeuilActivity::class.java.name, forDrawer.intent.component!!.className)
        assertFalse(home.findViewById<View>(R.id.drawer)?.isShown == true)
        // The parent's password opens it, until the drawer closes.
        shadowOf(home).receiveResult(forDrawer.intent, android.app.Activity.RESULT_OK, null)
        assertTrue(home.findViewById<View>(R.id.drawer).isShown)
        assertTrue(comptes.gere)
        home.closeDrawer()
        assertFalse(comptes.gere)
        // The administrator has no limits.
        comptes.ouvrir(parent)
        home.open(entry("demo.b"))
        assertEquals("demo.b", shadowOf(home).nextStartedActivity.component!!.packageName)
    }

    @Test
    fun aLockedAppAsksEvenTheAdministrator() {
        app.introVue = true
        install("demo.a", "Dessins")
        val (parent, _) = family()
        comptes.ouvrir(parent)
        comptes.verrouillees = setOf("demo.a")
        val home = Robolectric.buildActivity(LauncherActivity::class.java).setup().get()
        wait { home.layout.apps.isNotEmpty() }
        home.open(home.layout.apps.first { it.packageName == "demo.a" })
        val asked = shadowOf(home).nextStartedActivityForResult
        assertEquals(SeuilActivity::class.java.name, asked.intent.component!!.className)
        assertFalse(comptes.permis("demo.a"))
        shadowOf(home).receiveResult(asked.intent, android.app.Activity.RESULT_OK, null)
        assertEquals("demo.a", shadowOf(home).nextStartedActivity.component!!.packageName)
        assertTrue(comptes.permis("demo.a")) // while it is open the service leaves it alone
        home.toggleDrawer() // the Atelier of the administrator needs no other password
        assertTrue(home.findViewById<View>(R.id.drawer).isShown)
    }

    @Test
    fun theServiceClosesABlockedAppAndTimeRunsOut() {
        install("demo.a", "Dessins")
        install("demo.b", "Interdite")
        install("demo.reglages", "Réglages", Settings.ACTION_SETTINGS)
        val service: AccessibilityService = Robolectric.setupService(LauncherAccessibilityService::class.java)
        fun front(name: String): Intent? {
            @Suppress("DEPRECATION")
            service.onAccessibilityEvent(AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply { packageName = name })
            return shadowOf(app).nextStartedActivity
        }
        assertNull(front("demo.b")) // no accounts: nothing is watched
        val (_, child) = family()
        comptes.ouvrir(child)
        assertNull(front("demo.a"))
        assertNotNull(front("demo.b"))
        assertNotNull(front("demo.reglages"))
        assertNull(front("com.android.systemui")) // cannot be opened from an icon: a dialog or the volume
        assertNull(front(app.packageName))
        comptes.changerRegles(child) { it.copy(minutes = 1) }
        repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30)) }
        assertTrue(comptes.verrouille)
        assertEquals(Refus.TEMPS, comptes.raison)
        assertNotNull(shadowOf(app).nextStartedActivity)
        assertNotNull(front("demo.a")) // nobody is logged in any more
        comptes.prolonger(child)
        assertNull(comptes.refusDe(child))
    }

    /** YouTube needs the memory: Android ends TenzaOS and starts it again behind it. */
    @Test
    fun theSessionSurvivesTheEndOfTheProcess() {
        val ops = shadowOf(app.getSystemService(android.content.Context.APP_OPS_SERVICE) as android.app.AppOpsManager)
        val usage = shadowOf(app.getSystemService(android.content.Context.USAGE_STATS_SERVICE) as android.app.usage.UsageStatsManager)
        fun allow(mode: Int) = ops.setMode(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), app.packageName, mode)
        fun again() = Comptes(app).run { reprendre().also { assertEquals(it, session != null) } to passe }
        allow(android.app.AppOpsManager.MODE_IGNORED)
        val (parent, _) = family()
        assertEquals(false to false, again()) // nobody was there
        comptes.verrouillees = setOf("demo.b")
        comptes.ouvrir(parent)
        assertEquals(true to false, again())
        comptes.passe = true // the password for one app
        assertEquals(true to true, again())
        val next = Comptes(app).also { it.reprendre() }
        assertEquals(parent, next.session)
        assertTrue(next.permis("demo.b"))
        org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMinutes(10))
        assertEquals(false to false, again()) // too long ago, and nobody knows if it slept
        allow(android.app.AppOpsManager.MODE_ALLOWED)
        usage.addEvent("android", System.currentTimeMillis(), android.app.usage.UsageEvents.Event.SCREEN_NON_INTERACTIVE)
        assertEquals(false to false, again())
        comptes.ouvrir(parent)
        comptes.fermer()
        assertEquals(false to false, again()) // logged out
        comptes.ouvrir(parent)
        Settings.Global.putInt(app.contentResolver, "boot_count", 9)
        assertEquals(false to false, again()) // power on
    }

    @Test
    fun everyAccountCanHaveATimeLimit() {
        val parent = family().first
        val player = comptes.creer("Joueur")!!
        for (id in listOf(parent, player)) {
            comptes.changerRegles(id) { it.copy(minutes = 1) }
            comptes.ouvrir(id)
            assertFalse(comptes.restreint) // every app stays open to them
            repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30)) }
            assertTrue(comptes.verrouille)
            assertEquals(Refus.TEMPS, comptes.refusDe(id))
        }
        // The administrator is never locked out: the password gives half an hour.
        val login = Robolectric.buildActivity(SeuilActivity::class.java, SeuilActivity.intention(app)).setup().get()
        val view = login.window.decorView
        (view.shown("Parent").first().parent as View).performClick()
        view.fields().single().setText("secret-parent")
        view.press("Entrer")
        assertTrue(view.shown("Ton mot de passe te redonne 30 minutes.").isNotEmpty())
        view.press("30 minutes de plus")
        view.fields().single().setText("secret-parent")
        view.press("Entrer")
        assertEquals(parent, comptes.session)
        assertNull(comptes.refusDe(parent))
    }

    /** The way without the accessibility service: usage access tells which app is in front. */
    @Test
    fun theGuardClosesABlockedApp() {
        install("demo.a", "Dessins")
        install("demo.b", "Interdite")
        val usage = shadowOf(app.getSystemService(android.content.Context.USAGE_STATS_SERVICE) as android.app.usage.UsageStatsManager)
        val ops = shadowOf(app.getSystemService(android.content.Context.APP_OPS_SERVICE) as android.app.AppOpsManager)
        fun allow(mode: Int) = ops.setMode(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), app.packageName, mode)
        val (_, child) = family()
        comptes.ouvrir(child)
        allow(android.app.AppOpsManager.MODE_IGNORED)
        Garde.ajuster(app)
        assertNull(shadowOf(app).nextStartedService) // not allowed yet
        allow(android.app.AppOpsManager.MODE_ALLOWED)
        Garde.ajuster(app)
        assertNotNull(shadowOf(app).nextStartedService)
        val guard = Robolectric.buildService(Garde::class.java).create().startCommand(0, 1)
        fun front(name: String): Intent? {
            @Suppress("DEPRECATION")
            usage.addEvent(name, System.currentTimeMillis(), android.app.usage.UsageEvents.Event.MOVE_TO_FOREGROUND)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1100))
            return shadowOf(app).nextStartedActivity.also { while (shadowOf(app).nextStartedActivity != null) Unit }
        }
        assertNull(front("demo.a"))
        assertEquals(LauncherActivity::class.java.name, front("demo.b")?.component?.className)
        comptes.passe = true // a parent typed the password
        assertNull(front("demo.b"))
        comptes.passe = false
        val own = Robolectric.buildActivity(SeuilActivity::class.java, SeuilActivity.intention(app, SeuilActivity.DEMANDE)).setup()
        assertNull(front("demo.b")) // our own screen is in front
        own.pause()
        assertNotNull(front("demo.b"))
        comptes.fermer()
        assertNotNull(front("demo.a")) // woke up inside an app: the login comes first
        comptes.toutSupprimer()
        assertNull(front("demo.b"))
        assertTrue(shadowOf(guard.get()).isStoppedBySelf)
    }

    @Test
    fun theAtelierShowsAccountsAndRules() {
        app.introVue = true
        install("demo.a", "Dessins")
        install("demo.b", "Interdite")
        val (parent, _) = family()
        comptes.ouvrir(parent)
        val home = Robolectric.buildActivity(LauncherActivity::class.java).setup().get()
        wait { home.layout.apps.size >= 2 }
        home.toggleDrawer()
        val drawer = home.findViewById<View>(R.id.drawer)
        drawer.press("Comptes et contrôle parental")
        wait { false }
        save(home.window.decorView, "atelier_comptes")
        drawer.press("Parent")
        wait { false }
        assertTrue(drawer.shown("Temps par jour").isNotEmpty())
        assertTrue(drawer.shown("Supprimer ce compte").isEmpty())
        save(home.window.decorView, "atelier_admin")
        home.onBackPressed()
        wait { false }
        drawer.press("Enfant")
        wait { false }
        save(home.window.decorView, "atelier_enfant")
        drawer.press("Applis autorisées")
        assertTrue(drawer.shown("Dessins").single().isSelected)
        drawer.press("Interdite")
        assertTrue("demo.b" in comptes.liste.last().regles.permises)
    }
}
