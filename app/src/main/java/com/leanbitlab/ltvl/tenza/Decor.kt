package com.leanbitlab.ltvl.tenza

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.ColorUtils.blendARGB
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.random.Random

/**
 * The world of TenzaOS, drawn once per theme: starry sky, neon city, luminous roads and floating platforms.
 * Everything is in coordinates of a 1920 x 1080 screen.
 */
object Decor {
    const val L = 1920f
    const val H = 1080f
    private const val SOL = 770f

    /** The curved roads, in front of the city. The traffic follows them too. */
    fun route() = Path().apply { moveTo(-40f, 742f); cubicTo(480f, 640f, 860f, 800f, 1280f, 742f); cubicTo(1560f, 704f, 1760f, 730f, 1960f, 690f) }
    fun routeHaute() = Path().apply { moveTo(-40f, 600f); cubicTo(420f, 690f, 900f, 610f, 1260f, 652f); cubicTo(1560f, 690f, 1760f, 600f, 1960f, 618f) }

    fun dessiner(a: Ambiance, width: Int, height: Int): Bitmap {
        val image = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        image.setHasAlpha(false)
        val canvas = Canvas(image)
        canvas.scale(width / L, height / H)
        val hasard = Random(27)
        ciel(canvas, a)
        etoiles(canvas, a, hasard)
        villeLointaine(canvas, a, hasard)
        ruban(canvas, a, routeHaute(), a.actif, 9f)
        ville(canvas, a, hasard)
        abime(canvas, a)
        piliers(canvas, a)
        plateforme(canvas, a, 215f, 905f, 330f)
        plateforme(canvas, a, 1730f, 880f, 300f)
        ruban(canvas, a, route(), a.dispo, 17f)
        return image
    }

    private fun p(color: Int = Color.WHITE) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply { this.color = color }

