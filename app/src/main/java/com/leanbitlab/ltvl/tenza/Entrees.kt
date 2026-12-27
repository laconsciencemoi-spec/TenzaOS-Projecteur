package com.leanbitlab.ltvl.tenza

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.tv.TvContract
import android.media.tv.TvInputManager
import android.media.tv.TvView
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.leanbitlab.ltvl.LtvApp
import com.leanbitlab.ltvl.R

/** A video socket as Android declares it. [branchee] is null when Android does not know. */
data class Entree(val id: String, val nom: String, val branchee: Boolean?, val parent: String? = null, val passerelle: Boolean = true, val cachee: Boolean = false)

/** An app of the box that may show its video sockets. */
data class AppliVideo(val nom: String, val composant: String, val prendAdresse: Boolean)

/**
 * The sockets worth showing. Boxes declare more than they have: a device seen through CEC repeats its socket,
 * and a chip announces every socket it could drive. So, unless [tout], only those with something plugged in, if there are any.
 */
fun entreesUtiles(toutes: List<Entree>, masquees: Set<String>, tout: Boolean = false): List<Entree> {
    val ids = toutes.mapTo(HashSet()) { it.id }
    val prises = toutes.filter { it.passerelle && !it.cachee && it.id !in masquees && (it.parent == null || it.parent !in ids) }
    if (tout) return prises
    return prises.filter { it.branchee == true }.ifEmpty { prises }
}

/** Every declared input, the useless ones too. Blocks: off the main thread. */
fun lireEntrees(context: Context): List<Entree> = runCatching {
    val manager = context.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager ?: return emptyList()
    val modern = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N
    manager.tvInputList.map { info ->
        val custom = if (modern) info.loadCustomLabel(context)?.toString()?.trim() else null
        val state = runCatching { manager.getInputState(info.id) }.getOrNull()
        Entree(info.id, custom?.takeIf(String::isNotEmpty) ?: info.loadLabel(context)?.toString() ?: info.id,
            state?.let { it != TvInputManager.INPUT_STATE_DISCONNECTED }, info.parentId, info.isPassthroughInput, modern && info.isHidden(context))
    }
}.getOrDefault(emptyList())

private val NOM_VIDEO = Regex("hdmi|tv_?input|live_?tv|tv_?player|play_?tv|(input|signal|av|video)_?source|source_?(select|switch|input)|rockchip\\.camera", RegexOption.IGNORE_CASE)

internal fun nomVideo(composant: String) = NOM_VIDEO.containsMatchIn(composant)

/** The screens other apps have for video sockets: those that take the address of a socket first. Blocks. */
fun applisVideo(context: Context, entree: String? = null): List<AppliVideo> {
    val pm = context.packageManager
    val found = LinkedHashMap<String, AppliVideo>()
    fun add(info: android.content.pm.ActivityInfo, address: Boolean) {
        if (info.packageName == context.packageName || !info.exported || info.permission != null) return
        val name = ComponentName(info.packageName, info.name).flattenToString()
        if (name in found) return
        found[name] = AppliVideo("${info.applicationInfo?.loadLabel(pm) ?: info.packageName} (${info.name.substringAfterLast('.')})", name, address)
    }
    @Suppress("DEPRECATION")
    runCatching {
        pm.queryIntentActivities(Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(entree ?: "x/.y")), PackageManager.MATCH_DEFAULT_ONLY)
            .forEach { add(it.activityInfo, true) }
    }
    @Suppress("DEPRECATION")
    runCatching {
        pm.getInstalledPackages(PackageManager.GET_ACTIVITIES).forEach { app ->
            app.activities?.filter { it.enabled && nomVideo("${it.packageName}/${it.name}") }?.take(3)?.forEach { add(it, false) }
        }
    }
    return found.values.take(10)
}

