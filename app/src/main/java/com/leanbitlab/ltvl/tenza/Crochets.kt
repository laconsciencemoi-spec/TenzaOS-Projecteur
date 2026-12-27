package com.leanbitlab.ltvl.tenza

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * The selected tile of TenzaOS: a luminous line around the picture and a bracket at each corner.
 * [room] is how far this drawable reaches past the picture, [corner] the radius of the picture.
 */
class Crochets(private val line: Int, private val bracket: Int, private val corner: Float, private val room: Float, private val density: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val rect = RectF()
    private val path = Path()

    override fun draw(canvas: Canvas) {
        val gap = 1.5f * density
        rect.set(bounds)
        rect.inset(room - gap, room - gap)
        for ((color, width) in listOf(alpha(line, 0x48) to 5f, line to 2f)) {
            paint.color = color
            paint.strokeWidth = width * density
            canvas.drawRoundRect(rect, corner + gap, corner + gap, paint)
        }
        val out = 6 * density
        rect.set(bounds)
        rect.inset(room - out, room - out)
        val r = (corner + out).coerceAtMost(minOf(rect.width(), rect.height()) / 2)
        val arm = minOf(12 * density, rect.width() / 2 - r, rect.height() / 2 - r).coerceAtLeast(0f)
        path.rewind()
        path.moveTo(rect.left, rect.top + r + arm); path.lineTo(rect.left, rect.top + r)
        path.arcTo(RectF(rect.left, rect.top, rect.left + 2 * r, rect.top + 2 * r), 180f, 90f, false)
        path.lineTo(rect.left + r + arm, rect.top)
        path.moveTo(rect.right - r - arm, rect.top); path.lineTo(rect.right - r, rect.top)
        path.arcTo(RectF(rect.right - 2 * r, rect.top, rect.right, rect.top + 2 * r), 270f, 90f, false)
        path.lineTo(rect.right, rect.top + r + arm)
        path.moveTo(rect.right, rect.bottom - r - arm); path.lineTo(rect.right, rect.bottom - r)
        path.arcTo(RectF(rect.right - 2 * r, rect.bottom - 2 * r, rect.right, rect.bottom), 0f, 90f, false)
        path.lineTo(rect.right - r - arm, rect.bottom)
        path.moveTo(rect.left + r + arm, rect.bottom); path.lineTo(rect.left + r, rect.bottom)
        path.arcTo(RectF(rect.left, rect.bottom - 2 * r, rect.left + 2 * r, rect.bottom), 90f, 90f, false)
        path.lineTo(rect.left, rect.bottom - r - arm)
        for ((color, width) in listOf(alpha(bracket, 0x50) to 6f, bracket to 2.6f)) {
            paint.color = color
            paint.strokeWidth = width * density
            canvas.drawPath(path, paint)
        }
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
