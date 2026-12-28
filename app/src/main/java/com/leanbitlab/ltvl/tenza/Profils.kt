package com.leanbitlab.ltvl.tenza

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.leanbitlab.ltvl.data.BackupManager
import com.leanbitlab.ltvl.data.LtvDbHelper
import com.leanbitlab.ltvl.data.PREFS
import com.leanbitlab.ltvl.data.PrefsStore
import com.leanbitlab.ltvl.media.orientation
import com.leanbitlab.ltvl.media.replaceFile
import com.leanbitlab.ltvl.media.sampleSize
import com.leanbitlab.ltvl.media.sideways
import com.leanbitlab.ltvl.media.upright
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** The same text for the same content, whatever the order of the keys. */
internal fun canon(value: Any?): String = when (value) {
    is JSONObject -> value.keys().asSequence().toList().sorted().joinToString(",", "{", "}") { JSONObject.quote(it) + ":" + canon(value.get(it)) }
    is JSONArray -> (0 until value.length()).joinToString(",", "[", "]") { canon(value.get(it)) }
    is String -> JSONObject.quote(value)
    else -> value.toString()
}

/** Which of two copies is newer. Numbers and not hours: the clock of a projector may be wrong. */
internal fun plusRecent(a: JSONObject?, b: JSONObject?): Boolean {
    if (a == null) return false
    if (b == null) return true
    val (x, y) = a.optInt("v") to b.optInt("v")
    return if (x != y) x > y else a.optString("par") > b.optString("par")
}

internal fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

/**
 * The look, the settings and the order of the apps of each account. The settings and the database of the launcher are the copy
 * in use; it belongs to the [occupant], the last account that came in, and is put away when someone else does.
 * Blocks, and never two calls at once: only on the database dispatcher.
 */
class Profils(private val context: Context, private val db: LtvDbHelper, private val appareil: String) {
    private val prefs = context.getSharedPreferences("tenza_profils", Context.MODE_PRIVATE)
    private val actuels = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val reglages = PrefsStore(context)
    private val dossier = File(context.filesDir, "profils")
    private val images = File(dossier, "images")

    val occupant: String? get() = prefs.getString("occupant", null)

    private fun fichier(id: String) = File(dossier, "$id.json")
    fun lire(id: String): JSONObject? = fichier(id).takeIf { it.isFile }?.let { file ->
        try { JSONObject(file.readText()) } catch (e: Exception) { Log.w("Profils", "Unreadable profile", e); null }
    }

    private fun garder(id: String, profil: JSONObject) {
        images.mkdirs()
        replaceFile(fichier(id), dossier) { it.writeText(profil.toString()) }
    }

    /** Someone comes in. True if the launcher now has other settings and must be drawn again. */
    fun occuper(id: String): Boolean {
        terminer()
        if (occupant == id) return false
        noter()
        if (lire(id) == null) { // the first time: it starts with what is on the screen
            prefs.edit().putString("occupant", id).remove("empreinte").commit()
            noter()
            return false
        }
        prefs.edit().putString("vers", id).commit()
        terminer()
        return true
    }

    /** Also after a power cut in the middle of the change: a half-changed copy must not be taken for someone's choice. */
    private fun terminer() {
        val id = prefs.getString("vers", null) ?: return
        val profil = lire(id)
        if (profil != null) appliquer(profil)
        prefs.edit().putString("occupant", id).remove("vers").commit()
    }

    /** Puts away what the occupant has changed. True if there was something new. */
    fun noter(): Boolean {
        terminer()
        val id = occupant ?: return false
        val now = instantane() ?: return false
        val print = empreinte(now)
        val old = lire(id)
        if (old != null && prefs.getString("empreinte", null) == print) return false
        // A picture that never reached this device is not one that was taken away here.
        for (key in listOf("fonds", "bannieres")) old?.optJSONObject(key)?.let { before ->
            before.keys().forEach { if (!now.getJSONObject(key).has(it) && !image(before.getString(it)).isFile) now.getJSONObject(key).put(it, before.getString(it)) }
        }
        garder(id, now.put("v", (old?.optInt("v") ?: 0) + 1).put("par", appareil))
        prefs.edit().putString("empreinte", print).commit()
        nettoyer()
        return true
    }

