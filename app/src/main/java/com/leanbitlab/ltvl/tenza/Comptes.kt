package com.leanbitlab.ltvl.tenza

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Base64
import com.leanbitlab.ltvl.R
import com.leanbitlab.ltvl.system.accesUsage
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

/** What an account may do. [actif] is the parental control: apps, HDMI, settings. The time limits work without it, for the administrator too.
 * Times are minutes after midnight; [nuitDe] is -1 without a bedtime. */
data class Regles(
    val actif: Boolean = false, val permises: Set<String> = emptySet(), val minutes: Int = 0,
    val nuitDe: Int = -1, val nuitA: Int = 7 * 60, val hdmi: Boolean = true,
) {
    val limite get() = minutes > 0 || nuitDe >= 0
}

class Compte(val id: String, val nom: String, val admin: Boolean, val protege: Boolean, val secours: Boolean, val regles: Regles)

enum class Refus { TEMPS, NUIT }

/** This device among those of the home. */
fun appareil(context: Context): String {
    val prefs = context.getSharedPreferences("tenza_appareil", Context.MODE_PRIVATE)
    return prefs.getString("id", null) ?: hex(ByteArray(6).also(SecureRandom()::nextBytes)).also { prefs.edit().putString("id", it).commit() }
}

/** Why an account cannot be used now, or null. */
fun refus(r: Regles, utiliseMs: Long, minute: Int, prolonge: Boolean): Refus? = when {
    prolonge -> null
    r.nuitDe >= 0 && (if (r.nuitDe <= r.nuitA) minute in r.nuitDe until r.nuitA else minute >= r.nuitDe || minute < r.nuitA) -> Refus.NUIT
    r.minutes > 0 && utiliseMs >= r.minutes * 60_000L -> Refus.TEMPS
    else -> null
}

/**
 * The accounts, with the rules of the game TenzaOS: a unique name, a real password of 6 to 32 characters, one administrator,
 * a rescue code, and a block after every five mistakes: 5 minutes, then twice as long each time, up to 120. Everything stays on this device and is not in the backup file, unless the administrator shares the accounts: see [Nuage].
 * Without any account TenzaOS works as before. Main thread only.
 */
