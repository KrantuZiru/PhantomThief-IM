package com.krantu.phantomthiefim.data

import android.content.ContentValues
import android.content.Context
import android.provider.BlockedNumberContract
import android.provider.BlockedNumberContract.BlockedNumbers

/**
 * The phone's shared block list. Only the default texting and phone apps may use it; Android then
 * drops texts and calls from blocked numbers before any app sees them.
 */
@androidx.annotation.WorkerThread
object Blocking {
    fun available(ctx: Context) = runCatching { BlockedNumberContract.canCurrentUserBlockNumbers(ctx) }.getOrDefault(false)

    fun isBlocked(ctx: Context, number: String) = runCatching { BlockedNumberContract.isBlocked(ctx, number) }.getOrDefault(false)

    fun block(ctx: Context, number: String): Boolean = runCatching {
        ctx.contentResolver.insert(BlockedNumbers.CONTENT_URI, ContentValues().apply { put(BlockedNumbers.COLUMN_ORIGINAL_NUMBER, number) }) != null
    }.getOrDefault(false)

    fun unblock(ctx: Context, number: String) { runCatching { BlockedNumberContract.unblock(ctx, number) } }
}
