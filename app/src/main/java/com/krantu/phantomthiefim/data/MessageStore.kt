package com.krantu.phantomthiefim.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.Telephony
import com.krantu.phantomthiefim.Addresses
import com.krantu.phantomthiefim.Prefs
import com.krantu.phantomthiefim.R

/** Reads and updates the phone's shared message store (the same one every SMS app uses). */
object MessageStore {

    private val CANONICAL = Uri.parse("content://mms-sms/canonical-addresses")
    private val CONVERSATIONS = Uri.parse("content://mms-sms/conversations?simple=true")

    fun threads(ctx: Context): List<ThreadItem> {
        val cr = ctx.contentResolver
        val canonical = HashMap<Long, String>()
        runCatching {
            cr.query(CANONICAL, arrayOf("_id", "address"), null, null, null)?.use { c ->
                while (c.moveToNext()) canonical[c.getLong(0)] = c.getString(1) ?: ""
            }
        }
        val prefs = Prefs(ctx)
        val pinned = prefs.pinnedThreads
        val out = ArrayList<ThreadItem>()
        runCatching {
            cr.query(CONVERSATIONS, arrayOf("_id", "date", "recipient_ids", "snippet", "read", "message_count"),
                null, null, "date DESC")?.use { c ->
                while (c.moveToNext()) {
                    if (c.getInt(5) == 0) continue
                    val id = c.getLong(0)
                    val addrs = (c.getString(2) ?: "").split(' ').mapNotNull { it.toLongOrNull()?.let(canonical::get) }.filter { it.isNotBlank() }
                    val names = addrs.map { Contacts.displayName(ctx, it) }
                    val name = when {
                        names.isEmpty() -> ctx.getString(R.string.unknown_sender)
                        names.size == 1 -> names[0]
                        else -> names.joinToString(", ") { it.substringBefore(' ') }
                    }
                    var snippet = c.getString(3) ?: ""
                    if (snippet.isBlank()) snippet = "(Picture)"
                    snippet = Reactions.describeSnippet(snippet)
                    prefs.draft(id)?.let { snippet = "Draft: $it" }
                    out += ThreadItem(id, addrs, name, addrs.firstOrNull()?.let { Contacts.lookup(ctx, it).photo },
                        snippet, c.getLong(1), c.getInt(4) != 0, id in pinned)
                }
            }
        }
        return out.sortedWith(compareByDescending<ThreadItem> { it.pinned }.thenByDescending { it.date })
    }

    fun threadAddresses(ctx: Context, threadId: Long): List<String> =
        threads(ctx).firstOrNull { it.threadId == threadId }?.addresses ?: emptyList()

