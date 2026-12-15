package com.krantu.phantomthiefim

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.preference.PreferenceManager

/** The colour themes, named after tarot cards. Saved by position, so only ever add to the end. */
enum class Arcana(val main: Int, val dark: Int, val darker: Int, val settingsText: Int) {
    FOOL(R.color.color_Fool, R.color.colorDark_Fool, R.color.colorDarker_Fool, R.color.colorSettingsText_Fool),
    CHARIOT(R.color.color_Chariot, R.color.colorDark_Chariot, R.color.colorDarker_Chariot, R.color.colorSettingsText_Chariot),
    LOVERS(R.color.color_Lovers, R.color.colorDark_Lovers, R.color.colorDarker_Lovers, R.color.colorSettingsText_Lovers),
    EMPEROR(R.color.color_Emperor, R.color.colorDark_Emperor, R.color.colorDarker_Emperor, R.color.colorSettingsText_Emperor),
    PRIESTESS(R.color.color_Priestess, R.color.colorDark_Priestess, R.color.colorDarker_Priestess, R.color.colorSettingsText_Priestess),
    HERMIT(R.color.color_Hermit, R.color.colorDark_Hermit, R.color.colorDarker_Hermit, R.color.colorSettingsText_Hermit),
    EMPRESS(R.color.color_Empress, R.color.colorDark_Empress, R.color.colorDarker_Empress, R.color.colorSettingsText_Empress),
    JUSTICE(R.color.color_Justice, R.color.colorDark_Justice, R.color.colorDarker_Justice, R.color.colorSettingsText_Justice),
    DEATH(R.color.color_Death, R.color.colorDark_Death, R.color.colorDarker_Death, R.color.colorSettingsText_Death),
    HANGED(R.color.color_Hanged, R.color.colorDark_Hanged, R.color.colorDarker_Hanged, R.color.colorSettingsText_Hanged),
    JUDGEMENT(R.color.color_Judgement, R.color.colorDark_Judgement, R.color.colorDarker_Judgement, R.color.colorSettingsText_Judgement),
    EMBER(R.color.color_Ember, R.color.colorDark_Ember, R.color.colorDarker_Ember, R.color.colorSettingsText_Ember);
}

/** Resolved colours of the current theme, turned round the colour wheel by the hue slider. */
class ThemeColors(ctx: Context, a: Arcana, hue: Int = 0) {
    val main = Hue.rotate(ContextCompat.getColor(ctx, a.main), hue)
    val dark = Hue.rotate(ContextCompat.getColor(ctx, a.dark), hue)
    val darker = Hue.rotate(ContextCompat.getColor(ctx, a.darker), hue)
    val settingsText = ContextCompat.getColor(ctx, a.settingsText)
    val sunday = ContextCompat.getColor(ctx, R.color.colorSun)
    val saturday = ContextCompat.getColor(ctx, R.color.colorSat)
}

class Prefs(ctx: Context) {
    private val app = ctx.applicationContext
    val sp: SharedPreferences = PreferenceManager.getDefaultSharedPreferences(app)

    var theme: Arcana
        get() = Arcana.entries.getOrElse(sp.getInt("theme", 0)) { Arcana.FOOL }
        set(v) = sp.edit { putInt("theme", v.ordinal) }
    val colors: ThemeColors get() = ThemeColors(app, theme, hueShift)

    /** Degrees (0-359) to turn the theme's colours round the colour wheel; 0 = as designed. */
    var hueShift: Int
        get() = sp.getInt("hueShift", 0)
        set(v) = sp.edit { putInt("hueShift", ((v % 360) + 360) % 360) }

    /** 0 = IM header, 1 = SNS header. */
    var messengerIcon: Int
        get() = sp.getInt("messengerIcon", 0)
        set(v) = sp.edit { putInt("messengerIcon", v) }

    var showNameAndNumber by bool("showMessageNameAndNumber", true)
    var fancyAnimations by bool("enableFancyAnimations", true)
    var showDateAndTime by bool("showMessageDateAndTime", true)
    var showConvoName by bool("showConvoName", true)
    var showStatusBar by bool("showNotificationBar", true)
    var reactionStamps by bool("reactionStamps", true)
    var autoResizeImages by bool("autoResizeImages", true)

    /** Index into 300kB / 600kB / 1MB / unlimited. */
    var mmsMaxSizeIndex: Int
        get() = sp.getInt("mmsMaximumSize", 1)
        set(v) = sp.edit { putInt("mmsMaximumSize", v) }
    val mmsMaxBytes: Int get() = when (mmsMaxSizeIndex) { 0 -> 300_000; 1 -> 600_000; 2 -> 1_000_000; else -> Int.MAX_VALUE }

    var pinnedThreads: Set<Long>
        get() = sp.getStringSet("pinned", emptySet())!!.mapNotNull { it.toLongOrNull() }.toSet()
        set(v) = sp.edit { putStringSet("pinned", v.map { it.toString() }.toSet()) }

    /** Per-contact portrait (a content:// image the user picked), keyed by normalised address. */
    fun portraitFor(address: String): String? = sp.getString("portrait_" + Addresses.key(address), null)
    fun setPortrait(address: String, uri: String?) =
        sp.edit { if (uri == null) remove("portrait_" + Addresses.key(address)) else putString("portrait_" + Addresses.key(address), uri) }

    /** Text typed into a chat but not sent yet; kept until it's sent or cleared. */
    fun draft(threadId: Long): String? = sp.getString("draft_$threadId", null)
    fun setDraft(threadId: Long, text: String?) =
        sp.edit { if (text.isNullOrBlank()) remove("draft_$threadId") else putString("draft_$threadId", text) }

    private fun bool(key: String, def: Boolean) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = sp.getBoolean(key, def)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) = sp.edit { putBoolean(key, value) }
    }
}

object Addresses {
    /** Last 9 digits of a phone number, or the lower-cased address for emails/short codes. */
    fun key(address: String): String {
        val digits = address.filter { it.isDigit() }
        return if (digits.length >= 7) digits.takeLast(9) else address.trim().lowercase()
    }
    fun same(a: String, b: String) = key(a) == key(b)
}

object Hue {
    /** The same colour with its hue turned by [deg] degrees; brightness and saturation unchanged. */
    fun rotate(color: Int, deg: Int): Int {
        if (deg % 360 == 0) return color
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(color, hsv)
        hsv[0] = (hsv[0] + deg) % 360f
        return android.graphics.Color.HSVToColor(android.graphics.Color.alpha(color), hsv)
    }

    /**
     * Recolours app art: pure red becomes [accent] (the theme colour), while black, white and
     * greys stay put. Linear, so anti-aliased edges blend correctly.
     */
    fun accent(accent: Int): android.graphics.ColorFilter {
        val r = android.graphics.Color.red(accent) / 255f
        val g = android.graphics.Color.green(accent) / 255f
        val b = android.graphics.Color.blue(accent) / 255f
        return android.graphics.ColorMatrixColorFilter(floatArrayOf(
            r, 1 - r, 0f, 0f, 0f,
            g, 1 - g, 0f, 0f, 0f,
            b, 1 - b, 0f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f))
    }
}
