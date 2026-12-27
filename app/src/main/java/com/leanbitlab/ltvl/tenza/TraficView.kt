package com.leanbitlab.ltvl.tenza

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.os.SystemClock
import android.view.View
import androidx.core.graphics.ColorUtils
import kotlin.random.Random

/**
 * Lights that travel on the roads of [Decor]. Only as high as the roads and 20 times a second, so that a
 * projector with a weak chip stays quick. It rests after [REPOS_MS] without a key press.
 */
class TraficView(context: Context) : View(context) {
    private class Voiture(val route: Int, val depart: Float, val vitesse: Float, val longueur: Float, val dy: Float, val color: Int)

    private val routes = listOf(Decor.route(), Decor.routeHaute()).map { PathMeasure(it, false) }
    private var voitures = emptyList<Voiture>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val trace = Path()
    private var reveil = SystemClock.uptimeMillis()

    var ambiance: Ambiance? = null
        set(value) {
            if (field === value || value == null) return
            field = value
            val hasard = Random(9)
            voitures = List(18) {
                val haute = it % 3 == 0
                val way = if (it % 2 == 0) 1f else -1f
                val speed = (0.030f + 0.035f * hasard.nextFloat()) * way * (if (haute) 0.7f else 1f)
                val color = ColorUtils.blendARGB(if (way > 0) value.dispo else value.actif, Color.WHITE, 0.35f)
                Voiture(if (haute) 1 else 0, hasard.nextFloat(), speed, 0.012f + 0.022f * hasard.nextFloat(), way * (if (haute) 3f else 6f), color)
            }
            invalidate()
        }

    /** A key was pressed: move for a while. */
    fun reveiller() {
        val resting = SystemClock.uptimeMillis() - reveil > REPOS_MS
        reveil = SystemClock.uptimeMillis()
        if (resting) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val screen = resources.displayMetrics
        canvas.translate(0f, -top.toFloat())
        canvas.scale(screen.widthPixels / Decor.L, screen.heightPixels / Decor.H)
        val now = SystemClock.uptimeMillis()
        val t = now / 1000f % 100_000
        for (v in voitures) {
            val route = routes[v.route]
            val at = ((v.depart + t * v.vitesse) % 1f + 1f) % 1f
            val from = route.length * (at - v.longueur)
            trace.rewind()
            if (!route.getSegment(from.coerceAtLeast(0f), route.length * at, trace, true)) continue
            trace.offset(0f, v.dy)
            paint.color = alpha(v.color, 0x40)
            paint.strokeWidth = 8f
            canvas.drawPath(trace, paint)
            paint.color = alpha(v.color, 0xE0)
            paint.strokeWidth = 2.6f
            canvas.drawPath(trace, paint)
        }
        if (isShown && now - reveil < REPOS_MS) postInvalidateDelayed(50)
    }

    companion object {
        const val REPOS_MS = 120_000L
        /** The part of the screen that the roads cross, from the top. */
        const val HAUT = 0.52f
        const val PART = 0.22f
    }
}
