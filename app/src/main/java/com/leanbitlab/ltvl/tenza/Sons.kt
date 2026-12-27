package com.leanbitlab.ltvl.tenza

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import com.leanbitlab.ltvl.R
import com.leanbitlab.ltvl.data.PrefsStore

enum class Son(val res: Int) {
    DEMARRAGE(R.raw.son_demarrage),
    SURVOL(R.raw.son_survol),
    BUTEE(R.raw.son_butee),
    VALIDATION(R.raw.son_validation),
    RETOUR(R.raw.son_retour),
    OUVERTURE(R.raw.son_ouverture),
    FERMETURE(R.raw.son_fermeture),
    LANCEMENT(R.raw.son_lancement),
    ERREUR(R.raw.son_erreur),
}

/** Loudness of the interface, by its stored name. */
val VOLUMES = mapOf("off" to 0f, "doux" to 0.3f, "normal" to 0.6f, "fort" to 1f)

/** The TenzaOS interface sounds. Main thread only. A box without sound stays silent, it never stops the launcher. */
class Sons(private val context: Context, private val prefs: PrefsStore) {
    private val ids = HashMap<Son, Int>()
    private val prets = HashSet<Int>()
    private var dernierSurvol = 0L
    private var demarrageDemande = 0L

    /** How many sounds were asked for: tells whether a key already made its own sound. */
    var demandes = 0
        private set

    internal val pool: SoundPool? = runCatching {
        SoundPool.Builder().setMaxStreams(3).setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        ).build().also { pool ->
            pool.setOnLoadCompleteListener { _, id, status ->
                if (status != 0) return@setOnLoadCompleteListener
                prets += id
                // The logo appears before its sound is decoded. Too late, it would play over the home screen.
                if (id == ids[Son.DEMARRAGE] && demarrageDemande != 0L && SystemClock.uptimeMillis() - demarrageDemande < 1500) emettre(Son.DEMARRAGE)
            }
            for (son in Son.entries) ids[son] = pool.load(context, son.res, 1)
        }
    }.getOrNull()

    fun jouer(son: Son) {
        demandes++
        if (son == Son.SURVOL || son == Son.BUTEE) {
            if (!prefs.keyClick) return
            // A held arrow repeats faster than the ear can follow.
            val now = SystemClock.uptimeMillis()
            if (now - dernierSurvol < 60) return
            dernierSurvol = now
        }
        if (son == Son.DEMARRAGE) {
            if (!prefs.sonDemarrage) return
            demarrageDemande = SystemClock.uptimeMillis()
        }
        emettre(son)
    }

    /** The end of a row: heard once, not at every repeat of a held arrow. */
    fun butee(repeat: Int) = if (repeat == 0) jouer(Son.BUTEE) else demandes++.let { }

    private fun emettre(son: Son) {
        val volume = VOLUMES[prefs.sons] ?: 0f
        val id = ids[son] ?: return
        if (volume > 0f && id in prets) runCatching { pool?.play(id, volume, volume, 1, 0, 1f) }
    }
}
