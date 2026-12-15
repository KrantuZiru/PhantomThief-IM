package com.krantu.phantomthiefim.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.krantu.phantomthiefim.ui.draw.BLACK
import com.krantu.phantomthiefim.ui.draw.Fonts
import com.krantu.phantomthiefim.ui.draw.WHITE
import com.krantu.phantomthiefim.ui.draw.dp
import com.krantu.phantomthiefim.ui.views.DialogBackgroundView
import com.krantu.phantomthiefim.ui.views.ListRowBackgroundView

/** Dialogs on a torn black card. */
object PaperDialog {

    private fun shell(ctx: Context, content: View): Dialog {
        val d = Dialog(ctx)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val frame = FrameLayout(ctx)
        frame.background = com.krantu.phantomthiefim.ui.views.ViewDrawable(DialogBackgroundView(ctx))
        val pad = ctx.dp(30f).toInt()
        content.setPadding(pad, pad, pad, pad)
        frame.addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        d.setContentView(frame)
        d.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        d.window?.setLayout((ctx.resources.displayMetrics.widthPixels * 0.88f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        return d
    }

    private fun title(ctx: Context, s: String) = TextView(ctx).apply {
        text = s; typeface = Fonts.alegreya(ctx); setTextColor(WHITE); textSize = 20f; rotation = -2f
        setPadding(0, 0, 0, ctx.dp(10f).toInt())
    }

    /** A list of choices, each on a torn paper strip. */
    fun options(ctx: Context, heading: String?, items: List<String>, onPick: (Int) -> Unit) {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        if (heading != null) col.addView(title(ctx, heading))
        lateinit var dialog: Dialog
        items.forEachIndexed { i, label ->
            val row = FrameLayout(ctx)
            row.background = com.krantu.phantomthiefim.ui.views.ViewDrawable(ListRowBackgroundView(ctx).apply {
                seed = i.toLong()
            })
            row.addView(TextView(ctx).apply {
                text = label; typeface = Fonts.alegreya(ctx); setTextColor(WHITE); textSize = 17f
                val p = ctx.dp(14f).toInt(); setPadding(ctx.dp(32f).toInt(), p, ctx.dp(22f).toInt(), p)
            })
            row.setOnClickListener { dialog.dismiss(); onPick(i) }
            col.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val scroll = ScrollView(ctx).apply { addView(col) }
        dialog = shell(ctx, scroll)
        dialog.show()
    }

    /** A message with OK (and optionally a second button). */
    fun message(ctx: Context, heading: String?, body: CharSequence, ok: String = "OK", other: String? = null, onOk: () -> Unit = {}) {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        if (heading != null) col.addView(title(ctx, heading))
        col.addView(TextView(ctx).apply { text = body; typeface = Fonts.alegreya(ctx); setTextColor(WHITE); textSize = 15f })
        val buttons = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        lateinit var dialog: Dialog
        fun btn(label: String, act: () -> Unit) = TextView(ctx).apply {
            text = label; typeface = Fonts.alegreya(ctx); setTextColor(BLACK); textSize = 17f
            setBackgroundColor(WHITE); rotation = -4f
            val p = ctx.dp(10f).toInt(); setPadding(p * 2, p / 2, p * 2, p / 2)
            setOnClickListener { dialog.dismiss(); act() }
        }
        if (other != null) buttons.addView(btn(other) {}, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ctx.dp(14f).toInt() })
        buttons.addView(btn(ok, onOk))
        col.addView(buttons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dp(16f).toInt() })
        dialog = shell(ctx, col)
        dialog.show()
    }
}
