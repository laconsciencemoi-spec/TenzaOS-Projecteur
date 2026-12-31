package com.leanbitlab.ltvl.tenza

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import com.leanbitlab.ltvl.R
import java.util.Calendar
import java.util.GregorianCalendar
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** The New Year's midnight nearest to an evening of December 31, on the clock of the device. On any other day it is the last one, long gone. */
internal fun nouvelAn(now: Long): Long = GregorianCalendar().run {
    timeInMillis = now
    add(Calendar.DAY_OF_MONTH, 1)
    val an = get(Calendar.YEAR)
    clear()
    set(an, Calendar.JANUARY, 1)
    timeInMillis
}

/** The year and the month (from 0) of a moment. */
internal fun anneeMois(at: Long): Pair<Int, Int> = GregorianCalendar().run { timeInMillis = at; get(Calendar.YEAR) to get(Calendar.MONTH) }

/**
 * The last minute before [annee], then fireworks. Everything comes from the clock and nothing is kept between two
 * images: opened at the thirtieth second, it shows thirty.
 */
@SuppressLint("ViewConstructor")
class DecompteView(
    context: Context, private val a: Ambiance, val cible: Long, private val annee: Int, val essai: Boolean, private val heure: () -> Long,
) : View(context) {
    /** Called once it is over. */
    var fin: (() -> Unit)? = null
    /** Called when the number changes. 0: midnight. */
    var seconde: ((Int) -> Unit)? = null

    var nombre = -1
        private set
    private var reste = DUREE_MS
    private val debut = SystemClock.uptimeMillis()

    private val trait = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val gros = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; inter(context, 700) }
    private val petit = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; inter(context, 600) }

    private class Fusee(val depart: Long, val x: Float, val y: Float, val rayon: Float, val color: Int, val dirs: FloatArray)
    private val fusees = Random(annee).let { hasard ->
        val couleurs = intArrayOf(a.dispo, a.attention, a.actif, a.crepuscule, Color.WHITE, a.aube)
        List(((FETE_MS - ECLAT_MS) / ENTRE_MS).toInt()) { i ->
            // Left and right in turn, so that the words in the middle stay readable.
            val x = if (i % 2 == 0) 0.06f + 0.26f * hasard.nextFloat() else 0.68f + 0.26f * hasard.nextFloat()
            Fusee(i * ENTRE_MS, x, 0.14f + 0.38f * hasard.nextFloat(), 0.17f + 0.10f * hasard.nextFloat(), couleurs[i % couleurs.size],
                FloatArray(ETINCELLES * 2).also { d ->
                    for (k in 0 until ETINCELLES) {
                        val angle = 2 * PI * (k + 0.6f * hasard.nextFloat()) / ETINCELLES
                        val force = if (k % 3 == 0) 0.55f else 0.85f + 0.15f * hasard.nextFloat()
                        d[2 * k] = (cos(angle) * force).toFloat()
                        d[2 * k + 1] = (sin(angle) * force).toFloat()
                    }
                })
        }
    }
    private val lignes = FloatArray(ETINCELLES * 4)

    private val battement = object : Runnable {
        override fun run() {
            avancer()
            if (isAttachedToWindow) postDelayed(this, IMAGE_MS)
        }
    }

    init {
        isClickable = true // nothing behind can be touched
        isFocusable = false // the card behind keeps the focus for the return
        contentDescription = "$annee"
        avancer()
    }

    override fun hasOverlappingRendering() = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post(battement)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(battement)
        super.onDetachedFromWindow()
    }

    private fun avancer() {
        reste = cible - heure()
        if (reste <= -FETE_MS || reste > DUREE_MS + 2000) { // over, or the clock was set back
            fin?.also { fin = null }?.invoke()
            return
        }
        alpha = minOf((SystemClock.uptimeMillis() - debut) / 500f, (FETE_MS + reste) / 1200f).coerceIn(0f, 1f)
        val n = if (reste <= 0) 0 else ((reste + 999) / 1000).toInt().coerceAtMost(60)
        if (n != nombre) {
            nombre = n
            seconde?.invoke(n)
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(alpha(a.fond, 0xB8))
        if (reste > 0) compter(canvas) else feter(canvas, -reste)
        petit.color = a.texte2
        petit.textSize = height * 0.026f
        canvas.drawText(resources.getString(if (essai) R.string.countdown_back_test else R.string.countdown_back), width / 2f, height * 0.965f, petit)
    }

    private fun compter(canvas: Canvas) {
        val h = height.toFloat()
        val cx = width / 2f
        val cy = h * 0.53f
        val r = h * 0.31f
        val presse = nombre <= 10
        val vif = if (presse) a.attention else a.dispo
        petit.color = Color.WHITE
        petit.textSize = h * 0.066f
        canvas.drawText(resources.getString(R.string.countdown_title, annee), cx, h * 0.135f, petit)

        for (i in 1..3) { // the rings of the TenzaOS portal
            trait.color = alpha(a.actif, 80 - 18 * i)
            trait.strokeWidth = h * 0.0018f
            canvas.drawCircle(cx, cy, r + h * 0.02f * i, trait)
        }
        trait.color = alpha(Color.WHITE, 0x2E)
        trait.strokeWidth = h * 0.012f
        canvas.drawCircle(cx, cy, r, trait)
        trait.color = vif
        canvas.drawArc(cx - r, cy - r, cx + r, cy + r, -90f, 360f * (reste.toFloat() / DUREE_MS).coerceIn(0f, 1f), false, trait)

        // The last ten numbers land one after the other.
        val depuis = 1 - (reste % 1000) / 1000f
        val zoom = if (presse) 1 + 0.28f * (1 - (depuis / 0.35f).coerceAtMost(1f)).let { it * it } else 1f
        gros.color = if (presse) vif else Color.WHITE
        gros.textSize = h * 0.32f
        canvas.save()
        canvas.scale(zoom, zoom, cx, cy)
        canvas.drawText("$nombre", cx, cy + h * 0.085f, gros)
        canvas.restore()
        petit.color = a.texte2
        petit.textSize = h * 0.042f
        canvas.drawText(resources.getQuantityString(R.plurals.countdown_seconds, nombre), cx, cy + h * 0.185f, petit)
    }

    private fun feter(canvas: Canvas, t: Long) {
        val h = height.toFloat()
        val cx = width / 2f
        val cy = h * 0.53f
        // The ring of the countdown opens and leaves.
        val part = t / 1100f
        if (part < 1) {
            trait.color = alpha(a.dispo, (255 * (1 - part)).toInt())
            trait.strokeWidth = h * 0.012f * (1 + 2 * part)
            canvas.drawCircle(cx, cy, h * (0.31f + 1.1f * part), trait)
        }
        for (f in fusees) if (t - f.depart in 0 until ECLAT_MS) eclater(canvas, f, (t - f.depart) / ECLAT_MS.toFloat())

        val arrive = (t / 450f).coerceAtMost(1f)
        val zoom = 1 + 0.5f * (1 - arrive) * (1 - arrive)
        canvas.save()
        canvas.scale(zoom, zoom, cx, cy)
        gros.color = Color.WHITE
        gros.textSize = h * 0.30f
        canvas.drawText("$annee", cx, h * 0.56f, gros)
        petit.color = a.dispo
        petit.textSize = h * 0.092f
        canvas.drawText(resources.getString(R.string.countdown_happy), cx, h * 0.71f, petit)
        canvas.restore()
    }

    /** One burst, at [u] from 0 to 1: sparks that slow down, fall a little and go out. */
    private fun eclater(canvas: Canvas, f: Fusee, u: Float) {
        val h = height.toFloat()
        fun loin(at: Float) = f.rayon * h * (1 - (1 - at) * (1 - at) * (1 - at))
        val queue = (u - 0.07f).coerceAtLeast(0f)
        val r0 = loin(queue)
        val r1 = loin(u)
        val x = f.x * width
        val y0 = f.y * h + h * 0.09f * queue * queue
        val y1 = f.y * h + h * 0.09f * u * u
        for (k in 0 until ETINCELLES) {
            val dx = f.dirs[2 * k]
            val dy = f.dirs[2 * k + 1]
            lignes[4 * k] = x + dx * r0
            lignes[4 * k + 1] = y0 + dy * r0
            lignes[4 * k + 2] = x + dx * r1
            lignes[4 * k + 3] = y1 + dy * r1
        }
        val shown = 1 - u * u
        trait.color = alpha(f.color, (70 * shown).toInt())
        trait.strokeWidth = h * 0.013f
        canvas.drawLines(lignes, trait)
        trait.color = alpha(f.color, (255 * shown).toInt())
        trait.strokeWidth = h * 0.0045f
        canvas.drawLines(lignes, trait)
    }

    companion object {
        const val DUREE_MS = 60_000L
        /** How long the fireworks last. */
        const val FETE_MS = 20_000L
        /** 30 images a second: a projector with a weak chip has the whole screen to draw. */
        private const val IMAGE_MS = 33L
        private const val ENTRE_MS = 550L
        private const val ECLAT_MS = 1900L
        private const val ETINCELLES = 42
    }
}