    /** A copy from another device. True if it is the one on the screen. */
    fun recevoir(id: String, profil: JSONObject, pictures: Map<String, ByteArray>): Boolean {
        noter()
        if (!plusRecent(profil, lire(id))) return false // changed here in the meantime
        images.mkdirs()
        pictures.forEach { (sha, data) -> if (!image(sha).isFile) replaceFile(image(sha), dossier) { it.writeBytes(data) } }
        garder(id, profil)
        nettoyer()
        if (id != occupant) return false
        prefs.edit().putString("vers", id).commit()
        terminer()
        return true
    }

    fun oublier(id: String) {
        fichier(id).delete()
        if (occupant == id) prefs.edit().remove("occupant").remove("empreinte").commit()
        nettoyer()
    }

    fun vider() {
        dossier.deleteRecursively()
        prefs.edit().clear().commit()
    }

    private fun ids() = dossier.listFiles { f -> f.name.endsWith(".json") }.orEmpty().map { it.name.removeSuffix(".json") }
    fun versions(): Map<String, JSONObject> = ids().mapNotNull { id -> lire(id)?.let { id to JSONObject().put("v", it.optInt("v")).put("par", it.optString("par")) } }.toMap()

    // --- Pictures: kept once, under the name of their content

    fun image(sha: String) = File(images, sha)
    fun imagesDe(profil: JSONObject): Set<String> = listOf("fonds", "bannieres").mapNotNull(profil::optJSONObject).flatMapTo(HashSet()) { o -> o.keys().asSequence().map(o::getString).toList() }

    private fun nettoyer() {
        val used = ids().mapNotNull(::lire).flatMapTo(HashSet(), ::imagesDe)
        images.listFiles().orEmpty().filterNot { it.name in used }.forEach { it.delete() }
    }

    /** The name of a picture in use, put away the first time it is seen. */
    private fun ranger(file: File): String? {
        val mark = "${file.lastModified()}:${file.length()}"
        prefs.getString("image_${file.name}", null)?.split('|')?.takeIf { it.size == 2 && it[0] == mark && image(it[1]).isFile }?.let { return it[1] }
        return try {
            val data = if (file.length() <= IMAGE_MAX) file.readBytes() else reduire(file) ?: file.readBytes()
            val sha = hex(MessageDigest.getInstance("SHA-256").digest(data))
            images.mkdirs()
            if (!image(sha).isFile) replaceFile(image(sha), dossier) { it.writeBytes(data) }
            prefs.edit().putString("image_${file.name}", "$mark|$sha").apply()
            sha
        } catch (e: IOException) {
            Log.w("Profils", "Cannot keep ${file.name}", e)
            null
        }
    }

