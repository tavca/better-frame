package io.github.tavca.betterframe.slideshow

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.PorterDuff
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import io.github.tavca.betterframe.data.CropFocus
import java.io.File

/** Decodes slides at display size and recycles bitmap memory between slides. */
class BitmapLoader(private val lowRam: Boolean) {
    private val pool = ArrayList<Bitmap>(2)

    /** Decodes [path] no larger than needed to cover [reqW]×[reqH]. Safe to call off the main thread. */
    fun decode(path: String, reqW: Int, reqH: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= reqW && bounds.outHeight / (sample * 2) >= reqH) sample *= 2
        val config = if (lowRam) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = config
            inMutable = true
        }
        val w = (bounds.outWidth + sample - 1) / sample
        val h = (bounds.outHeight + sample - 1) / sample
        val needed = w * h * (if (config == Bitmap.Config.RGB_565) 2 else 4)
        val reuse = synchronized(pool) {
            pool.firstOrNull { it.config == config && it.allocationByteCount >= needed }?.also { pool.remove(it) }
        }
        opts.inBitmap = reuse
        return try {
            BitmapFactory.decodeFile(path, opts)
        } catch (e: IllegalArgumentException) {
            // inBitmap did not fit after all: decode into fresh memory.
            reuse?.recycle()
            opts.inBitmap = null
            BitmapFactory.decodeFile(path, opts)
        } catch (e: OutOfMemoryError) {
            clear()
            opts.inBitmap = null
            opts.inSampleSize = sample * 2
            runCatching { BitmapFactory.decodeFile(path, opts) }.getOrNull()
        }
    }

    fun decodeSmall(path: String?): Bitmap? =
        path?.takeIf { File(it).exists() }?.let { runCatching { BitmapFactory.decodeFile(it) }.getOrNull() }

    /** Gives a bitmap that is no longer displayed back for reuse. */
    fun release(bitmap: Bitmap?) {
        if (bitmap == null || bitmap.isRecycled) return
        if (!bitmap.isMutable) { bitmap.recycle(); return }
        synchronized(pool) {
            if (pool.size < 2) pool += bitmap else bitmap.recycle()
        }
    }

    fun clear() = synchronized(pool) {
        pool.forEach { it.recycle() }
        pool.clear()
    }
}

/** One full-screen slide: an optional blurred background and the photo on top. */
@SuppressLint("ViewConstructor")
class SlideLayer(context: Context) : FrameLayout(context) {
    val blur = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        setColorFilter(Color.argb(110, 0, 0, 0), PorterDuff.Mode.SRC_ATOP)
    }
    val image = ImageView(context).apply { scaleType = ImageView.ScaleType.MATRIX }

    var bitmap: Bitmap? = null
        private set
    private var blurBitmap: Bitmap? = null

    init {
        addView(blur, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(image, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        outlineProvider = null
        visibility = View.INVISIBLE
    }

    /** Shows [bmp] placed by [placement]; returns the previously shown bitmaps for reuse. */
    fun bind(
        bmp: Bitmap?,
        blurBmp: Bitmap?,
        viewW: Int,
        viewH: Int,
        crop: Boolean,
        focus: CropFocus,
        backgroundColor: Int,
    ): Pair<Bitmap?, Bitmap?> {
        val old = bitmap to blurBitmap
        bitmap = bmp
        blurBitmap = blurBmp
        setBackgroundColor(backgroundColor)
        blur.setImageBitmap(blurBmp)
        blur.visibility = if (blurBmp != null) View.VISIBLE else View.GONE
        image.setImageBitmap(bmp)
        if (bmp != null) {
            val p = ScaleDecider.place(bmp.width, bmp.height, viewW, viewH, crop, focus)
            image.imageMatrix = Matrix().apply { setScale(p.scale, p.scale); postTranslate(p.dx, p.dy) }
        }
        return old
    }

    /** Detaches the bitmaps (after the layer is hidden) so they can be reused. */
    fun clear(): Pair<Bitmap?, Bitmap?> {
        val old = bitmap to blurBitmap
        image.setImageBitmap(null)
        blur.setImageBitmap(null)
        bitmap = null
        blurBitmap = null
        return old
    }

    fun resetTransforms() {
        animate().cancel()
        image.animate().cancel()
        alpha = 1f; translationX = 0f; translationY = 0f; scaleX = 1f; scaleY = 1f
        image.scaleX = 1f; image.scaleY = 1f; image.translationX = 0f; image.translationY = 0f
    }
}
