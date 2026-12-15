package com.krantu.phantomthiefim.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import androidx.core.content.LocusIdCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.krantu.phantomthiefim.Addresses
import com.krantu.phantomthiefim.Prefs
import com.krantu.phantomthiefim.R
import com.krantu.phantomthiefim.data.Contacts
import com.krantu.phantomthiefim.data.MessageStore
import com.krantu.phantomthiefim.mms.Mms
import com.krantu.phantomthiefim.sms.MessageEvents
import com.krantu.phantomthiefim.sms.SmsSender
import com.krantu.phantomthiefim.sms.async
import com.krantu.phantomthiefim.ui.ConversationActivity
import com.krantu.phantomthiefim.ui.draw.Snapshot
import com.krantu.phantomthiefim.widget.ThreadsWidget

@android.annotation.SuppressLint("MissingPermission")  // every notify() is behind allowed()
object Notifier {
    const val CHANNEL = "messages"
    const val CHANNEL_ALERTS = "alerts"
    private const val KEY_REPLY = "reply"

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.channel_name), NotificationManager.IMPORTANCE_HIGH).apply {
            description = ctx.getString(R.string.channel_description)
            enableLights(true); lightColor = 0xFFFF0000.toInt(); enableVibration(true)
        })
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ALERTS, "Send problems", NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun allowed(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** The contact as the same taped snapshot used in the app. */
    private fun snapshot(ctx: Context, address: String): IconCompat = IconCompat.createWithBitmap(
        Snapshot.render(ctx, Contacts.portrait(ctx, address, 200), Prefs(ctx).colors.main, Addresses.key(address).hashCode().toLong()))

    private fun shortcutId(threadId: Long) = "thread-$threadId"

    /**
     * Tells Android this thread is a conversation. Without it, notifications show the app's icon
     * instead of the sender, and aren't grouped under Conversations.
     */
    private fun publishConversation(ctx: Context, threadId: Long, name: String, who: Person, icon: IconCompat, group: Boolean) {
        val intent = Intent(ctx, ConversationActivity::class.java).setAction(Intent.ACTION_VIEW)
            .putExtra(ConversationActivity.EXTRA_THREAD, threadId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val s = ShortcutInfoCompat.Builder(ctx, shortcutId(threadId))
            .setLongLived(true).setShortLabel(name.ifBlank { "Conversation" }).setIcon(icon).setIntent(intent)
            .setLocusId(LocusIdCompat(shortcutId(threadId)))
        if (!group) s.setPerson(who)
        runCatching { ShortcutManagerCompat.pushDynamicShortcut(ctx, s.build()) }
    }

    /** The thread is gone: drop its notification and its conversation shortcut. */
    fun forget(ctx: Context, threadId: Long) {
        cancel(ctx, threadId)
        runCatching { ShortcutManagerCompat.removeLongLivedShortcuts(ctx, listOf(shortcutId(threadId))) }
    }

    fun openThread(ctx: Context, threadId: Long): PendingIntent =
        PendingIntent.getActivity(ctx, threadId.toInt(),
            Intent(ctx, ConversationActivity::class.java).putExtra(ConversationActivity.EXTRA_THREAD, threadId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Show (or update) the notification for a thread with its unread messages. */
    fun incoming(ctx: Context, threadId: Long) {
        if (ConversationActivity.visibleThread == threadId) return
        if (!allowed(ctx)) return
        val msgs = MessageStore.messages(ctx, threadId, 30).filter { it.incoming }.takeLast(6)
        val unread = unreadCount(ctx, threadId)
        if (msgs.isEmpty() || unread == 0) { cancel(ctx, threadId); return }
        val addresses = MessageStore.threadAddresses(ctx, threadId).ifEmpty { listOf(msgs.last().address) }
        val me = Person.Builder().setName("You").build()
        val style = NotificationCompat.MessagingStyle(me)
        if (addresses.size > 1) style.conversationTitle = addresses.joinToString(", ") { Contacts.displayName(ctx, it).substringBefore(' ') }
        style.isGroupConversation = addresses.size > 1
        val people = HashMap<String, Person>()
        fun person(address: String) = people.getOrPut(Addresses.key(address)) {
            Person.Builder().setName(Contacts.displayName(ctx, address)).setKey(Addresses.key(address)).setIcon(snapshot(ctx, address)).build()
        }
        msgs.takeLast(unread.coerceAtMost(6)).forEach { m ->
            val who = person(m.address)
            val img = m.attachments.firstOrNull { it.isImage }
            val text = m.body ?: if (img != null) "📷 Picture" else ""
            val msg = NotificationCompat.MessagingStyle.Message(text, m.date, who)
            if (img != null) msg.setData(img.mime, img.uri)
            style.addMessage(msg)
        }
        val replyAction = NotificationCompat.Action.Builder(R.drawable.ic_reply_notification, ctx.getString(R.string.reply),
            PendingIntent.getBroadcast(ctx, threadId.toInt(), Intent(ctx, NotificationActionReceiver::class.java)
                .setAction(NotificationActionReceiver.REPLY).putExtra("thread", threadId),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .addRemoteInput(RemoteInput.Builder(KEY_REPLY).setLabel(ctx.getString(R.string.message_hint)).build())
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY).setShowsUserInterface(false).build()
        val readAction = NotificationCompat.Action.Builder(R.drawable.ic_tick_notification, ctx.getString(R.string.mark_read),
            PendingIntent.getBroadcast(ctx, threadId.toInt() + 1_000_000, Intent(ctx, NotificationActionReceiver::class.java)
                .setAction(NotificationActionReceiver.MARK_READ).putExtra("thread", threadId),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ).setShowsUserInterface(false).build()
        val b = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_name)
            .setColor(Prefs(ctx).colors.main)
            .setStyle(style)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setNumber(unread)
            .setContentIntent(openThread(ctx, threadId))
            .addAction(replyAction).addAction(readAction)
        val last = person(msgs.last().address)
        publishConversation(ctx, threadId, style.conversationTitle?.toString() ?: last.name?.toString().orEmpty(), last, last.icon!!, addresses.size > 1)
        b.setShortcutId(shortcutId(threadId)).setLocusId(LocusIdCompat(shortcutId(threadId)))
        runCatching { NotificationManagerCompat.from(ctx).notify(threadId.toInt(), b.build()) }
    }

    private fun unreadCount(ctx: Context, threadId: Long): Int {
        var n = 0
        ctx.contentResolver.query(Uri.parse("content://sms/inbox"), arrayOf("_id"), "thread_id = ? AND read = 0", arrayOf(threadId.toString()), null)?.use { n += it.count }
        ctx.contentResolver.query(Uri.parse("content://mms/inbox"), arrayOf("_id"), "thread_id = ? AND read = 0", arrayOf(threadId.toString()), null)?.use { n += it.count }
        return n
    }

    fun cancel(ctx: Context, threadId: Long) = NotificationManagerCompat.from(ctx).cancel(threadId.toInt())

    fun sendFailed(ctx: Context, uri: Uri) {
        if (!allowed(ctx)) return
        var threadId = 0L
        runCatching { ctx.contentResolver.query(uri, arrayOf("thread_id"), null, null, null)?.use { if (it.moveToFirst()) threadId = it.getLong(0) } }
        if (ConversationActivity.visibleThread == threadId) return
        val n = NotificationCompat.Builder(ctx, CHANNEL_ALERTS).setSmallIcon(R.drawable.ic_stat_name)
            .setContentTitle(ctx.getString(R.string.message_not_delivered)).setContentText("Tap to open the conversation and retry.")
            .setAutoCancel(true).setContentIntent(openThread(ctx, threadId)).build()
        runCatching { NotificationManagerCompat.from(ctx).notify(-1 - threadId.toInt(), n) }
    }

    fun downloadFailed(ctx: Context) {
        if (!allowed(ctx)) return
        val n = NotificationCompat.Builder(ctx, CHANNEL_ALERTS).setSmallIcon(R.drawable.ic_stat_name)
            .setContentTitle("Couldn't download a picture message")
            .setContentText("Check mobile data is on — picture messages need it, even on Wi-Fi.").setAutoCancel(true).build()
        runCatching { NotificationManagerCompat.from(ctx).notify(-999_999, n) }
    }

    fun replyText(intent: Intent): String? = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)?.toString()
}

class NotificationActionReceiver : BroadcastReceiver() {
    companion object { const val REPLY = "com.krantu.phantomthiefim.REPLY"; const val MARK_READ = "com.krantu.phantomthiefim.MARK_READ" }

    override fun onReceive(ctx: Context, intent: Intent) {
        val threadId = intent.getLongExtra("thread", -1)
        if (threadId < 0) return
        val text = if (intent.action == REPLY) Notifier.replyText(intent) else null
        async {
            if (intent.action == REPLY && !text.isNullOrBlank()) {
                val addrs = MessageStore.threadAddresses(ctx, threadId)
                if (addrs.size == 1) SmsSender.send(ctx, addrs[0], text) else if (addrs.size > 1) Mms.send(ctx, addrs, text, emptyList())
            }
            MessageStore.markThreadRead(ctx, threadId)
            Notifier.cancel(ctx, threadId)
            MessageEvents.changed()
            ThreadsWidget.refresh(ctx)
        }
    }
}
