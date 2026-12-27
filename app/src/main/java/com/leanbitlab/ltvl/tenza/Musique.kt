package com.leanbitlab.ltvl.tenza

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.leanbitlab.ltvl.R
import com.leanbitlab.ltvl.system.NotificationService

/** What an app is playing. [duree] is 0 when the app does not say it, as for a radio. */
class Morceau(
    val titre: String, val artiste: String, val appli: String, val image: Bitmap?, val joue: Boolean,
    val duree: Long = 0, val position: Long = 0, val precedent: Boolean = true, val suivant: Boolean = true,
) {
    /** On one line, for the status bar. */
    val ligne get() = if (artiste.isEmpty() || artiste == titre) titre else "$titre · $artiste"
}

internal fun joue(state: Int?) = state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING

/** The one to show among the [states] of the players: the first that plays, or else the first on pause. -1 for none. */
internal fun choisirLecteur(states: List<Int?>): Int =
    states.indexOfFirst(::joue).takeIf { it >= 0 } ?: states.indexOfFirst { it == PlaybackState.STATE_PAUSED }

/** Minutes and seconds, with the hours if there are any. */
internal fun duree(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/**
 * Follows the players of the other apps. Android only shows them to an app with Notification access. Main thread only.
 */
class Musique(private val context: Context, private val change: () -> Unit) {
    private val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
    private val main = Handler(Looper.getMainLooper())
    private var lecteurs: List<MediaController> = emptyList()

    /** False until the user allows it. */
    var acces = false
        private set

    private val sessions = MediaSessionManager.OnActiveSessionsChangedListener { suivre(it.orEmpty()) }
    private val rappel = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = change()
        override fun onPlaybackStateChanged(state: PlaybackState?) = change()
        override fun onSessionDestroyed() = change()
    }

    fun demarrer() {
        arreter()
        acces = try {
            val service = ComponentName(context, NotificationService::class.java)
            manager!!.addOnActiveSessionsChangedListener(sessions, service, main)
            suivre(manager.getActiveSessions(service))
            true
        } catch (_: RuntimeException) { // no access, or a box without media sessions
            false
        }
        if (!acces) change()
    }

    fun arreter() {
        runCatching { manager?.removeOnActiveSessionsChangedListener(sessions) }
        lecteurs.forEach { runCatching { it.unregisterCallback(rappel) } }
        lecteurs = emptyList()
    }

    private fun suivre(list: List<MediaController>) {
        lecteurs.forEach { runCatching { it.unregisterCallback(rappel) } }
        lecteurs = list
        list.forEach { runCatching { it.registerCallback(rappel, main) } }
        change()
    }

    fun lecteur(): MediaController? = runCatching { lecteurs.getOrNull(choisirLecteur(lecteurs.map { it.playbackState?.state })) }.getOrNull()

    fun morceau(): Morceau? = runCatching {
        val player = lecteur() ?: return null
        val data = player.metadata
        val state = player.playbackState ?: return null
        fun text(vararg keys: String) = keys.firstNotNullOfOrNull { data?.getText(it)?.toString()?.trim()?.takeIf(String::isNotEmpty) }
        val pm = context.packageManager
        val app = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(player.packageName, 0)).toString() }.getOrDefault(player.packageName)
        val playing = joue(state.state)
        val moved = if (playing && state.lastPositionUpdateTime > 0) ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed).toLong() else 0
        val length = data?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0) ?: 0
        Morceau(
            text(MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: app,
            text(MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, MediaMetadata.METADATA_KEY_ALBUM).orEmpty(),
            app,
            listOf(MediaMetadata.METADATA_KEY_ALBUM_ART, MediaMetadata.METADATA_KEY_ART, MediaMetadata.METADATA_KEY_DISPLAY_ICON).firstNotNullOfOrNull { data?.getBitmap(it) },
            playing, length, (state.position.coerceAtLeast(0) + moved).let { if (length > 0) it.coerceAtMost(length) else it },
            state.actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L, state.actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L,
        )
    }.getOrNull()

    fun lirePause() { lecteur()?.run { if (joue(playbackState?.state)) transportControls.pause() else transportControls.play() } }
    fun suivant() { lecteur()?.transportControls?.skipToNext() }
    fun precedent() { lecteur()?.transportControls?.skipToPrevious() }
}

/** The player: cover, title, artist, time and buttons for whatever app is playing. */
class LecteurActivity : PageActivity() {
    private val musique: Musique by lazy { Musique(this) { afficher(musiqueActuelle()) } }
    private val main = Handler(Looper.getMainLooper())
    private lateinit var pochette: ImageView
    private lateinit var source: TextView
    private lateinit var titre: TextView
    private lateinit var artiste: TextView
    private lateinit var barre: ProgressBar
    private lateinit var temps: TextView
    private lateinit var boutons: LinearLayout
    private lateinit var precedent: ImageButton
    private lateinit var lecture: ImageButton
    private lateinit var suivant: ImageButton
    private lateinit var ouvrir: Button
    private lateinit var autoriser: Button
    private var imageVue: Bitmap? = null
    private val seconde = object : Runnable {
        override fun run() {
            musiqueActuelle()?.let(::avancer)
            main.postDelayed(this, 1000)
        }
    }

