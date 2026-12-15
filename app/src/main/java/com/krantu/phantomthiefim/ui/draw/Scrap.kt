package com.krantu.phantomthiefim.ui.draw

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import java.util.Random
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/*
 * The app's shape kit. Everything on screen is a "scrap": a piece of paper cut by hand,
 * so its corners are a little off and its edges may be torn. Each scrap is drawn in up to
 * three layers: a solid offset shadow, the fill, and a rim. Shapes come from a seed, so the
 * same message or contact always gets the same scrap, but no two look alike.
 */

fun Random.f(a: Float, b: Float) = a + (b - a) * nextFloat()

/** Plus or minus somewhere between [a] and [b]. */
fun Random.either(a: Float, b: Float) = f(a, b) * (if (nextBoolean()) 1f else -1f)

object Scrap {

    /** A rectangle cut out by hand: each corner nudged by up to [j]. */
    fun quad(p: Path, l: Float, t: Float, r: Float, b: Float, j: Float, rnd: Random): Path {
        p.reset()
        p.moveTo(l + rnd.f(-j, j), t + rnd.f(-j, j))
        p.lineTo(r + rnd.f(-j, j), t + rnd.f(-j, j))
        p.lineTo(r + rnd.f(-j, j), b + rnd.f(-j, j))
        p.lineTo(l + rnd.f(-j, j), b + rnd.f(-j, j))
        p.close()
        return p
    }

    /** A rectangle with torn edges: every [step] or so the edge kinks in or out by up to [j]. */
    fun torn(p: Path, l: Float, t: Float, r: Float, b: Float, j: Float, step: Float, rnd: Random, topOnly: Boolean = false): Path {
        p.reset()
        val corners = floatArrayOf(l, t, r, t, r, b, l, b)
        for (k in 0 until 4) {
            val x0 = corners[k * 2]; val y0 = corners[k * 2 + 1]
            val x1 = corners[(k * 2 + 2) % 8]; val y1 = corners[(k * 2 + 3) % 8]
            val cj = if (topOnly) 0f else j * 0.6f
            if (k == 0) p.moveTo(x0 + rnd.f(-cj, cj), y0 + rnd.f(-cj, cj))
            val tornEdge = !topOnly || k == 0
            if (tornEdge) {
                val len = hypot(x1 - x0, y1 - y0)
                val n = max(1, ceil(len / step).toInt())
                // unit normal of this edge
                val nx = -(y1 - y0) / len; val ny = (x1 - x0) / len
                for (s in 1 until n) {
                    val u = (s + rnd.f(-0.3f, 0.3f)) / n
                    val off = rnd.f(-j, j)
                    p.lineTo(x0 + (x1 - x0) * u + nx * off, y0 + (y1 - y0) * u + ny * off)
                }
            }
            if (k < 3) p.lineTo(x1 + rnd.f(-cj, cj), y1 + rnd.f(-cj, cj))
        }
        p.close()
        return p
    }

    /** Shadow, fill and rim, in that order. Pass null to skip a layer. */
    fun layered(c: Canvas, path: Path, paint: Paint, fill: Int, rim: Int?, rimWidth: Float, shadow: Int?, dx: Float, dy: Float) {
        val oldStyle = paint.style; val oldW = paint.strokeWidth; val oldJoin = paint.strokeJoin
        paint.style = Paint.Style.FILL
        if (shadow != null) {
            c.save(); c.translate(dx, dy); paint.color = shadow; c.drawPath(path, paint); c.restore()
        }
        paint.color = fill; c.drawPath(path, paint)
        if (rim != null && rimWidth > 0f) {
            paint.style = Paint.Style.STROKE; paint.strokeWidth = rimWidth
            paint.strokeJoin = Paint.Join.MITER; paint.strokeMiter = 6f
            paint.color = rim; c.drawPath(path, paint)
        }
        paint.style = oldStyle; paint.strokeWidth = oldW; paint.strokeJoin = oldJoin
    }

