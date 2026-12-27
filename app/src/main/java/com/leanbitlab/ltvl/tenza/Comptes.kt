package com.leanbitlab.ltvl.tenza

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import com.leanbitlab.ltvl.R
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** What a parent allows an account. Times are minutes after midnight; [nuitDe] is -1 without a bedtime. */
data class Regles(
    val actif: Boolean = false, val permises: Set<String> = emptySet(), val minutes: Int = 0,
    val nuitDe: Int = -1, val nuitA: Int = 7 * 60, val hdmi: Boolean = true, val conscience: Boolean = true,
)

class Compte(val id: String, val nom: String, val admin: Boolean, val protege: Boolean, val secours: Boolean, val regles: Regles)

enum class Refus { TEMPS, NUIT }

/** Why an account cannot be used now, or null. */
fun refus(r: Regles, utiliseMs: Long, minute: Int, prolonge: Boolean): Refus? = when {
    !r.actif || prolonge -> null
    r.nuitDe >= 0 && (if (r.nuitDe <= r.nuitA) minute in r.nuitDe until r.nuitA else minute >= r.nuitDe || minute < r.nuitA) -> Refus.NUIT
    r.minutes > 0 && utiliseMs >= r.minutes * 60_000L -> Refus.TEMPS
    else -> null
}

/**
 * The accounts, with the rules of the game TenzaOS: a unique name, a real password of 6 to 32 characters, one administrator,
 * a rescue code, and a wait after five mistakes. Everything stays on this projector and is not in the backup file.
 * Without any account TenzaOS works as before. Main thread only.
 */
class Comptes(private val context: Context, private val maintenant: () -> Long = System::currentTimeMillis) {
    private val prefs = context.getSharedPreferences("tenza_comptes", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val donnees: JSONArray = runCatching { JSONArray(prefs.getString("comptes", null) ?: "[]") }.getOrDefault(JSONArray())

    private fun brut(id: String?) = (0 until donnees.length()).map(donnees::getJSONObject).find { it.getString("id") == id }
    private fun ecrire() { prefs.edit().putString("comptes", donnees.toString()).commit() } // commit: a password must not be lost

    val liste: List<Compte> get() = (0 until donnees.length()).map { compte(donnees.getJSONObject(it)) }
    val existent get() = donnees.length() > 0
    val admin: Compte? get() = liste.firstOrNull { it.admin }
    fun trouver(id: String?) = brut(id)?.let(::compte)

    private fun compte(o: JSONObject) = Compte(o.getString("id"), o.getString("nom"), o.optBoolean("admin"), o.has("mot"), o.has("secours"), (o.optJSONObject("regles") ?: JSONObject()).run {
        val apps = optJSONArray("permises") ?: JSONArray()
        Regles(optBoolean("actif"), (0 until apps.length()).mapTo(HashSet()) { apps.getString(it) }, optInt("minutes"), optInt("nuitDe", -1), optInt("nuitA", 7 * 60),
            optBoolean("hdmi", true), optBoolean("conscience", true))
    })

    // --- Who is here

    /** The account in use. Not stored: the password is asked again after sleep or a restart. */
    var session: String? = null
        private set
    /** A parent has just typed the administrator's password for one action. */
    var passe = false
    /** Told to the login screen: why the last session ended. */
    var raison: Refus? = null
    val compte: Compte? get() = trouver(session)
    val verrouille get() = existent && session == null
    /** True while a parent's rules apply. */
    val restreint: Boolean get() = !passe && compte.let { it != null && !it.admin && it.regles.actif }
    /** May change the accounts. */
    val gere: Boolean get() = passe || compte?.admin == true

    fun ouvrir(id: String) {
        session = id
        passe = false
        raison = null
        dernier = SystemClock.elapsedRealtime()
        main.removeCallbacks(battement)
        if (compte?.regles?.actif == true) main.postDelayed(battement, BATTEMENT_MS)
    }

    fun fermer(pourquoi: Refus? = null) {
        main.removeCallbacks(battement)
        session = null
        passe = false
        raison = pourquoi
    }

    /** Called when time is up, to come back to the login screen. */
    var auVerrou: (() -> Unit)? = null
    private var dernier = 0L
    private val battement: Runnable = object : Runnable {
        override fun run() {
            val id = session ?: return
            compter(id)
            val why = refusDe(id)
            if (why != null) {
                fermer(why)
                auVerrou?.invoke()
            } else {
                main.postDelayed(this, BATTEMENT_MS)
            }
        }
    }

    /** Capped: a pause of the whole device is not time spent in front of it. */
    private fun compter(id: String) {
        val now = SystemClock.elapsedRealtime()
        val more = (now - dernier).coerceIn(0, 2 * BATTEMENT_MS)
        dernier = now
        prefs.edit().putString("jour_$id", jour()).putLong("ms_$id", utilise(id) + more).apply()
    }

    private fun jour() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(maintenant()))
    fun utilise(id: String): Long = if (prefs.getString("jour_$id", null) == jour()) prefs.getLong("ms_$id", 0) else 0

