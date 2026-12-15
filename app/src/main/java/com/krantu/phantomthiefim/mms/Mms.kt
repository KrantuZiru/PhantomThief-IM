package com.krantu.phantomthiefim.mms

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.krantu.phantomthiefim.Addresses
import com.krantu.phantomthiefim.Prefs
import com.krantu.phantomthiefim.data.MessageStore
import com.krantu.phantomthiefim.mms.pdu.CharacterSets
import com.krantu.phantomthiefim.mms.pdu.ContentType
import com.krantu.phantomthiefim.mms.pdu.EncodedStringValue
import com.krantu.phantomthiefim.mms.pdu.MultimediaMessagePdu
import com.krantu.phantomthiefim.mms.pdu.NotificationInd
import com.krantu.phantomthiefim.mms.pdu.NotifyRespInd
import com.krantu.phantomthiefim.mms.pdu.PduBody
import com.krantu.phantomthiefim.mms.pdu.PduComposer
import com.krantu.phantomthiefim.mms.pdu.PduHeaders
import com.krantu.phantomthiefim.mms.pdu.PduParser
import com.krantu.phantomthiefim.mms.pdu.PduPart
import com.krantu.phantomthiefim.mms.pdu.RetrieveConf
import com.krantu.phantomthiefim.mms.pdu.SendReq
import com.krantu.phantomthiefim.notify.Notifier
import com.krantu.phantomthiefim.sms.MessageEvents
import com.krantu.phantomthiefim.sms.SmsSender
import com.krantu.phantomthiefim.sms.async
import com.krantu.phantomthiefim.widget.ThreadsWidget
import java.io.ByteArrayOutputStream
import java.io.File

private const val TAG = "PhantomThief-MMS"

object Mms {
    const val ACTION_SENT = "com.krantu.phantomthiefim.MMS_SENT"
    const val ACTION_DOWNLOADED = "com.krantu.phantomthiefim.MMS_DOWNLOADED"
    const val ACTION_ACK_SENT = "com.krantu.phantomthiefim.MMS_ACK_SENT"

    private val MMS_SERVICE_PACKAGES = listOf("com.android.phone", "com.android.mms.service")

