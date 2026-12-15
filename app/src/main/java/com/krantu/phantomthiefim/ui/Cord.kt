package com.krantu.phantomthiefim.ui

import android.graphics.PointF

/**
 * The cord that runs down a conversation, from each sender's snapshot (or your bubble's point)
 * to the next. Every link between two messages crosses the edge between their rows, so both
 * rows draw the same whole link, each clipped to its own bounds: the halves always line up.
 */
object Cord {
    /** Far end of a link, in this row's own coordinates, and the seed both rows shape it with. */
    class Link(val x: Float, val y: Float, val seed: Long)

    /** The links to the message above and the message below (null at either end of the conversation). */
    class Seg(val above: Link?, val below: Link?)

    fun compute(anchors: List<PointF>, heights: List<Int>, ids: List<Long>): List<Seg> =
        List(anchors.size) { i ->
            Seg(
                above = if (i > 0) Link(anchors[i - 1].x, anchors[i - 1].y - heights[i - 1], ids[i - 1]) else null,
                below = if (i < anchors.size - 1) Link(anchors[i + 1].x, heights[i] + anchors[i + 1].y, ids[i]) else null)
        }
}
