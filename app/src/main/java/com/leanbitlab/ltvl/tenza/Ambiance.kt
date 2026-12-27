package com.leanbitlab.ltvl.tenza

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.leanbitlab.ltvl.R

/** One of the four themes of TenzaOS. The values come from the game (tenza/data/themes). */
class Ambiance(
    val id: String, val nom: String,
    val dispo: Int, val actif: Int, val fond: Int, val royal: Int, val texte2: Int, val attention: Int, val surface: Int, val contour: Int,
    val zenith: Int, val horizon: Int, val aube: Int, val crepuscule: Int, val nebuleuse: Int,
) {
    /** Smoked glass, behind banners. */
    val verre get() = alpha(ColorUtils.blendARGB(surface, Color.BLACK, 0.25f), 0xCC)

    /** Lighter glass behind plain icons: many of them are dark discs. */
    val verreClair get() = alpha(ColorUtils.blendARGB(surface, contour, 0.62f), 0xCC)

    /** The thin line around a tile at rest. */
    val filet get() = alpha(dispo, 0x66)
}

internal fun alpha(color: Int, alpha: Int) = ColorUtils.setAlphaComponent(color, alpha)

private fun c(rgb: Int) = rgb or Color.BLACK

/** The first one is the default. */
val AMBIANCES = listOf(
    Ambiance("aube_cyan", "Aube cyan", c(0x22d3ee), c(0x10e39a), c(0x06121f), c(0x0b3d91), c(0xa9bdcd), c(0xffb454), c(0x0f2740), c(0x33587a),
        c(0x040b19), c(0x0b2b4d), c(0x2fc7da), c(0x8f45a3), c(0x124a8f)),
    Ambiance("blanc_satine", "Blanc satiné", c(0xc4ecf8), c(0x2fe3a6), c(0x15212d), c(0x456a94), c(0xc3d0db), c(0xffc673), c(0x26394b), c(0x7d95ab),
        c(0x1a2c40), c(0x6f8ea8), c(0xbfe6ee), c(0xc79fb0), c(0x8fb2d0)),
    Ambiance("crepuscule_neon", "Crépuscule néon", c(0xb79bff), c(0x2ff0b0), c(0x130a24), c(0x55299a), c(0xc6b6dc), c(0xffbd5c), c(0x291a49), c(0x6a4ea6),
        c(0x0c0620), c(0x5a2168), c(0xe58fb8), c(0xff6f91), c(0x7a2fb0)),
    Ambiance("nuit_emeraude", "Nuit émeraude", c(0x4fd8d0), c(0x3df58f), c(0x04140f), c(0x0a5a4a), c(0xa5c4b8), c(0xffc061), c(0x0c2c24), c(0x2c6655),
        c(0x020d0d), c(0x0a3a35), c(0x4fd6b0), c(0x3f6f8f), c(0x11714f)),
)

fun ambiance(id: String?) = AMBIANCES.find { it.id == id } ?: AMBIANCES.first()

/** The font of TenzaOS. Before Android 8 there are no fonts in resources: the system's own is used. */
fun inter(context: Context): Typeface =
    if (Build.VERSION.SDK_INT >= 26) runCatching { context.resources.getFont(R.font.inter) }.getOrDefault(Typeface.DEFAULT) else Typeface.DEFAULT

fun TextView.inter(weight: Int) {
    typeface = inter(context)
    if (Build.VERSION.SDK_INT >= 26) runCatching { fontVariationSettings = "'wght' $weight" }
}

fun Paint.inter(context: Context, weight: Int) {
    typeface = inter(context)
    if (Build.VERSION.SDK_INT >= 26) runCatching { fontVariationSettings = "'wght' $weight" }
}

/** The names of the first categories are kept as stored, because new apps are placed by them. They are only shown differently. */
fun nomCategorie(context: Context, stored: String) = when (stored) {
    "TV Apps" -> context.getString(R.string.arcade)
    "Non-TV Apps" -> context.getString(R.string.other_apps)
    "Favorites" -> context.getString(R.string.favorites)
    else -> stored
}
