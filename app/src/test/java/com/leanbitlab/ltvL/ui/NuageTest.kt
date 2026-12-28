package com.leanbitlab.ltvl.ui

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.widget.EditText
import com.leanbitlab.ltvl.LtvApp
import com.leanbitlab.ltvl.R
import com.leanbitlab.ltvl.data.AppEntry
import com.leanbitlab.ltvl.data.Category
import com.leanbitlab.ltvl.data.CategoryApp
import com.leanbitlab.ltvl.data.CategoryKind
import com.leanbitlab.ltvl.data.LayoutData
import com.leanbitlab.ltvl.data.LayoutMode
import com.leanbitlab.ltvl.data.LtvDbHelper
import com.leanbitlab.ltvl.data.PrefsStore
import com.leanbitlab.ltvl.data.SortMode
import com.leanbitlab.ltvl.tenza.Coffre
import com.leanbitlab.ltvl.tenza.Comptes
import com.leanbitlab.ltvl.tenza.Depot
import com.leanbitlab.ltvl.tenza.Firestore
import com.leanbitlab.ltvl.tenza.Nuage
import com.leanbitlab.ltvl.tenza.Nuage.Fin
import com.leanbitlab.ltvl.tenza.Profils
import com.leanbitlab.ltvl.tenza.Refus
import com.leanbitlab.ltvl.tenza.SeuilActivity
import com.leanbitlab.ltvl.tenza.appareil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException
import java.time.Duration

