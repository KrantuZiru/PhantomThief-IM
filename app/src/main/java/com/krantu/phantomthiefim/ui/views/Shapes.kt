package com.krantu.phantomthiefim.ui.views

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import com.krantu.phantomthiefim.Prefs
import com.krantu.phantomthiefim.ui.draw.BLACK
import com.krantu.phantomthiefim.ui.draw.Fonts
import com.krantu.phantomthiefim.ui.draw.Scrap
import com.krantu.phantomthiefim.ui.draw.Snapshot
import com.krantu.phantomthiefim.ui.draw.WHITE
import com.krantu.phantomthiefim.ui.draw.dp
import com.krantu.phantomthiefim.ui.draw.fillPaint
import com.krantu.phantomthiefim.ui.draw.tag
import java.util.Random
import kotlin.math.hypot

/** The contact's snapshot at the top of a conversation. */
class HeaderAvatarView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val paint = fillPaint()
    var photo: Bitmap? = null
        set(v) { field = v; invalidate() }
    var seed: Long = 1
        set(v) { field = v; invalidate() }

    override fun onDraw(c: Canvas) {
        Snapshot.draw(c, context, paint, width * 0.48f, height * 0.5f, minOf(width, height) * 0.74f, seed, photo, Prefs(context).colors.main)
    }
}

/** Name on a black scrap, number on a white one tucked under it. */
class NameTagView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val paint = fillPaint()
    private val path = Path()
    private val nameText = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ctx.dp(14f); typeface = Fonts.alegreya(ctx) }
    private val numText = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ctx.dp(11f); typeface = Fonts.alegreya(ctx) }
    var name: String = ""
        set(v) { field = v; requestLayout(); invalidate() }
    var number: String = ""
        set(v) { field = v; requestLayout(); invalidate() }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val d = context.dp(1f)
        val w = maxOf(nameText.measureText(name) + 18 * d, numText.measureText(number) + 32 * d) + 8 * d
        val max = MeasureSpec.getSize(widthMeasureSpec).takeIf { MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED } ?: w.toInt()
        setMeasuredDimension(minOf(w.toInt(), max), (50 * d).toInt())
    }

    override fun onDraw(c: Canvas) {
        val ctx = context; val d = ctx.dp(1f)
        val seed = name.hashCode().toLong()
        if (number.isNotEmpty())
            c.tag(ctx, number, 16 * d, 26 * d, numText, paint, path, WHITE, BLACK, null, BLACK, 4f, seed + 1)
        c.tag(ctx, name, 3 * d, 5 * d, nameText, paint, path, BLACK, WHITE, WHITE, null, -3f, seed,
            padX = 7 * d, padY = 3 * d)
    }
}

/** White writing strip with a black rim and drop, used behind every text box. */
class InputBackgroundView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val paint = fillPaint()
    private val path = Path()
    override fun onDraw(c: Canvas) { InputBackgroundDrawable.paint(c, context, paint, path, width.toFloat(), height.toFloat()) }
}

class InputBackgroundDrawable(private val ctx: Context) : android.graphics.drawable.Drawable() {
    private val paint = fillPaint()
    private val path = Path()
    override fun draw(c: Canvas) {
        val r = bounds
        c.save(); c.translate(r.left.toFloat(), r.top.toFloat())
        paint(c, ctx, paint, path, r.width().toFloat(), r.height().toFloat())
        c.restore()
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(cf: android.graphics.ColorFilter?) { paint.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT

    companion object {
        fun paint(c: Canvas, ctx: Context, paint: Paint, path: Path, w: Float, h: Float) {
            val d = ctx.dp(1f)
            Scrap.quad(path, 3 * d, 3 * d, w - 6 * d, h - 6 * d, 1.8f * d, Random(41))
            Scrap.layered(c, path, paint, WHITE, BLACK, 3 * d, BLACK, 3 * d, 3 * d)
        }
    }
}

/** Torn black card with a white rim, lying on a scrap of the theme colour. */
class DialogBackgroundView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val paint = fillPaint()
    private val path = Path()

    override fun onDraw(c: Canvas) {
        val d = context.dp(1f)
        val w = width.toFloat(); val h = height.toFloat()
        val accent = Prefs(context).colors.main
        Scrap.torn(path, 6 * d, 6 * d, w - 12 * d, h - 12 * d, 3.5f * d, 34 * d, Random(17))
        Scrap.layered(c, path, paint, BLACK, WHITE, 3 * d, accent, 6 * d, 6 * d)
    }
}

/** One choice in a list: its own little black scrap, a bit crooked, with a thin white rim. */
class ListRowBackgroundView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val paint = fillPaint()
    private val path = Path()
    var seed: Long = 0

