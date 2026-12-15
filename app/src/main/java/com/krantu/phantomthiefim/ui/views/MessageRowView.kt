package com.krantu.phantomthiefim.ui.views

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.format.DateFormat
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.krantu.phantomthiefim.Addresses
import com.krantu.phantomthiefim.R
import com.krantu.phantomthiefim.data.Box
import com.krantu.phantomthiefim.data.MessageItem
import com.krantu.phantomthiefim.ui.Cord
import com.krantu.phantomthiefim.ui.Links
import com.krantu.phantomthiefim.ui.draw.BLACK
import com.krantu.phantomthiefim.ui.draw.Fonts
import com.krantu.phantomthiefim.ui.draw.Scrap
import com.krantu.phantomthiefim.ui.draw.Snapshot
import com.krantu.phantomthiefim.ui.draw.WHITE
import com.krantu.phantomthiefim.ui.draw.dp
import com.krantu.phantomthiefim.ui.draw.either
import com.krantu.phantomthiefim.ui.draw.f
import com.krantu.phantomthiefim.ui.draw.fillPaint
import com.krantu.phantomthiefim.ui.draw.tag
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.Random
import kotlin.math.hypot

/**
 * One message in a conversation: a speech scrap (black for theirs, white for yours) with its
 * point aimed at the sender, pictures cut out the same way, a time tag, a date strip at the
 * start of each day, and a stretch of the cord that links the whole conversation.
 */
