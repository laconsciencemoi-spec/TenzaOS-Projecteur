package com.leanbitlab.ltvl.tenza

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.leanbitlab.ltvl.R

/** "Who is it?": the accounts and their passwords. Also asks for a parent's password, and makes accounts and passwords for the Atelier. */
class SeuilActivity : PageActivity() {
    private val comptes get() = app.comptes
    private lateinit var colonne: LinearLayout
    private val mode by lazy { intent.getStringExtra(MODE) ?: QUI }
    /** What Back does on this page; null on the first one. */
    private var precedent: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        colonne = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(48), dp(28), dp(48), dp(28)) }
        setContentView(ScrollView(this).apply {
            background = fond()
            isFillViewport = true
            addView(colonne, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL))
        })
        val id = intent.getStringExtra(COMPTE)
        when (mode) {
            DEMANDE -> demande()
            NOUVEAU -> nouveau()
            MOT -> if (comptes.trouver(id) != null) nouveauMot(id!!) { fini() } else finish()
            MAISON -> maison()
            REJOINDRE -> rejoindre()
            SECOURS -> if (comptes.trouver(id) != null) secours(id!!) { fini() } else finish()
            else -> if (comptes.verrouille) qui() else finish()
        }
    }

    /** A first account given up before its password: anybody could take it and be the administrator. */
    override fun onDestroy() {
        if (comptes.surListe === relire) comptes.surListe = null
        if (isFinishing && mode == NOUVEAU && comptes.admin?.protege == false) comptes.toutSupprimer()
        super.onDestroy()
    }

    private fun fini() { setResult(RESULT_OK); finish() }

    override fun retour() {
        val back = precedent
        if (back != null) back() else if (mode != QUI) finish() // nobody passes the login with Back
    }

    private fun page(title: CharSequence, text: CharSequence?, back: (() -> Unit)?) {
        precedent = back
        surListe = false
        colonne.removeAllViews()
        colonne.ajouter(texte(title, 30f, weight = 700).apply { gravity = Gravity.CENTER })
        if (text != null) colonne.ajouter(texte(text, 17f, a.texte2).apply { gravity = Gravity.CENTER }, dp(620), top = 8)
    }

    private fun erreur() = colonne.ajouter(texte("", 16f, a.attention, 600).apply { gravity = Gravity.CENTER; visibility = View.GONE }, dp(620), top = 8) as TextView
    private fun TextView.dire(message: CharSequence) { text = message; visibility = View.VISIBLE; app.sons.jouer(Son.ERREUR) }

    private fun rangee(vararg buttons: Pair<Int, () -> Unit>) {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER }
        buttons.forEach { (label, action) -> row.ajouter(bouton(getString(label), action), top = 0, end = if (label == buttons.last().first) 0 else 14) }
        colonne.ajouter(row, top = 16)
    }

    private fun raison(why: Refus) = getString(if (why == Refus.NUIT) R.string.time_night else R.string.time_over)

    // --- Login

    /** The list of accounts is on the screen: it follows the other devices. */
    private var surListe = false
    private val relire: () -> Unit = { if (surListe && !isFinishing) qui() }

    private fun qui() {
        page(getString(R.string.who_is_it), comptes.raison?.let(::raison) ?: getString(R.string.who_text), null)
        surListe = true
        comptes.surListe = relire
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(dp(8), dp(8), dp(8), dp(8)) }
        val cards = comptes.liste.mapIndexed { i, c -> carte(c, i).also { row.ajouter(it, dp(148), top = 0, end = 16) } }
        colonne.ajouter(HorizontalScrollView(this).apply { addView(row); isHorizontalScrollBarEnabled = false; isFocusable = false }, top = 24)
        cards.firstOrNull()?.let(::viser)
    }

    private fun carte(c: Compte, i: Int): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        isFocusable = true
        isClickable = true
        background = fondBouton()
        setPadding(dp(10), dp(18), dp(10), dp(16))
        ajouter(texte(c.nom.take(1).uppercase(), 34f, weight = 700).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            height = dp(76)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(COULEURS[i % COULEURS.size]) }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, dp(76), top = 0)
        ajouter(texte(c.nom, 18f, weight = 600, lines = 1), top = 12)
        ajouter(texte(getString(when { comptes.attente(c.id) > 0 -> R.string.role_blocked; !c.protege -> R.string.password_to_make; c.admin -> R.string.role_admin; c.regles.actif -> R.string.role_child; else -> R.string.role_player }), 13f, a.texte2, lines = 1), top = 2)
        contentDescription = c.nom
        setOnClickListener { choisir(c) }
    }

    private fun choisir(c: Compte) {
        if (!c.protege) nouveauMot(c.id, ::qui) { entrer(c.id) } else motDePasse(c, getString(R.string.hello, c.nom), null, ::qui) { entrer(c.id) }
    }

    private fun entrer(id: String) {
        val why = comptes.refusDe(id)
        if (why != null) return tropTard(id, why)
        comptes.ouvrir(id)
        app.sons.jouer(Son.VALIDATION)
        fini()
    }

    /** Time is up or it is night: only a parent can open it, for half an hour. */
    private fun tropTard(id: String, why: Refus) {
        page(raison(why), getString(if (comptes.trouver(id)?.admin == true) R.string.time_ask_self else R.string.time_ask), ::qui)
        rangee(R.string.time_more to { comptes.admin?.let { boss -> motDePasse(boss, getString(R.string.parent_password, boss.nom), null, ::qui) { comptes.prolonger(id); entrer(id) } } }, R.string.account_back to ::qui)
        focusBouton()
    }

    private fun focusBouton() = viser((colonne.getChildAt(colonne.childCount - 1) as? ViewGroup)?.getChildAt(0) ?: colonne)

    private fun motDePasse(c: Compte, title: String, text: String?, back: (() -> Unit)?, suite: () -> Unit) {
        page(title, text ?: getString(R.string.password_type), back)
        lateinit var field: EditText
        lateinit var error: TextView
        fun essayer() {
            val typed = field.text.toString()
            if (typed.isEmpty()) return
            if (comptes.verifier(c.id, typed)) return suite()
            field.text.clear()
            error.dire(if (comptes.attente(c.id) > 0) bloque(c.id) else getString(R.string.password_wrong) + " " + resources.getQuantityString(R.plurals.password_left, comptes.essais(c.id), comptes.essais(c.id)))
            field.requestFocus()
        }
        field = champ(getString(R.string.password), true, ::essayer)
        colonne.ajouter(field, dp(420), top = 22)
        error = erreur()
        if (comptes.attente(c.id) > 0) error.dire(bloque(c.id))
        rangee(R.string.account_enter to ::essayer, R.string.password_forgotten to { oublie(c, back, title, text, suite) }, R.string.account_back to ::retour)
        field.requestFocus()
    }

    private fun bloque(id: String, secours: Boolean = false) = getString(R.string.password_blocked, (comptes.attente(id, secours) + 59_999) / 60_000)

    private fun oublie(c: Compte, back: (() -> Unit)?, title: String, text: String?, suite: () -> Unit) {
        val again = { motDePasse(c, title, text, back, suite) }
        if (!c.secours) {
            page(getString(R.string.password_forgotten), getString(R.string.rescue_none, comptes.admin?.nom.orEmpty()), again)
            rangee(R.string.account_back to again)
            return focusBouton()
        }
        page(getString(R.string.password_forgotten), getString(R.string.rescue_type), again)
        lateinit var field: EditText
        lateinit var error: TextView
        fun essayer() {
            // The code worked once: another one is given with the new password.
            if (comptes.verifierSecours(c.id, field.text.toString())) return nouveauMot(c.id, again, true, suite)
            error.dire(if (comptes.attente(c.id, true) > 0) bloque(c.id, true) else getString(R.string.rescue_wrong))
        }
        field = champ(getString(R.string.rescue_code), false, ::essayer)
        colonne.ajouter(field, dp(420), top = 22)
        error = erreur()
        rangee(android.R.string.ok to ::essayer, R.string.account_back to again)
        field.requestFocus()
    }

    // --- New password, rescue code, new account

    private fun nouveauMot(id: String, back: (() -> Unit)? = null, code: Boolean = false, suite: () -> Unit) {
        page(getString(R.string.password_new), getString(R.string.password_rules), back)
        lateinit var first: EditText
        lateinit var second: EditText
        lateinit var error: TextView
        fun garder() {
            val word = first.text.toString()
            if (word != second.text.toString()) { second.text.clear(); return error.dire(getString(R.string.password_differ)) }
            comptes.definirMotDePasse(id, word)?.let { return error.dire(getString(it, Comptes.MOT_MIN, Comptes.MOT_MAX)) }
            if (code || comptes.trouver(id)?.secours != true) secours(id, suite) else suite()
        }
        first = champ(getString(R.string.password), true) { second.requestFocus() }
        colonne.ajouter(first, dp(420), top = 20)
        second = champ(getString(R.string.password_again), true, ::garder)
        colonne.ajouter(second, dp(420))
        error = erreur()
        rangee(android.R.string.ok to ::garder)
        first.requestFocus()
    }

    private fun secours(id: String, suite: () -> Unit) {
        page(getString(R.string.rescue_code), getString(R.string.rescue_text), suite)
        colonne.ajouter(texte(comptes.nouveauSecours(id), 44f, a.actif, 700), top = 18)
        rangee(R.string.rescue_written to suite)
        focusBouton()
    }

    private fun nouveau() {
        val premier = !comptes.existent
        page(getString(R.string.account_new), getString(if (premier) R.string.account_first_text else R.string.account_new_text), null)
        lateinit var field: EditText
        lateinit var error: TextView
        fun creer() {
            val nom = field.text.toString()
            if (nom.isBlank()) return
            if (comptes.nomPris(nom)) return error.dire(getString(R.string.account_name_taken))
            val id = comptes.creer(nom) ?: return
            // Until it has a password the first account must not lock anybody out: it is the one in use.
            if (premier) comptes.ouvrir(id)
            nouveauMot(id, null) { fini() }
        }
        field = champ(getString(R.string.account_name), false, ::creer)
        field.filters = arrayOf(android.text.InputFilter.LengthFilter(Comptes.NOM_MAX))
        colonne.ajouter(field, dp(420), top = 22)
        error = erreur()
        rangee(android.R.string.ok to ::creer, android.R.string.cancel to ::finish)
        field.requestFocus()
    }

    // --- The same accounts on other devices

    private fun maison() {
        if (app.nuage.actif) return codeMaison()
        page(getString(R.string.cloud), getString(R.string.cloud_making), null)
        app.nuage.faire({ creer() }) { fin -> if (!isDestroyed) if (fin == Nuage.Fin.FAIT) codeMaison() else echec(fin) }
    }

    private fun codeMaison() {
        page(getString(R.string.cloud_code), getString(R.string.cloud_code_text), ::fini)
        colonne.ajouter(texte(app.nuage.code.orEmpty(), 44f, a.actif, 700), top = 18)
        rangee(R.string.rescue_written to ::fini)
        focusBouton()
    }

    private fun echec(fin: Nuage.Fin) {
        page(getString(R.string.cloud), getString(when (fin) { Nuage.Fin.TROP_RECENT -> R.string.cloud_newer; else -> R.string.cloud_offline }), null)
        rangee(R.string.account_back to ::finish)
        focusBouton()
    }

    private fun rejoindre() {
        page(getString(R.string.cloud_join), getString(if (comptes.existent) R.string.cloud_join_replace else R.string.cloud_join_text), null)
        lateinit var field: EditText
        lateinit var error: TextView
        var busy = false
        fun essayer() {
            val code = field.text.toString()
            if (busy || code.isBlank()) return
            if (Coffre.lu(code) == null) return error.dire(getString(R.string.cloud_wrong))
            busy = true
            error.text = getString(R.string.cloud_searching)
            error.visibility = View.VISIBLE
            app.nuage.faire({ rejoindre(code) }) { fin ->
                busy = false
                if (isDestroyed) return@faire
                when (fin) {
                    Nuage.Fin.FAIT -> { app.sons.jouer(Son.VALIDATION); fini() }
                    Nuage.Fin.ABSENT -> error.dire(getString(R.string.cloud_wrong))
                    Nuage.Fin.TROP_RECENT -> error.dire(getString(R.string.cloud_newer))
                    Nuage.Fin.HORS_LIGNE -> error.dire(getString(R.string.cloud_offline))
                }
            }
        }
        field = champ(getString(R.string.cloud_code), false, ::essayer)
        colonne.ajouter(field, dp(420), top = 22)
        error = erreur()
        rangee(android.R.string.ok to ::essayer, android.R.string.cancel to ::finish)
        field.requestFocus()
    }

    // --- A parent allows one thing

    private fun demande() {
        val boss = comptes.admin ?: return finish()
        motDePasse(boss, getString(R.string.parent_needed), getString(R.string.parent_text, boss.nom), null) { fini() }
        colonne.ajouter(bouton(getString(R.string.account_leave)) { comptes.fermer(); finish() }) // a child may always give way to someone else
    }

    companion object {
        private const val MODE = "mode"
        private const val COMPTE = "compte"
        private const val QUI = "qui"
        const val DEMANDE = "demande"
        const val NOUVEAU = "nouveau"
        const val MOT = "mot"
        const val SECOURS = "secours"
        const val MAISON = "maison"
        const val REJOINDRE = "rejoindre"
        private val COULEURS = listOf(0xFF1E88E5, 0xFFD81B60, 0xFF00897B, 0xFF8E24AA, 0xFFFB8C00, 0xFF3949AB).map { it.toInt() }
        fun intention(context: Context, mode: String = QUI, compte: String? = null): Intent = Intent(context, SeuilActivity::class.java).putExtra(MODE, mode).putExtra(COMPTE, compte)
    }
}
