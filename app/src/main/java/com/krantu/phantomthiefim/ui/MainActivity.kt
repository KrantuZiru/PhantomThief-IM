package com.krantu.phantomthiefim.ui

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.Animation
import android.view.animation.DecelerateInterpolator
import android.view.animation.RotateAnimation
import android.view.animation.Transformation
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import android.widget.ImageView
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.krantu.phantomthiefim.Prefs
import com.krantu.phantomthiefim.R
import com.krantu.phantomthiefim.data.Blocking
import com.krantu.phantomthiefim.data.Contacts
import com.krantu.phantomthiefim.data.MessageStore
import com.krantu.phantomthiefim.data.ThreadItem
import com.krantu.phantomthiefim.databinding.ActivityMainBinding
import com.krantu.phantomthiefim.notify.Notifier
import com.krantu.phantomthiefim.sms.MessageEvents
import com.krantu.phantomthiefim.ui.draw.dp
import com.krantu.phantomthiefim.ui.views.PopupShapeView
import com.krantu.phantomthiefim.ui.views.ThreadRowView
import com.krantu.phantomthiefim.widget.ThreadsWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var prefs: Prefs
    private val adapter = ThreadAdapter()
    private var loadJob: Job? = null
    private var query = ""
    private var shownQuery = ""
    private var portraitFor: ThreadItem? = null
    private val main = Handler(Looper.getMainLooper())

    private val roleRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refreshState() }
    private val permRequest = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        prefs.sp.edit().putBoolean("askedPermissions", true).apply(); Contacts.clearCache(); refreshState()
    }
    private val pickPortrait = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(::savePortrait) }

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = scheduleLoad()
    }
    private val onEvent: () -> Unit = { scheduleLoad() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        prefs = Prefs(this)
        setupScreen(b.root)

        b.threads.layoutManager = LinearLayoutManager(this)
        b.threads.adapter = adapter
        b.searchInput.background = com.krantu.phantomthiefim.ui.views.InputBackgroundDrawable(this)
        b.threads.itemAnimator = null

        b.buttonSetDefault.setOnClickListener { requestDefault() }
        b.buttonAllow.setOnClickListener { requestPermissions() }
        b.imagePlus.setOnClickListener { pop(it); startActivity(Intent(this, NewConversationActivity::class.java)) }
        b.imageSettings.setOnClickListener { pop(it); startActivity(Intent(this, SettingsActivity::class.java)) }
        b.imageInfo.setOnClickListener { pop(it); about() }
        val toggleSearch = View.OnClickListener { toggleSearch() }
        b.headerIM.setOnClickListener(toggleSearch); b.headerSNS.setOnClickListener(toggleSearch)
        b.imageSearch.setOnClickListener { pop(it); toggleSearch() }
        b.searchInput.setOnEditorActionListener { v, _, _ -> getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(v.windowToken, 0); true }
        onBackPressedDispatcher.addCallback(this, searchBack)
        b.searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
            override fun afterTextChanged(s: Editable?) { query = s?.toString().orEmpty(); scheduleLoad() }
        })
    }

    /** Back closes the search first. */
    private val searchBack = object : androidx.activity.OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = toggleSearch()
    }

    override fun onRestoreInstanceState(state: Bundle) {
        super.onRestoreInstanceState(state)
        // turning the phone keeps the typed search, so keep its bar on screen too
        if (b.searchInput.text.isNotEmpty() && b.searchBar.visibility != View.VISIBLE) toggleSearch()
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

    override fun onResume() {
        super.onResume()
        b.popup1.visibility = View.INVISIBLE; b.popup2.visibility = View.INVISIBLE
        b.popup1.clearAnimation(); b.popup2.clearAnimation()
        applyTheme()
        refreshState()
    }

    private fun applyTheme() {
        val c = prefs.colors
        b.root.setBackgroundColor(c.dark)
        val sns = prefs.messengerIcon == 1
        b.headerIM.visibility = if (sns) View.GONE else View.VISIBLE
        b.headerSNS.visibility = if (sns) View.VISIBLE else View.GONE
        com.krantu.phantomthiefim.Hue.accent(c.main).let { f -> b.headerIM.background?.mutate()?.colorFilter = f; b.headerSNS.background?.mutate()?.colorFilter = f }
        applyStatusBar(this)
    }

    private fun isDefault() = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_SMS)

    private fun missingPermissions(): List<String> = buildList {
        if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.READ_CONTACTS)
        if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.POST_NOTIFICATIONS)
        if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) add(Manifest.permission.READ_PHONE_STATE)
    }

    private fun refreshState() {
        val def = isDefault()
        b.panelDefault.visibility = if (def) View.GONE else View.VISIBLE
        val askPerms = def && missingPermissions().isNotEmpty() && !prefs.sp.getBoolean("askedPermissions", false)
        b.panelPermissions.visibility = if (askPerms) View.VISIBLE else View.GONE
        b.threads.visibility = if (def && !askPerms) View.VISIBLE else View.INVISIBLE
        if (def) { scheduleLoad(0); ThreadsWidget.refresh(this) }
    }

    private fun requestDefault() {
        val rm = getSystemService(RoleManager::class.java)
        if (rm.isRoleAvailable(RoleManager.ROLE_SMS)) roleRequest.launch(rm.createRequestRoleIntent(RoleManager.ROLE_SMS))
    }

    private fun requestPermissions() = permRequest.launch(missingPermissions().toTypedArray())

    private fun scheduleLoad(delay: Long = 150) {
        main.removeCallbacks(loadRunnable); main.postDelayed(loadRunnable, delay)
    }
    private val loadRunnable = Runnable { load() }

    private fun load() {
        if (!isDefault() && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) return
        loadJob?.cancel()
        val q = query
        loadJob = lifecycleScope.launch {
            val list = withContext(Dispatchers.IO) { runCatching { if (q.isBlank()) MessageStore.threads(this@MainActivity) else MessageStore.search(this@MainActivity, q) }.getOrDefault(emptyList()) }
            val first = adapter.itemCount == 0
            adapter.submit(list)
            b.searchEmpty.visibility = if (q.isNotBlank() && list.isEmpty()) View.VISIBLE else View.GONE
            if (q != shownQuery) { shownQuery = q; b.threads.scrollToPosition(0) }
            if (first && prefs.fancyAnimations && list.isNotEmpty()) {
                b.threads.alpha = 0.5f; b.threads.animate().alpha(1f).setDuration(300).setInterpolator(DecelerateInterpolator()).start()
            }
        }
    }

    private fun toggleSearch() {
        val show = b.searchBar.visibility != View.VISIBLE
        if (show && b.threads.visibility != View.VISIBLE) return // still on the first-run panels
        searchBack.isEnabled = show
        b.searchBar.visibility = if (show) View.VISIBLE else View.GONE
        val imm = getSystemService(InputMethodManager::class.java)
        if (show) { b.searchInput.requestFocus(); imm.showSoftInput(b.searchInput, 0); b.threads.setPadding(0, dp(110f).toInt(), 0, b.threads.paddingBottom) }
        else { b.searchInput.setText(""); imm.hideSoftInputFromWindow(b.searchInput.windowToken, 0); b.threads.setPadding(0, dp(80f).toInt(), 0, b.threads.paddingBottom) }
    }

    private fun pop(v: View) {
        if (!prefs.fancyAnimations) return
        v.animate().scaleX(1.25f).scaleY(1.25f).setDuration(90).withEndAction { v.animate().scaleX(1f).scaleY(1f).setDuration(120).start() }.start()
    }

    // ----- Opening a thread: comic bursts from the tapped row -----

    private fun open(t: ThreadItem, row: View?) {
        val intent = Intent(this, ConversationActivity::class.java)
        if (t.threadId < 0) intent.putExtra(ConversationActivity.EXTRA_ADDRESSES, t.addresses.toTypedArray()) // a contact with no chat yet
        else intent.putExtra(ConversationActivity.EXTRA_THREAD, t.threadId)
        t.hitKey?.let { intent.putExtra(ConversationActivity.EXTRA_HIT, it).putExtra(ConversationActivity.EXTRA_HIT_DATE, t.date) }
        if (!prefs.fancyAnimations || row == null) { startActivity(intent); return }
        // two bursts blow up from the tapped row: the theme colour, then the chat's own background
        val cx = b.threads.left + row.left + row.width * 0.4f; val cy = b.threads.top + row.top + row.height / 2f
        val c = prefs.colors
        startPopup(b.popup1, cx, cy, c.main, t.threadId, 0)
        startPopup(b.popup2, cx, cy, c.dark, t.threadId + 1, 150) {
            startActivity(intent)
            if (android.os.Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            else @Suppress("DEPRECATION") overridePendingTransition(0, 0)
        }
    }

    private fun startPopup(v: PopupShapeView, cx: Float, cy: Float, color: Int, seed: Long, delay: Long, end: (() -> Unit)? = null) {
        v.cx = cx; v.cy = cy; v.seed = seed; v.color = color; v.progress = 0f; v.angle = 0f; v.alpha = 1f
        val anim = object : Animation() {
            override fun applyTransformation(t: Float, tr: Transformation?) {
                if (t > 0) v.visibility = View.VISIBLE
                v.progress = t; v.angle = 35f * t; v.invalidate()
            }
        }
        anim.duration = 350; anim.startOffset = delay; anim.interpolator = AccelerateInterpolator(); anim.fillAfter = true
        if (end != null) anim.setAnimationListener(object : Animation.AnimationListener {
            override fun onAnimationStart(a: Animation?) {}
            override fun onAnimationRepeat(a: Animation?) {}
            override fun onAnimationEnd(a: Animation?) = end()
        })
        v.startAnimation(anim)
    }

    // ----- Long-press menu -----

    /** Long-press menu; the block list is checked off the main thread first (it's another app's data). */
    private fun menu(t: ThreadItem) {
        lifecycleScope.launch {
            val blocked: Boolean? = withContext(Dispatchers.IO) {
                if (t.isGroup || t.address.isBlank() || !Blocking.available(this@MainActivity)) null
                else Blocking.isBlocked(this@MainActivity, t.address)
            }
            showMenu(t, blocked)
        }
    }

    private fun showMenu(t: ThreadItem, blocked: Boolean?) {
        val pinned = t.pinned
        val hasPortrait = prefs.portraitFor(t.address) != null
        val actions = ArrayList<Pair<String, () -> Unit>>()
        actions += getString(if (pinned) R.string.unpin else R.string.pin) to {
            prefs.pinnedThreads = if (pinned) prefs.pinnedThreads - t.threadId else prefs.pinnedThreads + t.threadId; scheduleLoad(0)
        }
        actions += getString(R.string.mark_read) to {
            lifecycleScope.launch(Dispatchers.IO) { MessageStore.markThreadRead(this@MainActivity, t.threadId); Notifier.cancel(this@MainActivity, t.threadId) }
        }
        actions += getString(if (hasPortrait) R.string.portrait_clear else R.string.portrait_set) to {
            if (hasPortrait) { prefs.setPortrait(t.address, null); Contacts.portraitFile(this, t.address).delete(); Contacts.forgetPortrait(t.address); adapter.notifyDataSetChanged() }
            else { portraitFor = t; pickPortrait.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        }
        // Blocking uses the phone's own block list, so it covers calls too and other apps see it
        if (blocked == true) actions += "Unblock" to {
            lifecycleScope.launch {
                withContext(Dispatchers.IO) { Blocking.unblock(this@MainActivity, t.address) }
                Toast.makeText(this@MainActivity, "Unblocked ${t.name}", Toast.LENGTH_SHORT).show()
            }
        }
        if (blocked == false) actions += "Block" to {
            PaperDialog.message(this, "Block", "Block ${t.name}? You won't get texts or calls from this number. You can unblock it from this menu.",
                ok = "Block", other = getString(R.string.cancel)) {
                lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) { Blocking.block(this@MainActivity, t.address) }
                    Toast.makeText(this@MainActivity, if (ok) "Blocked ${t.name}" else "Couldn't block that number", Toast.LENGTH_SHORT).show()
                }
            }
        }
        actions += getString(R.string.delete) to {
            PaperDialog.message(this, getString(R.string.delete), "Delete this whole conversation with ${t.name}? This can't be undone.", ok = getString(R.string.delete), other = getString(R.string.cancel)) {
                lifecycleScope.launch(Dispatchers.IO) { MessageStore.deleteThread(this@MainActivity, t.threadId); MessageEvents.changed() }
            }
        }
        PaperDialog.options(this, t.name, actions.map { it.first }) { actions[it].second() }
    }

    private fun savePortrait(uri: Uri) {
        val t = portraitFor ?: return
        lifecycleScope.launch(Dispatchers.IO) {
            val bmp = contentResolver.openInputStream(uri)?.use(android.graphics.BitmapFactory::decodeStream) ?: return@launch
            Contacts.portraitFile(this@MainActivity, t.address).outputStream().use { Contacts.centerCrop(bmp, 400).compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
            prefs.setPortrait(t.address, "file")
            Contacts.forgetPortrait(t.address)
            withContext(Dispatchers.Main) { adapter.notifyDataSetChanged() }
        }
    }

    private fun about() {
        PaperDialog.message(this, getString(R.string.title_activity_about),
            "Phantom Thief IM: an unofficial, fan-made messenger for texts and picture messages.\n\n" +
            "Inspired by ngreenan's 2017 IM app. Not affiliated with or endorsed by any game publisher.\n\n" +
            "Everything stays on your phone: no accounts, no tracking, no crash reports.")
    }

    // ----- Adapter -----

    inner class ThreadAdapter : RecyclerView.Adapter<ThreadAdapter.VH>() {
        private var items: List<ThreadItem> = emptyList()
        fun submit(list: List<ThreadItem>) { items = list; notifyDataSetChanged() }
        override fun getItemCount() = items.size

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val row: ThreadRowView = v.findViewById(R.id.row)
            val newIcon: ImageView = v.findViewById(R.id.newIcon)
            var job: Job? = null
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_thread, parent, false))

        override fun onBindViewHolder(h: VH, pos: Int) {
            val t = items[pos]
            h.row.thread = t
            h.row.photo = null
            h.job?.cancel()
            val size = dp(41.67f).toInt()
            h.job = lifecycleScope.launch {
                val bmp = withContext(Dispatchers.IO) { Contacts.portrait(this@MainActivity, t.address, size) }
                if (h.bindingAdapterPosition == pos) h.row.photo = bmp
            }
            val lp = h.newIcon.layoutParams as ViewGroup.MarginLayoutParams
            lp.marginStart = dp(4f).toInt() + h.row.jitter.toInt()
            h.newIcon.layoutParams = lp
            h.newIcon.clearAnimation()
            h.newIcon.background?.mutate()?.colorFilter = com.krantu.phantomthiefim.Hue.accent(prefs.colors.main)
            if (t.read) h.newIcon.visibility = View.INVISIBLE
            else {
                h.newIcon.visibility = View.VISIBLE
                // a quick, fading shake every couple of seconds, like a phone buzzing
                if (prefs.fancyAnimations) h.newIcon.startAnimation(
                    RotateAnimation(0f, 9f, Animation.RELATIVE_TO_SELF, 0.2f, Animation.RELATIVE_TO_SELF, 0.8f).apply {
                        duration = 2200; repeatCount = Animation.INFINITE; startOffset = (t.threadId % 5) * 130
                        setInterpolator { x -> if (x > 0.25f) 0f else (1f - x * 4f) * kotlin.math.sin(x * 4f * Math.PI * 6).toFloat() }
                    })
            }
            h.itemView.setOnClickListener { open(t, h.itemView) }
            h.itemView.setOnLongClickListener { if (t.threadId >= 0) menu(t); true }
        }
    }
}
