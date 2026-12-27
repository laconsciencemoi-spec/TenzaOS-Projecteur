package com.leanbitlab.ltvl.tenza

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.leanbitlab.ltvl.R
import com.leanbitlab.ltvl.system.launchIntent
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** The luminous ring of the Conscience speaker. It breathes while she thinks. */
@SuppressLint("ViewConstructor")
class Halo(context: Context, private val a: Ambiance) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var souffle = 0f
    private var animator: ValueAnimator? = null

    var pense = false
        set(value) {
            if (field == value) return
            field = value
            animator?.cancel()
            animator = null
            souffle = 0f
            if (value) animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 700
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                addUpdateListener { souffle = it.animatedValue as Float; invalidate() }
                start()
            }
            invalidate()
        }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDetachedFromWindow() { pense = false; super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        val r = minOf(width, height) * (0.32f + 0.04f * souffle)
        for (i in 5 downTo 0) {
            paint.color = alpha(if (i % 2 == 0) a.dispo else a.actif, if (i == 0) 255 else 60 - 9 * i)
            paint.strokeWidth = r * (0.09f + 0.10f * i)
            canvas.drawCircle(width / 2f, height / 2f, r, paint)
        }
    }
}

/** A talk with Conscience, by keyboard, or by voice if the projector can listen. */
class ConscienceActivity : PageActivity() {
    private val scope = MainScope()
    private val conscience get() = app.conscience
    private val musique by lazy { Musique(this) {} }
    private lateinit var halo: Halo
    private lateinit var question: TextView
    private lateinit var reponse: TextView
    private lateinit var source: TextView
    private lateinit var saisie: EditText
    private var parole: TextToSpeech? = null
    private var pret = false
    private var job: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = fond(); setPadding(dp(56), dp(24), dp(56), dp(28)) }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        halo = Halo(this, a)
        top.addView(halo, LinearLayout.LayoutParams(dp(180), dp(180)))
        val said = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        question = said.ajouter(texte("", 16f, a.dispo, 600, 2), ViewGroup.LayoutParams.MATCH_PARENT, top = 0) as TextView
        reponse = said.ajouter(texte(getString(R.string.conscience_hello), 23f, lines = 9), ViewGroup.LayoutParams.MATCH_PARENT, top = 8) as TextView
        source = said.ajouter(texte("", 13f, a.texte2, lines = 1), ViewGroup.LayoutParams.MATCH_PARENT, top = 8) as TextView
        reponse.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        top.addView(said, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(28) })
        root.addView(top, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val ideas = LinearLayout(this)
        for (idea in listOf(R.string.conscience_idea_joke, R.string.conscience_idea_riddle, R.string.conscience_idea_fact, R.string.conscience_idea_time)) {
            ideas.ajouter(bouton(getString(idea)) { demander(getString(idea)) }.apply { textSize = 14f }, top = 0, end = 10)
        }
        root.ajouter(ideas, ViewGroup.LayoutParams.MATCH_PARENT)
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        saisie = champ(getString(R.string.conscience_ask), false, ::envoyer)
        row.addView(saisie, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10) })
        row.ajouter(bouton(getString(R.string.conscience_send), ::envoyer), top = 0, end = 10)
        // Only if something on the projector can listen, and the account may open it.
        val listen = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        if (packageManager.resolveActivity(listen, 0)?.activityInfo?.packageName?.let(app.comptes::permis) == true) row.ajouter(bouton(getString(R.string.conscience_talk), ::ecouter), top = 0, end = 10)
        lateinit var voice: Button
        voice = bouton(voix()) { conscience.voix = !conscience.voix; voice.text = voix(); if (!conscience.voix) parole?.stop() }
        row.ajouter(voice, top = 0)
        root.ajouter(row, ViewGroup.LayoutParams.MATCH_PARENT, top = 14)
        setContentView(root)
        viser(ideas.getChildAt(0)) // not the field: the keyboard would cover the screen at once
        parole = runCatching { TextToSpeech(this) { status -> pret = status == TextToSpeech.SUCCESS && (parole?.setLanguage(Locale.FRENCH) ?: -2) >= 0 } }.getOrNull()
    }

    private fun voix() = getString(if (conscience.voix) R.string.conscience_voice_on else R.string.conscience_voice_off)

    private fun envoyer() {
        val text = saisie.text.toString().trim()
        if (text.isEmpty()) return
        saisie.text.clear()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(saisie.windowToken, 0)
        demander(text)
    }

    private fun ecouter() {
        parole?.stop()
        val listen = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR").putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.conscience_ask))
        @Suppress("DEPRECATION")
        if (runCatching { startActivityForResult(listen, 1) }.isFailure) reponse.setText(R.string.cannot_open)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode == Activity.RESULT_OK) data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(::demander)
    }

    fun demander(text: String) {
        job?.cancel()
        question.text = getString(R.string.conscience_you, text)
        reponse.setText(R.string.conscience_thinking)
        source.text = ""
        halo.pense = true
        val song = musique.morceau()?.ligne
        val degrees = app.prefs.weatherCache?.first?.let { if (app.prefs.fahrenheit) "${Math.round(it * 9 / 5 + 32)} °F" else "${Math.round(it)} °C" }
        job = scope.launch {
            val answer = withContext(app.netDispatcher) {
                val apps = app.db.apps().map { it.displayName to it.packageName }.filter { app.packageManager.getLaunchIntentForPackage(it.second) != null || app.packageManager.getLeanbackLaunchIntentForPackage(it.second) != null }
                conscience.repondre(text, Alentour(apps, degrees, song))
            }
            halo.pense = false
            montrer(answer)
        }
    }

    private fun montrer(answer: Reponse) {
        var text = answer.texte
        when (answer.ordre) {
            Ordre.PAUSE -> musique.lecteur()?.transportControls?.pause()
            Ordre.LIRE -> musique.lecteur()?.transportControls?.play()
            Ordre.SUIVANT -> musique.suivant()
            Ordre.PRECEDENT -> musique.precedent()
            null -> Unit
        }
        if (answer.ordre != null && musique.lecteur() == null) text = getString(R.string.music_none)
        var open: Intent? = null
        answer.appli?.let { name -> if (app.comptes.permis(name)) open = launchIntent(packageManager, name) else text = getString(R.string.app_blocked) }
        reponse.text = text
        source.text = answer.source?.let { getString(R.string.conscience_source, it) }.orEmpty()
        if (open != null) {
            app.sons.jouer(Son.LANCEMENT)
            if (runCatching { startActivity(open) }.isSuccess) finish() else reponse.setText(R.string.cannot_open)
        } else if (conscience.voix && pret) {
            parole?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "conscience")
        }
    }

    override fun onStart() { super.onStart(); musique.demarrer() }
    override fun onStop() { parole?.stop(); musique.arreter(); super.onStop() }
    override fun onDestroy() { scope.cancel(); parole?.shutdown(); super.onDestroy() }
}