class Comptes(private val context: Context, private val maintenant: () -> Long = System::currentTimeMillis) {
    private val prefs = context.getSharedPreferences("tenza_comptes", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val donnees: JSONArray = runCatching { JSONArray(prefs.getString("comptes", null) ?: "[]") }.getOrDefault(JSONArray())

    private fun brut(id: String?) = (0 until donnees.length()).map(donnees::getJSONObject).find { it.getString("id") == id }
    private fun ecrire() { // commit: a password must not be lost
        prefs.edit().putString("comptes", donnees.toString()).commit()
        surChangement?.invoke()
    }

    /** Somebody comes in: called before anything of theirs is shown. */
    var surOuverture: ((String) -> Unit)? = null
    var surChangement: (() -> Unit)? = null
    var surSuppression: ((String) -> Unit)? = null
    /** All the accounts of this device are gone. */
    var surVide: (() -> Unit)? = null
    /** The accounts changed on another device. */
    var surListe: (() -> Unit)? = null

    val liste: List<Compte> get() = (0 until donnees.length()).map { compte(donnees.getJSONObject(it)) }
    val existent get() = donnees.length() > 0
    val admin: Compte? get() = liste.firstOrNull { it.admin }
    fun trouver(id: String?) = brut(id)?.let(::compte)

    private fun compte(o: JSONObject) = Compte(o.getString("id"), o.getString("nom"), o.optBoolean("admin"), o.has("mot"), o.has("secours"), (o.optJSONObject("regles") ?: JSONObject()).run {
        val apps = optJSONArray("permises") ?: JSONArray()
        Regles(optBoolean("actif"), (0 until apps.length()).mapTo(HashSet()) { apps.getString(it) }, optInt("minutes"), optInt("nuitDe", -1), optInt("nuitA", 7 * 60),
            optBoolean("hdmi", true))
    })

    // --- Who is here

    /** The account in use. The password is asked again after sleep or a restart of the projector; see [reprendre]. */
    var session: String? = null
        private set
    /** A parent has just typed the administrator's password for one action. */
    var passe = false
        set(value) { if (field != value) { field = value; if (session != null) noterSession() } }
    /** Told to the login screen: why the last session ended. */
    var raison: Refus? = null
    val compte: Compte? get() = trouver(session)
    val verrouille get() = existent && session == null
    /** True while a parent's rules apply. */
    val restreint: Boolean get() = !passe && compte.let { it != null && !it.admin && it.regles.actif }
    /** May change the accounts. */
    val gere: Boolean get() = passe || compte?.admin == true

    fun ouvrir(id: String) {
        if (session != id) surOuverture?.invoke(id)
        session = id
        passe = false
        raison = null
        dernier = SystemClock.elapsedRealtime()
        noterSession()
        main.removeCallbacks(battement)
        main.postDelayed(battement, BATTEMENT_MS) // always: a limit set later today counts from the first minute
    }

    // Android may end this process while a heavy app such as YouTube is open, and start it again.
    private val trace = context.getSharedPreferences("tenza_session", Context.MODE_PRIVATE)
    private fun demarrage() = Settings.Global.getInt(context.contentResolver, "boot_count", -1) // Settings.Global.BOOT_COUNT, from Android 7

    private fun noterSession() {
        trace.edit().putString("id", session).putBoolean("passe", passe).putInt("boot", demarrage())
            .putLong("vers", SystemClock.elapsedRealtime()).putLong("heure", System.currentTimeMillis()).apply()
    }

    /** After such an end the same person goes on, unless the projector was restarted or may have slept since. */
    fun reprendre(): Boolean {
        val id = trace.getString("id", null)
        if (session != null || trouver(id) == null || trace.getInt("boot", -1) != demarrage()) return false
        val gap = SystemClock.elapsedRealtime() - trace.getLong("vers", 0)
        if (gap < 0 || gap > REPRISE_MS && !resteAllume(trace.getLong("heure", 0))) return false
        val allowed = trace.getBoolean("passe", false)
        ouvrir(id!!)
        passe = allowed
        return true
    }

    /** True only if Android can tell that the screen has stayed on. */
    private fun resteAllume(since: Long): Boolean = Build.VERSION.SDK_INT >= 28 && accesUsage(context) && runCatching {
        val events = (context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager).queryEvents(since, System.currentTimeMillis() + 1000)
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.SCREEN_NON_INTERACTIVE) return false
        }
        true
    }.getOrDefault(false)

    fun fermer(pourquoi: Refus? = null) {
        trace.edit().clear().commit() // commit: a closed session must not come back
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
        noterSession()
        prefs.edit().putString("jour_$id", jour()).putLong("ms_$id", utiliseIci(id) + more).apply()
    }

    private fun jour() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(maintenant()))
    private fun utiliseIci(id: String): Long = if (prefs.getString("jour_$id", null) == jour()) prefs.getLong("ms_$id", 0) else 0

    /** Today, on all the devices of the home: an hour is an hour, not one on each. */
    fun utilise(id: String): Long {
        val others = objet("temps_autres").optJSONObject(id) ?: return utiliseIci(id)
        return utiliseIci(id) + others.keys().asSequence().map(others::getJSONObject).filter { it.getString("jour") == jour() }.sumOf { it.getLong("ms") }
    }

    fun refusDe(id: String): Refus? {
        val c = trouver(id) ?: return null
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
        set(value) {
            prefs.edit().putStringSet("verrouillees", value).putInt("verrouillees_v", prefs.getInt("verrouillees_v", 0) + 1).putString("verrouillees_par", moi).commit()
            surChangement?.invoke()
        }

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

    // --- With the other devices of the home

    private val moi by lazy { appareil(context) }
    private fun toucher(o: JSONObject) = o.put("v", o.optInt("v") + 1).put("par", moi)
    private fun objet(key: String) = runCatching { JSONObject(prefs.getString(key, null) ?: "{}") }.getOrDefault(JSONObject())

    /** What the other devices should know. Mistakes and blocks stay here. */
    fun etat(): JSONObject {
        val all = JSONObject()
        for (i in 0 until donnees.length()) all.put(donnees.getJSONObject(i).getString("id"), JSONObject(donnees.getJSONObject(i).toString()).also { o -> LOCAUX.forEach(o::remove) })
        val temps = objet("temps_autres")
        for (id in all.keys()) {
            val day = prefs.getString("jour_$id", null) ?: continue
            temps.put(id, (temps.optJSONObject(id) ?: JSONObject()).put(moi, JSONObject().put("jour", day).put("ms", prefs.getLong("ms_$id", 0))))
        }
        temps.keys().asSequence().toList().filterNot(all::has).forEach(temps::remove)
        val state = JSONObject().put("comptes", all).put("supprimes", objet("supprimes")).put("temps", temps)
        val version = prefs.getInt("verrouillees_v", 0)
        if (version > 0 || verrouillees.isNotEmpty()) state.put("verrouillees", JSONObject().put("v", version).put("par", prefs.getString("verrouillees_par", "")).put("liste", JSONArray(verrouillees.sorted())))
        return state
    }

    /** Takes over what is newer on the other devices. With [seuls], only their accounts are left: in one write, so that a power cut never leaves the device without a password. */
    fun fusionner(autres: JSONObject, seuls: Boolean = false) {
        val before = canon(donnees)
        val all = fusion(if (seuls) JSONObject() else etat(), autres)
        val accounts = all.getJSONObject("comptes")
        val kept = (0 until donnees.length()).map { donnees.getJSONObject(it) }.filter { accounts.has(it.getString("id")) }
        val known = kept.mapTo(HashSet()) { it.getString("id") }
        val next = kept.map { old ->
            val new = JSONObject(accounts.getJSONObject(old.getString("id")).toString())
            // A new password deserves new tries.
            if (canon(new.optJSONObject("mot")) == canon(old.optJSONObject("mot"))) LOCAUX.forEach { key -> old.opt(key)?.let { new.put(key, it) } }
            new
        } + accounts.keys().asSequence().filterNot { it in known }.map { JSONObject(accounts.getJSONObject(it).toString()) }
        while (donnees.length() > 0) donnees.remove(0)
        next.forEach(donnees::put)
        val temps = all.getJSONObject("temps")
        temps.keys().forEach { temps.getJSONObject(it).remove(moi) }
        val edit = prefs.edit().apply { if (seuls) clear() }.putString("comptes", donnees.toString()).putString("supprimes", all.getJSONObject("supprimes").toString()).putString("temps_autres", temps.toString())
        all.optJSONObject("verrouillees")?.let { o ->
            val list = o.getJSONArray("liste")
            edit.putStringSet("verrouillees", (0 until list.length()).mapTo(HashSet()) { list.getString(it) }).putInt("verrouillees_v", o.optInt("v")).putString("verrouillees_par", o.optString("par"))
        }
        edit.commit()
        if (seuls) fermer() else if (session != null && trouver(session) == null) { fermer(); auVerrou?.invoke() }
        if (canon(donnees) != before) surListe?.invoke()
    }

    // --- Changes

    fun nomPris(nom: String, sauf: String? = null) = liste.any { it.id != sauf && it.nom.equals(nom.trim(), ignoreCase = true) }

    /** The first account is the administrator, and stays the only one. Null if the name cannot be used. */
    fun creer(nom: String): String? {
        val clean = nom.trim().take(NOM_MAX)
        if (clean.isEmpty() || nomPris(clean)) return null
        val id = "c" + hasard(8).joinToString("") { "%02x".format(it) }
        donnees.put(toucher(JSONObject().put("id", id).put("nom", clean).put("admin", !existent)))
        ecrire()
        return id
    }

    /** Never the administrator, without whom nobody could change anything. */
    fun supprimer(id: String): Boolean {
        val at = (0 until donnees.length()).find { donnees.getJSONObject(it).getString("id") == id && !donnees.getJSONObject(it).optBoolean("admin") } ?: return false
        donnees.remove(at)
        prefs.edit().remove("jour_$id").remove("ms_$id").remove("prolonge_$id").putString("supprimes", objet("supprimes").put(id, 1).toString()).commit()
        ecrire()
        if (session == id) fermer()
        surSuppression?.invoke(id)
        return true
    }

    /** Back to a TenzaOS without accounts. */
    fun toutSupprimer() {
        while (donnees.length() > 0) donnees.remove(0)
        prefs.edit().clear().commit()
        fermer()
        surVide?.invoke()
    }

    fun changerRegles(id: String, change: (Regles) -> Regles) {
        val o = brut(id) ?: return
        val r = change(compte(o).regles)
        o.put("regles", JSONObject().put("actif", r.actif).put("permises", JSONArray(r.permises.sorted())).put("minutes", r.minutes)
            .put("nuitDe", r.nuitDe).put("nuitA", r.nuitA).put("hdmi", r.hdmi))
        toucher(o)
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
        toucher(o.put("mot", cacher(mot)))
        debloquer(id)
        return null
    }

    /** The administrator forgets someone's password: a new one is chosen at the next login. */
    fun effacerMotDePasse(id: String) {
        val o = brut(id)?.takeIf { !it.optBoolean("admin") } ?: return
        listOf("mot", "secours").forEach(o::remove)
        toucher(o)
        debloquer(id)
    }

    /** Milliseconds before the next try. The rescue code has its own count: it still opens an account whose password is blocked. */
    fun attente(id: String, secours: Boolean = false): Long = ((brut(id)?.optLong(if (secours) "bloque_secours" else "bloque") ?: 0) - maintenant()).coerceIn(0, ATTENTE_MAX_MS)

    /** How many mistakes are left before the next block. */
    fun essais(id: String): Int = ECHECS_MAX - (brut(id)?.optInt("echecs") ?: 0) % ECHECS_MAX

    /** By the administrator, or after a right password or rescue code. */
    fun debloquer(id: String) {
        val o = brut(id) ?: return
        LOCAUX.forEach(o::remove)
        ecrire()
    }

    fun verifier(id: String, mot: String) = juger(id, "mot", mot)

    /** Capitals, dashes and spaces do not matter. */
    fun verifierSecours(id: String, code: String) = juger(id, "secours", code.uppercase(Locale.ROOT).filter { it.isLetterOrDigit() })

    private fun juger(id: String, cle: String, mot: String): Boolean {
        val o = brut(id) ?: return false
        val stored = o.optJSONObject(cle) ?: return false
        val secours = cle == "secours"
        if (attente(id, secours) > 0 || mot.isEmpty()) return false
        val good = MessageDigest.isEqual(Base64.decode(stored.getString("hash"), Base64.NO_WRAP), hacher(mot, Base64.decode(stored.getString("sel"), Base64.NO_WRAP), stored.getInt("tours")))
        if (good) {
            debloquer(id)
        } else {
            val suffix = if (secours) "_secours" else ""
            val count = o.optInt("echecs$suffix") + 1
            o.put("echecs$suffix", count)
            if (count % ECHECS_MAX == 0) o.put("bloque$suffix", maintenant() + (ATTENTE_MS shl (count / ECHECS_MAX - 1).coerceAtMost(10)).coerceAtMost(ATTENTE_MAX_MS))
            ecrire()
        }
        return good
    }

    /** Shown once: only its hash is kept, and the code before it no longer works. */
    fun nouveauSecours(id: String): String {
        val code = hasard(8).map { SIGNES[(it.toInt() and 0xFF) % SIGNES.length] }.joinToString("")
        brut(id)?.let { toucher(it.put("secours", cacher(code))) }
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
        private val LOCAUX = listOf("echecs", "bloque", "echecs_secours", "bloque_secours")
        const val NOM_MAX = 40
        const val MOT_MIN = 6
        const val MOT_MAX = 32
        const val PROLONGE_MS = 30 * 60_000L
        private const val TOURS = 12_000
        private const val ECHECS_MAX = 5
        private const val ATTENTE_MS = 5 * 60_000L
        private const val ATTENTE_MAX_MS = 120 * 60_000L
        private const val REPRISE_MS = 180_000L
        private const val BATTEMENT_MS = 30_000L
        /** Without I, O, 0 and 1, which look alike once written by hand. */
        private const val SIGNES = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    }
}
