package com.krantu.phantomthiefim.sms

import android.app.Activity
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import com.krantu.phantomthiefim.data.MessageStore
import com.krantu.phantomthiefim.notify.Notifier
import com.krantu.phantomthiefim.widget.ThreadsWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Background work that must outlive a receiver's onReceive. */
val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

fun BroadcastReceiver.async(block: suspend () -> Unit) {
    val pending = goAsync()
    ioScope.launch { try { block() } finally { pending.finish() } }
}

object SmsSender {
    const val ACTION_SENT = "com.krantu.phantomthiefim.SMS_SENT"
    const val ACTION_DELIVERED = "com.krantu.phantomthiefim.SMS_DELIVERED"

    fun manager(ctx: Context): SmsManager = managerFor(ctx, SmsManager.getDefaultSmsSubscriptionId())

    /** SmsManager for a SIM; the lookup changed in Android 12. */
    @Suppress("DEPRECATION")
    fun managerFor(ctx: Context, sub: Int): SmsManager {
        val valid = sub != SubscriptionManager.INVALID_SUBSCRIPTION_ID && sub >= 0
        return if (android.os.Build.VERSION.SDK_INT >= 31) {
            val base = ctx.getSystemService(SmsManager::class.java)
            if (valid) base.createForSubscriptionId(sub) else base
        } else {
            if (valid) SmsManager.getSmsManagerForSubscriptionId(sub) else SmsManager.getDefault()
        }
    }

    /** Store the message in the outbox and send it. Returns the stored message's uri. */
    fun send(ctx: Context, address: String, body: String): Uri? {
        val threadId = MessageStore.threadIdFor(ctx, listOf(address))
        val v = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address); put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, System.currentTimeMillis()); put(Telephony.Sms.READ, 1); put(Telephony.Sms.SEEN, 1)
            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_OUTBOX); put(Telephony.Sms.THREAD_ID, threadId)
        }
        val uri = ctx.contentResolver.insert(Telephony.Sms.CONTENT_URI, v) ?: return null
        sendStored(ctx, uri, address, body)
        return uri
    }

    /** Send a message already in the store (a queued/scheduled or failed one). */
    fun sendStored(ctx: Context, uri: Uri, address: String, body: String) {
        val v = ContentValues().apply { put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_OUTBOX); put(Telephony.Sms.DATE, System.currentTimeMillis()) }
        ctx.contentResolver.update(uri, v, null, null)
        val sm = manager(ctx)
        val parts = sm.divideMessage(body)
        val sent = ArrayList<PendingIntent>(); val delivered = ArrayList<PendingIntent>()
        parts.forEachIndexed { i, _ ->
            val last = i == parts.size - 1
            sent += statusIntent(ctx, ACTION_SENT, uri, i, last, parts.size)
            delivered += statusIntent(ctx, ACTION_DELIVERED, uri, i, last, parts.size)
        }
        try {
            sm.sendMultipartTextMessage(address, null, parts, sent, delivered)
        } catch (e: Exception) {
            markFailed(ctx, uri)
        }
    }

    private fun statusIntent(ctx: Context, action: String, uri: Uri, part: Int, last: Boolean, total: Int): PendingIntent {
        val i = Intent(ctx, SmsStatusReceiver::class.java).setAction(action).setData(uri)
            .putExtra("part", part).putExtra("last", last).putExtra("total", total)
        val req = ((uri.lastPathSegment?.toLongOrNull() ?: 0L) * 31 + part).toInt() xor action.hashCode()
        return PendingIntent.getBroadcast(ctx, req, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun markFailed(ctx: Context, uri: Uri) {
        ctx.contentResolver.update(uri, ContentValues().apply { put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_FAILED) }, null, null)
    }
}

/** Result of our own sends (never exported). */
class SmsStatusReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val uri = intent.data ?: return
        val code = resultCode
        async {
            when (intent.action) {
                SmsSender.ACTION_SENT -> {
                    if (code != Activity.RESULT_OK) {
                        SmsSender.markFailed(ctx, uri)
                        Notifier.sendFailed(ctx, uri)
                    } else if (intent.getBooleanExtra("last", true)) {
                        ctx.contentResolver.update(uri, ContentValues().apply { put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT) },
                            "type != ?", arrayOf(Telephony.Sms.MESSAGE_TYPE_FAILED.toString()))
                    }
                }
                SmsSender.ACTION_DELIVERED -> if (intent.getBooleanExtra("last", true)) {
                    ctx.contentResolver.update(uri, ContentValues().apply { put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_COMPLETE) }, null, null)
                }
            }
            MessageEvents.changed()
        }
    }
}

/** Incoming texts. Only the default SMS app gets SMS_DELIVER; it must store the message itself. */
class SmsDeliverReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (parts.isEmpty()) return
        val sub = intent.getIntExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, -1)
        async {
            val first = parts[0]
            val address = first.displayOriginatingAddress ?: first.originatingAddress ?: ""
            val body = parts.joinToString("") { it.displayMessageBody ?: "" }
            val threadId = MessageStore.threadIdFor(ctx, listOf(address))
            val v = ContentValues().apply {
                put(Telephony.Sms.ADDRESS, address); put(Telephony.Sms.BODY, body)
                put(Telephony.Sms.DATE, System.currentTimeMillis()); put(Telephony.Sms.DATE_SENT, first.timestampMillis)
                put(Telephony.Sms.READ, 0); put(Telephony.Sms.SEEN, 0)
                put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX); put(Telephony.Sms.THREAD_ID, threadId)
                if (sub >= 0) put(Telephony.Sms.SUBSCRIPTION_ID, sub)
                first.serviceCenterAddress?.let { put(Telephony.Sms.SERVICE_CENTER, it) }
            }
            ctx.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, v)
            MessageEvents.changed()
            Notifier.incoming(ctx, threadId)
            ThreadsWidget.refresh(ctx)
        }
    }
}

/** "Reply with a message" from the incoming-call screen. */
class HeadlessSmsSendService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)
        val to = intent?.data?.schemeSpecificPart?.substringBefore('?')
        if (!text.isNullOrBlank() && !to.isNullOrBlank()) {
            ioScope.launch {
                to.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }.forEach { SmsSender.send(applicationContext, it, text) }
                MessageEvents.changed()
                stopSelf(startId)
            }
        } else stopSelf(startId)
        return START_NOT_STICKY
    }
}

/** Tiny in-process bus so open screens refresh when the store changes. */
object MessageEvents {
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    fun listen(l: () -> Unit) { listeners += l }
    fun unlisten(l: () -> Unit) { listeners -= l }
    fun changed() { listeners.forEach { it() } }
}
