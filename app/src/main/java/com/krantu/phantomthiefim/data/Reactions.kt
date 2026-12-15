package com.krantu.phantomthiefim.data

/**
 * Phones that can't send real reactions over SMS fall back to text such as
 * `Loved “see you soon”` (iPhone) or `Reacted 😂 to “see you soon”` (Google Messages).
 * These are folded onto the message they refer to and drawn as stamps instead.
 */
object Reactions {
    private val apple = linkedMapOf(
        "Loved" to "❤️", "Liked" to "👍", "Disliked" to "👎", "Laughed at" to "😂",
        "Emphasized" to "‼️", "Emphasised" to "‼️", "Questioned" to "❓",
    )
    private val quoteOpen = "[“\"'‘]"
    private val quoteClose = "[”\"'’]"
    private val appleRx = Regex("^(${apple.keys.joinToString("|") { Regex.escape(it) }}) $quoteOpen(.*)$quoteClose\\s*$", RegexOption.DOT_MATCHES_ALL)
    private val googleRx = Regex("^Reacted (\\S+) to $quoteOpen(.*)$quoteClose\\s*$", RegexOption.DOT_MATCHES_ALL)
    private val removedRx = Regex("^Removed (?:a|an) .+ from $quoteOpen.*$quoteClose\\s*$", RegexOption.DOT_MATCHES_ALL)

    /** emoji + quoted text, or null if [body] isn't a reaction. */
    fun parse(body: String?): Pair<String, String>? {
        val b = body?.trim() ?: return null
        appleRx.matchEntire(b)?.let { return apple.getValue(it.groupValues[1]) to it.groupValues[2] }
        googleRx.matchEntire(b)?.let { return it.groupValues[1] to it.groupValues[2] }
        return null
    }

    fun isRemoval(body: String?) = body != null && removedRx.matches(body.trim())

    fun describeSnippet(s: String): String = parse(s)?.let { "${it.first} “${it.second.take(40)}”" } ?: s

    private fun norm(s: String) = s.replace(Regex("\\s+"), " ").trim().trimEnd('…', '.').lowercase()

    fun fold(msgs: List<MessageItem>): List<MessageItem> {
        val out = ArrayList<MessageItem>(msgs.size)
        for (m in msgs) {
            if (isRemoval(m.body)) continue
            val r = parse(m.body)
            if (r != null && m.attachments.isEmpty()) {
                val quoted = norm(r.second)
                // newest earlier message whose text matches (quotes are often truncated)
                val idx = out.indexOfLast { t ->
                    val tb = t.body?.let(::norm) ?: return@indexOfLast false
                    quoted.isNotEmpty() && (tb == quoted || tb.startsWith(quoted) || (quoted.length > 20 && quoted.startsWith(tb.take(20))))
                }
                if (idx >= 0) {
                    val t = out[idx]
                    out[idx] = t.copy(reactions = t.reactions + Reaction(r.first, !m.incoming))
                    continue
                }
            }
            out += m
        }
        return out
    }
}
