package io.github.tavca.betterframe.sync

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import io.github.tavca.betterframe.util.Blur
import io.github.tavca.betterframe.util.Dates
import io.github.tavca.betterframe.util.Thumbs
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Turns downloaded originals into display-ready files once, during sync, so that the
 * slideshow only has to decode small JPEGs:
 *  - images are scaled to the screen size, rotated upright and stored as JPEG
 *  - a tiny blurred copy is stored for the "blurred background" option
 */
object MediaProcessor {
    private const val BLUR_EDGE = 48

    data class Result(val width: Int, val height: Int, val dateTaken: Long?, val bytes: Long)

    fun processImage(src: File, out: File, blurOut: File, maxEdge: Int): Result {
        val exif = runCatching { ExifInterface(src.absolutePath) }.getOrNull()
        val orientation = exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            ?: ExifInterface.ORIENTATION_NORMAL
        val taken = exif?.let {
            Dates.parseExif(it.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
                ?: Dates.parseExif(it.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED))
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(src.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IOException("Unsupported image format (${bounds.outMimeType ?: "unknown"})")
        }
        val longEdge = max(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (longEdge / (sample * 2) >= maxEdge) sample *= 2

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        var bmp = BitmapFactory.decodeFile(src.absolutePath, opts) ?: throw IOException("Could not decode image")
        try {
            val matrix = orientationMatrix(orientation)
            val scale = maxEdge.toFloat() / max(bmp.width, bmp.height)
            if (scale < 1f) matrix.postScale(scale, scale)
            if (!matrix.isIdentity) {
                val transformed = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
                if (transformed !== bmp) bmp.recycle()
                bmp = transformed
            }
            writeJpeg(bmp, out, 90)
            writeBlur(bmp, blurOut)
            Thumbs.write(bmp, Thumbs.fileFor(out.absolutePath))
            return Result(bmp.width, bmp.height, taken, out.length())
        } finally {
            bmp.recycle()
        }
    }

    /** Videos are kept as they are; only their size, date and a blurred first frame are read. */
    fun processVideo(file: File, blurOut: File): Result {
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(file.absolutePath)
            var w = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var h = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rotation = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) { val t = w; w = h; h = t }
            val date = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)?.let(::parseVideoDate)
            val frame = runCatching {
                if (Build.VERSION.SDK_INT >= 27) mmr.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 512, 512)
                else mmr.getFrameAtTime(0)
            }.getOrNull()
            if (frame != null) {
                writeBlur(frame, blurOut)
                runCatching { Thumbs.write(frame, Thumbs.fileFor(file.absolutePath)) }
                frame.recycle()
            }
            return Result(w, h, date, file.length())
        } finally {
            runCatching { mmr.release() }
        }
    }

    /** MediaMetadataRetriever dates look like "20240512T101530.000Z". */
    private fun parseVideoDate(s: String): Long? {
        val m = Regex("""(\d{4})(\d{2})(\d{2})T(\d{2})(\d{2})(\d{2})""").find(s) ?: return null
        val (y, mo, d, h, mi, se) = m.destructured
        if (y.toInt() < 1971) return null
        return Dates.parse("$y-$mo-${d}T$h:$mi:${se}Z")
    }

    private fun writeBlur(src: Bitmap, out: File) {
        val scale = BLUR_EDGE.toFloat() / max(src.width, src.height)
        val w = (src.width * scale).roundToInt().coerceAtLeast(1)
        val h = (src.height * scale).roundToInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(src, w, h, true)
        val blurred = Blur.blur(small, radius = 2)
        if (small !== src) small.recycle()
        writeJpeg(blurred, out, 80)
        blurred.recycle()
    }

    private fun writeJpeg(bmp: Bitmap, out: File, quality: Int) {
        val tmp = File(out.parentFile, out.name + ".part")
        FileOutputStream(tmp).use { if (!bmp.compress(Bitmap.CompressFormat.JPEG, quality, it)) throw IOException("JPEG encoding failed") }
        if (!tmp.renameTo(out)) throw IOException("Could not save ${out.name}")
    }

    private fun orientationMatrix(orientation: Int) = Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { postRotate(90f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { postRotate(270f); postScale(-1f, 1f) }
        }
    }
}
