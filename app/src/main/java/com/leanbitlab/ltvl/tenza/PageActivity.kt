package com.leanbitlab.ltvl.tenza

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import com.leanbitlab.ltvl.LtvApp
import com.leanbitlab.ltvl.data.PrefsStore
import java.util.Locale

/** A full screen of TenzaOS besides the home screen: the city behind, the font and the buttons. */
abstract class PageActivity : Activity() {
    protected val app by lazy { application as LtvApp }
    protected val a by lazy { ambiance(app.prefs.ambianceId) }
    protected val d get() = resources.displayMetrics.density
    protected fun dp(n: Int) = (n * d).toInt()

    override fun attachBaseContext(base: Context) {
        val tag = PrefsStore(base).appLanguage
        if (tag.isNotEmpty()) applyOverrideConfiguration(Configuration().apply { setLocale(Locale.forLanguageTag(tag)) })
        super.attachBaseContext(base)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { retour() }
    }

    protected open fun retour() = finish()

    @Suppress("GestureBackNavigation", "MissingSuperCall")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = retour()

    protected fun fond(): Drawable {
        val sky = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(a.zenith, a.horizon))
        return LayerDrawable(arrayOf(app.decorPret(a)?.let { BitmapDrawable(resources, it) } ?: sky, ColorDrawable(alpha(a.fond, 0xA6))))
    }

    protected fun fondBouton() = StateListDrawable().apply {
        fun shape(fill: Int, line: Int, width: Int) = GradientDrawable().apply { cornerRadius = 18 * d; setColor(fill); setStroke((width * d).toInt(), line) }
        addState(intArrayOf(android.R.attr.state_focused), shape(alpha(a.actif, 0x55), a.actif, 2))
        addState(intArrayOf(android.R.attr.state_pressed), shape(alpha(a.actif, 0x55), a.actif, 2))
        addState(intArrayOf(), shape(a.verre, a.filet, 1))
    }

    protected fun texte(text: CharSequence, size: Float, color: Int = Color.WHITE, weight: Int = 500, lines: Int = 6) = TextView(this).also {
        it.text = text
        it.textSize = size
        it.setTextColor(color)
        it.inter(weight)
        it.maxLines = lines
        it.ellipsize = TextUtils.TruncateAt.END
    }

    protected fun bouton(label: CharSequence, action: () -> Unit) = Button(this).also {
        it.text = label
        it.isAllCaps = false
        it.setTextColor(Color.WHITE)
        it.inter(600)
        it.background = fondBouton()
        it.setPadding(dp(20), 0, dp(20), 0)
        it.minHeight = dp(52)
        it.setOnClickListener { action() }
    }

    /** One line of text. The OK key of the keyboard does the same as the button under it. */
    protected fun champ(label: CharSequence, secret: Boolean, valider: () -> Unit) = EditText(this).also {
        it.hint = label
        it.setHintTextColor(alpha(a.texte2, 0xCC))
        it.setTextColor(Color.WHITE)
        it.textSize = 18f
        it.background = fondBouton()
        it.setPadding(dp(20), dp(12), dp(20), dp(12))
        it.inputType = InputType.TYPE_CLASS_TEXT or if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else 0
        it.inter(500) // after the input type, which sets a font of its own
        it.imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        it.setOnEditorActionListener { _, action, _ -> (action == EditorInfo.IME_ACTION_DONE).also { done -> if (done) valider() } }
    }

    protected fun LinearLayout.ajouter(view: View, width: Int = ViewGroup.LayoutParams.WRAP_CONTENT, top: Int = 10, end: Int = 0) = view.also {
        addView(it, LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top); marginEnd = dp(end) })
    }

    /** Gives the remote its first button. Before the view is on screen Android may believe in a finger and refuse, so it asks again. */
    protected fun viser(view: android.view.View) {
        if (!view.requestFocus()) view.post { if (currentFocus == null) view.requestFocus() }
    }
}
