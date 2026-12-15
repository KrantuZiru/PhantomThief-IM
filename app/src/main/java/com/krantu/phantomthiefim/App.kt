package com.krantu.phantomthiefim

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.Telephony
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.krantu.phantomthiefim.data.MessageStore
import com.krantu.phantomthiefim.notify.Notifier
import com.krantu.phantomthiefim.sms.MessageEvents
import com.krantu.phantomthiefim.sms.SmsSender
import java.util.concurrent.TimeUnit

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifier.createChannels(this)
    }
}

/**
 * "Send later": the text is stored straight away as a queued message (so it shows in the
 * conversation with the spinning sending icon), and a background job sends it at the time.
 */
object Scheduler {
    fun schedule(ctx: Context, address: String, body: String, atMillis: Long) {
        val threadId = MessageStore.threadIdFor(ctx, listOf(address))
        val v = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address); put(Telephony.Sms.BODY, body); put(Telephony.Sms.DATE, atMillis)
            put(Telephony.Sms.READ, 1); put(Telephony.Sms.SEEN, 1); put(Telephony.Sms.THREAD_ID, threadId)
            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_QUEUED)
        }
        val uri = ctx.contentResolver.insert(Telephony.Sms.CONTENT_URI, v) ?: return
        val delay = (atMillis - System.currentTimeMillis()).coerceAtLeast(0)
        val req = OneTimeWorkRequestBuilder<ScheduledSendWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setInputData(workDataOf("uri" to uri.toString()))
            .addTag("scheduled").addTag(uri.toString())
            .build()
        WorkManager.getInstance(ctx).enqueue(req)
        MessageEvents.changed()
    }

    /** Cancelling = deleting the queued message; the job then finds nothing to send. */
    fun cancel(ctx: Context, smsId: Long) {
        val uri = Uri.parse("content://sms/$smsId")
        WorkManager.getInstance(ctx).cancelAllWorkByTag(uri.toString())
        ctx.contentResolver.delete(uri, null, null)
        MessageEvents.changed()
    }
}

class ScheduledSendWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val uri = Uri.parse(inputData.getString("uri") ?: return Result.success())
        var address: String? = null; var body: String? = null; var type = -1
        applicationContext.contentResolver.query(uri, arrayOf("address", "body", "type"), null, null, null)?.use { c ->
            if (c.moveToFirst()) { address = c.getString(0); body = c.getString(1); type = c.getInt(2) }
        }
        if (address == null || body == null || type != Telephony.Sms.MESSAGE_TYPE_QUEUED) return Result.success()
        SmsSender.sendStored(applicationContext, uri, address!!, body!!)
        MessageEvents.changed()
        return Result.success()
    }
}
