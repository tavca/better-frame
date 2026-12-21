package io.github.tavca.betterframe.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Small previews for the album overview and photo grid. Each lives next to its download as
 * `<key>.t.jpg`, so no database column is needed. Sync writes it; for items downloaded by an
 * older version it is made the first time it is needed.
 */
object Thumbs {
    /** Shorter edge of a thumbnail, in pixels: sharp enough for grid cells and album covers. */
    const val EDGE = 256

    fun fileFor(localPath: String): File {
        val f = File(localPath)
        return File(f.parentFile, f.name.substringBefore('.') + ".t.jpg")
    }

    /** Writes a thumbnail of [src] (an upright, decoded image or video frame) to [out]. */
    fun write(src: Bitmap, out: File) {
        val scale = EDGE.toFloat() / min(src.width, src.height)
        val small = if (scale < 1f) {
            Bitmap.createScaledBitmap(src, (src.width * scale).roundToInt().coerceAtLeast(1), (src.height * scale).roundToInt().coerceAtLeast(1), true)
        } else src
        try {
            val tmp = File(out.parentFile, out.name + ".part")
            FileOutputStream(tmp).use { if (!small.compress(Bitmap.CompressFormat.JPEG, 82, it)) throw IOException("JPEG encoding failed") }
            if (!tmp.renameTo(out)) throw IOException("Could not save ${out.name}")
        } finally {
            if (small !== src) small.recycle()
        }
    }

    /** The thumbnail of a downloaded item, made now if it is missing. Call off the main thread. */
    fun ensure(localPath: String, isVideo: Boolean): File? {
        val out = fileFor(localPath)
        if (out.exists()) return out
        if (!File(localPath).exists()) return null
        val frame = if (isVideo) videoFrame(localPath) else decodeSampled(localPath, EDGE)
        frame ?: return null
        return try {
            write(frame, out)
            out
        } catch (e: IOException) {
            null
        } finally {
            frame.recycle()
        }
    }

    /** Decodes [path] with the largest power-of-two reduction that keeps the shorter edge ≥ [minEdge]. */
    fun decodeSampled(path: String, minEdge: Int, config: Bitmap.Config = Bitmap.Config.ARGB_8888): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (min(bounds.outWidth, bounds.outHeight) / (sample * 2) >= minEdge) sample *= 2
        return runCatching {
            BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = config })
        }.getOrNull()
    }

    private fun videoFrame(path: String): Bitmap? {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(path)
            if (Build.VERSION.SDK_INT >= 27) mmr.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 512, 512)
            else mmr.getFrameAtTime(0)
        } catch (e: RuntimeException) {
            null
        } finally {
            runCatching { mmr.release() }
        }
    }
}