    /** A star with [points] spikes of uneven length, like a comic "pow". */
    fun burst(p: Path, cx: Float, cy: Float, outer: Float, inner: Float, points: Int, angleDeg: Float, rnd: Random): Path {
        p.reset()
        val n = points * 2
        for (k in 0 until n) {
            val a = Math.toRadians((angleDeg + k * 360.0 / n)).toFloat()
            val r = if (k % 2 == 0) outer * rnd.f(0.82f, 1.08f) else inner * rnd.f(0.9f, 1.1f)
            val x = cx + cos(a) * r; val y = cy + sin(a) * r
            if (k == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
        return p
    }
}

/**
 * A label on its own scrap: text on a tilted, slightly crooked card with a solid drop.
 * [x] and [y] are the card's top-left before it is tilted; returns the card's width.
 */
fun Canvas.tag(
    ctx: Context, text: String, x: Float, y: Float, textPaint: Paint, paint: Paint, path: Path,
    fill: Int, ink: Int, rim: Int?, shadow: Int?, angle: Float, seed: Long,
    padX: Float = ctx.dp(5f), padY: Float = ctx.dp(2.5f),
): Float {
    val fm = textPaint.fontMetrics
    val tw = textPaint.measureText(text)
    val w = tw + padX * 2; val h = (fm.descent - fm.ascent) + padY * 2
    save()
    rotate(angle, x + w / 2, y + h / 2)
    Scrap.quad(path, x, y, x + w, y + h, ctx.dp(1.3f), Random(seed))
    Scrap.layered(this, path, paint, fill, rim, ctx.dp(1.5f), shadow, ctx.dp(2f), ctx.dp(2f))
    val oldAlign = textPaint.textAlign; val oldColor = textPaint.color
    textPaint.textAlign = Paint.Align.LEFT; textPaint.color = ink
    drawText(text, x + padX, y + padY - fm.ascent, textPaint)
    textPaint.textAlign = oldAlign; textPaint.color = oldColor
    restore()
    return w
}

/**
 * Contact portraits: a tilted snapshot with a white border (thicker at the bottom), a black
 * drop behind it and a strip of coloured tape across the top.
 */
object Snapshot {
    private val m = Matrix()
    private val pic = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val rect = RectF()

    fun draw(c: Canvas, ctx: Context, paint: Paint, cx: Float, cy: Float, size: Float, seed: Long, photo: Bitmap?, tape: Int) {
        val rnd = Random(seed * 31 + 7)
        val angle = rnd.either(3f, 8f)
        if (com.krantu.phantomthiefim.data.Contacts.isSilhouette(photo)) {
            // no photo: the silhouette art on its own, a little bigger than a snapshot and barely tilted
            val half = size * 0.68f
            rect.set(cx - half, cy - half, cx + half, cy + half)
            c.save(); c.rotate(angle * 0.4f, cx, cy)
            pic.shader = null; c.drawBitmap(com.krantu.phantomthiefim.data.Contacts.silhouette(ctx), null, rect, pic)
            c.restore()
            return
        }
        val half = size / 2
        val border = size * 0.08f
        val j = size * 0.025f
        c.save()
        c.rotate(angle, cx, cy)
        Scrap.quad(path, cx - half, cy - half, cx + half, cy + half, j, rnd)
        Scrap.layered(c, path, paint, WHITE, null, 0f, BLACK, size * 0.07f, size * 0.07f)
        // the photo, cropped square to fill the window
        rect.set(cx - half + border, cy - half + border, cx + half - border, cy + half - border * 2.2f)
        if (photo != null) {
            val s = BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val scale = max(rect.width() / photo.width, rect.height() / photo.height)
            m.reset(); m.postScale(scale, scale)
            m.postTranslate(rect.centerX() - photo.width * scale / 2, rect.centerY() - photo.height * scale / 2)
            s.setLocalMatrix(m); pic.shader = s
            c.drawRect(rect, pic)
        } else {
            paint.style = Paint.Style.FILL; paint.color = 0xFF222222.toInt(); c.drawRect(rect, paint)
        }
        // tape
        val tw = size * 0.46f; val th = size * 0.15f
        val tx = cx + rnd.f(-size * 0.2f, size * 0.05f); val ty = cy - half
        c.save(); c.rotate(rnd.either(10f, 22f), tx, ty)
        Scrap.quad(path, tx - tw / 2, ty - th / 2, tx + tw / 2, ty + th / 2, size * 0.015f, rnd)
        paint.style = Paint.Style.FILL; paint.color = androidx.core.graphics.ColorUtils.blendARGB(tape, WHITE, 0.45f)
        c.drawPath(path, paint)
        c.restore()
        c.restore()
    }

    /** The snapshot as a bitmap, for notifications. */
    fun render(ctx: Context, photo: Bitmap?, tape: Int, seed: Long): Bitmap {
        val px = ctx.dp(64f).toInt()
        val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        draw(Canvas(out), ctx, fillPaint(), px * 0.47f, px * 0.5f, px * 0.72f, seed, photo, tape)
        return out
    }
}
