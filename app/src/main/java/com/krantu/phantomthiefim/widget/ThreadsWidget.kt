package com.krantu.phantomthiefim.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.RemoteViews
import com.krantu.phantomthiefim.Prefs
import com.krantu.phantomthiefim.R
import com.krantu.phantomthiefim.data.Contacts
import com.krantu.phantomthiefim.data.MessageStore
import com.krantu.phantomthiefim.sms.ioScope
import com.krantu.phantomthiefim.ui.ConversationActivity
import com.krantu.phantomthiefim.ui.MainActivity
import com.krantu.phantomthiefim.ui.draw.dp
import com.krantu.phantomthiefim.ui.views.ThreadRowView
import kotlinx.coroutines.launch

/**
 * Home-screen widget with the three latest threads. Widgets can't host custom views, so each
 * row is the app's own thread row drawn into a picture.
 */
class ThreadsWidget : AppWidgetProvider() {

    companion object {
        private val ROWS = intArrayOf(R.id.widget_row0, R.id.widget_row1, R.id.widget_row2)

        fun refresh(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, ThreadsWidget::class.java))
            if (ids.isNotEmpty()) ioScope.launch { update(ctx, mgr, ids) }
        }

        private fun update(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
            val threads = runCatching { MessageStore.threads(ctx).take(3) }.getOrDefault(emptyList())
            val colors = Prefs(ctx).colors
            val width = ctx.dp(300f).toInt()
            for (id in ids) {
                val rv = RemoteViews(ctx.packageName, R.layout.widget_threads)
                rv.setInt(R.id.widget_root, "setBackgroundColor", colors.dark)
                ROWS.forEachIndexed { i, rowId ->
                    val t = threads.getOrNull(i)
                    if (t == null) { rv.setViewVisibility(rowId, View.GONE); return@forEachIndexed }
                    val view = ThreadRowView(ctx).apply {
                        thread = t; photo = Contacts.portrait(ctx, t.address, ctx.dp(41.67f).toInt())
                    }
                    view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
                    view.layout(0, 0, view.measuredWidth, view.measuredHeight)
                    val bmp = Bitmap.createBitmap(view.measuredWidth, view.measuredHeight, Bitmap.Config.ARGB_8888)
                    view.draw(Canvas(bmp))
                    rv.setViewVisibility(rowId, View.VISIBLE)
                    rv.setImageViewBitmap(rowId, bmp)
                    rv.setOnClickPendingIntent(rowId, PendingIntent.getActivity(ctx, t.threadId.toInt(),
                        Intent(ctx, ConversationActivity::class.java).putExtra(ConversationActivity.EXTRA_THREAD, t.threadId)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                }
                rv.setOnClickPendingIntent(R.id.widget_header, PendingIntent.getActivity(ctx, 0,
                    Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
                mgr.updateAppWidget(id, rv)
            }
        }
    }

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        ioScope.launch { try { update(ctx, mgr, ids) } finally { pending.finish() } }
    }
}
