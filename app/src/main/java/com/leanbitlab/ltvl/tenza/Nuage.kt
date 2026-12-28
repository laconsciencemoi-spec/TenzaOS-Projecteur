package com.leanbitlab.ltvl.tenza

import android.content.Context
import android.database.SQLException
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

private fun JSONObject?.cles(): Set<String> = this?.keys()?.asSequence()?.toSet().orEmpty()
private fun JSONArray?.textes(): Set<String> = this?.let { a -> (0 until a.length()).mapTo(HashSet()) { a.getString(it) } }.orEmpty()

/** The accounts of two devices together. The same result from both sides. */
internal fun fusion(a: JSONObject, b: JSONObject): JSONObject {
    val gone = a.optJSONObject("supprimes").cles() + b.optJSONObject("supprimes").cles() // for good: an id is never used again
    val comptes = JSONObject()
    val (x, y) = a.optJSONObject("comptes") to b.optJSONObject("comptes")
    for (id in x.cles().toList() + (y.cles() - x.cles())) {
        if (id in gone) continue
        val (one, other) = x?.optJSONObject(id) to y?.optJSONObject(id)
        comptes.put(id, if (plusRecent(other, one)) other else one)
    }
    val temps = JSONObject()
    for (id in a.optJSONObject("temps").cles() + b.optJSONObject("temps").cles()) {
        if (!comptes.has(id)) continue
        val (one, other) = a.optJSONObject("temps")?.optJSONObject(id) to b.optJSONObject("temps")?.optJSONObject(id)
        val both = JSONObject()
        for (device in one.cles() + other.cles()) {
            both.put(device, listOfNotNull(one?.optJSONObject(device), other?.optJSONObject(device)).maxWith(compareBy({ it.getString("jour") }, { it.getLong("ms") })))
        }
        temps.put(id, both)
    }
    val result = JSONObject().put("comptes", comptes).put("supprimes", JSONObject().also { o -> gone.forEach { o.put(it, 1) } }).put("temps", temps)
    val (one, other) = a.optJSONObject("verrouillees") to b.optJSONObject("verrouillees")
    (if (plusRecent(other, one)) other else one)?.let { result.put("verrouillees", it) }
    return result
}

/**
 * The same accounts, settings and home screens on every device of a home, through the Internet. Off until the administrator asks for it.
 * One record holds the accounts and the versions of the rest; a profile or a picture is read only when it is newer there.
 * [creer], [rejoindre], [echanger] and [effacer] block: use [faire] or [demander].
 */
