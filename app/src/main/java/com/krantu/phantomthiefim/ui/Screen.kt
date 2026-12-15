package com.krantu.phantomthiefim.ui

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.krantu.phantomthiefim.Prefs

/**
 * Android 15+ always draws apps edge to edge. Pad the content
 * below the status bar and above the navigation bar / keyboard, and honour the
 * "Show notification bar" setting.
 */
fun AppCompatActivity.setupScreen(root: View, padBottomForKeyboard: Boolean = true) {
    enableEdgeToEdge()
    val base = intArrayOf(root.paddingLeft, root.paddingTop, root.paddingRight, root.paddingBottom)
    ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
        val bottom = if (padBottomForKeyboard) maxOf(bars.bottom, ime.bottom) else bars.bottom
        v.setPadding(base[0] + bars.left, base[1] + bars.top, base[2] + bars.right, base[3] + bottom)
        insets
    }
    applyStatusBar(this)
}

fun applyStatusBar(a: Activity) {
    val c = WindowCompat.getInsetsController(a.window, a.window.decorView)
    c.isAppearanceLightStatusBars = false
    c.isAppearanceLightNavigationBars = false
    if (Prefs(a).showStatusBar) c.show(WindowInsetsCompat.Type.statusBars())
    else {
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.statusBars())
    }
}

val ViewGroup.LayoutParams.mp get() = ViewGroup.LayoutParams.MATCH_PARENT
