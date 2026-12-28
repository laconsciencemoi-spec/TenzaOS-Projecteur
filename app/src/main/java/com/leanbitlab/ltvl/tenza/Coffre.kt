package com.leanbitlab.ltvl.tenza

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Closes everything before it leaves the device. The server sees neither names nor settings, only addresses made from the code of the home. */
class Coffre(maitre: ByteArray) {
    private val adresses = derive(maitre, "adresse")
    private val cle = SecretKeySpec(derive(maitre, "chiffre"), "AES")

    private fun derive(key: ByteArray, text: String): ByteArray = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, algorithm)); doFinal(text.toByteArray()) }

    fun adresse(nom: String) = hex(derive(adresses, nom))

    /** [nom] is sealed in: a record moved to another address does not open. */
    fun fermer(nom: String, clair: ByteArray): ByteArray {
        val iv = ByteArray(12).also(SecureRandom()::nextBytes)
        val small = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(clair) } }.toByteArray()
        return Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.ENCRYPT_MODE, cle, GCMParameterSpec(128, iv)); updateAAD(nom.toByteArray()); iv + doFinal(small) }
    }

    fun ouvrir(nom: String, ferme: ByteArray): ByteArray = try {
        val small = Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.DECRYPT_MODE, cle, GCMParameterSpec(128, ferme, 0, 12)); updateAAD(nom.toByteArray()); doFinal(ferme, 12, ferme.size - 12) }
        GZIPInputStream(ByteArrayInputStream(small)).use { it.readBytes() }
    } catch (e: GeneralSecurityException) {
        throw IOException("Cannot open $nom", e)
    } catch (e: IllegalArgumentException) { // cut short
        throw IOException("Cannot open $nom", e)
    }

    companion object {
        /** Without I, O, 0 and 1, which look alike once written by hand. 60 bits: nobody finds it by trying. */
        private const val SIGNES = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        const val TAILLE = 12

        fun nouveauCode(): String = ByteArray(TAILLE).also(SecureRandom()::nextBytes).map { SIGNES[(it.toInt() and 0xFF) % SIGNES.length] }.joinToString("")
        fun ecrit(code: String) = code.chunked(4).joinToString("-")

        /** Capitals, dashes and spaces do not matter. Null if it cannot be a code. */
        fun lu(text: String): String? = text.uppercase(java.util.Locale.ROOT).filter { it.isLetterOrDigit() }.takeIf { c -> c.length == TAILLE && c.all { it in SIGNES } }

        /** Slow on purpose: a second or two on a projector, once per device. */
        fun maitre(code: String): ByteArray = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
            .generateSecret(PBEKeySpec(code.toCharArray(), "TenzaOS maison 1".toByteArray(), 100_000, 256)).encoded
    }
}

/** Where the closed records are. Every call blocks and throws IOException without a network. */
interface Depot {
    class Fiche(val octets: ByteArray, val version: String)

    fun lire(adresse: String): Fiche?

    /** All or nothing. False if the record [garde] is no longer at that version (null: does not exist yet). */
    fun ecrire(mettre: Map<String, ByteArray>, effacer: Collection<String> = emptyList(), garde: Pair<String, String?>? = null): Boolean
}

/** The Firestore of the project "tenzaos", over its web interface. The rules are in firebase/firestore.rules. */
class Firestore : Depot {
    private fun appel(url: String, body: JSONObject?): Pair<Int, JSONObject> {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "TenzaOS-Projecteur")
            if (body != null) {
                val data = body.toString().toByteArray()
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setFixedLengthStreamingMode(data.size)
                conn.outputStream.use { it.write(data) }
            }
            val code = conn.responseCode
            val text = (if (code < 400) conn.inputStream else conn.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
            return code to (runCatching { JSONObject(text) }.getOrNull() ?: JSONObject())
        } finally {
            conn.disconnect()
        }
    }

    override fun lire(adresse: String): Depot.Fiche? {
        val (code, answer) = appel("https://firestore.googleapis.com/v1/$RACINE/coffres/$adresse", null)
        if (code == 404) return null
        if (code != 200) throw IOException("HTTP $code")
        val data = answer.optJSONObject("fields")?.optJSONObject("d")?.optString("bytesValue") ?: throw IOException("Empty record")
        return Depot.Fiche(Base64.decode(data, Base64.DEFAULT), answer.getString("updateTime"))
    }

    override fun ecrire(mettre: Map<String, ByteArray>, effacer: Collection<String>, garde: Pair<String, String?>?): Boolean {
        val writes = JSONArray()
        for ((adresse, data) in mettre) {
            val d = JSONObject().put("d", JSONObject().put("bytesValue", Base64.encodeToString(data, Base64.NO_WRAP)))
            val write = JSONObject().put("update", JSONObject().put("name", "$RACINE/coffres/$adresse").put("fields", d))
            if (garde?.first == adresse) write.put("currentDocument", garde.second?.let { JSONObject().put("updateTime", it) } ?: JSONObject().put("exists", false))
            writes.put(write)
        }
        effacer.forEach { writes.put(JSONObject().put("delete", "$RACINE/coffres/$it")) }
        val (code, answer) = appel("https://firestore.googleapis.com/v1/$BASE/documents:commit", JSONObject().put("writes", writes))
        val status = answer.optJSONObject("error")?.optString("status")
        return when {
            code == 200 -> true
            code == 409 || status == "FAILED_PRECONDITION" || status == "NOT_FOUND" -> false // someone else wrote first
            else -> throw IOException("HTTP $code")
        }
    }

    private companion object {
        const val BASE = "projects/tenzaos/databases/(default)"
        const val RACINE = "$BASE/documents"
    }
}