    private fun dir(ctx: Context) = File(ctx.cacheDir, "mms").apply { mkdirs() }
    private fun shareUri(ctx: Context, f: File): Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)

    /** The system MMS service runs in another process; let it read/write the one file it needs. */
    private fun grant(ctx: Context, uri: Uri, write: Boolean) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or (if (write) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        MMS_SERVICE_PACKAGES.forEach { runCatching { ctx.grantUriPermission(it, uri, flags) } }
    }

    private fun carrierMaxBytes(ctx: Context): Int = runCatching {
        SmsSender.manager(ctx).carrierConfigValues.getInt(SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE, 300_000)
    }.getOrDefault(300_000)

    @android.annotation.SuppressLint("MissingPermission", "HardwareIds")  // guarded by runCatching; the SMS role grants phone access
    fun myNumber(ctx: Context): String? = runCatching {
        val sub = SmsManager.getDefaultSmsSubscriptionId()
        if (android.os.Build.VERSION.SDK_INT >= 33)
            ctx.getSystemService(SubscriptionManager::class.java).getPhoneNumber(sub).takeIf { it.isNotBlank() }
        else @Suppress("DEPRECATION") ctx.getSystemService(TelephonyManager::class.java).line1Number
    }.getOrNull()

    // ---------- Sending ----------

    data class Outgoing(val mime: String, val bytes: ByteArray, val name: String)

    /** Shrink a picked image to fit the MMS size limit (JPEG, longest side ≤ 1600 → smaller as needed). */
    fun prepareImage(ctx: Context, uri: Uri, budget: Int): Outgoing? {
        val cr = ctx.contentResolver
        val mime = cr.getType(uri) ?: "image/jpeg"
        val raw = cr.openInputStream(uri)?.use { it.readBytes() } ?: return null
        if (mime == "image/gif" && raw.size <= budget) return Outgoing(mime, raw, "image.gif")
        if (!Prefs(ctx).autoResizeImages && raw.size <= budget) return Outgoing(mime, raw, "image." + (mime.substringAfter('/')))
        val orientation = runCatching { ExifInterface(raw.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, opts)
        var side = 1600
        var sample = 1
        while (maxOf(opts.outWidth, opts.outHeight) / (sample * 2) >= side) sample *= 2
        var bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val rot = when (orientation) { ExifInterface.ORIENTATION_ROTATE_90 -> 90f; ExifInterface.ORIENTATION_ROTATE_180 -> 180f; ExifInterface.ORIENTATION_ROTATE_270 -> 270f; else -> 0f }
        if (rot != 0f) bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rot) }, true)
        var quality = 90
        while (true) {
            val scale = minOf(1f, side.toFloat() / maxOf(bmp.width, bmp.height))
            val b = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
            val out = ByteArrayOutputStream()
            b.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (out.size() <= budget || side <= 320) return Outgoing("image/jpeg", out.toByteArray(), "image.jpg")
            if (quality > 60) quality -= 10 else side = (side * 0.75f).toInt()
        }
    }

    /**
     * Send a picture message (or a group text) to [recipients]. The message is stored in the
     * outbox first, so it shows in the conversation straight away, then handed to the system.
     */
    fun send(ctx: Context, recipients: List<String>, text: String?, imageUris: List<Uri>) {
        val limit = minOf(carrierMaxBytes(ctx), Prefs(ctx).mmsMaxBytes)
        val textBytes = text?.toByteArray(Charsets.UTF_8)?.size ?: 0
        val perImage = if (imageUris.isEmpty()) 0 else ((limit - textBytes - 4_000) / imageUris.size).coerceAtLeast(40_000)
        val parts = imageUris.mapNotNull { runCatching { prepareImage(ctx, it, perImage) }.getOrNull() }
        val threadId = MessageStore.threadIdFor(ctx, recipients)
        val now = System.currentTimeMillis()
        val mmsUri = persistOutgoing(ctx, threadId, recipients, text, parts, now) ?: return
        MessageEvents.changed()
        sendStored(ctx, mmsUri, recipients, text, parts)
    }

    private fun sendStored(ctx: Context, mmsUri: Uri, recipients: List<String>, text: String?, parts: List<Outgoing>) {
        val req = SendReq()
        req.from = EncodedStringValue("insert-address-token")
        recipients.forEach { req.addTo(EncodedStringValue(it)) }
        req.date = System.currentTimeMillis() / 1000
        req.messageClass = "personal".toByteArray()
        req.expiry = 7 * 24 * 60 * 60L
        runCatching { req.priority = PduHeaders.PRIORITY_NORMAL; req.deliveryReport = PduHeaders.VALUE_NO; req.readReport = PduHeaders.VALUE_NO }
        val body = PduBody()
        // SMIL first: multipart/related messages name it as their start part
        val smil = buildString {
            append("<smil><head><layout><root-layout/><region id=\"Image\" top=\"0\" left=\"0\" height=\"80%\" width=\"100%\" fit=\"meet\"/>")
            append("<region id=\"Text\" top=\"80%\" left=\"0\" height=\"20%\" width=\"100%\" fit=\"scroll\"/></layout></head><body>")
            parts.forEachIndexed { i, _ -> append("<par dur=\"5000ms\"><img src=\"image_$i\" region=\"Image\"/></par>") }
            if (!text.isNullOrEmpty()) append("<par dur=\"5000ms\"><text src=\"text_0.txt\" region=\"Text\"/></par>")
            append("</body></smil>")
        }
        body.addPart(PduPart().apply {
            contentId = "<smil>".toByteArray(); contentLocation = "smil.xml".toByteArray()
            contentType = ContentType.APP_SMIL.toByteArray(); data = smil.toByteArray()
        })
        parts.forEachIndexed { i, p ->
            body.addPart(PduPart().apply {
                contentType = p.mime.toByteArray(); contentLocation = "image_$i".toByteArray()
                contentId = "<image_$i>".toByteArray(); name = "image_$i".toByteArray(); data = p.bytes
            })
        }
        if (!text.isNullOrEmpty()) {
            body.addPart(PduPart().apply {
                contentType = "text/plain".toByteArray(); charset = CharacterSets.UTF_8
                contentLocation = "text_0.txt".toByteArray(); contentId = "<text_0>".toByteArray(); data = text.toByteArray(Charsets.UTF_8)
            })
        }
        req.body = body
        req.contentType = ContentType.MULTIPART_RELATED.toByteArray()
        req.messageSize = parts.sumOf { it.bytes.size }.toLong() + (text?.length ?: 0)

        val pdu = PduComposer(ctx, req).make()
        if (pdu == null) { markBox(ctx, mmsUri, Telephony.Mms.MESSAGE_BOX_FAILED); return }
        val f = File(dir(ctx), "send_${System.nanoTime()}.pdu").apply { writeBytes(pdu) }
        val uri = shareUri(ctx, f)
        grant(ctx, uri, write = false)
        val sent = PendingIntent.getBroadcast(ctx, mmsUri.hashCode(),
            Intent(ctx, MmsResultReceiver::class.java).setAction(ACTION_SENT).setData(mmsUri).putExtra("file", f.path),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        try {
            SmsSender.manager(ctx).sendMultimediaMessage(ctx, uri, null, null, sent)
        } catch (e: Exception) {
            Log.w(TAG, "send failed", e)
            markBox(ctx, mmsUri, Telephony.Mms.MESSAGE_BOX_FAILED)
        }
    }

    /** Re-send a failed picture message from what's stored. */
    fun resend(ctx: Context, mmsId: Long) {
        val (text, atts) = MessageStore.mmsParts(ctx, mmsId)
        val addrs = ArrayList<String>()
        ctx.contentResolver.query(Uri.parse("content://mms/$mmsId/addr"), arrayOf("address"), "type = 151", null, null)?.use { c ->
            while (c.moveToNext()) c.getString(0)?.let { addrs += it }
        }
        val parts = atts.filter { it.isImage }.mapNotNull { a ->
            ctx.contentResolver.openInputStream(a.uri)?.use { Outgoing(a.mime, it.readBytes(), a.name ?: "image") }
        }
        val uri = Uri.parse("content://mms/$mmsId")
        markBox(ctx, uri, Telephony.Mms.MESSAGE_BOX_OUTBOX)
        sendStored(ctx, uri, addrs, text, parts)
    }

    fun markBox(ctx: Context, uri: Uri, box: Int) {
        runCatching { ctx.contentResolver.update(uri, ContentValues().apply { put(Telephony.Mms.MESSAGE_BOX, box) }, null, null) }
    }

    // ---------- Receiving ----------

    fun onPush(ctx: Context, data: ByteArray, subId: Int) {
        val pdu = PduParser(data).parse()
        if (pdu !is NotificationInd) return
        val location = pdu.contentLocation?.let { String(it) } ?: return
        val f = File(dir(ctx), "dl_${System.nanoTime()}.pdu")
        f.createNewFile()
        val uri = shareUri(ctx, f)
        grant(ctx, uri, write = true)
        val done = PendingIntent.getBroadcast(ctx, f.name.hashCode(),
            Intent(ctx, MmsResultReceiver::class.java).setAction(ACTION_DOWNLOADED)
                .putExtra("file", f.path).putExtra("tid", pdu.transactionId).putExtra("sub", subId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val sm = if (subId >= 0) SmsSender.managerFor(ctx, subId) else SmsSender.manager(ctx)
        sm.downloadMultimediaMessage(ctx, location, uri, null, done)
    }

    fun onDownloaded(ctx: Context, file: File, transactionId: ByteArray?, subId: Int) {
        val bytes = file.readBytes()
        file.delete()
        val pdu = PduParser(bytes).parse() as? RetrieveConf ?: return
        val me = myNumber(ctx)
        val from = pdu.from?.string ?: ""
        val others = LinkedHashSet<String>()
        if (from.isNotBlank()) others += from
        (pdu.to.orEmpty().toList() + pdu.cc.orEmpty().toList()).mapNotNull { it?.string }
            .filter { it.isNotBlank() && (me == null || !Addresses.same(it, me)) }.forEach { others += it }
        if (others.isEmpty()) others += "Unknown"
        val threadId = MessageStore.threadIdFor(ctx, others)
        persistIncoming(ctx, pdu, threadId, from, others.toList())
        transactionId?.let { ack(ctx, it, subId) }
        MessageEvents.changed()
        Notifier.incoming(ctx, threadId)
        ThreadsWidget.refresh(ctx)
    }

    /** Tell the carrier the message arrived (M-NotifyResp.ind), so it doesn't keep re-sending the notice. */
    private fun ack(ctx: Context, transactionId: ByteArray, subId: Int) = runCatching {
        val resp = NotifyRespInd(PduHeaders.CURRENT_MMS_VERSION, transactionId, PduHeaders.STATUS_RETRIEVED)
        val pdu = PduComposer(ctx, resp).make() ?: return@runCatching
        val f = File(dir(ctx), "ack_${System.nanoTime()}.pdu").apply { writeBytes(pdu) }
        val uri = shareUri(ctx, f)
        grant(ctx, uri, write = false)
        val pi = PendingIntent.getBroadcast(ctx, f.name.hashCode(),
            Intent(ctx, MmsResultReceiver::class.java).setAction(ACTION_ACK_SENT).putExtra("file", f.path),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val sm = if (subId >= 0) SmsSender.managerFor(ctx, subId) else SmsSender.manager(ctx)
        sm.sendMultimediaMessage(ctx, uri, null, null, pi)
    }

    // ---------- Storing (the default SMS app writes its own MMS rows) ----------

    private fun persistOutgoing(ctx: Context, threadId: Long, to: List<String>, text: String?, parts: List<Outgoing>, now: Long): Uri? {
        val cr = ctx.contentResolver
        val v = ContentValues().apply {
            put(Telephony.Mms.THREAD_ID, threadId); put(Telephony.Mms.DATE, now / 1000); put(Telephony.Mms.DATE_SENT, now / 1000)
            put(Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_BOX_OUTBOX); put(Telephony.Mms.READ, 1); put(Telephony.Mms.SEEN, 1)
            put(Telephony.Mms.MESSAGE_TYPE, PduHeaders.MESSAGE_TYPE_SEND_REQ); put(Telephony.Mms.MMS_VERSION, PduHeaders.CURRENT_MMS_VERSION)
            put(Telephony.Mms.CONTENT_TYPE, ContentType.MULTIPART_RELATED); put(Telephony.Mms.MESSAGE_CLASS, "personal")
            put(Telephony.Mms.PRIORITY, PduHeaders.PRIORITY_NORMAL); put(Telephony.Mms.TEXT_ONLY, if (parts.isEmpty()) 1 else 0)
            put(Telephony.Mms.MESSAGE_SIZE, parts.sumOf { it.bytes.size } + (text?.length ?: 0))
        }
        val uri = cr.insert(Telephony.Mms.CONTENT_URI, v) ?: return null
        val id = uri.lastPathSegment ?: return null
        parts.forEachIndexed { i, p -> insertPart(ctx, id, p.mime, "image_$i", p.bytes, null) }
        if (!text.isNullOrEmpty()) insertPart(ctx, id, "text/plain", "text_0.txt", null, text)
        insertAddr(ctx, id, "insert-address-token", PduHeaders.FROM)
        to.forEach { insertAddr(ctx, id, it, PduHeaders.TO) }
        return uri
    }

    private fun persistIncoming(ctx: Context, pdu: RetrieveConf, threadId: Long, from: String, all: List<String>) {
        val cr = ctx.contentResolver
        val now = System.currentTimeMillis() / 1000
        val v = ContentValues().apply {
            put(Telephony.Mms.THREAD_ID, threadId); put(Telephony.Mms.DATE, now)
            put(Telephony.Mms.DATE_SENT, if (pdu.date > 0) pdu.date else now)
            put(Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_BOX_INBOX); put(Telephony.Mms.READ, 0); put(Telephony.Mms.SEEN, 0)
            put(Telephony.Mms.MESSAGE_TYPE, PduHeaders.MESSAGE_TYPE_RETRIEVE_CONF); put(Telephony.Mms.MMS_VERSION, PduHeaders.CURRENT_MMS_VERSION)
            put(Telephony.Mms.CONTENT_TYPE, pdu.contentType?.let { String(it) } ?: ContentType.MULTIPART_MIXED)
            pdu.messageId?.let { put(Telephony.Mms.MESSAGE_ID, String(it)) }
            pdu.transactionId?.let { put(Telephony.Mms.TRANSACTION_ID, String(it)) }
            pdu.subject?.let { put(Telephony.Mms.SUBJECT, it.string); put(Telephony.Mms.SUBJECT_CHARSET, it.characterSet) }
        }
        val uri = cr.insert(Telephony.Mms.CONTENT_URI, v) ?: return
        val id = uri.lastPathSegment ?: return
        val body = pdu.body
        if (body != null) for (i in 0 until body.partsNum) {
            val p = body.getPart(i)
            val ct = p.contentType?.let { String(it) } ?: continue
            val nm = (p.name ?: p.filename ?: p.contentLocation)?.let { String(it) } ?: "part_$i"
            val data = p.data ?: continue
            if (ct.startsWith("text/") && ct != ContentType.APP_SMIL) {
                val cs = runCatching { CharacterSets.getMimeName(p.charset) }.getOrNull() ?: "UTF-8"
                insertPart(ctx, id, ct, nm, null, runCatching { String(data, charset(cs)) }.getOrElse { String(data) })
            } else {
                insertPart(ctx, id, ct, nm, data, null)
            }
        }
        insertAddr(ctx, id, from, PduHeaders.FROM)
        all.filter { it != from }.forEach { insertAddr(ctx, id, it, PduHeaders.TO) }
    }

    private fun insertPart(ctx: Context, mmsId: String, ct: String, name: String, data: ByteArray?, text: String?) {
        val v = ContentValues().apply {
            put("mid", mmsId); put("ct", ct); put("cl", name); put("name", name); put("cid", "<$name>")
            if (text != null) { put("text", text); put("chset", CharacterSets.UTF_8) }
        }
        val partUri = ctx.contentResolver.insert(Uri.parse("content://mms/$mmsId/part"), v) ?: return
        if (data != null) runCatching { ctx.contentResolver.openOutputStream(partUri)?.use { it.write(data) } }
    }

    private fun insertAddr(ctx: Context, mmsId: String, address: String, type: Int) {
        val v = ContentValues().apply { put("address", address); put("type", type); put("charset", CharacterSets.UTF_8); put("msg_id", mmsId) }
        runCatching { ctx.contentResolver.insert(Uri.parse("content://mms/$mmsId/addr"), v) }
    }
}

/** Incoming MMS notice from the carrier (only the default SMS app receives it). */
class MmsWapPushReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION) return
        if (intent.type != "application/vnd.wap.mms-message") return
        val data = intent.getByteArrayExtra("data") ?: return
        val sub = intent.getIntExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, -1)
        async { runCatching { Mms.onPush(ctx, data, sub) }.onFailure { Log.w(TAG, "push", it) } }
    }
}