    private fun trait(color: Int, width: Float) = p(color).apply { style = Paint.Style.STROKE; strokeWidth = width; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

    private fun ciel(canvas: Canvas, a: Ambiance) {
        canvas.drawRect(0f, 0f, L, H, p().apply {
            shader = LinearGradient(0f, 0f, 0f, SOL, intArrayOf(a.zenith, blendARGB(a.zenith, a.horizon, 0.45f), a.horizon), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        })
        nebuleuse(canvas, a)
        // The glow of the city on the horizon.
        for ((x, r, color) in listOf(Triple(960f, 1050f, blendARGB(a.horizon, a.dispo, 0.35f)), Triple(1560f, 620f, blendARGB(a.horizon, a.crepuscule, 0.35f)))) {
            val glow = RadialGradient(0f, 0f, r, alpha(color, 0x78), alpha(color, 0), Shader.TileMode.CLAMP)
            glow.setLocalMatrix(Matrix().apply { setScale(1f, 0.34f); postTranslate(x, SOL) })
            canvas.drawRect(0f, 0f, L, H, p().apply { shader = glow })
        }
    }

    private fun hachage(x: Int, y: Int): Float {
        var n = x * 374761393 + y * 668265263
        n = (n xor (n ushr 13)) * 1274126177
        return ((n xor (n ushr 16)) and 0xFFFF) / 65535f
    }

    private fun bruit(x: Float, y: Float): Float {
        val ix = floor(x).toInt()
        val iy = floor(y).toInt()
        val fx = (x - ix).let { it * it * (3 - 2 * it) }
        val fy = (y - iy).let { it * it * (3 - 2 * it) }
        val top = hachage(ix, iy) * (1 - fx) + hachage(ix + 1, iy) * fx
        val low = hachage(ix, iy + 1) * (1 - fx) + hachage(ix + 1, iy + 1) * fx
        return top * (1 - fy) + low * fy
    }

    /** A slanted band of soft clouds, as in the sky of the game. Small and stretched: it has no fine detail. */
    private fun nebuleuse(canvas: Canvas, a: Ambiance) {
        val w = 192
        val h = 80
        val pixels = IntArray(w * h) { i ->
            val x = (i % w) / w.toFloat()
            val y = (i / w) / h.toFloat()
            val band = exp(-((y - 0.62f + 0.5f * x) * 3.1f).pow(2))
            val n = bruit(x * 7, y * 4) * 0.55f + bruit(x * 16 + 7, y * 9 + 7) * 0.3f + bruit(x * 35 + 3, y * 20 + 3) * 0.15f
            val veil = ((n - 0.36f) / 0.44f).coerceIn(0f, 1f) * band * (1 - y)
            alpha(blendARGB(a.nebuleuse, a.crepuscule, (n * 0.5f).coerceIn(0f, 1f)), (veil * 200).toInt().coerceIn(0, 255))
        }
        val cloud = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        canvas.drawBitmap(cloud, null, RectF(0f, 0f, L, SOL), p().apply { isFilterBitmap = true })
        cloud.recycle()
    }

    private fun etoiles(canvas: Canvas, a: Ambiance, hasard: Random) {
        val star = p()
        repeat(520) {
            val x = hasard.nextFloat() * L
            val y = hasard.nextFloat().pow(1.25f) * (SOL - 90)
            val size = hasard.nextFloat().pow(4)
            val bright = (1 - y / SOL).pow(0.4f)
            star.color = alpha(blendARGB(Color.WHITE, a.dispo, hasard.nextFloat() * 0.5f), ((70 + 185 * size) * bright).toInt())
            canvas.drawCircle(x, y, 0.8f + 1.5f * size, star)
            if (size > 0.8f) {
                star.color = alpha(a.dispo, (46 * bright).toInt())
                canvas.drawCircle(x, y, 6.5f, star)
            }
        }
    }

    private fun villeLointaine(canvas: Canvas, a: Ambiance, hasard: Random) {
        val body = p(blendARGB(blendARGB(a.zenith, a.horizon, 0.6f), a.royal, 0.12f))
        val lamp = p()
        var x = -20f
        while (x < L) {
            val w = 16f + hasard.nextFloat() * 34
            // Lower in the middle, where the sky opens.
            val open = 1 - 0.55f * exp(-((x - 980) / 420).pow(2))
            val top = SOL - (50 + hasard.nextFloat() * 170) * open
            canvas.drawRect(x, top, x + w, SOL, body)
            repeat(5) {
                lamp.color = alpha(if (hasard.nextFloat() < 0.8f) a.dispo else a.attention, 60 + hasard.nextInt(70))
                val ly = top + 6 + hasard.nextFloat() * (SOL - top - 12)
                val lx = x + 3 + hasard.nextFloat() * (w - 8)
                canvas.drawRect(lx, ly, lx + 2.4f, ly + 2.4f, lamp)
            }
            x += w + hasard.nextFloat() * 9
        }
    }

    /** Dark tapering towers with a spire and vertical neon lines. */
    private fun ville(canvas: Canvas, a: Ambiance, hasard: Random) {
        val places = (listOf(-10, 70, 150, 262, 338, 452, 560, 676) + listOf(1236, 1330, 1428, 1540, 1622, 1716, 1802, 1890)).map { it + hasard.nextInt(-14, 14) }
        for (x in places.shuffled(hasard)) {
            val far = 1 - (minOf(x, 1920 - x).coerceIn(0, 700) / 700f)
            val height = 150 + 190 * far + hasard.nextFloat() * 110
            tour(canvas, a, hasard, x.toFloat(), SOL - height, 52 + 34 * hasard.nextFloat() + 14 * far)
        }
    }

    private fun tour(canvas: Canvas, a: Ambiance, hasard: Random, x: Float, top: Float, w: Float) {
        val half = w / 2
        val neck = half * (0.42f + 0.25f * hasard.nextFloat())
        val shoulder = top + (SOL - top) * (0.16f + 0.14f * hasard.nextFloat())
        val shape = Path().apply {
            moveTo(x - half, H)
            lineTo(x - half, shoulder + 34)
            quadTo(x - half, shoulder, x - neck, shoulder - 10)
            lineTo(x - neck * 0.7f, top + 16)
            quadTo(x, top - 6, x + neck * 0.7f, top + 16)
            lineTo(x + neck, shoulder - 10)
            quadTo(x + half, shoulder, x + half, shoulder + 34)
            lineTo(x + half, H)
            close()
        }
        val dark = blendARGB(a.fond, Color.BLACK, 0.25f)
        canvas.drawPath(shape, p().apply {
            shader = LinearGradient(x - half, 0f, x + half, 0f, intArrayOf(blendARGB(dark, a.royal, 0.30f), dark, blendARGB(dark, a.royal, 0.14f)), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        })
        canvas.drawLine(x, top + 4, x, top - 34 - hasard.nextFloat() * 26, trait(dark, 3.4f))
        // Lit windows.
        val lamp = p()
        var y = shoulder + 30
        while (y < SOL - 10) {
            var wx = x - half + 9
            while (wx < x + half - 9) {
                if (hasard.nextFloat() < 0.17f) {
                    lamp.color = alpha(if (hasard.nextFloat() < 0.8f) blendARGB(a.dispo, Color.WHITE, 0.4f) else a.attention, 70 + hasard.nextInt(90))
                    canvas.drawRect(wx, y, wx + 3.6f, y + 5f, lamp)
                }
                wx += 8f
            }
            y += 13f
        }
        val neon = if (hasard.nextFloat() < 0.74f) a.dispo else a.actif
        // Vertical lines on the walls, now and then a white one.
        for (side in listOf(-1f, 1f)) if (hasard.nextFloat() < 0.8f) {
            val from = shoulder + 26 + hasard.nextFloat() * 60
            lueur(canvas, Path().apply { moveTo(x + side * (half - 4), from); lineTo(x + side * (half - 4), from + (SOL - from) * (0.45f + 0.5f * hasard.nextFloat())) }, neon, 2.6f)
        }
        if (hasard.nextFloat() < 0.45f) lueur(canvas, Path().apply { moveTo(x, shoulder + 8); lineTo(x, shoulder + 62) }, Color.WHITE, 2.4f)
        if (hasard.nextFloat() < 0.65f) lueur(canvas, Path().apply { moveTo(x - neck, shoulder - 10); lineTo(x - neck * 0.7f, top + 16); quadTo(x, top - 6, x + neck * 0.7f, top + 16); lineTo(x + neck, shoulder - 10) }, neon, 2.2f)
    }

    /** A neon tube: a wide faint halo, a narrower one, then the bright line. */
    private fun lueur(canvas: Canvas, path: Path, color: Int, width: Float) {
        canvas.drawPath(path, trait(alpha(color, 0x1C), width * 7))
        canvas.drawPath(path, trait(alpha(color, 0x46), width * 3))
        canvas.drawPath(path, trait(alpha(blendARGB(color, Color.WHITE, 0.25f), 0xE6), width))
    }

    private fun ruban(canvas: Canvas, a: Ambiance, path: Path, neon: Int, half: Float) {
        canvas.drawPath(path, trait(blendARGB(a.fond, Color.BLACK, 0.35f), half * 2))
        for (side in listOf(-1f, 1f)) {
            val edge = Path(path).apply { offset(0f, side * half) }
            lueur(canvas, edge, if (side < 0) neon else blendARGB(neon, a.royal, 0.35f), if (side < 0) half * 0.17f else half * 0.12f)
        }
    }

    private fun piliers(canvas: Canvas, a: Ambiance) {
        val measure = android.graphics.PathMeasure(route(), false)
        val at = FloatArray(2)
        val dark = blendARGB(a.fond, Color.BLACK, 0.4f)
        for (i in 1..10) {
            if (!measure.getPosTan(measure.length * i / 11f, at, null)) return
            canvas.drawRect(at[0] - 5, at[1], at[0] + 5, at[1] + 250, p().apply {
                shader = LinearGradient(0f, at[1], 0f, at[1] + 250, dark, alpha(dark, 0), Shader.TileMode.CLAMP)
            })
        }
    }

    /** Below the city: the dark, with the lights mirrored in haze. */
    private fun abime(canvas: Canvas, a: Ambiance) {
        val deep = blendARGB(a.zenith, Color.BLACK, 0.45f)
        canvas.drawRect(0f, SOL - 26, L, H, p().apply {
            shader = LinearGradient(0f, SOL - 26, 0f, H, intArrayOf(alpha(deep, 0), alpha(blendARGB(deep, a.horizon, 0.45f), 0xE0), deep), floatArrayOf(0f, 0.2f, 1f), Shader.TileMode.CLAMP)
        })
    }

    private fun plateforme(canvas: Canvas, a: Ambiance, x: Float, y: Float, half: Float) {
        val thick = half * 0.09f
        val top = RectF(x - half, y - half * 0.13f, x + half, y + half * 0.13f)
        val dark = blendARGB(a.fond, Color.BLACK, 0.2f)
        val rock = Path().apply {
            moveTo(x - half * 0.94f, y + thick)
            quadTo(x - half * 0.3f, y + half * 0.30f, x - half * 0.06f, y + half * 0.62f)
            lineTo(x + half * 0.05f, y + half * 0.62f)
            quadTo(x + half * 0.34f, y + half * 0.28f, x + half * 0.94f, y + thick)
            close()
        }
        canvas.drawPath(rock, p().apply { shader = LinearGradient(0f, y, 0f, y + half * 0.62f, blendARGB(dark, a.royal, 0.22f), dark, Shader.TileMode.CLAMP) })
        canvas.drawOval(top, p(blendARGB(dark, a.surface, 0.55f)))
        lueur(canvas, Path().apply { addOval(top, Path.Direction.CW) }, a.dispo, 2.6f)
        val inner = RectF(top).apply { inset(half * 0.3f, half * 0.13f * 0.3f) }
        canvas.drawOval(inner, trait(alpha(a.actif, 0x90), 1.8f))
    }
}