class MessageRowView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    /** What to show: set everything, then call [bind]. */
    class Spec(
        val msg: MessageItem,
        val newDate: Boolean,
        val showTime: Boolean,
        val jitterSeed: Long,
        val images: List<Bitmap?>,          // one per attachment; null = not loaded yet / not an image
        val playable: List<Boolean>,
        val avatar: Bitmap?,
        val darker: Int,
        val accent: Int,
        val sunday: Int,
        val saturday: Int,
        val showReactions: Boolean,
    )

    private val paint = fillPaint()
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val cordPath = Path()
    private val font = Fonts.alegreya(ctx)
    private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font; textSize = resources.getDimension(R.dimen.font_size) }
    private val timeText = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font; textSize = ctx.dp(10.5f) }
    private val dateText = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font; textSize = ctx.dp(13f) }
    private val dayText = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font; textSize = ctx.dp(10f) }
    private val stampText = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = ctx.dp(14f) }
    private val weekday = SimpleDateFormat("EE", Locale.getDefault())

    private val iconExcl = ContextCompat.getDrawable(ctx, R.drawable.exclamation_icon)
    private val iconQ = ContextCompat.getDrawable(ctx, R.drawable.question_icon)
    private val iconEQ = ContextCompat.getDrawable(ctx, R.drawable.message_exclamationquestion)
    private val iconError = ContextCompat.getDrawable(ctx, R.drawable.error_icon)
    private val iconSending = ContextCompat.getDrawable(ctx, R.drawable.sending)
    private val playIcon = ContextCompat.getDrawable(ctx, R.drawable.play_icon_small_100)

    private val d = ctx.dp(1f)
    private val padX = 13 * d
    private val padY = 8 * d
    private val bannerH = 38 * d

    var spec: Spec? = null; private set
    private var layout: StaticLayout? = null
    private var rowH = 0
    private var contentTop = 0f
    private var left = 0f
    private var right = 0f
    private var avatarX = 0f
    private var avatarY = 0f
    private val pictures = mutableListOf<Pair<Bitmap, Boolean>>()

    /** Where the cord passes through this row (behind the sender's snapshot, or your bubble's point). */
    var anchorX = 0f; private set
    var anchorY = 0f; private set
    /** This row's stretch of the cord, worked out across all rows by [Cord.compute]. */
    var cord: Cord.Seg? = null

    /** Hit areas, for taps. */
    val imageRects = mutableListOf<RectF>()
    val bubbleRect = RectF()

    /** Links in the text, each with the box it covers on every line it crosses (in text coordinates). */
    private class LinkBox(val link: Links.Link, val box: RectF, val baseline: Float)
    private val linkBoxes = mutableListOf<LinkBox>()
    private var pressedLink: Links.Link? = null

    private var spin = 0f
    val rowHeight: Int get() = rowH

    /** Lay out for a given row width; returns the height the row needs. */
    fun bind(s: Spec, rowWidth: Int): Int {
        spec = s
        val w = rowWidth.toFloat()
        val incoming = s.msg.incoming
        val rnd = Random(s.jitterSeed * 31 + 5)
        val nudge = rnd.f(0f, 10 * d)
        val side = 10 * d
        contentTop = (if (s.newDate) bannerH else 4 * d) + (if (s.showTime) 15 * d else 4 * d)
        left = if (incoming) side + 66 * d + nudge else side + 56 * d
        right = if (incoming) w - side - 36 * d else w - side - 18 * d - nudge
        var y = contentTop

        // pictures first, stacked
        imageRects.clear(); pictures.clear()
        s.images.forEachIndexed { i, b ->
            if (b == null) return@forEachIndexed
            val x = if (incoming) left else right - b.width
            imageRects += RectF(x, y, x + b.width, y + b.height)
            pictures += b to s.playable.getOrElse(i) { false }
            y += b.height + 12 * d
        }

        // then the text
        val typed = s.msg.body?.trim().orEmpty()
        val files = s.msg.attachments.filter { !it.isImage && !it.isVideo }
        val fileLines = files.map { a -> when {
            a.isAudio -> "\uD83D\uDD0A Audio clip"
            a.mime.contains("vcard") -> "\uD83D\uDC64 Contact card" + (a.name?.substringBeforeLast('.')?.let { ": $it" } ?: "")
            else -> "\uD83D\uDCCE " + (a.name ?: "Attachment")
        } }
        val body = (listOf(typed).filter { it.isNotEmpty() } + fileLines).joinToString("\n")
        contentDescription = describe(s, typed, files.size)
        layout = null; bubbleRect.setEmpty(); linkBoxes.clear(); pressedLink = null
        if (body.isNotEmpty()) {
            tp.color = if (incoming) WHITE else BLACK
            val maxText = (right - left - padX * 2).toInt().coerceAtLeast(60)
            val l = StaticLayout.Builder.obtain(body, 0, body.length, tp, maxText)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).build()
            var lw = 0f
            for (i in 0 until l.lineCount) lw = maxOf(lw, l.getLineWidth(i))
            val bw = maxOf(lw + padX * 2, 62 * d)
            val bx = if (incoming) left else right - bw
            bubbleRect.set(bx, y, bx + bw, y + l.height + padY * 2)
            layout = l
            for (k in Links.find(typed)) addLinkBoxes(l, k)
            var at = if (typed.isEmpty()) 0 else typed.length + 1
            files.forEachIndexed { i, a ->
                val line = fileLines[i]
                addLinkBoxes(l, Links.Link(at, at + line.length, line, a.uri, Links.Kind.FILE, a.mime))
                at += line.length + 1
            }
            y = bubbleRect.bottom
        } else if (imageRects.isNotEmpty()) y -= 12 * d

        var bottom = y
        if (incoming) {
            avatarX = side + 28 * d + nudge * 0.4f
            avatarY = contentTop + 20 * d
            bottom = maxOf(bottom, avatarY + 28 * d)
            anchorX = avatarX; anchorY = avatarY
        } else {
            val ref = if (!bubbleRect.isEmpty) bubbleRect else imageRects.lastOrNull()
            anchorX = (ref?.right ?: right) + 8 * d
            anchorY = (ref?.top ?: contentTop) + 18 * d
        }
        rowH = (bottom + 16 * d).toInt()
        requestLayout(); invalidate()
        return rowH
    }

    /** What a screen reader says for this message. */
    private fun describe(s: Spec, text: String, files: Int): String = buildString {
        append(if (s.msg.incoming) "Received" else "Sent")
        append(", ").append(DateFormat.getTimeFormat(context).format(s.msg.date))
        val pics = s.images.count { it != null }
        if (pics > 0) append(", ").append(if (pics == 1) "a picture" else "$pics pictures")
        if (files > 0) append(", ").append(if (files == 1) "an attachment" else "$files attachments")
        if (s.msg.box == Box.FAILED) append(", not sent")
        if (text.isNotEmpty()) append(": ").append(text)
    }

    private fun addLinkBoxes(l: Layout, k: Links.Link) {
        val first = l.getLineForOffset(k.start); val last = l.getLineForOffset(k.end - 1)
        for (line in first..last) {
            val a = if (line == first) l.getPrimaryHorizontal(k.start) else l.getLineLeft(line)
            val b = if (line == last && k.end < l.getLineEnd(line)) l.getPrimaryHorizontal(k.end) else l.getLineRight(line)
            linkBoxes += LinkBox(k, RectF(minOf(a, b), l.getLineTop(line).toFloat(), maxOf(a, b), l.getLineBottom(line).toFloat()),
                l.getLineBaseline(line).toFloat())
        }
    }

    /** The link under a touch at ([x], [y]) in this view, if any: a direct hit first, then a near miss. */
    fun linkAt(x: Float, y: Float): Links.Link? {
        if (linkBoxes.isEmpty()) return null
        val lx = x - bubbleRect.left - padX; val ly = y - bubbleRect.top - padY
        fun near(r: RectF, slop: Float) = lx >= r.left - slop && lx <= r.right + slop && ly >= r.top - slop && ly <= r.bottom + slop
        return (linkBoxes.firstOrNull { near(it.box, 0f) } ?: linkBoxes.firstOrNull { near(it.box, 7 * d) })?.link
    }

    /** Lights up [link] while a finger is on it (null to clear). */
    fun press(link: Links.Link?) {
        if (link !== pressedLink) { pressedLink = link; invalidate() }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), rowH)
    }

    override fun onDraw(c: Canvas) {
        val s = spec ?: return
        val ctx = context
        val incoming = s.msg.incoming
        val seed = s.jitterSeed

        cord?.let { drawCord(c, s, it) }
        if (s.newDate) drawDateStrip(c, s)

        // Pictures, each cut out with a crooked edge
        pictures.forEachIndexed { i, (b, playable) -> drawPicture(c, b, imageRects[i], incoming, playable, s, seed + i) }

        // Speech scrap
        val l = layout
        if (l != null) {
            ThreadRowView.bubble(path, bubbleRect.left, bubbleRect.top, bubbleRect.right, bubbleRect.bottom, Random(seed * 13 + 1), d, pointLeft = incoming)
            if (incoming) Scrap.layered(c, path, paint, BLACK, WHITE, 2.5f * d, s.darker, 4 * d, 4 * d)
            else Scrap.layered(c, path, paint, WHITE, BLACK, 2.5f * d, BLACK, 4 * d, 4 * d)
            c.save(); c.translate(bubbleRect.left + padX, bubbleRect.top + padY)
            if (linkBoxes.isNotEmpty()) drawLinkMarks(c, s, incoming)
            l.draw(c); c.restore()
        }

        // Sender's snapshot
        if (incoming) Snapshot.draw(c, ctx, paint, avatarX, avatarY, 40 * d, Addresses.key(s.msg.address).hashCode().toLong(), s.avatar, s.accent)

        // Time tag, stuck over the top edge
        if (s.showTime) {
            val time = DateFormat.getTimeFormat(ctx).format(s.msg.date)
            val top = contentTop - 13 * d
            if (incoming) c.tag(ctx, time, left + 6 * d, top, timeText, paint, path, WHITE, BLACK, null, BLACK, -4f, seed)
            else {
                val tw = timeText.measureText(time) + 10 * d
                c.tag(ctx, time, right - tw - 8 * d, top, timeText, paint, path, BLACK, WHITE, WHITE, null, 4f, seed)
            }
        }

        // ?, ! or !? popping off their bubble
        if (l != null && incoming) {
            val b = s.msg.body?.trim().orEmpty()
            val icon = when { b.endsWith("!?") || b.endsWith("?!") -> iconEQ; b.endsWith("!") -> iconExcl; b.endsWith("?") -> iconQ; else -> null }
            icon?.let {
                // just off the top corner, over the background, where the dark marks stand out
                val x = (bubbleRect.right - 4 * d).toInt(); val top = (bubbleRect.top - 6 * d).toInt()
                it.setBounds(x, top, x + it.intrinsicWidth, top + it.intrinsicHeight); it.draw(c)
            }
        }

        // Sending / failed mark beside your message
        if (!incoming) {
            val ref = if (!bubbleRect.isEmpty) bubbleRect else imageRects.firstOrNull()
            if (ref != null) {
                val sz = (24 * d).toInt(); val x = (ref.left - 32 * d).toInt(); val y = (ref.top + 4 * d).toInt()
                when (s.msg.box) {
                    Box.FAILED -> iconError?.let { it.setBounds(x, y, x + sz, y + sz); it.draw(c) }
                    Box.OUTBOX, Box.QUEUED -> iconSending?.let {
                        c.save(); c.rotate(spin, x + sz / 2f, y + sz / 2f); it.setBounds(x, y, x + sz, y + sz); it.draw(c); c.restore()
                        spin = (spin + 12f) % 360f; postInvalidateDelayed(33)
                    }
                    else -> {}
                }
            }
        }

        if (s.showReactions && s.msg.reactions.isNotEmpty()) drawStamps(c, s)
    }

    private fun drawPicture(c: Canvas, b: Bitmap, r: RectF, incoming: Boolean, playable: Boolean, s: Spec, seed: Long) {
        Scrap.quad(path, r.left, r.top, r.right, r.bottom, 3 * d, Random(seed * 17 + 3))
        paint.style = Paint.Style.FILL
        c.save(); c.translate(4 * d, 4 * d); paint.color = if (incoming) s.darker else BLACK; c.drawPath(path, paint); c.restore()
        c.save(); c.clipPath(path); c.drawBitmap(b, null, r, bmpPaint); c.restore()
        Scrap.layered(c, path, paint, 0, if (incoming) WHITE else BLACK, 3 * d, null, 0f, 0f)
        if (playable) playIcon?.let {
            val h = (32 * d).toInt(); val cx = r.centerX().toInt(); val cy = r.centerY().toInt()
            it.setBounds(cx - h, cy - h, cx + h, cy + h); it.draw(c)
        }
    }

    /**
     * A slanted stripe of the theme colour under each link, behind the letters; the whole link lights
     * up while pressed. Themes too close to the bubble's colour use the text colour instead.
     */
    private fun drawLinkMarks(c: Canvas, s: Spec, incoming: Boolean) {
        val bubble = if (incoming) BLACK else WHITE
        val accent = ColorUtils.setAlphaComponent(s.accent, 255)
        val ink = if (ColorUtils.calculateContrast(accent, bubble) >= 2.0) accent else if (incoming) WHITE else BLACK
        paint.style = Paint.Style.FILL
        for (lb in linkBoxes) {
            val r = lb.box
            if (lb.link === pressedLink) {
                paint.color = ColorUtils.setAlphaComponent(ink, 0x70)
                c.drawRect(r.left - 2 * d, r.top, r.right + 2 * d, r.bottom, paint)
            }
            val top = lb.baseline + 1.5f * d; val bot = lb.baseline + 4f * d
            path.reset()
            path.moveTo(r.left - 1 * d, top + 0.6f * d); path.lineTo(r.right + 2 * d, top - 0.6f * d)
            path.lineTo(r.right + 1 * d, bot - 0.4f * d); path.lineTo(r.left - 2 * d, bot + 0.4f * d); path.close()
            paint.color = ink; c.drawPath(path, paint)
        }
    }

    /** The cord: a thick black lightning bolt with a coloured drop, jagging between messages. */
    private fun drawCord(c: Canvas, s: Spec, seg: Cord.Seg) {
        if (seg.above == null && seg.below == null) return
        cordPath.reset()
        if (seg.above != null) {
            cordPath.moveTo(seg.above.x, seg.above.y)
            jag(seg.above.x, seg.above.y, anchorX, anchorY, seg.above.seed)
        } else cordPath.moveTo(anchorX, anchorY)
        seg.below?.let { jag(anchorX, anchorY, it.x, it.y, it.seed) }
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 7 * d
        paint.strokeJoin = Paint.Join.MITER; paint.strokeMiter = 5f; paint.strokeCap = Paint.Cap.BUTT
        c.save(); c.translate(4 * d, 4 * d); paint.color = s.darker; c.drawPath(cordPath, paint); c.restore()
        paint.color = BLACK; c.drawPath(cordPath, paint)
        paint.style = Paint.Style.FILL
    }

    /** Adds a line to [cordPath] that overshoots, doubles back and carries on, like a lightning bolt. */
    private fun jag(x0: Float, y0: Float, x1: Float, y1: Float, seed: Long) {
        val dx = x1 - x0; val dy = y1 - y0
        val len = hypot(dx, dy)
        val n = if (len > 170 * d) 2 else 1
        val rnd = Random(seed * 7 + 11)
        val flip = if (rnd.nextBoolean()) 1f else -1f
        for (k in 1..n) {
            val out = flip * rnd.f(5f, 8f) * d; val back = minOf(len * 0.08f, 9 * d)
            val nx = -dy / len * out; val ny = dx / len * out
            val ux = dx / len * back; val uy = dy / len * back
            val u = (k - 0.5f) / n
            val mx = x0 + dx * u; val my = y0 + dy * u
            cordPath.lineTo(mx + ux + nx, my + uy + ny)
            cordPath.lineTo(mx - ux - nx, my - uy - ny)
        }
        cordPath.lineTo(x1, y1)
    }

    /** A torn black strip across the screen with the day's date ticket pinned in the middle. */
    private fun drawDateStrip(c: Canvas, s: Spec) {
        val ctx = context
        val w = width.toFloat()
        val cal = Calendar.getInstance().apply { timeInMillis = s.msg.date }
        val daySeed = cal.get(Calendar.YEAR) * 400L + cal.get(Calendar.DAY_OF_YEAR)
        val rnd = Random(daySeed)
        val cy = 19 * d
        c.save(); c.rotate(rnd.f(-1.5f, 1.5f), w / 2, cy)
        Scrap.torn(path, 18 * d, cy - 3.5f * d, w - 18 * d, cy + 3.5f * d, 1.5f * d, 22 * d, rnd)
        Scrap.layered(c, path, paint, BLACK, null, 0f, s.darker, 0f, 3 * d)
        val date = "${cal.get(Calendar.MONTH) + 1}/${cal.get(Calendar.DAY_OF_MONTH)}"
        val day = weekday.format(cal.time).take(2)
        val dateW = dateText.measureText(date) + 12 * d; val dayW = dayText.measureText(day) + 7 * d
        val x0 = w / 2 - (dateW + 3 * d + dayW) / 2
        c.tag(ctx, date, x0, cy - 11 * d, dateText, paint, path, WHITE, BLACK, null, BLACK, -3f, daySeed, padX = 6 * d)
        val (chip, ink) = when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.SUNDAY -> s.sunday to WHITE
            Calendar.SATURDAY -> s.saturday to WHITE
            else -> BLACK to WHITE
        }
        c.tag(ctx, day, x0 + dateW + 3 * d, cy - 8 * d, dayText, paint, path, chip, ink, WHITE, null, 6f, daySeed + 1,
            padX = 3.5f * d, padY = 1.5f * d)
        c.restore()
    }

    /** Reactions from other phones ("Loved ..."), drawn as little stamps on the bubble's corner. */
    private fun drawStamps(c: Canvas, s: Spec) {
        val incoming = s.msg.incoming
        val ref = if (!bubbleRect.isEmpty) bubbleRect else imageRects.lastOrNull() ?: return
        var cx = if (incoming) ref.right - 6 * d else ref.left + 6 * d
        val cy = ref.bottom - 2 * d
        s.msg.reactions.take(4).forEachIndexed { i, r ->
            val rnd = Random(s.jitterSeed * 5 + i)
            c.save(); c.rotate(rnd.either(6f, 14f), cx, cy)
            Scrap.burst(path, cx, cy, 15 * d, 11 * d, 7, rnd.f(0f, 50f), rnd)
            Scrap.layered(c, path, paint, if (r.fromMe) WHITE else s.accent, BLACK, 2 * d, null, 0f, 0f)
            c.drawText(r.emoji, cx, cy + 5 * d, stampText)
            c.restore()
            cx += if (incoming) -24 * d else 24 * d
        }
    }
}