/** Results of our own MMS sends and downloads (never exported). */
class MmsResultReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val code = resultCode
        async {
            val file = intent.getStringExtra("file")?.let(::File)
            when (intent.action) {
                Mms.ACTION_SENT -> {
                    file?.delete()
                    val uri = intent.data ?: return@async
                    if (code == Activity.RESULT_OK) Mms.markBox(ctx, uri, Telephony.Mms.MESSAGE_BOX_SENT)
                    else { Mms.markBox(ctx, uri, Telephony.Mms.MESSAGE_BOX_FAILED); Notifier.sendFailed(ctx, uri) }
                    MessageEvents.changed()
                }
                Mms.ACTION_DOWNLOADED -> {
                    if (code == Activity.RESULT_OK && file != null && file.length() > 0) {
                        runCatching { Mms.onDownloaded(ctx, file, intent.getByteArrayExtra("tid"), intent.getIntExtra("sub", -1)) }
                            .onFailure { Log.w(TAG, "parse", it) }
                    } else {
                        Log.w(TAG, "download failed: $code")
                        file?.delete()
                        Notifier.downloadFailed(ctx)
                    }
                }
                Mms.ACTION_ACK_SENT -> file?.delete()
            }
        }
    }
}

@Suppress("unused") private fun Bundle?.orEmpty() = this ?: Bundle()
