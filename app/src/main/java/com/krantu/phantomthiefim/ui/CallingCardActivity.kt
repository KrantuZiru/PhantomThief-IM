package com.krantu.phantomthiefim.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.krantu.phantomthiefim.Prefs
import com.krantu.phantomthiefim.R
import com.krantu.phantomthiefim.ui.draw.BLACK
import com.krantu.phantomthiefim.ui.draw.Fonts
import com.krantu.phantomthiefim.ui.draw.WHITE
import com.krantu.phantomthiefim.ui.draw.dp
import com.krantu.phantomthiefim.ui.draw.shape
import com.krantu.phantomthiefim.ui.views.InputBackgroundView
import java.io.File
import kotlin.random.Random

/**
 * Calling-card maker: type a message and it's rendered as a cut-out "ransom note" card
 * (each letter on its own tilted scrap), ready to send as a picture.
 */
class CallingCardActivity : AppCompatActivity() {

    private lateinit var preview: ImageView
    private lateinit var input: EditText
    private var seed = Random.nextInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val c = Prefs(this).colors
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(c.dark); gravity = Gravity.CENTER_HORIZONTAL }

        preview = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; contentDescription = getString(R.string.calling_card); setOnClickListener { seed = Random.nextInt(); render() } }
        root.addView(preview, LinearLayout.LayoutParams(-1, 0, 1f).apply { setMargins(dp(12f).toInt(), dp(16f).toInt(), dp(12f).toInt(), dp(8f).toInt()) })
        root.addView(TextView(this).apply {
            text = "Tap the card to reshuffle the letters"; typeface = Fonts.alegreya(this@CallingCardActivity); setTextColor(WHITE); textSize = 14f; gravity = Gravity.CENTER
        })

        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val field = FrameLayout(this)
        input = EditText(this).apply {
            hint = getString(R.string.card_hint); setTextColor(BLACK); setHintTextColor(0xFF555555.toInt()); background = com.krantu.phantomthiefim.ui.views.InputBackgroundDrawable(this@CallingCardActivity)
            typeface = Fonts.alegreya(this@CallingCardActivity); textSize = 17f; maxLines = 4
            setPadding(dp(16f).toInt(), dp(10f).toInt(), dp(12f).toInt(), dp(10f).toInt())
            setText(intent.getStringExtra("text").orEmpty().ifBlank { "Expect me at midnight" })
        }
        field.addView(input, FrameLayout.LayoutParams(-1, -2))
        bar.addView(field, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(ImageView(this).apply {
            setImageResource(R.drawable.send2); contentDescription = getString(R.string.send); setOnClickListener { finishWithCard() }
        }, LinearLayout.LayoutParams(dp(60f).toInt(), dp(37.5f).toInt()).apply { marginStart = dp(5f).toInt(); marginEnd = dp(5f).toInt() })
        root.addView(bar, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(10f).toInt(), dp(8f).toInt(), dp(4f).toInt(), dp(10f).toInt()) })

        setContentView(root)
        setupScreen(root)
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = render()
        })
        render()
    }

    private fun render() { preview.setImageBitmap(Card.draw(this, input.text.toString(), seed, Prefs(this).colors.main)) }

    private fun finishWithCard() {
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        val accent = Prefs(this).colors.main
        lifecycleScope.launch {
            val f = withContext(Dispatchers.IO) {
                val bmp = Card.draw(this@CallingCardActivity, text, seed, accent)
                val dir = File(cacheDir, "cards").apply { mkdirs() }
                File(dir, "card_${System.currentTimeMillis()}.jpg").also { f -> f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) } }
            }
            val uri = FileProvider.getUriForFile(this@CallingCardActivity, "$packageName.files", f)
            setResult(RESULT_OK, Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            finish()
        }
    }

    object Card {
        fun draw(ctx: Context, text: String, seed: Int, accent: Int): Bitmap {
            val w = 1080; val h = 720
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val r = Random(seed)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            // card body: accent background, jagged black and white borders
            c.drawColor(BLACK)
            p.color = WHITE
            c.shape(p, 18f, 30f, w - 26f, 14f, w - 12f, h - 34f, 30f, h - 16f)
            p.color = accent
            c.shape(p, 40f, 50f, w - 48f, 36f, w - 34f, h - 56f, 50f, h - 38f)
            // a few dark slashes for texture
            p.color = 0x33000000
            repeat(7) {
                val x = r.nextInt(w).toFloat(); val y = r.nextInt(h).toFloat()
                c.shape(p, x, y, x + 260f, y - 50f, x + 280f, y - 20f, x + 20f, y + 30f)
            }
            val words = text.trim().ifEmpty { " " }.split(Regex("\\s+"))
            val fonts = listOf(Fonts.alegreya(ctx), Typeface.create(Typeface.SERIF, Typeface.BOLD), Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD), Typeface.create(Typeface.MONOSPACE, Typeface.BOLD))
            val tp = Paint(Paint.ANTI_ALIAS_FLAG)
            // Pick and measure every letter, wrap by the real widths, and shrink until every line fits the card
            val maxW = w - 140f
            var size = 120f
            var lines: List<List<List<Glyph>>>
            while (true) {
                val gr = Random(seed * 7919 + 3)
                val planned = words.map { wd -> wd.map { ch -> Glyph.pick(ch, size, gr, fonts, tp) } }
                lines = wrap(planned, size, maxW)
                val widest = lines.maxOf { lineWidth(it, size) }
                if ((lines.size * size * 1.35f <= h - 160f && widest <= maxW) || size < 30f) break
                size *= 0.9f
            }
            var y = (h - lines.size * size * 1.35f) / 2f + size
            for (line in lines) {
                var x = (w - lineWidth(line, size)) / 2f + 8f
                line.forEachIndexed { wi, word ->
                    if (wi > 0) x += size * 0.38f
                    for (g in word) {
                        tp.typeface = g.face; tp.textSize = g.size
                        tp.color = if (g.style == 1) WHITE else if (g.inAccent) accent else BLACK
                        c.save()
                        c.rotate(g.tilt, x + g.width / 2f, y - g.size / 3f)
                        p.color = when (g.style) { 0 -> WHITE; 1 -> BLACK; else -> 0xFFE8E2D0.toInt() }
                        val box = RectF(x - 8f, y - g.size * 0.9f, x + g.width + 8f, y + g.size * 0.22f)
                        c.shape(p, box.left + g.jag[0], box.top, box.right, box.top + g.jag[1], box.right - g.jag[2], box.bottom, box.left, box.bottom - g.jag[3])
                        c.drawText(g.text, x, y, tp)
                        c.restore()
                        x += g.width + 14f
                    }
                }
                y += size * 1.35f
            }
            return bmp
        }

        /** One cut-out letter: its face, size, paper and tilt, chosen once so measuring and drawing agree. */
        private class Glyph(val text: String, val face: Typeface, val size: Float, val style: Int, val inAccent: Boolean,
                            val tilt: Float, val width: Float, val jag: FloatArray) {
            companion object {
                fun pick(ch: Char, size: Float, r: Random, fonts: List<Typeface>, tp: Paint): Glyph {
                    val s = size * (0.85f + r.nextFloat() * 0.35f)
                    val face = fonts[r.nextInt(fonts.size)]
                    val text = ch.toString().let { if (r.nextBoolean()) it.uppercase() else it.lowercase() }
                    tp.typeface = face; tp.textSize = s
                    val style = r.nextInt(3)
                    return Glyph(text, face, s, style, r.nextInt(4) == 0, r.nextFloat() * 16f - 8f, tp.measureText(text),
                        floatArrayOf(r.nextFloat() * 6f, r.nextFloat() * 8f, r.nextFloat() * 6f, r.nextFloat() * 8f))
                }
            }
        }

        private fun wordWidth(word: List<Glyph>) = word.sumOf { (it.width + 14f).toDouble() }.toFloat() - 14f

        /** Width of a line from the left edge of its first letter's paper to the right edge of its last. */
        private fun lineWidth(line: List<List<Glyph>>, size: Float) =
            line.sumOf { wordWidth(it).toDouble() }.toFloat() + (line.size - 1) * (size * 0.38f + 14f) + 16f

        private fun wrap(words: List<List<Glyph>>, size: Float, maxW: Float): List<List<List<Glyph>>> {
            val out = ArrayList<List<List<Glyph>>>()
            var cur = ArrayList<List<Glyph>>()
            for (wd in words) {
                if (cur.isNotEmpty() && lineWidth(cur + listOf(wd), size) > maxW) { out += cur; cur = ArrayList() }
                cur += wd
            }
            if (cur.isNotEmpty()) out += cur
            return out
        }
    }
}