    /** A photo as large as the screen shows it, light enough to travel. */
    private fun reduire(file: File): ByteArray? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        val turn = orientation(file)
        options.inSampleSize = if (sideways(turn)) sampleSize(options.outHeight, options.outWidth) else sampleSize(options.outWidth, options.outHeight)
        options.inJustDecodeBounds = false
        val bitmap = BitmapFactory.decodeFile(file.path, options)?.upright(turn) ?: return null
        val sizes = listOf(90, 80, 65, 45).asSequence().map { quality -> ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray() }
        return sizes.firstOrNull { it.size <= IMAGE_MAX }.also { bitmap.recycle() }
    }

    private fun poser(sha: String?, file: File) {
        val blob = sha?.let(::image)?.takeIf { it.isFile }
        if (blob == null) { file.delete(); prefs.edit().remove("image_${file.name}").apply(); return }
        if (file.isFile && prefs.getString("image_${file.name}", null) == "${file.lastModified()}:${file.length()}|$sha") return
        replaceFile(file, context.filesDir) { blob.copyTo(it, overwrite = true) }
        prefs.edit().putString("image_${file.name}", "${file.lastModified()}:${file.length()}|$sha").apply()
    }

    // --- Between the copy in use and a profile

    private fun bannieresIci() = actuels.all.filter { (key, value) -> key.startsWith(BANNIERE) && value is String }.map { (key, value) -> key.removePrefix(BANNIERE) to File(value as String) }

    /** Null before the first look at the installed apps: an empty home screen is nobody's choice. */
    private fun instantane(): JSONObject? {
        val out = ByteArrayOutputStream()
        BackupManager(context, db).export(out)
        val backup = JSONObject(out.toString("UTF-8"))
        if (backup.getJSONArray("apps").length() == 0) return null
        backup.getJSONObject("settings").remove("start_on_boot") // describes the device
        val fonds = JSONObject()
        FONDS.map { File(context.filesDir, it) }.filter { it.isFile }.forEach { file -> ranger(file)?.let { fonds.put(file.name, it) } }
        val bannieres = JSONObject()
        bannieresIci().forEach { (name, file) -> if (file.isFile) ranger(file)?.let { bannieres.put(name, it) } }
        return JSONObject().put("sauvegarde", backup).put("fonds", fonds).put("bannieres", bannieres)
    }

    /** Without what changes by itself: versions, names in the language of the device, last openings. */
    private fun empreinte(profil: JSONObject): String {
        val s = profil.getJSONObject("sauvegarde")
        fun rows(name: String) = s.getJSONArray(name).let { a -> (0 until a.length()).map(a::getJSONObject) }
        val settings = JSONObject(s.getJSONObject("settings").toString())
        settings.keys().asSequence().toList().forEach { key -> settings.optJSONArray(key)?.let { a -> settings.put(key, JSONArray((0 until a.length()).map(a::getString).sorted())) } }
        val text = listOf(
            canon(settings),
            rows("apps").map { it.getString("packageName") + it.getBoolean("hidden") }.sorted().joinToString(),
            rows("categories").map(::canon).sorted().joinToString(),
            rows("appsCategories").map(::canon).sorted().joinToString(),
            rows("spacers").map(::canon).sorted().joinToString(),
            canon(profil.getJSONObject("fonds")), canon(profil.getJSONObject("bannieres")),
        ).joinToString("\n")
        return hex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))
    }

    private fun appliquer(profil: JSONObject) {
        val boot = reglages.startOnBoot
        val opened = db.apps().associate { it.packageName to it.lastLaunched }
        val backup = JSONObject(profil.getJSONObject("sauvegarde").toString())
        val apps = backup.getJSONArray("apps")
        for (i in 0 until apps.length()) apps.getJSONObject(i).let { app ->
            val last = maxOf(app.optLong("lastLaunchedAt"), opened[app.getString("packageName")] ?: 0)
            if (last > 0) app.put("lastLaunchedAt", last)
        }
        BackupManager(context, db).import(backup.toString().byteInputStream())
        reglages.startOnBoot = boot
        reglages.defaultsCreated = true
        val fonds = profil.optJSONObject("fonds") ?: JSONObject()
        FONDS.forEach { poser(fonds.optString(it).ifEmpty { null }, File(context.filesDir, it)) }
        val bannieres = profil.optJSONObject("bannieres") ?: JSONObject()
        bannieresIci().forEach { (name, file) ->
            if (!bannieres.has(name)) {
                if (file.canonicalFile.parentFile == context.filesDir.canonicalFile) file.delete() // only our own copy
                reglages.setCustomBanner(name, null)
            }
        }
        bannieres.keys().forEach { name ->
            val file = File(context.filesDir, "$BANNIERE${name.replace(Regex("[^a-zA-Z0-9._-]"), "_")}.png")
            poser(bannieres.getString(name), file)
            reglages.setCustomBanner(name, if (file.isFile) file.path else null)
        }
        // What this device made of it: nothing has been changed by anybody yet.
        prefs.edit().putString("empreinte", instantane()?.let(::empreinte)).commit()
    }

    companion object {
        const val IMAGE_MAX = 700_000
        private const val BANNIERE = "custom_banner_"
        private val FONDS = listOf("wallpaper", "wallpaper_day", "wallpaper_night")
    }
}
