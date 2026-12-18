package com.krantu.phantomthiefim.ui.views

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.krantu.phantomthiefim.Prefs
import com.krantu.phantomthiefim.R
import com.krantu.phantomthiefim.data.ThreadItem
import com.krantu.phantomthiefim.ui.draw.BLACK
import com.krantu.phantomthiefim.ui.draw.Fonts
import com.krantu.phantomthiefim.ui.draw.Scrap
import com.krantu.phantomthiefim.ui.draw.Snapshot
import com.krantu.phantomthiefim.ui.draw.WHITE
import com.krantu.phantomthiefim.ui.draw.dp
import com.krantu.phantomthiefim.ui.draw.f
import com.krantu.phantomthiefim.ui.draw.fillPaint
import com.krantu.phantomthiefim.ui.draw.tag
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.Random

/**
 * One row of the threads list: the contact's snapshot, a black speech scrap with the latest
 * message, and a date ticket and name tag stuck along the top.
 */
class ThreadRowView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    private val paint = fillPaint()
    private val path = Path()
    private val font = Fonts.alegreya(ctx)
    private val snippetPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font; textSize = resources.getDimension(R.dimen.font_size); color = WHITE }
    private val dateText = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font; textSize = ctx.dp(12.5f) }
    private val dayText = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font; textSize = ctx.dp(10f) }
    private val nameText = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font; textSize = ctx.dp(12.5f) }
    private val weekday = SimpleDateFormat("EE", Locale.getDefault())
    private val cal = Calendar.getInstance()
    private val dagger = ContextCompat.getDrawable(ctx, R.drawable.dagger)

    var thread: ThreadItem? = null
        set(v) {
            field = v; invalidate()
            contentDescription = v?.let { "${it.name}${if (it.read) "" else ", unread"}${if (it.pinned) ", pinned" else ""}: ${it.snippet}" }
        }
    var photo: Bitmap? = null
        set(v) { field = v; invalidate() }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), context.dp(70f).toInt())
    }

    /** How far this row is nudged right, so the list looks pinned up by hand. */
    val jitter: Float get() = Random((thread?.threadId ?: 0L) * 977 + 1).f(0f, context.dp(14f))

    override fun onDraw(c: Canvas) {
        val t = thread ?: return
        val ctx = context
        val d = ctx.dp(1f)
        val prefs = Prefs(ctx)
        val colors = prefs.colors
        val w = width.toFloat()
        val rnd = Random(t.threadId * 7919 + 13)
        c.save()
        c.translate(jitter, 0f)
        val avail = w - jitter

        // Speech scrap with the latest message, its point aimed at the snapshot
        val snippet = t.match?.let { around(t.snippet.replace('\n', ' '), it) } ?: t.snippet.replace('\n', ' ')
        val l = 68 * d; val top = 28 * d; val bottom = 62 * d
        val padX = 13 * d
        val maxText = (avail - 14 * d - l - padX * 2).coerceAtLeast(20 * d)
        val shown = TextUtils.ellipsize(snippet, snippetPaint, maxText, TextUtils.TruncateAt.END).toString()
        val r = l + maxOf(snippetPaint.measureText(shown) + padX * 2, 78 * d)
        bubble(path, l, top, r, bottom, rnd, d)
        Scrap.layered(c, path, paint, BLACK, WHITE, 2.5f * d, colors.darker, 4 * d, 4 * d)
        val fm = snippetPaint.fontMetrics
        val base = (top + bottom) / 2 - (fm.ascent + fm.descent) / 2
        c.drawText(shown, l + padX, base, snippetPaint)
        // Search result: the matching words in black on a white strip
        val at = t.match?.let { shown.indexOf(it, ignoreCase = true) } ?: -1
        if (at >= 0) {
            val x0 = l + padX + snippetPaint.measureText(shown, 0, at)
            val x1 = x0 + snippetPaint.measureText(shown, at, at + t.match!!.length)
            paint.color = WHITE
            c.drawRect(x0 - 2 * d, base + fm.ascent * 0.92f, x1 + 2 * d, base + fm.descent, paint)
            snippetPaint.color = BLACK
            c.drawText(shown, at, at + t.match.length, x0, base, snippetPaint)
            snippetPaint.color = WHITE
        }

        Snapshot.draw(c, ctx, paint, 34 * d, 38 * d, 44 * d, t.threadId, photo, colors.main)

        // Date ticket and a weekday chip (coloured on weekends)
        var x = 62 * d
        if (t.date > 0) { // a contact you haven't texted has no date
            cal.timeInMillis = t.date
            val date = "${cal.get(Calendar.MONTH) + 1}/${cal.get(Calendar.DAY_OF_MONTH)}"
            x += c.tag(ctx, date, x, 6 * d, dateText, paint, path, WHITE, BLACK, null, BLACK, -5f, t.threadId) + 3 * d
            val (chip, chipInk) = when (cal.get(Calendar.DAY_OF_WEEK)) {
                Calendar.SUNDAY -> colors.sunday to WHITE
                Calendar.SATURDAY -> colors.saturday to WHITE
                else -> BLACK to WHITE
            }
            x += c.tag(ctx, weekday.format(cal.time).take(2), x, 9 * d, dayText, paint, path, chip, chipInk, WHITE, null, 7f, t.threadId + 1,
                padX = 3.5f * d, padY = 1.5f * d) + 6 * d
        }

        // Name tag
        var tagEnd = x
        if (prefs.showConvoName) {
            val room = (avail - x - 40 * d).coerceAtLeast(30 * d)
            val name = TextUtils.ellipsize(t.name, TextPaint(nameText), room, TextUtils.TruncateAt.END).toString()
            tagEnd = x + c.tag(ctx, name, x, 4 * d, nameText, paint, path, BLACK, WHITE, WHITE, null, -2.5f, t.threadId + 2,
                padX = 6 * d, padY = 2 * d)
        }

        // Pinned: a dagger stuck in the bubble
        if (t.pinned) dagger?.let {
            val s = (24 * d).toInt()
            val px = (maxOf(r - 20 * d, tagEnd + 4 * d)).toInt(); val py = (2 * d).toInt()
            it.setBounds(px, py, px + s, py + s); it.draw(c)
        }
        c.restore()
    }

    companion object {
        /** Cuts the start off a long message so the matching words are in view. */
        fun around(s: String, match: String): String {
            val i = s.indexOf(match, ignoreCase = true)
            if (i <= 16) return s
            val from = s.indexOf(' ', i - 14).let { if (it in 0 until i) it + 1 else i }
            return "…" + s.substring(from)
        }

        /** A speech scrap with a sharp point on one side (left by default). */
        fun bubble(p: Path, l: Float, t: Float, r: Float, b: Float, rnd: Random, d: Float, pointLeft: Boolean = true) {
            val j = 2.5f * d
            p.reset()
            val tl = floatArrayOf(l + rnd.f(-j, j), t + rnd.f(-j, j))
            val tr = floatArrayOf(r + rnd.f(-j, j), t + rnd.f(-j, j))
            val br = floatArrayOf(r + rnd.f(-j, j), b + rnd.f(-j, j))
            val bl = floatArrayOf(l + rnd.f(-j, j), b + rnd.f(-j, j))
            val upper = t + 7 * d; val lower = minOf(t + 21 * d, b - 5 * d)
            val reach = rnd.f(12f, 16f) * d; val drop = rnd.f(18f, 26f) * d
            p.moveTo(tl[0], tl[1]); p.lineTo(tr[0], tr[1])
            if (!pointLeft) { p.lineTo(r, upper); p.lineTo(r + reach, t + drop); p.lineTo(r, lower) }
            p.lineTo(br[0], br[1]); p.lineTo(bl[0], bl[1])
            if (pointLeft) { p.lineTo(l, lower); p.lineTo(l - reach, t + drop); p.lineTo(l, upper) }
            p.close()
        }
    }
}