fun intentionVideo(appli: AppliVideo, entree: String): Intent =
    (if (appli.prendAdresse) Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(entree)) else Intent(Intent.ACTION_MAIN))
        .setComponent(ComponentName.unflattenFromString(appli.composant)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

/** Shows a video socket inside TenzaOS, because a projector often has no TV app that would. */
class EntreeActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val prefs by lazy { (application as LtvApp).prefs }
    private lateinit var racine: FrameLayout
    private lateinit var etat: TextView
    private lateinit var panneau: LinearLayout
    private var tv: TvView? = null
    private var entree = ""
    private var nom = ""
    private var image = false
    private val tropLong = Runnable { if (!image) aide(getString(R.string.input_no_picture)) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        entree = intent.getStringExtra(ID) ?: return finish()
        nom = intent.getStringExtra(NOM) ?: entree
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        val density = resources.displayMetrics.density
        val pad = (24 * density).toInt()
        etat = TextView(this).apply { textSize = 20f; setTextColor(Color.WHITE); inter(600) }
        panneau = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(0xE6060D1A.toInt())
            addView(etat)
        }
        racine = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(panneau, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        }
        setContentView(racine)
    }

    override fun onStart() {
        super.onStart()
        if (!isFinishing) regler()
    }

    /** The socket is released while hidden: another app may want it. */
    override fun onStop() {
        main.removeCallbacks(tropLong)
        arreter()
        super.onStop()
    }

    private fun arreter() {
        tv?.let { runCatching { it.reset() }; racine.removeView(it) }
        tv = null
    }

    private fun regler() {
        arreter()
        image = false
        while (panneau.childCount > 1) panneau.removeViewAt(1)
        panneau.visibility = View.VISIBLE
        etat.text = getString(R.string.input_opening, nom)
        main.removeCallbacks(tropLong)
        main.postDelayed(tropLong, 7000)
        try {
            val view = TvView(this)
            tv = view
            racine.addView(view, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            view.setCallback(object : TvView.TvInputCallback() {
                override fun onVideoAvailable(inputId: String) {
                    image = true
                    main.removeCallbacks(tropLong)
                    panneau.visibility = View.GONE
                }
                override fun onVideoUnavailable(inputId: String, reason: Int) {
                    // Tuning and buffering are normal steps on the way to a picture.
                    if (reason != TvInputManager.VIDEO_UNAVAILABLE_REASON_TUNING && reason != TvInputManager.VIDEO_UNAVAILABLE_REASON_BUFFERING) {
                        image = false
                        aide(getString(R.string.input_no_signal))
                    }
                }
                override fun onConnectionFailed(inputId: String) = aide(getString(R.string.input_refused))
                override fun onDisconnected(inputId: String) = aide(getString(R.string.input_refused))
            })
            view.setStreamVolume(1f)
            view.tune(entree, TvContract.buildChannelUriForPassthroughInput(entree))
        } catch (e: RuntimeException) {
            Log.w("Entrees", "Cannot tune", e)
            aide(getString(R.string.input_refused))
        }
    }

    /** What to do without a picture. Some boxes show it and never say so: the panel stays at the bottom and can be closed. */
    private fun aide(message: String) {
        if (isFinishing) return
        main.removeCallbacks(tropLong)
        etat.text = message
        while (panneau.childCount > 1) panneau.removeViewAt(1)
        panneau.visibility = View.VISIBLE
        bouton(getString(R.string.input_retry)) { regler() }.requestFocus()
        bouton(getString(R.string.input_seen)) { panneau.visibility = View.GONE }
        val comptes = (application as LtvApp).comptes
        applisVideo(this, entree).filter { appli -> android.content.ComponentName.unflattenFromString(appli.composant)?.let { comptes.permis(it.packageName) } != false }.take(3).forEach { appli ->
            bouton(getString(R.string.input_with, appli.nom)) {
                if (runCatching { startActivity(intentionVideo(appli, entree)) }.isSuccess) finish() else etat.text = getString(R.string.cannot_open)
            }
        }
        if (!comptes.restreint) bouton(getString(R.string.input_hide)) { prefs.entreesMasquees += entree; finish() }
    }

    private fun bouton(label: String, action: () -> Unit) = Button(this).also {
        it.text = label
        it.isAllCaps = false
        it.setOnClickListener { action() }
        panneau.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && event.keyCode == KeyEvent.KEYCODE_MENU) {
            if (panneau.visibility == View.VISIBLE) panneau.visibility = View.GONE else aide(nom)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    companion object {
        private const val ID = "entree"
        private const val NOM = "nom"
        fun intention(context: Context, entree: Entree): Intent = Intent(context, EntreeActivity::class.java).putExtra(ID, entree.id).putExtra(NOM, entree.nom)
    }
}
