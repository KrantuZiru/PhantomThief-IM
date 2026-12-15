package com.krantu.phantomthiefim.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.SpannableString
import android.text.style.URLSpan
import android.text.util.Linkify
import android.widget.Toast

/** Web addresses, email addresses and phone numbers in message text, and opening them. */
object Links {
    enum class Kind { WEB, EMAIL, PHONE, FILE }

    /** One link: [start] until [end] in the text, as typed in [text], opening [uri]. */
    class Link(val start: Int, val end: Int, val text: String, val uri: Uri, val kind: Kind, val mime: String? = null)

    fun find(text: String): List<Link> {
        if (text.isBlank()) return emptyList()
        val s = SpannableString(text)
        if (!Linkify.addLinks(s, Linkify.WEB_URLS or Linkify.EMAIL_ADDRESSES or Linkify.PHONE_NUMBERS)) return emptyList()
        return s.getSpans(0, s.length, URLSpan::class.java).mapNotNull { span ->
            val start = s.getSpanStart(span); val end = s.getSpanEnd(span)
            if (start < 0 || end <= start) return@mapNotNull null
            val typed = text.substring(start, end)
            val uri = Uri.parse(span.url)
            when (uri.scheme?.lowercase()) {
                // A bare "example.com" gets https, not the http Linkify gives it
                "http", "https" -> Link(start, end, typed,
                    if (typed.contains("://")) uri else Uri.parse("https://$typed"), Kind.WEB)
                "mailto" -> Link(start, end, typed, uri, Kind.EMAIL)
                "tel" -> Link(start, end, typed, uri, Kind.PHONE)
                else -> null   // nothing else (rtsp, ftp...) is opened from a text
            }
        }.sortedBy { it.start }
    }

    /** Web links go to the browser, emails to the mail app, numbers to the dialler (never straight to a call). */
    fun open(ctx: Context, link: Link) {
        val intent = when (link.kind) {
            Kind.WEB -> Intent(Intent.ACTION_VIEW, link.uri).addCategory(Intent.CATEGORY_BROWSABLE)
            Kind.EMAIL -> Intent(Intent.ACTION_SENDTO, link.uri)
            Kind.PHONE -> Intent(Intent.ACTION_DIAL, link.uri)
            // an attachment (audio clip, contact card...): whichever app handles that type, allowed to read just this part
            Kind.FILE -> Intent(Intent.ACTION_VIEW).setDataAndType(link.uri, link.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try { ctx.startActivity(intent) }
        catch (_: ActivityNotFoundException) { Toast.makeText(ctx, "No app here can open that", Toast.LENGTH_SHORT).show() }
        catch (_: SecurityException) { Toast.makeText(ctx, "That app isn't allowed to open it", Toast.LENGTH_SHORT).show() }
    }
}
