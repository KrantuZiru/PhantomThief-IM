package com.krantu.phantomthiefim.ui

import android.content.ContentValues
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.krantu.phantomthiefim.ui.draw.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Full-screen picture: pinch to zoom, drag to pan, double-tap to reset, long-press to save. */
class ImageViewerActivity : AppCompatActivity() {

    private val m = Matrix()
    private var scale = 1f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data ?: run { finish(); return }
        val root = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }
        val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; contentDescription = "Picture" }
        root.addView(iv, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        setupScreen(root)

        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                runCatching {
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
                    var s = 1
                    while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= 2400) s *= 2
                    contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }
                }.getOrNull()
            }
            if (bmp == null) { finish(); return@launch }
            iv.setImageBitmap(bmp)
        }

        val scaler = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val f = d.scaleFactor
                val next = (scale * f).coerceIn(1f, 6f)
                val real = next / scale; scale = next
                m.postScale(real, real, d.focusX, d.focusY); apply(iv); return true
            }
        })
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                if (scale > 1f) { m.postTranslate(-dx, -dy); apply(iv) }; return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean { m.reset(); scale = 1f; apply(iv); return true }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean { if (scale == 1f) finish(); return true }
            override fun onLongPress(e: MotionEvent) = save(uri)
        })
        iv.setOnTouchListener { _, e -> scaler.onTouchEvent(e); gestures.onTouchEvent(e); true }
        if (dp(1f) < 0) finish()
    }

    private fun apply(iv: ImageView) {
        iv.scaleType = ImageView.ScaleType.MATRIX
        if (scale == 1f) { iv.scaleType = ImageView.ScaleType.FIT_CENTER; return }
        val base = Matrix()
        val d = iv.drawable ?: return
        val s = minOf(iv.width.toFloat() / d.intrinsicWidth, iv.height.toFloat() / d.intrinsicHeight)
        base.postScale(s, s)
        base.postTranslate((iv.width - d.intrinsicWidth * s) / 2f, (iv.height - d.intrinsicHeight * s) / 2f)
        base.postConcat(m)
        iv.imageMatrix = base
    }

    /** Copy into Pictures/Phantom Thief IM (no storage permission needed on Android 10+). */
    private fun save(uri: android.net.Uri) {
        lifecycleScope.launch(Dispatchers.IO) {
            val ok = runCatching {
                val mime = intent.getStringExtra("mime") ?: contentResolver.getType(uri) ?: "image/jpeg"
                val ext = mime.substringAfter('/').replace("jpeg", "jpg")
                val v = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "PTIM_${System.currentTimeMillis()}.$ext")
                    put(MediaStore.Images.Media.MIME_TYPE, mime)
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Phantom Thief IM")
                }
                val out = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)!!
                contentResolver.openOutputStream(out)!!.use { o -> contentResolver.openInputStream(uri)!!.use { it.copyTo(o) } }
            }.isSuccess
            withContext(Dispatchers.Main) { Toast.makeText(this@ImageViewerActivity, if (ok) "Saved to Pictures" else "Couldn't save", Toast.LENGTH_SHORT).show() }
        }
    }
}