/** The same accounts on several devices. Two of them live here side by side, with a server in memory between them. */
@RunWith(RobolectricTestRunner::class)
@Config(application = LtvApp::class, qualifiers = "fr-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NuageTest {
    private val app = RuntimeEnvironment.getApplication() as LtvApp

    private class Memoire : Depot {
        val fiches = HashMap<String, Pair<ByteArray, Int>>()
        var coupe = false
        var ecritures = 0
        /** Another device is faster, once. */
        var avant: (() -> Unit)? = null
        var pendant: (() -> Unit)? = null
        override fun lire(adresse: String): Depot.Fiche? {
            pendant?.let { pendant = null; it() }
            if (coupe) throw IOException("no network")
            return fiches[adresse]?.let { Depot.Fiche(it.first, "${it.second}") }
        }
        override fun ecrire(mettre: Map<String, ByteArray>, effacer: Collection<String>, garde: Pair<String, String?>?): Boolean {
            if (coupe) throw IOException("no network")
            if (garde != null) avant?.let { avant = null; it() }
            if (garde != null && fiches[garde.first]?.second?.toString() != garde.second) return false
            ecritures++
            mettre.forEach { (a, data) -> assertTrue(data.size <= 1_000_000); fiches[a] = data to (fiches[a]?.second ?: 0) + 1 }
            effacer.forEach(fiches::remove)
            return true
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private inner class Boite(val nom: String, depot: Depot, var heure: Long = System.currentTimeMillis()) : ContextWrapper(app) {
        override fun getSharedPreferences(name: String, mode: Int) = baseContext.getSharedPreferences("$nom.$name", mode)
        override fun getFilesDir() = File(baseContext.filesDir, nom).apply { mkdirs() }
        override fun getCacheDir() = File(baseContext.cacheDir, nom).apply { mkdirs() }
        override fun getDatabasePath(name: String) = File(filesDir, name)
        override fun getApplicationContext(): Context = this
        val base = Dispatchers.IO.limitedParallelism(1)
        val db = LtvDbHelper(this)
        val prefs = PrefsStore(this)
        val profils = Profils(this, db, appareil(this))
        val comptes: Comptes = Comptes(this) { heure }.also { it.surOuverture = { id -> runBlocking(base) { profils.occuper(id) } } }
        var redessine = 0
        val nuage = Nuage(this, { comptes }, profils, depot, base) { redessine++ }

        fun ranger(vararg order: String) = db.replaceLayout(LayoutData(
            order.map { AppEntry(it, "$it sur $nom", 7, false, false, 0) },
            listOf(Category(1, "Favorites", CategoryKind.FAVORITES, LayoutMode.GRID, SortMode.MANUAL, 5, 120, 0)),
            order.mapIndexed { i, name -> CategoryApp(1, name, i) }, emptyList(),
        ))
        fun ordre() = db.readLayout().categoryApps.sortedBy { it.position }.map { it.packageName }
        fun compte(name: String) = comptes.liste.single { it.nom == name }
    }

    private fun installe(vararg names: String) = names.forEach { shadowOf(app.packageManager).installPackage(PackageInfo().apply { packageName = it }) }

    private fun Boite.famille() {
        ranger("demo.a", "demo.b")
        val parent = comptes.creer("Parent")!!
        assertNull(comptes.definirMotDePasse(parent, "secret-parent"))
        val child = comptes.creer("Enfant")!!
        assertNull(comptes.definirMotDePasse(child, "secret-enfant"))
        comptes.changerRegles(child) { it.copy(actif = true, permises = setOf("demo.a"), minutes = 60) }
        comptes.ouvrir(parent)
    }

    private fun picture(color: Int) = java.io.ByteArrayOutputStream().also { out ->
        Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.compress(Bitmap.CompressFormat.PNG, 100, out)
    }.toByteArray()

    @Test
    fun theCodeOpensOnlyWhatItClosed() {
        val code = Coffre.nouveauCode()
        assertEquals(code, Coffre.lu(" " + Coffre.ecrit(code).lowercase() + " "))
        assertNull(Coffre.lu("ABCD-EFGH"))
        assertNull(Coffre.lu("ABCD-EFGH-JKL0"))
        val coffre = Coffre(ByteArray(32) { 1 })
        val closed = coffre.fermer("a", "bonjour".toByteArray())
        assertEquals("bonjour", coffre.ouvrir("a", closed).decodeToString())
        assertThrows(IOException::class.java) { coffre.ouvrir("b", closed) } // moved to another address
        assertThrows(IOException::class.java) { Coffre(ByteArray(32) { 2 }).ouvrir("a", closed) }
        assertThrows(IOException::class.java) { coffre.ouvrir("a", closed.copyOf(5)) }
        assertThrows(IOException::class.java) { coffre.ouvrir("a", closed.also { it[20] = (it[20] + 1).toByte() }) }
        assertTrue(coffre.adresse("a").matches(Regex("[0-9a-f]{64}")))
    }

    @Test
    fun eachAccountHasItsOwnSettings() {
        installe("demo.a", "demo.b")
        val box = Boite("un", Memoire())
        box.famille()
        val (parent, child) = box.compte("Parent").id to box.compte("Enfant").id
        val photo = picture(0xFF336699.toInt())
        box.prefs.accentColor = "112233"
        box.prefs.startOnBoot = true
        File(box.filesDir, "wallpaper").writeBytes(photo)

        box.comptes.ouvrir(child) // starts with what is on the screen
        assertEquals("112233", box.prefs.accentColor)
        box.prefs.accentColor = "445566"
        box.prefs.sons = "off"
        box.ranger("demo.b", "demo.a")
        File(box.filesDir, "wallpaper").delete()

        box.comptes.ouvrir(parent)
        assertEquals("112233", box.prefs.accentColor)
        assertEquals("normal", box.prefs.sons)
        assertEquals(listOf("demo.a", "demo.b"), box.ordre())
        assertArrayEquals(photo, File(box.filesDir, "wallpaper").readBytes())
        box.comptes.fermer()

        box.comptes.ouvrir(child)
        assertEquals("445566", box.prefs.accentColor)
        assertEquals(listOf("demo.b", "demo.a"), box.ordre())
        assertFalse(File(box.filesDir, "wallpaper").exists())
        assertTrue(box.prefs.startOnBoot) // describes the device
    }

    @Test
    fun aSecondDeviceGetsEverythingWithTheCode() {
        installe("demo.a", "demo.b")
        val server = Memoire()
        val one = Boite("un", server)
        val two = Boite("deux", server)
        one.famille()
        one.comptes.verrouillees = setOf("demo.b")
        one.prefs.accentColor = "112233"
        val photo = picture(0xFF993366.toInt())
        File(one.filesDir, "wallpaper").writeBytes(photo)
        val banner = File(one.filesDir, "custom_banner_demo.a.png").apply { writeBytes(picture(0xFF00FF00.toInt())) }
        one.prefs.setCustomBanner("demo.a", banner.path)
        assertEquals(Fin.FAIT, one.nuage.creer())
        for ((data, _) in server.fiches.values) for (word in listOf("Parent", "Enfant", "demo.a", "112233")) assertFalse(String(data, Charsets.ISO_8859_1).contains(word))

        two.ranger("demo.b", "demo.a")
        two.comptes.ouvrir(two.comptes.creer("Ancien")!!)
        two.prefs.accentColor = "FFFFFF"
        two.prefs.startOnBoot = true
        assertEquals(Fin.ABSENT, two.nuage.rejoindre("AAAA-BBBB-CCCC"))
        server.coupe = true
        assertEquals(Fin.HORS_LIGNE, two.nuage.rejoindre(one.nuage.code!!))
        assertEquals(listOf("Ancien"), two.comptes.liste.map { it.nom }) // nothing lost
        assertFalse(two.nuage.actif)
        server.coupe = false

        assertEquals(Fin.FAIT, two.nuage.rejoindre(one.nuage.code!!.lowercase()))
        assertEquals(setOf("Parent", "Enfant"), two.comptes.liste.map { it.nom }.toSet())
        assertTrue(two.comptes.verrouille)
        assertTrue(two.comptes.verifier(two.compte("Parent").id, "secret-parent"))
        assertFalse(two.comptes.verifier(two.compte("Enfant").id, "secret-parent"))
        assertEquals(60, two.compte("Enfant").regles.minutes)
        assertEquals(setOf("demo.b"), two.comptes.verrouillees)
        two.comptes.ouvrir(two.compte("Parent").id)
        assertEquals("112233", two.prefs.accentColor)
        assertEquals(listOf("demo.a", "demo.b"), two.ordre())
        assertArrayEquals(photo, File(two.filesDir, "wallpaper").readBytes())
        assertArrayEquals(banner.readBytes(), File(two.prefs.customBanner("demo.a")!!).readBytes())
        assertTrue(two.prefs.startOnBoot)
        assertEquals(2, two.nuage.appareils.size)
    }

    private fun deux(server: Memoire): Pair<Boite, Boite> {
        installe("demo.a", "demo.b", "demo.c")
        val one = Boite("un", server)
        val two = Boite("deux", server)
        one.famille()
        assertEquals(Fin.FAIT, one.nuage.creer())
        assertEquals(Fin.FAIT, two.nuage.rejoindre(one.nuage.code!!))
        two.comptes.ouvrir(two.compte("Parent").id)
        assertEquals(Fin.FAIT, two.nuage.echanger())
        assertEquals(Fin.FAIT, one.nuage.echanger())
        return one to two
    }

    @Test
    fun changesGoBothWaysAndThenItIsQuiet() {
        val server = Memoire()
        val (one, two) = deux(server)
        two.prefs.ambianceId = "aurore"
        two.prefs.accentColor = "ABCDEF"
        two.comptes.definirMotDePasse(two.compte("Enfant").id, "nouveau-mot")
        two.comptes.creer("Ami")
        two.nuage.echanger()
        one.nuage.echanger()
        assertEquals("ABCDEF", one.prefs.accentColor)
        assertEquals(1, one.redessine)
        assertTrue(one.comptes.verifier(one.compte("Enfant").id, "nouveau-mot"))
        assertEquals(one.compte("Parent").id, one.comptes.session) // nobody is sent away
        assertTrue(one.comptes.liste.any { it.nom == "Ami" })

        // An app that only one device has: the other keeps its place and does not answer.
        one.ranger("demo.c", "demo.a", "demo.b")
        repeat(2) { one.nuage.echanger(); two.nuage.echanger() }
        assertEquals(listOf("demo.c", "demo.a", "demo.b"), two.ordre())
        val writes = server.ecritures
        repeat(3) { one.nuage.echanger(); two.nuage.echanger() }
        assertEquals(writes, server.ecritures)
    }

    @Test
    fun whenBothWriteAtOnceNothingIsLost() {
        val server = Memoire()
        val (one, two) = deux(server)
        one.comptes.creer("Un")
        two.comptes.creer("Deux")
        server.avant = { assertEquals(Fin.FAIT, two.nuage.echanger()) }
        assertEquals(Fin.FAIT, one.nuage.echanger())
        two.nuage.echanger()
        for (box in listOf(one, two)) assertEquals(setOf("Parent", "Enfant", "Un", "Deux"), box.comptes.liste.map { it.nom }.toSet())

        one.comptes.changerRegles(one.compte("Enfant").id) { it.copy(minutes = 30) }
        two.comptes.changerRegles(two.compte("Enfant").id) { it.copy(minutes = 90) }
        one.nuage.echanger(); two.nuage.echanger(); one.nuage.echanger()
        assertEquals(one.compte("Enfant").regles.minutes, two.compte("Enfant").regles.minutes)
    }

    @Test
    fun theTimeOfADayIsTheSameEverywhere() {
        val (one, two) = deux(Memoire())
        val child = one.compte("Enfant").id
        fun Boite.joue(minutes: Int) {
            comptes.ouvrir(child)
            repeat(minutes * 2) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(30)) }
        }
        one.joue(40)
        one.comptes.fermer()
        one.nuage.echanger(); two.nuage.echanger()
        assertNull(two.comptes.refusDe(child))
        assertEquals(40 * 60_000L, two.comptes.utilise(child))
        two.joue(21)
        assertNull(two.comptes.session)
        assertEquals(Refus.TEMPS, two.comptes.raison)
        two.nuage.echanger(); one.nuage.echanger()
        assertEquals(Refus.TEMPS, one.comptes.refusDe(child))
    }

    @Test
    fun aMistakeStaysOnItsDeviceAndADeletedAccountIsGoneEverywhere() {
        val server = Memoire()
        val (one, two) = deux(server)
        val child = two.compte("Enfant").id
        repeat(5) { two.comptes.verifier(child, "faux-mot") }
        assertTrue(two.comptes.attente(child) > 0)
        two.nuage.echanger(); one.nuage.echanger()
        assertEquals(0, one.comptes.attente(child))
        two.nuage.echanger()
        assertTrue(two.comptes.attente(child) > 0) // and an exchange does not lift it

        two.comptes.ouvrir(child)
        two.nuage.echanger(); one.nuage.echanger()
        one.comptes.supprimer(child)
        one.nuage.echanger(); two.nuage.echanger()
        assertNull(two.comptes.trouver(child))
        assertNull(two.comptes.session)
        one.nuage.echanger()
        assertNull(one.comptes.trouver(child))
        assertEquals(2, server.fiches.size) // the accounts and one profile
    }

    @Test
    fun theOnlineCopyCanBeErased() {
        val server = Memoire()
        val (one, two) = deux(server)
        assertEquals(Fin.FAIT, one.nuage.effacer())
        assertTrue(server.fiches.isEmpty())
        assertFalse(one.nuage.actif)
        assertEquals(Fin.ABSENT, two.nuage.echanger()) // does not put it back
        assertFalse(two.nuage.actif)
        assertTrue(server.fiches.isEmpty())
        assertEquals(2, two.comptes.liste.size)
    }

    @Test
    fun removingTheAccountsDuringAnExchangeDoesNotEmptyTheHome() {
        val server = Memoire()
        val (one, two) = deux(server)
        val before = server.fiches.size
        two.comptes.surVide = { two.nuage.quitter() }
        two.prefs.accentColor = "ABCDEF"
        server.pendant = { two.comptes.toutSupprimer() }
        assertEquals(Fin.ABSENT, two.nuage.echanger())
        assertTrue(two.comptes.liste.isEmpty())
        assertEquals(before, server.fiches.size)
        assertEquals(Fin.FAIT, one.nuage.echanger())
        assertEquals(2, one.comptes.liste.size)
    }

    @Test
    fun aLargePhotoIsMadeLighter() {
        val server = Memoire()
        installe("demo.a", "demo.b")
        val one = Boite("un", server)
        one.famille()
        val noise = java.util.Random(1)
        val big = Bitmap.createBitmap(IntArray(2400 * 1350) { noise.nextInt() or (0xFF shl 24) }, 2400, 1350, Bitmap.Config.ARGB_8888)
        File(one.filesDir, "wallpaper").outputStream().use { big.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(File(one.filesDir, "wallpaper").length() > Profils.IMAGE_MAX)
        assertEquals(Fin.FAIT, one.nuage.creer())
        val two = Boite("deux", server)
        assertEquals(Fin.FAIT, two.nuage.rejoindre(one.nuage.code!!))
        two.comptes.ouvrir(two.compte("Parent").id)
        assertTrue(File(two.filesDir, "wallpaper").length() in 1..Profils.IMAGE_MAX.toLong())
        assertTrue(File(one.filesDir, "wallpaper").length() > Profils.IMAGE_MAX) // the first device keeps the original
    }

    /** With the real server: only when asked for, and nothing stays there. */
    @Test
    fun theRealServerDoesTheSame() {
        assumeTrue(System.getenv("TENZA_EN_LIGNE") == "1")
        installe("demo.a", "demo.b")
        val one = Boite("un", Firestore())
        val two = Boite("deux", Firestore())
        one.famille()
        one.prefs.accentColor = "112233"
        File(one.filesDir, "wallpaper").writeBytes(picture(0xFF123456.toInt()))
        try {
            assertEquals(Fin.FAIT, one.nuage.creer())
            assertEquals(Fin.FAIT, two.nuage.rejoindre(one.nuage.code!!))
            two.comptes.ouvrir(two.compte("Parent").id)
            assertEquals("112233", two.prefs.accentColor)
            assertTrue(File(two.filesDir, "wallpaper").isFile)
            two.prefs.accentColor = "ABCDEF"
            assertEquals(Fin.FAIT, two.nuage.echanger())
            assertEquals(Fin.FAIT, one.nuage.echanger())
            assertEquals("ABCDEF", one.prefs.accentColor)
        } finally {
            assertEquals(Fin.FAIT, one.nuage.effacer())
        }
        assertEquals(Fin.ABSENT, two.nuage.echanger())
    }

    // --- Screens

    private fun save(view: View, name: String) {
        val image = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        view.rootView.draw(Canvas(image))
        val dir = File(System.getProperty("user.dir"), "build/rendu").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun View.shown(text: String) = ArrayList<View>().also { findViewsWithText(it, text, View.FIND_VIEWS_WITH_TEXT) }.filter { it.isShown }
    private fun View.press(text: String) { shown(text).first { it.isClickable }.performClick(); shadowOf(Looper.getMainLooper()).idle() }
    private fun View.fields(): List<EditText> = if (this is EditText) listOf(this) else (this as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { g.getChildAt(it).fields() } }.orEmpty()
    private fun wait(until: () -> Boolean) {
        for (i in 0 until 200) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(40))
            if (until()) return
            Thread.sleep(25)
        }
    }

    @Test
    fun theScreensMakeAndTakeTheCode() {
        app.introVue = true
        app.depot = Memoire()
        installe("demo.a")
        val parent = app.comptes.creer("Parent")!!
        app.comptes.definirMotDePasse(parent, "secret-parent")
        app.comptes.ouvrir(parent)
        val make = Robolectric.buildActivity(SeuilActivity::class.java, SeuilActivity.intention(app, SeuilActivity.MAISON)).setup().get()
        val screen = make.window.decorView
        wait { app.nuage.code != null && screen.shown(app.nuage.code!!).isNotEmpty() }
        val code = app.nuage.code!!
        assertTrue(screen.shown(code).isNotEmpty())
        save(screen, "nuage_code")
        make.finish()

        val home = Robolectric.buildActivity(LauncherActivity::class.java).setup().get()
        wait { false }
        home.toggleDrawer()
        val drawer = home.findViewById<View>(R.id.drawer)
        drawer.press("Comptes et contrôle parental")
        wait { false }
        drawer.press("Mes comptes sur mes autres appareils")
        wait { false }
        assertTrue(drawer.shown("Synchroniser maintenant").isNotEmpty())
        save(home.window.decorView, "nuage_atelier")

        app.nuage.quitter()
        val join = Robolectric.buildActivity(SeuilActivity::class.java, SeuilActivity.intention(app, SeuilActivity.REJOINDRE)).setup().get()
        join.window.decorView.fields().single().setText("AAAA-BBBB-CCCC")
        join.window.decorView.press("OK")
        wait { join.window.decorView.shown("Aucun compte avec ce code").isNotEmpty() }
        save(join.window.decorView, "nuage_rejoindre")
        join.window.decorView.fields().single().setText(code)
        join.window.decorView.press("OK")
        wait { join.isFinishing }
        assertTrue(join.isFinishing)
        assertTrue(app.nuage.actif)
        assertTrue(app.comptes.verrouille)
    }

    @Test
    fun theHomeScreenIsMadeAgainForAnotherAccount() {
        app.introVue = true
        installe("demo.a")
        val parent = app.comptes.creer("Parent")!!
        val child = app.comptes.creer("Enfant")!!
        app.comptes.ouvrir(parent)
        Robolectric.buildActivity(LauncherActivity::class.java).setup()
        app.db.replaceLayout(LayoutData(listOf(AppEntry("demo.a", "A", 1, false, false, 0)), emptyList(), emptyList(), emptyList()))
        app.comptes.ouvrir(child)
        app.prefs.accentColor = "445566"
        app.comptes.ouvrir(parent)
        assertNotEquals("445566", app.prefs.accentColor)
        assertTrue(app.profilNeuf)
        wait { !app.profilNeuf }
        assertFalse(app.profilNeuf)
    }
}