class Nuage(
    private val context: Context, private val comptes: () -> Comptes, private val profils: Profils, private val depot: Depot,
    private val base: CoroutineDispatcher, private val surProfil: () -> Unit,
) {
    enum class Fin { FAIT, ABSENT, HORS_LIGNE, TROP_RECENT }

    private val prefs = context.getSharedPreferences("tenza_nuage", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val fil by lazy { Executors.newSingleThreadExecutor { Thread(it, "nuage").apply { isDaemon = true } } }

    val actif get() = prefs.contains("cle")
    val code: String? get() = prefs.getString("code", null)?.let(Coffre::ecrit)
    /** When everything was last the same here and there. */
    val dernier: Long get() = prefs.getLong("dernier", 0)
    val appareils: List<Pair<String, Long>> get() = runCatching { JSONObject(prefs.getString("appareils", null) ?: "{}") }.getOrDefault(JSONObject())
        .let { o -> o.cles().map { o.getJSONObject(it).run { getString("nom") to getLong("vu") } } }.sortedByDescending { it.second }

    // --- When

    private val tour = Runnable { faire({ echanger() }) {} }

    /** Soon, and then again every few minutes while the screen is on. */
    fun demander(dans: Long = 3000) {
        if (!actif) return
        main.removeCallbacks(tour)
        main.postDelayed(tour, dans)
    }

    fun faire(action: Nuage.() -> Fin, suite: (Fin) -> Unit) = fil.execute {
        val fin = action()
        main.post {
            suite(fin)
            main.removeCallbacks(regulier)
            if (actif) main.postDelayed(regulier, if (fin == Fin.HORS_LIGNE) 60_000L else REGULIER_MS)
        }
    }

    private val regulier: Runnable = object : Runnable {
        override fun run() {
            if ((context.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive) demander(0) else main.postDelayed(this, REGULIER_MS)
        }
    }

    // --- What

    private fun <T> principal(block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val task = FutureTask(block)
        main.post(task)
        return try { task.get(30, TimeUnit.SECONDS) } catch (e: ExecutionException) { throw e.cause ?: e } catch (e: TimeoutException) { task.cancel(false); throw IOException("Busy", e) }
    }

    private fun <T> enBase(block: () -> T): T = runBlocking(base) { block() }

    private fun essayer(block: () -> Fin): Fin = try { block() } catch (e: IOException) {
        Log.w("Nuage", "Not now: ${e.message}")
        Fin.HORS_LIGNE
    } catch (e: JSONException) {
        Log.w("Nuage", "Unexpected record", e)
        Fin.HORS_LIGNE
    } catch (e: SQLException) {
        Log.w("Nuage", "No room", e)
        Fin.HORS_LIGNE
    }

    /** A new home, with the accounts of this device. */
    @Synchronized
    fun creer(): Fin {
        val code = Coffre.nouveauCode()
        retenir(code, Coffre.maitre(code), false)
        return echanger().also { if (it != Fin.FAIT) quitter() }
    }

    /** The accounts of this device give way to those of the home. Nothing changes here before everything has arrived. */
    @Synchronized
    fun rejoindre(texte: String): Fin = essayer {
        val code = Coffre.lu(texte) ?: return@essayer Fin.ABSENT
        val maitre = Coffre.maitre(code)
        val coffre = Coffre(maitre)
        val index = depot.lire(coffre.adresse(INDEX))?.let { ouvrir(coffre, INDEX, it) } ?: return@essayer Fin.ABSENT
        if (index.optInt("format", 1) > FORMAT) return@essayer Fin.TROP_RECENT
        val arrived = telecharger(coffre, index, emptyMap(), false)
        principal { comptes().fusionner(index, seuls = true) }
        enBase { profils.vider(); arrived.forEach { profils.recevoir(it.id, it.profil, it.images) } }
        retenir(code, maitre, true)
        echanger()
        Fin.FAIT
    }

    /** This device goes its own way, with its accounts. */
    fun quitter() { prefs.edit().clear().commit() }

    /** Nothing of the home stays on the server. The other devices notice it and keep their accounts too. */
    @Synchronized
    fun effacer(): Fin = essayer {
        val coffre = coffre() ?: return@essayer Fin.ABSENT
        val index = depot.lire(coffre.adresse(INDEX))?.let { ouvrir(coffre, INDEX, it) }
        if (index != null) {
            val names = index.optJSONObject("profils").cles().map(::profil) + index.optJSONArray("images").textes().map(::image) + INDEX
            if (!depot.ecrire(emptyMap(), names.map(coffre::adresse))) return@essayer Fin.HORS_LIGNE
        }
        quitter()
        Fin.FAIT
    }

    @Synchronized
    fun echanger(): Fin = essayer {
        val coffre = coffre() ?: return@essayer Fin.ABSENT
        repeat(6) { une(coffre)?.let { return@essayer it } }
        Fin.HORS_LIGNE
    }

    private class Arrivee(val id: String, val profil: JSONObject, val images: Map<String, ByteArray>)

    /** Null if another device wrote in the meantime: once more, with what it wrote. */
    private fun une(coffre: Coffre): Fin? {
        enBase { profils.noter() }
        val fiche = depot.lire(coffre.adresse(INDEX))
        if (fiche == null && prefs.getBoolean("vu", false)) { quitter(); return Fin.ABSENT } // erased from another device
        val there = fiche?.let { ouvrir(coffre, INDEX, it) } ?: JSONObject()
        if (there.optInt("format", 1) > FORMAT) return Fin.TROP_RECENT
        if (fiche != null) {
            val arrived = telecharger(coffre, there, enBase { profils.versions() }, true)
            if (!principal { actif.also { if (it) comptes().fusionner(there) } }) return Fin.ABSENT // stopped in the meantime
            val visible = enBase { arrived.map { profils.recevoir(it.id, it.profil, it.images) }.any { it } }
            if (visible) surProfil()
        }

        val state = principal { if (actif) comptes().etat() else null } ?: return Fin.ABSENT
        val alive = state.getJSONObject("comptes").cles()
        val mine = enBase {
            (profils.versions().keys - alive).forEach(profils::oublier)
            alive.mapNotNull { id -> profils.lire(id)?.let { id to it } }.toMap()
        }
        val stored = there.optJSONArray("images").textes()
        val needed = mine.values.flatMapTo(HashSet(), profils::imagesDe)
        val sent = (needed - stored).filter { sha ->
            val data = enBase { profils.image(sha).takeIf { it.isFile && it.length() <= Profils.IMAGE_MAX }?.readBytes() }
            data != null && depot.ecrire(mapOf(coffre.adresse(image(sha)) to coffre.fermer(image(sha), data)))
        }
        val pictures = needed.filter { it in stored || it in sent }.sorted()
        val versions = JSONObject().also { o -> mine.forEach { (id, p) -> o.put(id, JSONObject().put("v", p.optInt("v")).put("par", p.optString("par"))) } }
        val index = state.put("format", FORMAT).put("profils", versions).put("images", JSONArray(pictures)).put("appareils", appareilsAvecMoi(there))

        if (fiche == null || canon(index) != canon(there)) {
            val write = LinkedHashMap<String, ByteArray>()
            write[coffre.adresse(INDEX)] = coffre.fermer(INDEX, index.toString().toByteArray())
            val before = there.optJSONObject("profils")
            for ((id, p) in mine) if (canon(before?.optJSONObject(id)) != canon(versions.getJSONObject(id))) write[coffre.adresse(profil(id))] = coffre.fermer(profil(id), p.toString().toByteArray())
            val erase = (before.cles() - alive).map(::profil) + (stored - pictures.toSet()).map(::image)
            if (!depot.ecrire(write, erase.map(coffre::adresse), coffre.adresse(INDEX) to fiche?.version)) return null
        }
        if (actif) prefs.edit().putBoolean("vu", true).putLong("dernier", System.currentTimeMillis()).putString("appareils", index.getJSONObject("appareils").toString()).commit()
        return Fin.FAIT
    }

    /** Reads everything that is newer there, before anything changes here. */
    private fun telecharger(coffre: Coffre, there: JSONObject, here: Map<String, JSONObject>, known: Boolean): List<Arrivee> {
        val gone = there.optJSONObject("supprimes").cles()
        val stored = there.optJSONArray("images").textes()
        return (there.optJSONObject("comptes").cles() - gone).filter { plusRecent(there.optJSONObject("profils")?.optJSONObject(it), here[it]) }.mapNotNull { id ->
            val p = depot.lire(coffre.adresse(profil(id)))?.let { ouvrir(coffre, profil(id), it) } ?: return@mapNotNull null
            val pictures = profils.imagesDe(p).filter { it in stored && !(known && profils.image(it).isFile) }
                .mapNotNull { sha -> depot.lire(coffre.adresse(image(sha)))?.let { sha to coffre.ouvrir(image(sha), it.octets) } }
            Arrivee(id, p, pictures.toMap())
        }
    }

    private fun ouvrir(coffre: Coffre, nom: String, fiche: Depot.Fiche) = JSONObject(coffre.ouvrir(nom, fiche.octets).decodeToString())

    /** The hour is only shown, and written once an hour: it is not worth more. */
    private fun appareilsAvecMoi(there: JSONObject): JSONObject {
        val all = JSONObject((there.optJSONObject("appareils") ?: JSONObject()).toString())
        val me = appareil(context)
        val now = System.currentTimeMillis()
        val old = all.optJSONObject(me)
        if (old == null || old.optString("nom") != nomAppareil() || now - old.optLong("vu") !in 0 until 3_600_000L) all.put(me, JSONObject().put("nom", nomAppareil()).put("vu", now))
        return all
    }

    private fun nomAppareil(): String = (if (Build.VERSION.SDK_INT >= 25) Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) else null)?.takeIf { it.isNotBlank() }
        ?: listOf(Build.MANUFACTURER, Build.MODEL).filterNot { it.isNullOrBlank() }.joinToString(" ").ifEmpty { "TenzaOS" }

    private fun coffre() = prefs.getString("cle", null)?.let { Coffre(Base64.decode(it, Base64.NO_WRAP)) }
    private fun retenir(code: String, maitre: ByteArray, vu: Boolean) {
        prefs.edit().clear().putString("code", code).putString("cle", Base64.encodeToString(maitre, Base64.NO_WRAP)).putBoolean("vu", vu).commit()
    }

    private companion object {
        const val FORMAT = 1
        const val INDEX = "comptes"
        const val REGULIER_MS = 5 * 60_000L
        fun profil(id: String) = "profil:$id"
        fun image(sha: String) = "image:$sha"
    }
}
