package com.krantu.phantomthiefim.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.krantu.phantomthiefim.Prefs
import com.krantu.phantomthiefim.R
import com.krantu.phantomthiefim.data.Contacts
import com.krantu.phantomthiefim.ui.draw.Fonts
import com.krantu.phantomthiefim.ui.draw.WHITE
import com.krantu.phantomthiefim.ui.draw.dp
import com.krantu.phantomthiefim.ui.views.InputBackgroundView
import com.krantu.phantomthiefim.ui.views.ListRowBackgroundView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Pick one or more people, then open the conversation with them. */
class NewConversationActivity : AppCompatActivity() {

    private val chosen = LinkedHashMap<String, String>()   // number -> label
    private lateinit var input: EditText
    private lateinit var chosenText: TextView
    private val adapter = ContactAdapter()
    private var job: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val c = Prefs(this).colors
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(c.dark) }

        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(ImageView(this).apply {
            setBackgroundResource(if (Prefs(this@NewConversationActivity).messengerIcon == 1) R.drawable.sns else R.drawable.header_icon2)
            contentDescription = getString(R.string.app_name); setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(80f).toInt(), dp(60f).toInt()).apply { marginStart = dp(5f).toInt() })
        val field = FrameLayout(this)
        input = EditText(this).apply {
            hint = getString(R.string.to_hint); setTextColor(0xFF000000.toInt()); setHintTextColor(0xFF555555.toInt())
            typeface = Fonts.alegreya(this@NewConversationActivity); textSize = 17f; background = com.krantu.phantomthiefim.ui.views.InputBackgroundDrawable(this@NewConversationActivity)
            setPadding(dp(16f).toInt(), dp(10f).toInt(), dp(12f).toInt(), dp(10f).toInt())
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PERSON_NAME
            imeOptions = EditorInfo.IME_ACTION_DONE; isSingleLine = true
        }
        field.addView(input, FrameLayout.LayoutParams(-1, -2))
        top.addView(field, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6f).toInt() })
        top.addView(ImageView(this).apply {
            setImageResource(R.drawable.send2); contentDescription = getString(R.string.send)
            setOnClickListener { go() }
        }, LinearLayout.LayoutParams(dp(60f).toInt(), dp(37.5f).toInt()).apply { marginStart = dp(5f).toInt(); marginEnd = dp(5f).toInt() })
        root.addView(top, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10f).toInt() })

        chosenText = TextView(this).apply {
            typeface = Fonts.alegreya(this@NewConversationActivity); setTextColor(WHITE); textSize = 16f; rotation = -1.5f
            setPadding(dp(20f).toInt(), dp(6f).toInt(), dp(12f).toInt(), dp(6f).toInt()); visibility = View.GONE
            setOnClickListener { chosen.clear(); refreshChosen() }
        }
        root.addView(chosenText)

        val list = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@NewConversationActivity); adapter = this@NewConversationActivity.adapter
            clipToPadding = false; setPadding(dp(10f).toInt(), dp(8f).toInt(), dp(14f).toInt(), dp(20f).toInt())
        }
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        setupScreen(root)

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = search(s?.toString().orEmpty())
        })
        input.setOnEditorActionListener { _, id, ev ->
            if (id == EditorInfo.IME_ACTION_DONE || ev?.keyCode == KeyEvent.KEYCODE_ENTER) { addTyped(); true } else false
        }
        search("")
        input.requestFocus()
    }

    private fun search(q: String) {
        job?.cancel()
        job = lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) { Contacts.search(this@NewConversationActivity, q) }
            adapter.submit(res)
        }
    }

    private fun looksLikeNumber(s: String) = s.count { it.isDigit() } >= 3 && s.all { it.isDigit() || it in "+-() .#*" }

    private fun addTyped(): Boolean {
        val t = input.text.toString().trim()
        if (looksLikeNumber(t)) { chosen[t] = t; input.setText(""); refreshChosen(); return true }
        return false
    }

    private fun refreshChosen() {
        chosenText.visibility = if (chosen.isEmpty()) View.GONE else View.VISIBLE
        chosenText.text = "To: " + chosen.values.joinToString(", ") + "   ✕"
    }

    private fun go() {
        addTyped()
        if (chosen.isEmpty()) return
        val i = Intent(this, ConversationActivity::class.java).putExtra(ConversationActivity.EXTRA_ADDRESSES, chosen.keys.toTypedArray())
        intent.getStringExtra(Intent.EXTRA_TEXT)?.let { i.putExtra("sms_body", it) }
        // one picture or several, handed on to the chat
        @Suppress("DEPRECATION")
        val streams: List<Uri> = runCatching { intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM) }.getOrNull()
            ?: listOfNotNull(runCatching { intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) }.getOrNull())
        if (streams.size == 1) { i.action = Intent.ACTION_SEND; i.putExtra(Intent.EXTRA_STREAM, streams[0]) }
        if (streams.size > 1) { i.action = Intent.ACTION_SEND_MULTIPLE; i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(streams)) }
        if (streams.isNotEmpty()) i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(i)
        finish()
    }

    private inner class ContactAdapter : RecyclerView.Adapter<ContactAdapter.VH>() {
        private var items: List<Pair<String, String>> = emptyList()
        fun submit(l: List<Pair<String, String>>) { items = l; notifyDataSetChanged() }
        override fun getItemCount() = items.size

        inner class VH(val frame: FrameLayout, val bg: ListRowBackgroundView, val name: TextView, val num: TextView) : RecyclerView.ViewHolder(frame)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val ctx = parent.context
            val f = FrameLayout(ctx).apply { layoutParams = RecyclerView.LayoutParams(-1, -2) }
            val bg = ListRowBackgroundView(ctx)
            f.background = com.krantu.phantomthiefim.ui.views.ViewDrawable(bg)
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(32f).toInt(), dp(12f).toInt(), dp(22f).toInt(), dp(12f).toInt()) }
            val name = TextView(ctx).apply { typeface = Fonts.alegreya(ctx); setTextColor(WHITE); textSize = 18f }
            val num = TextView(ctx).apply { typeface = Fonts.alegreya(ctx); setTextColor(0xFFBBBBBB.toInt()); textSize = 14f }
            col.addView(name); col.addView(num)
            f.addView(col)
            return VH(f, bg, name, num)
        }

        override fun onBindViewHolder(h: VH, pos: Int) {
            val (name, num) = items[pos]
            h.name.text = name; h.num.text = num
            h.bg.seed = num.hashCode().toLong()
            h.frame.invalidate()
            h.frame.setOnClickListener {
                chosen[num] = name; input.setText(""); refreshChosen()
            }
        }
    }
}
