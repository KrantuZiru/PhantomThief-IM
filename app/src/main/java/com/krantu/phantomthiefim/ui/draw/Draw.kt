package com.krantu.phantomthiefim.ui.draw

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.krantu.phantomthiefim.R

/** dp → px. */
fun Context.dp(v: Float): Float = v * resources.displayMetrics.densityDpi / 160f
fun Context.dp(v: Int): Float = dp(v.toFloat())

private val shapePath = Path()

/** Filled polygon through x0,y0,x1,y1,... */
fun Canvas.shape(paint: Paint, vararg xy: Float) {
    shapePath.reset()
    shapePath.moveTo(xy[0], xy[1])
    var i = 2
    while (i < xy.size) { shapePath.lineTo(xy[i], xy[i + 1]); i += 2 }
    shapePath.close()
    drawPath(shapePath, paint)
}

object Fonts {
    @Volatile private var cached: Typeface? = null
    fun alegreya(ctx: Context): Typeface =
        cached ?: (ResourcesCompat.getFont(ctx, R.font.alegreya_sans_bold) ?: Typeface.DEFAULT_BOLD).also { cached = it }
}

fun fillPaint(color: Int = 0xFFFFFFFF.toInt()) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.FILL_AND_STROKE
    strokeWidth = 1f
    this.color = color
}

const val BLACK = 0xFF000000.toInt()
const val WHITE = 0xFFFFFFFF.toInt()
