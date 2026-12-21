package io.github.tavca.betterframe.robo

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Looper
import android.view.View
import io.github.tavca.betterframe.BetterFrameApp
import io.github.tavca.betterframe.data.MediaEntity
import io.github.tavca.betterframe.sync.MediaProcessor
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId

/** Runs the main looper and lets background threads (Room, IO) work until [condition] holds. */
fun waitUntil(timeoutMs: Long = 10_000, condition: () -> Boolean) {
    val end = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < end) {
        shadowOf(Looper.getMainLooper()).idle()
        if (condition()) return
        Thread.sleep(20)
    }
    shadowOf(Looper.getMainLooper()).idle()
    check(condition()) { "Condition not met within $timeoutMs ms" }
}

/** Advances the (paused) main-looper clock, e.g. to reach the next slide. */
fun advanceClock(ms: Long) {
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
}

/** A colourful test photo with a label, as JPEG bytes. */
fun testJpeg(w: Int, h: Int, hue: Int, label: String): ByteArray {
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val a = Color.HSVToColor(floatArrayOf(hue.toFloat(), 0.6f, 0.95f))
    val b = Color.HSVToColor(floatArrayOf(((hue + 60) % 360).toFloat(), 0.8f, 0.45f))
    p.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), a, b, Shader.TileMode.CLAMP)
    c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
    p.shader = null
    p.color = Color.argb(200, 255, 255, 255)
    c.drawCircle(w * 0.72f, h * 0.3f, h * 0.12f, p)
    p.color = Color.argb(220, 20, 60, 40)
    val path = android.graphics.Path().apply {
        moveTo(0f, h.toFloat()); lineTo(w * 0.35f, h * 0.45f); lineTo(w * 0.6f, h * 0.75f)
        lineTo(w * 0.8f, h * 0.55f); lineTo(w.toFloat(), h * 0.8f); lineTo(w.toFloat(), h.toFloat()); close()
    }
    c.drawPath(path, p)
    p.color = Color.WHITE
    p.textSize = h * 0.08f
    c.drawText(label, w * 0.05f, h * 0.15f, p)
    val out = ByteArrayOutputStream()
    bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
    return out.toByteArray()
}

/** Serves fixed paths; anything else is a 404. */
class MapDispatcher(private val routes: MutableMap<String, () -> MockResponse>) : Dispatcher() {
    val requests = mutableListOf<String>()
    override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.path.orEmpty()
        synchronized(requests) { requests += "${request.method} $path" }
        return routes[path]?.invoke() ?: MockResponse().setResponseCode(404)
    }
}

fun jpegResponse(bytes: ByteArray) = MockResponse().setHeader("Content-Type", "image/jpeg").setBody(Buffer().write(bytes))

/** Saves a software rendering of [view] for people to look at (build/screenshots). */
fun screenshot(view: View, name: String) {
    val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    view.draw(Canvas(bmp))
    saveScreenshot(bmp, name)
}

fun saveScreenshot(bmp: Bitmap, name: String) {
    val dir = File("build/screenshots").apply { mkdirs() }
    File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

/**
 * Adds real, processed photos (display copy, blur and thumbnail on disk; no network) to an
 * album. Photo i is titled "Photo i+1" and taken on the 10th of month i+1 of [year].
 */
fun seedPhotos(app: BetterFrameApp, albumId: Long, sizes: List<Pair<Int, Int>>, year: Int = 2024): List<Long> = runBlocking {
    val dir = app.sync.albumDir(albumId).apply { mkdirs() }
    val rows = sizes.mapIndexed { i, (w, h) ->
        val src = File(dir, "src$i.jpg").apply { writeBytes(testJpeg(w, h, (i * 70 + albumId.toInt() * 40) % 360, "Photo ${i + 1}")) }
        val out = File(dir, "p$i.jpg")
        val blur = File(dir, "p$i.b.jpg")
        val r = MediaProcessor.processImage(src, out, blur, app.sync.maxEdge)
        src.delete()
        MediaEntity(
            albumId = albumId, remoteId = "r$i", localPath = out.absolutePath, blurPath = blur.absolutePath,
            width = r.width, height = r.height, title = "Photo ${i + 1}", sizeBytes = r.bytes,
            dateTaken = LocalDate.of(year, 1 + i % 12, 10).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(),
        )
    }
    app.db.media().insertAll(rows)
    app.db.media().forAlbum(albumId).sortedBy { it.remoteId.drop(1).toInt() }.map { it.id }
}