    override fun onDraw(c: Canvas) {
        val d = context.dp(1f)
        val w = width.toFloat(); val h = height.toFloat()
        val rnd = Random(seed * 131 + 3)
        val inset = rnd.nextFloat() * 12 * d
        Scrap.quad(path, 5 * d + inset, 5 * d, w - 5 * d - (12 * d - inset), h - 5 * d, 4 * d, rnd)
        Scrap.layered(c, path, paint, BLACK, WHITE, 2 * d, null, 0f, 0f)
    }
}

/** A comic burst that blows up from where you tapped until it fills the screen. */
class PopupShapeView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val paint = fillPaint()
    private val path = Path()
    var color = WHITE
    var cx = 0f
    var cy = 0f
    var seed = 0L
    /** 0 = a dot, 1 = big enough to cover the whole screen. */
    var progress = 0f
    var angle = 0f

    override fun onDraw(c: Canvas) {
        if (progress <= 0f) return
        // the burst's dents must clear the farthest corner of the screen
        val far = maxOf(hypot(cx, cy), hypot(width - cx, cy), hypot(cx, height - cy), hypot(width - cx, height - cy))
        val inner = far * 1.1f * progress
        Scrap.burst(path, cx, cy, inner * 1.6f, inner, 11, angle, Random(seed))
        paint.style = Paint.Style.FILL; paint.color = color
        c.drawPath(path, paint)
    }
}

/** Panel with a torn top edge sitting on a strip of the theme colour (the attach panel). */
class TornPanelView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {
    private val paint = fillPaint()
    private val path = Path()
    var fill = BLACK
        set(v) { field = v; invalidate() }
    var under = WHITE
        set(v) { field = v; invalidate() }

    override fun onDraw(c: Canvas) {
        val d = context.dp(1f)
        val w = width.toFloat(); val h = height.toFloat()
        // the strip underneath peeks out above the panel, tilted the other way
        c.save(); c.rotate(-2.5f, w / 2, 14 * d)
        Scrap.torn(path, -20 * d, 4 * d, w + 20 * d, h + 40 * d, 4 * d, 26 * d, Random(5), topOnly = true)
        paint.style = Paint.Style.FILL; paint.color = under; c.drawPath(path, paint)
        c.restore()
        Scrap.torn(path, -10 * d, 16 * d, w + 10 * d, h + 20 * d, 5 * d, 30 * d, Random(9), topOnly = true)
        paint.color = fill; c.drawPath(path, paint)
    }
}

/** Draws any of these shape views as a background that sizes to its content. */
class ViewDrawable(private val view: View) : android.graphics.drawable.Drawable() {
    override fun draw(c: Canvas) {
        val r = bounds
        if (view.width != r.width() || view.height != r.height()) {
            view.measure(View.MeasureSpec.makeMeasureSpec(r.width(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(r.height(), View.MeasureSpec.EXACTLY))
            view.layout(0, 0, r.width(), r.height())
        }
        c.save(); c.translate(r.left.toFloat(), r.top.toFloat()); view.draw(c); c.restore()
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}
