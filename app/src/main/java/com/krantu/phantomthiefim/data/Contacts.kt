package com.krantu.phantomthiefim.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.provider.ContactsContract
import android.util.LruCache
import androidx.core.content.ContextCompat
import com.krantu.phantomthiefim.Addresses
import com.krantu.phantomthiefim.Prefs
import com.krantu.phantomthiefim.R
import java.io.File

object Contacts {
    private val cache = LruCache<String, Contact>(500)
    private val bitmaps = LruCache<String, Bitmap>(80)
    /** Portraits that are only the no-photo silhouette; those are drawn without the snapshot frame. */
    private val silhouettes = java.util.Collections.newSetFromMap(java.util.WeakHashMap<Bitmap, Boolean>())
    @Volatile private var silhouetteArt: Bitmap? = null

    fun isSilhouette(b: Bitmap?) = b != null && synchronized(silhouettes) { b in silhouettes }

    /** The no-photo art at full size (it lives in drawable-nodpi, so it isn't rescaled on load). */
    fun silhouette(ctx: Context): Bitmap =
        silhouetteArt ?: BitmapFactory.decodeResource(ctx.resources, R.drawable.default_user_icon).also { silhouetteArt = it }

    fun canRead(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun lookup(ctx: Context, address: String): Contact {
        val key = Addresses.key(address)
        cache.get(key)?.let { return it }
        var c = Contact(null, null, null)
        if (canRead(ctx) && address.isNotBlank()) {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(address))
            runCatching {
                ctx.contentResolver.query(uri, arrayOf(
                    ContactsContract.PhoneLookup.DISPLAY_NAME,
                    ContactsContract.PhoneLookup.PHOTO_URI,
                    ContactsContract.PhoneLookup.LOOKUP_KEY), null, null, null)?.use { cur ->
                    if (cur.moveToFirst()) c = Contact(cur.getString(0), cur.getString(1)?.let(Uri::parse), cur.getString(2))
                }
            }
        }
        cache.put(key, c)
        return c
    }

    fun displayName(ctx: Context, address: String) = lookup(ctx, address).name ?: address.ifBlank { ctx.getString(R.string.unknown_sender) }

    fun clearCache() { cache.evictAll(); bitmaps.evictAll() }
    fun forgetPortrait(address: String) { bitmaps.snapshot().keys.filter { it.startsWith(Addresses.key(address) + "@") }.forEach { bitmaps.remove(it) } }

    fun portraitFile(ctx: Context, address: String) = File(File(ctx.filesDir, "portraits").apply { mkdirs() }, Addresses.key(address).replace(Regex("[^A-Za-z0-9]"), "_") + ".jpg")

    /**
     * Square portrait for an address, [sizePx] wide: the user's chosen portrait if any,
     * then the contact photo, then the default silhouette.
     */
    fun portrait(ctx: Context, address: String, sizePx: Int): Bitmap {
        val ck = Addresses.key(address) + "@" + sizePx
        bitmaps.get(ck)?.let { return it }
        val custom = portraitFile(ctx, address).takeIf { it.exists() && Prefs(ctx).portraitFor(address) != null }
        val src: Bitmap? = when {
            custom != null -> BitmapFactory.decodeFile(custom.path)
            else -> lookup(ctx, address).photo?.let { u -> runCatching { ctx.contentResolver.openInputStream(u)?.use(BitmapFactory::decodeStream) }.getOrNull() }
        }
        val out = centerCrop(src ?: silhouette(ctx), sizePx)
        if (src == null) synchronized(silhouettes) { silhouettes += out }
        bitmaps.put(ck, out)
        return out
    }

    fun centerCrop(b: Bitmap, size: Int): Bitmap {
        val s = minOf(b.width, b.height)
        val src = Rect((b.width - s) / 2, (b.height - s) / 2, (b.width + s) / 2, (b.height + s) / 2)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(b, src, Rect(0, 0, size, size), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return out
    }

    /** Contacts with phone numbers matching [query], for the new-conversation picker. */
    fun search(ctx: Context, query: String, limit: Int = 60): List<Pair<String, String>> {
        if (!canRead(ctx)) return emptyList()
        val out = ArrayList<Pair<String, String>>()
        val uri = if (query.isBlank()) ContactsContract.CommonDataKinds.Phone.CONTENT_URI
                  else Uri.withAppendedPath(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(query))
        runCatching {
            ctx.contentResolver.query(uri, arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER), null, null,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE NOCASE ASC")?.use { c ->
                val seen = HashSet<String>()
                while (c.moveToNext() && out.size < limit) {
                    val name = c.getString(0) ?: continue
                    val num = c.getString(1) ?: continue
                    if (seen.add(Addresses.key(num))) out += name to num
                }
            }
        }
        return out
    }
}