    fun refusDe(id: String): Refus? {
        val c = trouver(id)?.takeIf { !it.admin } ?: return null
        val clock = Calendar.getInstance().apply { timeInMillis = maintenant() }
        return refus(c.regles, utilise(id), clock.get(Calendar.HOUR_OF_DAY) * 60 + clock.get(Calendar.MINUTE), maintenant() < prefs.getLong("prolonge_$id", 0))
    }

    /** A parent gives more time. */
    fun prolonger(id: String) { prefs.edit().putLong("prolonge_$id", maintenant() + PROLONGE_MS).commit() }

    // --- What an account may open

    /** The settings of Android could switch all of this off: only a parent opens them. */
    private val reglages: Set<String> by lazy {
        @Suppress("DEPRECATION")
        listOf(Intent(Settings.ACTION_SETTINGS), Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)), Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            .flatMap { context.packageManager.queryIntentActivities(it, 0) }.mapTo(HashSet()) { it.activityInfo.packageName }
    }

    /** Apps that ask for the administrator's password at every opening, whoever is here. */
    var verrouillees: Set<String>
        get() = prefs.getStringSet("verrouillees", null).orEmpty().toSet()
        set(value) { prefs.edit().putStringSet("verrouillees", value).commit() }

    fun estReglage(name: String) = name in reglages

    fun permis(name: String): Boolean = when {
        !existent || name == context.packageName -> true
        session == null -> false
        passe -> true
        name in verrouillees -> false
        !restreint -> true
        name in reglages -> false
        else -> name in compte!!.regles.permises
    }

    // --- Changes

    fun nomPris(nom: String, sauf: String? = null) = liste.any { it.id != sauf && it.nom.equals(nom.trim(), ignoreCase = true) }

    /** The first account is the administrator, and stays the only one. Null if the name cannot be used. */
    fun creer(nom: String): String? {
        val clean = nom.trim().take(NOM_MAX)
        if (clean.isEmpty() || nomPris(clean)) return null
        val id = "c" + hasard(8).joinToString("") { "%02x".format(it) }
        donnees.put(JSONObject().put("id", id).put("nom", clean).put("admin", !existent))
        ecrire()
        return id
    }

    /** Never the administrator, without whom nobody could change anything. */
    fun supprimer(id: String): Boolean {
        val at = (0 until donnees.length()).find { donnees.getJSONObject(it).getString("id") == id && !donnees.getJSONObject(it).optBoolean("admin") } ?: return false
        donnees.remove(at)
        prefs.edit().remove("jour_$id").remove("ms_$id").remove("prolonge_$id").commit()
        ecrire()
        if (session == id) fermer()
        return true
    }

    /** Back to a TenzaOS without accounts. */
    fun toutSupprimer() {
        while (donnees.length() > 0) donnees.remove(0)
        prefs.edit().clear().commit()
        fermer()
    }

    fun changerRegles(id: String, change: (Regles) -> Regles) {
        val o = brut(id) ?: return
        val r = change(compte(o).regles)
        o.put("regles", JSONObject().put("actif", r.actif).put("permises", JSONArray(r.permises.sorted())).put("minutes", r.minutes)
            .put("nuitDe", r.nuitDe).put("nuitA", r.nuitA).put("hdmi", r.hdmi).put("conscience", r.conscience))
        ecrire()
    }

    // --- Passwords

    /** Null when it is stored, or else the text of the refusal. */
    fun definirMotDePasse(id: String, mot: String): Int? {
        val o = brut(id) ?: return R.string.account_gone
        when {
            mot.length !in MOT_MIN..MOT_MAX -> return R.string.password_length
            mot.equals(o.getString("nom"), ignoreCase = true) -> return R.string.password_is_name
            mot.all { it == mot[0] } -> return R.string.password_same_key
        }
        o.put("mot", cacher(mot)).remove("echecs")
        o.remove("bloque")
        ecrire()
        return null
    }

    /** The administrator forgets someone's password: a new one is chosen at the next login. */
    fun effacerMotDePasse(id: String) {
        val o = brut(id)?.takeIf { !it.optBoolean("admin") } ?: return
        listOf("mot", "secours", "echecs", "bloque").forEach(o::remove)
        ecrire()
    }

    /** Milliseconds before the next try. */
    fun attente(id: String): Long = ((brut(id)?.optLong("bloque") ?: 0) - maintenant()).coerceIn(0, ATTENTE_MAX_MS)

    fun verifier(id: String, mot: String) = juger(id, "mot", mot)

    /** Capitals, dashes and spaces do not matter. Mistakes count as for the password. */
    fun verifierSecours(id: String, code: String) = juger(id, "secours", code.uppercase(Locale.ROOT).filter { it.isLetterOrDigit() })

    private fun juger(id: String, cle: String, mot: String): Boolean {
        val o = brut(id) ?: return false
        val stored = o.optJSONObject(cle) ?: return false
        if (attente(id) > 0 || mot.isEmpty()) return false
        val good = MessageDigest.isEqual(Base64.decode(stored.getString("hash"), Base64.NO_WRAP), hacher(mot, Base64.decode(stored.getString("sel"), Base64.NO_WRAP), stored.getInt("tours")))
        if (good) {
            o.remove("echecs")
            o.remove("bloque")
        } else {
            val count = o.optInt("echecs") + 1
            o.put("echecs", count)
            if (count >= ECHECS_MAX) o.put("bloque", maintenant() + (ATTENTE_MS shl (count - ECHECS_MAX).coerceAtMost(10)).coerceAtMost(ATTENTE_MAX_MS))
        }
        ecrire()
        return good
    }

    /** Shown once: only its hash is kept, and the code before it no longer works. */
    fun nouveauSecours(id: String): String {
        val code = hasard(8).map { SIGNES[(it.toInt() and 0xFF) % SIGNES.length] }.joinToString("")
        brut(id)?.put("secours", cacher(code))
        ecrire()
        return code.take(4) + "-" + code.drop(4)
    }

    private fun hasard(n: Int) = ByteArray(n).also(SecureRandom()::nextBytes)
    private fun cacher(mot: String) = hasard(16).let { sel ->
        JSONObject().put("sel", Base64.encodeToString(sel, Base64.NO_WRAP)).put("hash", Base64.encodeToString(hacher(mot, sel, TOURS), Base64.NO_WRAP)).put("tours", TOURS)
    }
    private fun hacher(mot: String, sel: ByteArray, tours: Int) =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(PBEKeySpec(mot.toCharArray(), sel, tours, 160)).encoded

    companion object {
        const val NOM_MAX = 40
        const val MOT_MIN = 6
        const val MOT_MAX = 32
        const val PROLONGE_MS = 30 * 60_000L
        private const val TOURS = 12_000
        private const val ECHECS_MAX = 5
        private const val ATTENTE_MS = 30_000L
        private const val ATTENTE_MAX_MS = 900_000L
        private const val BATTEMENT_MS = 30_000L
        /** Without I, O, 0 and 1, which look alike once written by hand. */
        private const val SIGNES = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    }
}
