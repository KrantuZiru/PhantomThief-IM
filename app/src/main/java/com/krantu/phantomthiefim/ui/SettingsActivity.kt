package com.krantu.phantomthiefim.ui

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.krantu.phantomthiefim.Arcana
import com.krantu.phantomthiefim.Prefs
import com.krantu.phantomthiefim.R
import com.krantu.phantomthiefim.notify.Notifier
import com.krantu.phantomthiefim.ui.draw.Fonts
import com.krantu.phantomthiefim.ui.draw.dp
import com.krantu.phantomthiefim.widget.ThreadsWidget
import kotlin.reflect.KMutableProperty0

/** Settings: section banners, tilted labels and ON/OFF stamps. */
class SettingsActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var col: LinearLayout
    private lateinit var root: ScrollView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        root = ScrollView(this)
        col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16f).toInt(), dp(10f).toInt(), dp(16f).toInt(), dp(30f).toInt()) }
        root.addView(col)
        setContentView(root)
        setupScreen(root)
        build()
    }

    private fun build() {
        col.removeAllViews()
        val c = prefs.colors
        root.setBackgroundColor(c.dark)
        val labels = resources.getStringArray(R.array.theme_labels)
        val icons = resources.getStringArray(R.array.messenger_icon_labels)
        val sizes = resources.getStringArray(R.array.mms_size_labels)

        banner(R.drawable.settings_theme)
        choice(getString(R.string.settings_label3text), labels[prefs.theme.ordinal]) {
            PaperDialog.options(this, getString(R.string.settings_label3text), labels.toList()) { prefs.theme = Arcana.entries[it]; ThreadsWidget.refresh(this); build() }
        }
        hueSlider()
        choice("Messenger icon", icons[prefs.messengerIcon]) {
            PaperDialog.options(this, "Messenger icon", icons.toList()) { prefs.messengerIcon = it; build() }
        }
        toggle(getString(R.string.settings_label2text), prefs::fancyAnimations)
        toggle("Show notification bar", prefs::showStatusBar) { applyStatusBar(this) }

        banner(R.drawable.settings_messaging)
        toggle(getString(R.string.settings_label1text), prefs::showNameAndNumber)
        toggle(getString(R.string.settings_label4text), prefs::showDateAndTime)
        toggle(getString(R.string.settings_label5text), prefs::showConvoName) { ThreadsWidget.refresh(this) }
        toggle(getString(R.string.settings_label_reactions), prefs::reactionStamps)
        toggle(getString(R.string.settings_label9text), prefs::autoResizeImages)
        choice(getString(R.string.settings_label10text), sizes[prefs.mmsMaxSizeIndex]) {
            PaperDialog.options(this, getString(R.string.settings_label10text), sizes.toList()) { prefs.mmsMaxSizeIndex = it; build() }
        }

        banner(R.drawable.settings_general)
        choice(getString(R.string.settings_label_sounds), "Choose…") {
            // Android lets you pick any sound you own for the message channel
            startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName).putExtra(Settings.EXTRA_CHANNEL_ID, Notifier.CHANNEL))
        }
    }

    private fun banner(res: Int) {
        col.addView(ImageView(this).apply { setImageResource(res); adjustViewBounds = true; contentDescription = null },
            LinearLayout.LayoutParams(dp(200f).toInt(), -2).apply { topMargin = dp(18f).toInt(); bottomMargin = dp(6f).toInt() })
    }

    private fun row(label: String, right: View, onClick: () -> Unit) {
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6f).toInt(), 0, dp(6f).toInt()) }
        r.addView(TextView(this).apply {
            text = label; typeface = Fonts.alegreya(this@SettingsActivity); textSize = 17f
            setTextColor(prefs.colors.settingsText); rotation = -1.5f
        }, LinearLayout.LayoutParams(0, -2, 1f))
        r.addView(right)
        r.setOnClickListener { onClick() }
        col.addView(r)
    }

    private fun toggle(label: String, prop: KMutableProperty0<Boolean>, after: () -> Unit = {}) {
        val iv = ImageView(this).apply { setImageResource(if (prop.get()) R.drawable.on else R.drawable.off); contentDescription = if (prop.get()) "On" else "Off" }
        row(label, iv.also { it.layoutParams = LinearLayout.LayoutParams(dp(70f).toInt(), dp(35f).toInt()) }) {
            prop.set(!prop.get())
            iv.setImageResource(if (prop.get()) R.drawable.on else R.drawable.off)
            iv.contentDescription = if (prop.get()) "On" else "Off"
            if (prefs.fancyAnimations) { iv.rotation = -12f; iv.animate().rotation(0f).setDuration(200).start() }
            after()
        }
    }

    /** Turns the theme round the colour wheel; the screen recolours live while dragging. */
    private fun hueSlider() {
        val swatch = View(this)
        val bar = android.widget.SeekBar(this).apply {
            max = 359; progress = prefs.hueShift
            val white = android.content.res.ColorStateList.valueOf(0xFFFFFFFF.toInt())
            progressTintList = white; thumbTintList = white
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x66000000)
            contentDescription = "Colour shift"
        }
        fun paint(deg: Int) {
            val c = com.krantu.phantomthiefim.ThemeColors(this, prefs.theme, deg)
            root.setBackgroundColor(c.dark); swatch.setBackgroundColor(c.main)
        }
        paint(prefs.hueShift)
        bar.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar, p: Int, fromUser: Boolean) { if (fromUser) paint(p) }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar) {
                prefs.hueShift = sb.progress; ThreadsWidget.refresh(this@SettingsActivity)
            }
        })
        val right = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(bar, LinearLayout.LayoutParams(dp(150f).toInt(), -2))
            addView(swatch, LinearLayout.LayoutParams(dp(26f).toInt(), dp(26f).toInt()).apply { marginStart = dp(4f).toInt() })
        }
        row("Colour shift", right) {}
        // long-press the row to go back to the theme's own colours
        (col.getChildAt(col.childCount - 1)).setOnLongClickListener {
            prefs.hueShift = 0; ThreadsWidget.refresh(this); build(); true
        }
    }

    private fun choice(label: String, value: String, onClick: () -> Unit) {
        val tv = TextView(this).apply {
            text = value; typeface = Fonts.alegreya(this@SettingsActivity); textSize = 17f
            setTextColor(0xFF000000.toInt()); setBackgroundColor(0xFFFFFFFF.toInt()); rotation = -4f
            setPadding(dp(10f).toInt(), dp(2f).toInt(), dp(10f).toInt(), dp(2f).toInt())
        }
        row(label, tv, onClick)
    }
}
