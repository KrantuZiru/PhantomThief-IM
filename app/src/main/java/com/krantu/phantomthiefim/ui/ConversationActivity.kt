package com.krantu.phantomthiefim.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.krantu.phantomthiefim.Addresses
import com.krantu.phantomthiefim.Prefs
import com.krantu.phantomthiefim.R
import com.krantu.phantomthiefim.Scheduler
import com.krantu.phantomthiefim.data.Box
import com.krantu.phantomthiefim.data.Contacts
import com.krantu.phantomthiefim.data.MessageItem
import com.krantu.phantomthiefim.data.MessageStore
import com.krantu.phantomthiefim.databinding.ActivityConversationBinding
import com.krantu.phantomthiefim.mms.Mms
import com.krantu.phantomthiefim.notify.Notifier
import com.krantu.phantomthiefim.sms.MessageEvents
import com.krantu.phantomthiefim.sms.SmsSender
import com.krantu.phantomthiefim.ui.draw.BLACK
import com.krantu.phantomthiefim.ui.draw.dp
import com.krantu.phantomthiefim.ui.views.MessageRowView
import com.krantu.phantomthiefim.widget.ThreadsWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Calendar

class ConversationActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_THREAD = "thread_id"
        const val EXTRA_ADDRESSES = "addresses"
        /** A search result: the message to open the chat at, and when it was sent. */
        const val EXTRA_HIT = "hit"
        const val EXTRA_HIT_DATE = "hit_date"
        /** Thread on screen right now: no notification for it. */
        @Volatile var visibleThread: Long = -1L
        private val thumbCache = android.util.LruCache<String, Bitmap>(40)
        private const val PAGE = 300
    }

    private lateinit var b: ActivityConversationBinding
    private lateinit var prefs: Prefs
    private var threadId = -1L
    private var addresses: List<String> = emptyList()
    private val adapter = MessageAdapter()
    private val pending = ArrayList<Uri>()
    private var cameraUri: Uri? = null
    private var loadJob: Job? = null
    private var firstLoad = true
    /** How many of the newest messages are loaded; grows by [PAGE] when you scroll to the top. */
    private var limit = PAGE
    private var moreAvailable = false
    private var loadingOlder = false
    private var hitKey: String? = null
    private var hitDate = 0L
    private val main = Handler(Looper.getMainLooper())

    private val takePicture = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) cameraUri?.let(::addAttachment) }
    private val pickImages = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris -> uris.forEach(::addAttachment) }
    private val makeCard = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r -> r.data?.data?.let(::addAttachment) }

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = scheduleLoad()
    }
    private val onEvent: () -> Unit = { scheduleLoad() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityConversationBinding.inflate(layoutInflater)
        setContentView(b.root)
        prefs = Prefs(this)
        setupScreen(b.root)

        b.messages.layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        b.messages.adapter = adapter
        b.messages.itemAnimator = null
        b.messages.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                val first = (rv.layoutManager as LinearLayoutManager).findFirstVisibleItemPosition()
                if (dy < 0 && moreAvailable && !loadingOlder && first in 0..3) { loadingOlder = true; limit += PAGE; load() }
            }
        })
        b.input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) = updateCounter()
        })

        b.send.setOnClickListener { send() }
        b.clip.setOnClickListener { toggleMedia(true) }
        b.closeMedia.setOnClickListener { toggleMedia(false) }
        b.mmsBack.setOnClickListener { toggleMedia(false) }
        b.mediaCamera.setOnClickListener { toggleMedia(false); openCamera() }
        b.mediaImage.setOnClickListener { toggleMedia(false); pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        b.mediaCard.setOnClickListener { toggleMedia(false); makeCard.launch(Intent(this, CallingCardActivity::class.java).putExtra("text", b.input.text.toString())) }
        b.mediaSchedule.setOnClickListener { toggleMedia(false); scheduleSend() }
        val back = View.OnClickListener { finish() }
        b.headerIM.setOnClickListener(back); b.headerSNS.setOnClickListener(back)

        onBackPressedDispatcher.addCallback(this, mediaBack)
        handleIntent(intent)
    }

    /** Back closes the media picker first. */
    private val mediaBack = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = toggleMedia(false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent) {
        // Already showing a chat (another one is being opened on top): keep what was typed as that chat's draft
        if (threadId >= 0) { prefs.setDraft(threadId, b.input.text.toString()); b.input.setText("") }
        var addrs: List<String> = i.getStringArrayExtra(EXTRA_ADDRESSES)?.toList().orEmpty()
        var tid = i.getLongExtra(EXTRA_THREAD, -1L)
        i.data?.let { uri ->
            if (uri.scheme in listOf("sms", "smsto", "mms", "mmsto")) {
                addrs = Uri.decode(uri.schemeSpecificPart.substringBefore('?')).split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
                uri.getQueryParameterOrNull("body")?.let { b.input.setText(it) }
            }
        }
        (i.getStringExtra("sms_body") ?: i.getStringExtra(Intent.EXTRA_TEXT))?.let { if (b.input.text.isEmpty()) b.input.setText(it) }
        if (i.action == Intent.ACTION_SEND) {
            @Suppress("DEPRECATION") (i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))?.let { addAttachment(it) }
        }
        if (i.action == Intent.ACTION_SEND_MULTIPLE) {
            @Suppress("DEPRECATION") i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.take(10)?.forEach { addAttachment(it) }
        }
        if (tid < 0 && addrs.isEmpty()) {
            // shared from another app with nobody chosen yet: pick a recipient first
            startActivity(Intent(this, NewConversationActivity::class.java).apply {
                putExtra(Intent.EXTRA_TEXT, b.input.text.toString())
                if (pending.isNotEmpty()) { putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(pending)); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            })
            finish(); return
        }
        hitKey = i.getStringExtra(EXTRA_HIT); hitDate = i.getLongExtra(EXTRA_HIT_DATE, 0L)
        i.removeExtra(EXTRA_HIT) // once only: turning the phone shouldn't jump back to it
        lifecycleScope.launch {
            var reach = 0
            withContext(Dispatchers.IO) {
                if (tid < 0) tid = MessageStore.threadIdFor(this@ConversationActivity, addrs)
                if (addrs.isEmpty()) addrs = MessageStore.threadAddresses(this@ConversationActivity, tid)
                if (hitKey != null) reach = MessageStore.countSince(this@ConversationActivity, tid, hitDate) + 50
            }
            if (tid != threadId) { limit = PAGE; moreAvailable = false }
            if (reach > limit) limit = reach // far enough back to include the search result
            threadId = tid; addresses = addrs
            if (b.input.text.isEmpty()) prefs.draft(tid)?.let { b.input.setText(it); b.input.setSelection(it.length) }
            updateCounter()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) visibleThread = threadId
            setupHeader()
            firstLoad = true
            load()
        }
    }

    private fun Uri.getQueryParameterOrNull(k: String): String? =
        runCatching { Uri.parse("x://y?" + (toString().substringAfter('?', ""))).getQueryParameter(k) }.getOrNull()

    override fun onResume() {
        super.onResume()
        if (threadId >= 0) visibleThread = threadId
        applyTheme()
        markRead()
    }

    /**
     * Mark the thread read while it's on screen. Called on resume, and on every load, because the
     * thread id is only known after the first resume and texts can arrive while the chat is open.
     */
    private fun markRead() {
        val id = threadId
        if (id < 0 || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        lifecycleScope.launch(Dispatchers.IO) { MessageStore.markThreadRead(this@ConversationActivity, id); Notifier.cancel(this@ConversationActivity, id) }
    }

    override fun onPause() {
        super.onPause()
        visibleThread = -1L
        if (threadId >= 0) {
            val draft = b.input.text.toString()
            if (draft.trim() != prefs.draft(threadId).orEmpty().trim()) { prefs.setDraft(threadId, draft); MessageEvents.changed() }
        }
        ThreadsWidget.refresh(this)
    }

    override fun onStart() {
        super.onStart()
        contentResolver.registerContentObserver(Uri.parse("content://mms-sms/"), true, observer)
        MessageEvents.listen(onEvent)
    }

    override fun onStop() {
        super.onStop()
        contentResolver.unregisterContentObserver(observer)
        MessageEvents.unlisten(onEvent)
    }

    private fun applyTheme() {
        val c = prefs.colors
        b.root.setBackgroundColor(c.dark)
        tintLabels(b.mediaPanel, c.settingsText)
        b.mmsBack.fill = BLACK; b.mmsBack.under = c.main
        val sns = prefs.messengerIcon == 1
        b.headerIM.visibility = if (sns) View.GONE else View.VISIBLE
        b.headerSNS.visibility = if (sns) View.VISIBLE else View.GONE
        com.krantu.phantomthiefim.Hue.accent(c.main).let { f -> b.headerIM.background?.mutate()?.colorFilter = f; b.headerSNS.background?.mutate()?.colorFilter = f }
        // portrait sits just right of whichever logo is showing
        (b.headerAvatar.layoutParams as android.widget.RelativeLayout.LayoutParams).apply {
            removeRule(android.widget.RelativeLayout.END_OF)
            marginStart = dp(if (sns) 124f else 114f).toInt()
            b.headerAvatar.layoutParams = this
        }
        applyStatusBar(this)
    }

    private fun tintLabels(v: View, color: Int) {
        if (v is android.widget.TextView) v.setTextColor(color)
        if (v is ViewGroup) for (i in 0 until v.childCount) tintLabels(v.getChildAt(i), color)
    }

    private fun setupHeader() {
        val names = addresses.map { Contacts.displayName(this, it) }
        b.nameTag.name = if (names.size > 1) names.joinToString(", ") { it.substringBefore(' ') } else names.firstOrNull() ?: ""
        b.nameTag.number = if (prefs.showNameAndNumber && addresses.size == 1 && names.firstOrNull() != addresses[0]) addresses[0] else ""
        b.nameTag.requestLayout(); b.nameTag.invalidate()
        b.headerAvatar.seed = addresses.firstOrNull()?.let { com.krantu.phantomthiefim.Addresses.key(it).hashCode().toLong() } ?: 1L
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { addresses.firstOrNull()?.let { Contacts.portrait(this@ConversationActivity, it, dp(51.33f).toInt()) } }
            b.headerAvatar.photo = bmp; b.headerAvatar.invalidate()
        }
        if (prefs.fancyAnimations) {
            listOf<View>(b.headerAvatar, b.nameTag).forEachIndexed { i, v ->
                v.translationY = -dp(90f); v.alpha = 0f
                v.animate().translationY(0f).alpha(1f).setStartDelay(i * 60L).setDuration(300).setInterpolator(DecelerateInterpolator()).start()
            }
            b.inputArea.translationY = dp(60f)
            b.inputArea.animate().translationY(0f).setDuration(300).setInterpolator(DecelerateInterpolator()).start()
        }
    }

    // ----- Loading and laying out messages -----

    private fun scheduleLoad() { main.removeCallbacks(loadRunnable); main.postDelayed(loadRunnable, 120) }
    private val loadRunnable = Runnable { load() }

    private class Row(val spec: MessageRowView.Spec, val height: Int, val cord: Cord.Seg)

    private fun load() {
        if (threadId < 0) return
        markRead()
        loadJob?.cancel()
        loadJob = lifecycleScope.launch {
            val width = b.messages.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
            val c = prefs.colors
            val showStamps = prefs.reactionStamps
            val showTime = prefs.showDateAndTime
            val older = loadingOlder
            val (msgs, total) = withContext(Dispatchers.IO) {
                runCatching { MessageStore.messages(this@ConversationActivity, threadId, limit) }.getOrDefault(emptyList()) to
                    MessageStore.count(this@ConversationActivity, threadId)
            }
            moreAvailable = total > limit
            val maxImgW = minOf(width * 0.55f, dp(220f)).toInt()
            val maxImgH = dp(260f).toInt()
            val specs = withContext(Dispatchers.IO) {
                val avatarSize = dp(38f).toInt()
                var prevDay = -1
                msgs.map { m ->
                    val cal = Calendar.getInstance().apply { timeInMillis = m.date }
                    val day = cal.get(Calendar.YEAR) * 400 + cal.get(Calendar.DAY_OF_YEAR)
                    val newDate = day != prevDay; prevDay = day
                    val visual = m.attachments.filter { it.isImage || it.isVideo }
                    MessageRowView.Spec(
                        msg = m, newDate = newDate, showTime = showTime, jitterSeed = m.id,
                        images = visual.map { thumb(it.uri, it.isVideo, maxImgW, maxImgH) },
                        playable = visual.map { it.isVideo },
                        avatar = if (m.incoming) Contacts.portrait(this@ConversationActivity, m.address, avatarSize) else null,
                        darker = c.darker, accent = c.main, sunday = c.sunday, saturday = c.saturday, showReactions = showStamps)
                }
            }
            val measurer = MessageRowView(this@ConversationActivity)
            val anchors = ArrayList<android.graphics.PointF>(specs.size)
            val heights = specs.map { val h = measurer.bind(it, width); anchors += android.graphics.PointF(measurer.anchorX, measurer.anchorY); h }
            val cords = Cord.compute(anchors, heights, specs.map { it.jitterSeed })
            val rows = specs.indices.map { Row(specs[it], heights[it], cords[it]) }
            val atBottom = !b.messages.canScrollVertically(1)
            val lm = b.messages.layoutManager as LinearLayoutManager
            val keepPos = lm.findFirstVisibleItemPosition()
            val keepTop = lm.findViewByPosition(keepPos)?.top ?: 0
            val before = adapter.itemCount
            adapter.submit(rows)
            val hit = hitKey?.let { k ->
                // a reaction is folded into the message it's about, so fall back to the nearest one in time
                rows.indexOfFirst { it.spec.msg.key == k }.takeIf { it >= 0 } ?: rows.indices.minByOrNull { kotlin.math.abs(rows[it].spec.msg.date - hitDate) }
            }
            when {
                hit != null -> { hitKey = null; lm.scrollToPositionWithOffset(hit, b.messages.height / 3); flash(hit) }
                // older messages were added above: stay on the one you were looking at
                older && keepPos >= 0 -> lm.scrollToPositionWithOffset(keepPos + (rows.size - before), keepTop)
                firstLoad || atBottom -> b.messages.scrollToPosition(rows.size - 1)
            }
            loadingOlder = false
            if (firstLoad && prefs.fancyAnimations) { b.messages.alpha = 0f; b.messages.animate().alpha(1f).setDuration(250).start() }
            firstLoad = false
        }
    }

    /** Blinks a message twice, to point out the search result. */
    private fun flash(pos: Int) {
        b.messages.postDelayed({
            b.messages.findViewHolderForAdapterPosition(pos)?.itemView?.let { v ->
                android.animation.ObjectAnimator.ofFloat(v, View.ALPHA, 1f, 0.2f, 1f, 0.2f, 1f).setDuration(1100).start()
            }
        }, 350)
    }

    private fun thumb(uri: Uri, video: Boolean, maxW: Int, maxH: Int): Bitmap? {
        val key = "$uri@$maxW"
        thumbCache.get(key)?.let { return it }
        val bmp = runCatching {
            if (video) contentResolver.loadThumbnail(uri, android.util.Size(maxW, maxH), null)
            else {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
                var s = 1
                while (o.outWidth / (s * 2) >= maxW) s *= 2
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }
            }
        }.getOrNull() ?: return BitmapFactory.decodeResource(resources, if (video) R.drawable.video_error else R.drawable.image_error)
        val scale = minOf(maxW.toFloat() / bmp.width, maxH.toFloat() / bmp.height, 1f)
        val out = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true) else bmp
        thumbCache.put(key, out)
        return out
    }

    // ----- Sending -----

    private fun send() {
        val text = b.input.text.toString().trim()
        val atts = ArrayList(pending)
        if (text.isEmpty() && atts.isEmpty()) return
        if (addresses.isEmpty()) return
        b.input.setText(""); clearAttachments()
        prefs.setDraft(threadId, null)
        val to = addresses
        lifecycleScope.launch(Dispatchers.IO) {
            if (atts.isEmpty() && to.size == 1) SmsSender.send(applicationContext, to[0], text)
            else Mms.send(applicationContext, to, text.ifEmpty { null }, atts)
            MessageEvents.changed()
        }
        if (prefs.fancyAnimations) b.send.animate().rotationBy(-12f).setDuration(80).withEndAction { b.send.animate().rotation(0f).setDuration(120).start() }.start()
    }

    private fun scheduleSend() {
        val text = b.input.text.toString().trim()
        if (text.isEmpty() || addresses.size != 1 || pending.isNotEmpty()) {
            PaperDialog.message(this, getString(R.string.schedule), "Type a text first. Scheduled sending works for plain texts to one person.")
            return
        }
        val cal = Calendar.getInstance().apply { add(Calendar.HOUR_OF_DAY, 1) }
        DatePickerDialog(this, { _, y, mo, d ->
            cal.set(y, mo, d)
            TimePickerDialog(this, { _, h, mi ->
                cal.set(Calendar.HOUR_OF_DAY, h); cal.set(Calendar.MINUTE, mi); cal.set(Calendar.SECOND, 0)
                if (cal.timeInMillis <= System.currentTimeMillis()) { Toast.makeText(this, "Pick a time in the future", Toast.LENGTH_SHORT).show(); return@TimePickerDialog }
                b.input.setText("")
                val to = addresses[0]; val at = cal.timeInMillis
                lifecycleScope.launch(Dispatchers.IO) { Scheduler.schedule(applicationContext, to, text, at) }
            }, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), android.text.format.DateFormat.is24HourFormat(this)).show()
        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).apply { datePicker.minDate = System.currentTimeMillis() - 1000 }.show()
    }

    // ----- Attachments -----

    private fun openCamera() {
        val dir = File(cacheDir, "camera").apply { mkdirs() }
        val f = File(dir, "photo_${System.currentTimeMillis()}.jpg")
        cameraUri = FileProvider.getUriForFile(this, "$packageName.files", f)
        runCatching { takePicture.launch(cameraUri!!) }.onFailure { Toast.makeText(this, "No camera app found", Toast.LENGTH_SHORT).show() }
    }

    private fun addAttachment(uri: Uri) {
        pending += uri
        val size = dp(64f).toInt()
        val iv = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = dp(8f).toInt(); topMargin = dp(4f).toInt() }
            scaleType = ImageView.ScaleType.CENTER_CROP
            rotation = if (pending.size % 2 == 0) 3f else -3f
            setBackgroundColor(0xFF000000.toInt()); val p = dp(3f).toInt(); setPadding(p, p, p, p)
            contentDescription = getString(R.string.cancel)
            setOnClickListener { pending.remove(uri); b.previewContainer.removeView(this); if (pending.isEmpty()) b.previewScroller.visibility = View.GONE }
        }
        b.previewContainer.addView(iv)
        b.previewScroller.visibility = View.VISIBLE
        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) { thumb(uri, false, size * 2, size * 2) }
            iv.setImageBitmap(bmp)
        }
    }

    private fun clearAttachments() {
        pending.clear(); b.previewContainer.removeAllViews(); b.previewScroller.visibility = View.GONE
        updateCounter()
    }

    /** For a long plain text, how many characters are left and how many texts it will be sent as. */
    private fun updateCounter() {
        val text = b.input.text?.toString().orEmpty()
        if (pending.isNotEmpty() || addresses.size > 1 || text.length < 120) { b.counter.visibility = View.GONE; return }
        val (parts, _, left) = android.telephony.SmsMessage.calculateLength(text, false)
        b.counter.text = if (parts > 1) "$left left · $parts texts" else "$left left"
        b.counter.visibility = View.VISIBLE
    }

    private fun toggleMedia(show: Boolean) {
        val views = listOf(b.mmsBack, b.mediaPanel)
        mediaBack.isEnabled = show
        if (show) {
            views.forEachIndexed { i, v ->
                v.visibility = View.VISIBLE
                if (prefs.fancyAnimations) { v.translationY = dp(180f); v.animate().translationY(0f).setStartDelay(i * 40L).setDuration(220).setInterpolator(DecelerateInterpolator()).start() }
            }
        } else views.forEach { v ->
            if (prefs.fancyAnimations && v.visibility == View.VISIBLE) v.animate().translationY(dp(180f)).setStartDelay(0).setDuration(180).withEndAction { v.visibility = View.INVISIBLE }.start()
            else v.visibility = View.INVISIBLE
        }
    }


    // ----- Message actions -----

    private val reactionWords = listOf("❤️" to "Loved", "👍" to "Liked", "😂" to "Laughed at", "‼️" to "Emphasized", "❓" to "Questioned", "👎" to "Disliked")

    private fun messageMenu(m: MessageItem) {
        val actions = ArrayList<Pair<String, () -> Unit>>()
        if (!m.body.isNullOrBlank()) {
            actions += getString(R.string.copy) to {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("message", m.body))
            }
            Links.find(m.body.trim()).distinctBy { it.text }.take(3).forEach { k ->
                val shown = if (k.text.length > 34) k.text.take(32) + "…" else k.text
                actions += "Copy $shown" to {
                    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("link", k.text))
                }
            }
            if (addresses.isNotEmpty()) actions += "React" to { react(m) }
        }
        if (!m.body.isNullOrBlank() || m.attachments.isNotEmpty()) actions += "Forward" to { forward(m) }
        if (m.box == Box.FAILED) actions += "Try again" to { retry(m) }
        if (m.box == Box.QUEUED && !m.isMms) actions += "Cancel scheduled send" to { lifecycleScope.launch(Dispatchers.IO) { Scheduler.cancel(applicationContext, m.id) } }
        actions += getString(R.string.delete) to {
            PaperDialog.message(this, getString(R.string.delete), "Delete this message? This can't be undone.", ok = getString(R.string.delete), other = getString(R.string.cancel)) {
                lifecycleScope.launch(Dispatchers.IO) { MessageStore.deleteMessage(applicationContext, m); MessageEvents.changed() }
            }
        }
        PaperDialog.options(this, null, actions.map { it.first }) { actions[it].second() }
    }

    /** Sends the reaction as text in the common "Loved “…”" form, so any phone can read it. */
    private fun react(m: MessageItem) {
        PaperDialog.options(this, "React", reactionWords.map { "${it.first}  ${it.second}" }) { i ->
            val quoted = m.body!!.trim().let { if (it.length > 60) it.take(57) + "…" else it }
            val text = "${reactionWords[i].second} “$quoted”"
            val to = addresses
            lifecycleScope.launch(Dispatchers.IO) {
                if (to.size == 1) SmsSender.send(applicationContext, to[0], text) else Mms.send(applicationContext, to, text, emptyList())
                MessageEvents.changed()
            }
        }
    }

    /** Pick someone to send this message's text and pictures to. */
    private fun forward(m: MessageItem) {
        val pics = m.attachments.filter { it.isImage }.map { it.uri }
        startActivity(Intent(this, NewConversationActivity::class.java).apply {
            m.body?.takeIf { it.isNotBlank() }?.let { putExtra(Intent.EXTRA_TEXT, it) }
            if (pics.isNotEmpty()) { putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(pics)); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        })
    }

    private fun retry(m: MessageItem) {
        lifecycleScope.launch(Dispatchers.IO) {
            if (m.isMms) Mms.resend(applicationContext, m.id)
            else SmsSender.sendStored(applicationContext, Uri.parse("content://sms/${m.id}"), m.address, m.body.orEmpty())
            MessageEvents.changed()
        }
    }

    private fun openImage(m: MessageItem, index: Int) {
        val visual = m.attachments.filter { it.isImage || it.isVideo }
        val a = visual.getOrNull(index) ?: return
        if (a.isVideo) {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(a.uri, a.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
        } else {
            startActivity(Intent(this, ImageViewerActivity::class.java).setData(a.uri).putExtra("mime", a.mime))
        }
    }

    // ----- Adapter -----

    private inner class MessageAdapter : RecyclerView.Adapter<MessageAdapter.VH>() {
        private var rows: List<Row> = emptyList()

        fun submit(list: List<Row>) { rows = list; notifyDataSetChanged() }
        override fun getItemCount() = rows.size

        inner class VH(val view: MessageRowView) : RecyclerView.ViewHolder(view) {
            var downX = 0f; var downY = 0f
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = MessageRowView(parent.context)
            v.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            val h = VH(v)
            v.setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { h.downX = e.x; h.downY = e.y; v.press(v.linkAt(e.x, e.y)) }
                    MotionEvent.ACTION_UP -> v.postDelayed({ v.press(null) }, 120)
                    MotionEvent.ACTION_CANCEL -> v.press(null)
                }
                false
            }
            v.setOnClickListener {
                val row = rows.getOrNull(h.bindingAdapterPosition) ?: return@setOnClickListener
                val idx = v.imageRects.indexOfFirst { it.contains(h.downX, h.downY) }
                val link = if (idx < 0) v.linkAt(h.downX, h.downY) else null
                when {
                    idx >= 0 -> openImage(row.spec.msg, idx)
                    link != null -> Links.open(this@ConversationActivity, link)
                    row.spec.msg.box == Box.FAILED -> retryPrompt(row.spec.msg)
                }
            }
            v.setOnLongClickListener {
                rows.getOrNull(h.bindingAdapterPosition)?.let { messageMenu(it.spec.msg) }; true
            }
            return h
        }

        override fun onBindViewHolder(h: VH, pos: Int) {
            val r = rows[pos]
            h.view.cord = r.cord
            h.view.bind(r.spec, b.messages.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels)
        }
    }

    private fun retryPrompt(m: MessageItem) =
        PaperDialog.message(this, getString(R.string.message_not_delivered), "Send it again?", ok = "Try again", other = getString(R.string.cancel)) { retry(m) }

    @Suppress("unused") private fun sameAddress(a: String) = addresses.any { Addresses.same(it, a) }
    @Suppress("unused") private val smsUri = Telephony.Sms.CONTENT_URI
}
