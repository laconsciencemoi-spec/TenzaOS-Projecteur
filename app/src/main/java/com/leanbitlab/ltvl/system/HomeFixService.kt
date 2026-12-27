// Class names kept from the Flutter app (the application id is new, so they could be renamed).

package com.leanbitlab.ltvl.system

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import com.leanbitlab.ltvl.LtvApp
import com.leanbitlab.ltvl.tenza.Comptes
import com.leanbitlab.ltvl.ui.LauncherActivity

private const val DREAM_BOOT = "dreaming_since_boot"
private const val NO_BOOT = -1

/** Brings TenzaOS to the front. From the background Android allows it only while the service below is on. */
fun accueillir(context: Context) {
    runCatching { context.startActivity(Intent(context, LauncherActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)) }
}

/** For TVs whose own launcher takes the Home button: catches it and opens this one. */
class LauncherAccessibilityService : AccessibilityService() {
    private var dreaming = false
    private val dreamReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            dreaming = intent.action == Intent.ACTION_DREAMING_STARTED
            remembered = false
            state.edit().putInt(DREAM_BOOT, if (dreaming) bootCount() else NO_BOOT).apply()
        }
    }

    /** Android cannot be asked whether a screensaver runs, so a service restarted during one reads what the last one knew. */
    private var remembered = false
    private val state by lazy { getSharedPreferences("home_fix", Context.MODE_PRIVATE) }

    /** Settings.Global.BOOT_COUNT, which Android 7 added. */
    private fun bootCount() = Settings.Global.getInt(contentResolver, "boot_count", NO_BOOT)

    private var registered = false

    override fun onServiceConnected() {
        registered = true
        val boot = bootCount()
        remembered = boot != NO_BOOT && state.getInt(DREAM_BOOT, NO_BOOT) == boot
        ContextCompat.registerReceiver(this, dreamReceiver, IntentFilter(Intent.ACTION_DREAMING_STARTED).apply { addAction(Intent.ACTION_DREAMING_STOPPED) }, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (registered) unregisterReceiver(dreamReceiver)
        registered = false
        return super.onUnbind(intent)
    }

    /** For the parental control only: another app has come to the front. Nothing of its content is read. */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val name = event.packageName?.toString() ?: return
        val comptes = (application as? LtvApp)?.comptes ?: return
        if (!comptes.permis(name) && surveillee(name, comptes)) accueillir(this)
    }

    /** Only what the user can open: keyboards, dialogs of the system and other home screens stay. */
    private fun surveillee(name: String, comptes: Comptes): Boolean {
        if (comptes.estReglage(name)) return true
        if (launchIntent(packageManager, name) == null) return false
        val keyboards = getSystemService(InputMethodManager::class.java)?.enabledInputMethodList.orEmpty()
        if (keyboards.any { it.packageName == name }) return false
        @Suppress("DEPRECATION")
        return packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0).none { it.activityInfo.packageName == name }
    }

    override fun onInterrupt() = Unit

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val covered = dreaming || remembered
        remembered = false // good for one key: the screensaver may have ended while no service ran
        if (event.keyCode != KeyEvent.KEYCODE_HOME) return super.onKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            // A consumed Home never wakes the screensaver, which would stay on top of us.
            if (covered) performGlobalAction(GLOBAL_ACTION_BACK)
            accueillir(this)
        }
        return true
    }
}
