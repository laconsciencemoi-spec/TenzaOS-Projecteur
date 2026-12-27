package com.leanbitlab.ltvl.tenza

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import com.leanbitlab.ltvl.R

/** The Tenza logo in the rings of the TenzaOS portal, once when the launcher starts. It lets every key through. */
@SuppressLint("ViewConstructor")
class IntroView(context: Context, private val a: Ambiance) : View(context) {
    private val logo = BitmapFactory.decodeResource(resources, R.drawable.embleme_tenza, BitmapFactory.Options().apply { inScaled = false })
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; inter(context, 600) }
    private val slow = DecelerateInterpolator(2f)
    private var animator: ValueAnimator? = null

    /** Called once it has left. */
    var fin: (() -> Unit)? = null

    /** 0 to 1 over the whole intro. */
    var temps = 0f
        set(value) { field = value; invalidate() }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun jouer() {
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = DUREE_MS
            interpolator = LinearInterpolator()
            addUpdateListener { temps = it.animatedValue as Float }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) { Handler(Looper.getMainLooper()).post { (parent as? ViewGroup)?.removeView(this@IntroView); fin?.invoke(); fin = null } }
            })
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    private fun part(from: Float, to: Float) = slow.getInterpolation(((temps - from) / (to - from)).coerceIn(0f, 1f))

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val leave = ((temps - 0.82f) / 0.18f).coerceIn(0f, 1f)
        val shown = 1 - leave
        paint.shader = LinearGradient(0f, 0f, 0f, h, a.zenith, a.horizon, Shader.TileMode.CLAMP)
        paint.alpha = (255 * shown).toInt()
        paint.style = Paint.Style.FILL
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null

        val cx = w / 2
        val cy = h * 0.46f
        val open = part(0f, 0.45f)
        paint.style = Paint.Style.STROKE
        for (i in 0..5) {
            val r = h * (0.40f - 0.022f * i) * (0.55f + 0.45f * open) * (1 + leave * 0.6f)
            paint.color = alpha(if (i == 0) a.dispo else a.actif, ((if (i == 0) 255 else 70 - 9 * i) * open * shown).toInt())
            paint.strokeWidth = h * (if (i == 0) 0.005f else 0.0016f)
            canvas.drawCircle(cx, cy, r, paint)
        }
        val seen = part(0.12f, 0.5f)
        logo?.let {
            val lw = h * 0.62f * (0.9f + 0.1f * seen)
            val lh = lw * it.height / it.width
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            paint.alpha = (255 * seen * shown).toInt()
            canvas.drawBitmap(it, null, RectF(cx - lw / 2, cy - lh / 2, cx + lw / 2, cy + lh / 2), paint)
        }
        val said = part(0.3f, 0.65f)
        text.color = Color.WHITE
        text.alpha = (255 * said * shown).toInt()
        text.textSize = h * 0.058f
        canvas.drawText("TenzaOS", cx, h * 0.935f, text)
    }

    companion object { const val DUREE_MS = 2200L }
}