    private fun musiqueActuelle(): Morceau? = musique.morceau()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = fond()
            setPadding(dp(64), dp(32), dp(64), dp(32))
        }
        val side = (resources.displayMetrics.heightPixels * 0.5f).toInt()
        pochette = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(a.royal, a.surface)).apply { cornerRadius = 22 * d; setStroke(dp(1), a.filet) }
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        root.addView(pochette, LinearLayout.LayoutParams(side, side))
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(48) })
        fun text(size: Float, color: Int, weight: Int, lines: Int) = TextView(this).also {
            it.textSize = size
            it.setTextColor(color)
            it.inter(weight)
            it.maxLines = lines
            it.ellipsize = TextUtils.TruncateAt.END
            column.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })
        }
        source = text(14f, a.dispo, 600, 1)
        titre = text(32f, Color.WHITE, 700, 2)
        artiste = text(19f, a.texte2, 500, 3)
        barre = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(a.actif)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(a.texte2)
        }
        column.addView(barre, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(16)).apply { topMargin = dp(14) })
        temps = text(14f, a.texte2, 500, 1)
        boutons = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        column.addView(boutons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
        fun place(view: View, w: Int) = view.also { boutons.addView(it, LinearLayout.LayoutParams(w, dp(56)).apply { marginEnd = dp(14) }) }
        fun round(icon: Int, label: Int, action: () -> Unit) = ImageButton(this).also {
            it.setImageResource(icon)
            it.contentDescription = getString(label)
            it.background = fondBouton()
            it.setOnClickListener { action() }
            place(it, dp(64))
        }
        fun wide(label: Int, action: () -> Unit) = Button(this).also {
            it.setText(label)
            it.isAllCaps = false
            it.setTextColor(Color.WHITE)
            it.inter(600)
            it.background = fondBouton()
            it.setPadding(dp(20), 0, dp(20), 0)
            it.setOnClickListener { action() }
            place(it, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        precedent = round(R.drawable.ic_lecteur_precedent, R.string.music_previous) { musique.precedent() }
        lecture = round(R.drawable.ic_lecteur_lire, R.string.music_play) { musique.lirePause() }
        suivant = round(R.drawable.ic_lecteur_suivant, R.string.music_next) { musique.suivant() }
        ouvrir = wide(R.string.music_open_app) { ouvrirAppli() }
        autoriser = wide(R.string.music_allow) {
            val opened = listOf(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS, Settings.ACTION_SETTINGS).any { runCatching { startActivity(Intent(it)) }.isSuccess }
            if (!opened) artiste.setText(R.string.cannot_open)
        }
        setContentView(FrameLayout(this).apply { addView(root) })
        afficher(null)
    }

    private fun ouvrirAppli() {
        val player = musique.lecteur() ?: return
        val intent = packageManager.run { getLeanbackLaunchIntentForPackage(player.packageName) ?: getLaunchIntentForPackage(player.packageName) } ?: return
        if (!app.comptes.permis(player.packageName)) { source.setText(R.string.app_blocked); return }
        runCatching { startActivity(intent) }
    }

    /** Null: nothing plays, or access is missing. */
    fun afficher(m: Morceau?) {
        val waiting = m == null
        for (view in listOf(precedent, lecture, suivant, ouvrir)) view.visibility = if (waiting) View.GONE else View.VISIBLE
        autoriser.visibility = if (waiting && !musique.acces && !app.comptes.restreint) View.VISIBLE else View.GONE
        if (m == null) {
            source.setText(R.string.music)
            titre.setText(if (musique.acces) R.string.music_none else R.string.music_no_access)
            artiste.setText(if (musique.acces) R.string.music_none_text else R.string.music_no_access_text)
            barre.visibility = View.GONE
            temps.visibility = View.GONE
        } else {
            source.text = getString(if (m.joue) R.string.music_playing_in else R.string.music_paused_in, m.appli)
            titre.text = m.titre
            artiste.text = m.artiste
            precedent.visibility = if (m.precedent) View.VISIBLE else View.GONE
            suivant.visibility = if (m.suivant) View.VISIBLE else View.GONE
            lecture.setImageResource(if (m.joue) R.drawable.ic_lecteur_pause else R.drawable.ic_lecteur_lire)
            lecture.contentDescription = getString(if (m.joue) R.string.music_pause else R.string.music_play)
            avancer(m)
        }
        if (m?.image == null || m.image !== imageVue) {
            imageVue = m?.image
            if (imageVue != null) pochette.setImageBitmap(imageVue) else pochette.setImageResource(R.drawable.ic_lecteur_note)
            pochette.scaleType = if (imageVue != null) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.CENTER_INSIDE
        }
        // A button that has just been hidden must not take the remote with it.
        val focused = currentFocus
        if (focused == null || focused.visibility != View.VISIBLE) (if (!waiting) lecture else autoriser.takeIf { it.visibility == View.VISIBLE })?.requestFocus()
    }

    private fun avancer(m: Morceau) {
        val known = m.duree > 0
        barre.visibility = if (known) View.VISIBLE else View.GONE
        temps.visibility = View.VISIBLE
        if (known) barre.progress = (m.position * 1000 / m.duree).toInt()
        temps.text = if (known) "${duree(m.position)} / ${duree(m.duree)}" else duree(m.position)
    }

    override fun onStart() {
        super.onStart()
        musique.demarrer()
        main.post(seconde)
    }

    override fun onStop() {
        main.removeCallbacks(seconde)
        musique.arreter()
        super.onStop()
    }
}