    /** Newest [limit] messages of a thread, oldest first, with reactions folded into their targets. */
    fun messages(ctx: Context, threadId: Long, limit: Int = 300): List<MessageItem> {
        val cr = ctx.contentResolver
        val list = ArrayList<MessageItem>()
        cr.query(Telephony.Sms.CONTENT_URI,
            arrayOf("_id", "address", "body", "date", "type", "status"),
            "thread_id = ? AND type != ${Telephony.Sms.MESSAGE_TYPE_DRAFT}", arrayOf(threadId.toString()), "date DESC LIMIT $limit")?.use { c ->
            while (c.moveToNext()) {
                list += MessageItem(c.getLong(0), false, threadId, c.getString(1) ?: "", c.getString(2),
                    c.getLong(3), smsBox(c.getInt(4)), delivered = c.getInt(5) == Telephony.Sms.STATUS_COMPLETE)
            }
        }
        cr.query(Telephony.Mms.CONTENT_URI, arrayOf("_id", "date", "msg_box"),
            "thread_id = ? AND m_type != 134 AND m_type != 136 AND msg_box != ${Telephony.Mms.MESSAGE_BOX_DRAFTS}", arrayOf(threadId.toString()), "date DESC LIMIT $limit")?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val box = mmsBox(c.getInt(2))
                val (body, atts) = mmsParts(ctx, id)
                list += MessageItem(id, true, threadId, mmsAddress(ctx, id, box.incoming), body, c.getLong(1) * 1000, box, atts)
            }
        }
        list.sortBy { it.date }
        val trimmed = if (list.size > limit) list.subList(list.size - limit, list.size) else list
        return Reactions.fold(trimmed)
    }

    /** How many texts and picture messages a thread has (drafts left out), to know if older ones are waiting. */
    fun count(ctx: Context, threadId: Long): Int {
        var n = 0
        runCatching { ctx.contentResolver.query(Telephony.Sms.CONTENT_URI, arrayOf("_id"), "thread_id = ? AND type != ${Telephony.Sms.MESSAGE_TYPE_DRAFT}", arrayOf(threadId.toString()), null)?.use { n += it.count } }
        runCatching { ctx.contentResolver.query(Telephony.Mms.CONTENT_URI, arrayOf("_id"), "thread_id = ? AND m_type != 134 AND m_type != 136 AND msg_box != ${Telephony.Mms.MESSAGE_BOX_DRAFTS}", arrayOf(threadId.toString()), null)?.use { n += it.count } }
        return n
    }

    fun mmsParts(ctx: Context, mmsId: Long): Pair<String?, List<Attachment>> {
        var text: StringBuilder? = null
        val atts = ArrayList<Attachment>()
        ctx.contentResolver.query(Uri.parse("content://mms/part"), arrayOf("_id", "ct", "text", "name", "cl"),
            "mid = ?", arrayOf(mmsId.toString()), "_id")?.use { c ->
            while (c.moveToNext()) {
                val ct = c.getString(1) ?: continue
                when {
                    ct == "text/plain" -> (text ?: StringBuilder().also { text = it }).let { sb ->
                        val t = c.getString(2) ?: readPartText(ctx, c.getLong(0))
                        if (!t.isNullOrEmpty()) { if (sb.isNotEmpty()) sb.append('\n'); sb.append(t) }
                    }
                    ct == "application/smil" -> {}
                    else -> atts += Attachment(Uri.parse("content://mms/part/" + c.getLong(0)), ct, c.getString(3) ?: c.getString(4))
                }
            }
        }
        return text?.toString() to atts
    }

    private fun readPartText(ctx: Context, partId: Long): String? = runCatching {
        ctx.contentResolver.openInputStream(Uri.parse("content://mms/part/$partId"))?.use { it.readBytes().toString(Charsets.UTF_8) }
    }.getOrNull()

    private fun mmsAddress(ctx: Context, id: Long, incoming: Boolean): String {
        // 137 = from, 151 = to
        val type = if (incoming) "137" else "151"
        ctx.contentResolver.query(Uri.parse("content://mms/$id/addr"), arrayOf("address"), "type = ?", arrayOf(type), null)?.use { c ->
            while (c.moveToNext()) {
                val a = c.getString(0)
                if (!a.isNullOrBlank() && a != "insert-address-token") return a
            }
        }
        return ""
    }

    private fun smsBox(t: Int) = when (t) {
        Telephony.Sms.MESSAGE_TYPE_INBOX -> Box.INBOX
        Telephony.Sms.MESSAGE_TYPE_SENT -> Box.SENT
        Telephony.Sms.MESSAGE_TYPE_OUTBOX -> Box.OUTBOX
        Telephony.Sms.MESSAGE_TYPE_FAILED -> Box.FAILED
        Telephony.Sms.MESSAGE_TYPE_QUEUED -> Box.QUEUED
        Telephony.Sms.MESSAGE_TYPE_DRAFT -> Box.DRAFT
        else -> Box.SENT
    }

    private fun mmsBox(t: Int) = when (t) {
        Telephony.Mms.MESSAGE_BOX_INBOX -> Box.INBOX
        Telephony.Mms.MESSAGE_BOX_SENT -> Box.SENT
        Telephony.Mms.MESSAGE_BOX_OUTBOX -> Box.OUTBOX
        Telephony.Mms.MESSAGE_BOX_FAILED -> Box.FAILED
        Telephony.Mms.MESSAGE_BOX_DRAFTS -> Box.DRAFT
        else -> Box.SENT
    }

    fun markThreadRead(ctx: Context, threadId: Long) {
        val v = ContentValues().apply { put("read", 1); put("seen", 1) }
        runCatching { ctx.contentResolver.update(Telephony.Sms.CONTENT_URI, v, "thread_id = ? AND (read = 0 OR seen = 0)", arrayOf(threadId.toString())) }
        runCatching { ctx.contentResolver.update(Telephony.Mms.CONTENT_URI, v, "thread_id = ? AND (read = 0 OR seen = 0)", arrayOf(threadId.toString())) }
    }

    fun deleteThread(ctx: Context, threadId: Long) {
        runCatching { ctx.contentResolver.delete(Uri.parse("content://mms-sms/conversations/$threadId"), null, null) }
        Prefs(ctx).pinnedThreads = Prefs(ctx).pinnedThreads - threadId
        com.krantu.phantomthiefim.notify.Notifier.forget(ctx, threadId)
    }

    fun deleteMessage(ctx: Context, m: MessageItem) {
        val uri = if (m.isMms) Uri.parse("content://mms/${m.id}") else Uri.parse("content://sms/${m.id}")
        runCatching { ctx.contentResolver.delete(uri, null, null) }
    }

    fun threadIdFor(ctx: Context, addresses: Collection<String>): Long =
        Telephony.Threads.getOrCreateThreadId(ctx, addresses.toSet())

    /** How many messages a thread has from [since] on, so a search result can be loaded however old it is. */
    fun countSince(ctx: Context, threadId: Long, since: Long): Int {
        var n = 0
        runCatching { ctx.contentResolver.query(Telephony.Sms.CONTENT_URI, arrayOf("_id"), "thread_id = ? AND date >= ?", arrayOf(threadId.toString(), since.toString()), null)?.use { n += it.count } }
        runCatching { ctx.contentResolver.query(Telephony.Mms.CONTENT_URI, arrayOf("_id"), "thread_id = ? AND date >= ?", arrayOf(threadId.toString(), (since / 1000).toString()), null)?.use { n += it.count } }
        return n
    }

    /** People whose name or number matches [query] (chats first, then contacts never texted), then every matching message, newest first. */
    fun search(ctx: Context, query: String): List<ThreadItem> {
        val q = query.trim()
        val chats = threads(ctx)
        if (q.isEmpty()) return chats
        // only something typed like a phone number is looked up in the numbers (so "50%" isn't)
        val digits = q.filter(Char::isDigit).takeIf { d -> d.length >= 3 && q.all { it.isDigit() || it in " +-()." } }
        val out = ArrayList<ThreadItem>()
        chats.filterTo(out) { t ->
            t.name.contains(q, true) || t.addresses.any { a ->
                Contacts.displayName(ctx, a).contains(q, true) || (digits != null && a.filter(Char::isDigit).contains(digits))
            }
        }
        val known = chats.filter { !it.isGroup }.mapTo(HashSet()) { Addresses.key(it.address) }
        val contacts = if (digits == null) Contacts.search(ctx, q, 20)
            else Contacts.search(ctx, "", Int.MAX_VALUE).filter { it.second.filter(Char::isDigit).contains(digits) }.take(20)
        contacts.filter { Addresses.key(it.second) !in known }.forEach { (name, number) ->
            // no chat yet, so no thread id: a negative one just keeps the row's look steady
            out += ThreadItem(-1L - (Addresses.key(number).hashCode().toLong() and 0xffffffffL), listOf(number), name, null, number, 0L, true, false)
        }
        val byId = chats.associateBy { it.threadId }
        out += messageHits(ctx, q).mapNotNull { h ->
            byId[h.threadId]?.copy(snippet = if (h.mine) "You: ${h.body}" else h.body, date = h.date, read = true, pinned = false, match = q, hitKey = h.key)
        }
        return out
    }

    private class Hit(val key: String, val threadId: Long, val body: String, val date: Long, val mine: Boolean)

    private fun messageHits(ctx: Context, q: String, limit: Int = 200): List<Hit> {
        // LIKE only ignores case for plain English letters, so other alphabets are also tried in the usual capitalisations
        val forms = (if (q.all { it.code < 128 }) listOf(q) else listOf(q, q.lowercase(), q.uppercase(), q.lowercase().replaceFirstChar(Char::uppercase))).distinct()
        val args = forms.map { "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%" }.toTypedArray()
        fun like(col: String) = forms.joinToString(" OR ", "(", ")") { "$col LIKE ? ESCAPE '\\'" }
        val hits = ArrayList<Hit>()
        runCatching {
            ctx.contentResolver.query(Telephony.Sms.CONTENT_URI, arrayOf("_id", "thread_id", "body", "date", "type"),
                "type != ${Telephony.Sms.MESSAGE_TYPE_DRAFT} AND ${like("body")}", args, "date DESC LIMIT $limit")?.use { c ->
                while (c.moveToNext()) hits += Hit("s" + c.getLong(0), c.getLong(1), c.getString(2) ?: "", c.getLong(3), !smsBox(c.getInt(4)).incoming)
            }
        }
        // Picture messages and group chats keep their words in a separate table
        runCatching {
            val bodies = LinkedHashMap<Long, String>()
            ctx.contentResolver.query(Uri.parse("content://mms/part"), arrayOf("mid", "text"),
                "ct = 'text/plain' AND ${like("text")}", args, "_id DESC LIMIT $limit")?.use { c ->
                while (c.moveToNext()) bodies.putIfAbsent(c.getLong(0), c.getString(1) ?: "")
            }
            if (bodies.isNotEmpty()) ctx.contentResolver.query(Telephony.Mms.CONTENT_URI, arrayOf("_id", "thread_id", "date", "msg_box"),
                "_id IN (${bodies.keys.joinToString(",")}) AND m_type != 134 AND m_type != 136 AND msg_box != ${Telephony.Mms.MESSAGE_BOX_DRAFTS}", null, null)?.use { c ->
                while (c.moveToNext()) hits += Hit("m" + c.getLong(0), c.getLong(1), bodies[c.getLong(0)].orEmpty(), c.getLong(2) * 1000, !mmsBox(c.getInt(3)).incoming)
            }
        }
        return hits.sortedByDescending { it.date }.take(limit)
    }
}
