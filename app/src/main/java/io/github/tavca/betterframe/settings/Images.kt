package io.github.tavca.betterframe.settings

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import io.github.tavca.betterframe.util.Thumbs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext

/**
 * Thumbnails for the overview and the photo grid. Decoding runs on two background threads at
 * most, and decoded thumbnails stay in a memory cache sized to the device, so scrolling a grid
 * of thousands of photos stays smooth on weak frames.
 */
object ThumbnailCache {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val decoder = Dispatchers.IO.limitedParallelism(2)

    private var cache: LruCache<String, ImageBitmap>? = null

    private fun cache(context: Context): LruCache<String, ImageBitmap> = cache ?: synchronized(this) {
        cache ?: run {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            // An eighth of the app's heap, at most 32 MB: around 100 to 400 thumbnails.
            val bytes = (am.memoryClass.toLong() * 1024 * 1024 / 8).coerceAtMost(32L * 1024 * 1024).toInt()
            object : LruCache<String, ImageBitmap>(bytes) {
                override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 2
            }.also { cache = it }
        }
    }

    fun cached(context: Context, path: String): ImageBitmap? = cache(context).get(path)

    suspend fun load(context: Context, path: String, isVideo: Boolean): ImageBitmap? {
        cached(context, path)?.let { return it }
        return withContext(decoder) {
            val file = Thumbs.ensure(path, isVideo) ?: return@withContext null
            // Thumbnails are JPEGs without transparency: 16-bit color halves their memory.
            val bmp = Thumbs.decodeSampled(file.absolutePath, Thumbs.EDGE, Bitmap.Config.RGB_565) ?: return@withContext null
            bmp.asImageBitmap().also { cache(context).put(path, it) }
        }
    }

    fun clear() {
        cache?.evictAll()
    }
}

/** The thumbnail of a downloaded item; null while it loads or if there is none. */
@Composable
fun rememberThumbnail(path: String?, isVideo: Boolean): State<ImageBitmap?> {
    val context = LocalContext.current.applicationContext
    val initial = path?.let { ThumbnailCache.cached(context, it) }
    val state = remember(path) { mutableStateOf(initial) }
    LaunchedEffect(path) {
        if (state.value == null && path != null) state.value = ThumbnailCache.load(context, path, isVideo)
    }
    return state
}

/** A photo decoded at about the size it is shown at (shorter side at least [minEdge] px, when the file is that big). */
@Composable
fun rememberFullImage(path: String?, isVideo: Boolean, minEdge: Int): State<ImageBitmap?> {
    val context = LocalContext.current.applicationContext
    val state = remember(path, minEdge) { mutableStateOf(path?.let { ThumbnailCache.cached(context, it) }) }
    LaunchedEffect(path, minEdge) {
        state.value = when {
            path == null -> null
            // Videos show their first frame (the thumbnail) with a play symbol.
            isVideo -> ThumbnailCache.load(context, path, true)
            else -> {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                val config = if (am.isLowRamDevice) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
                withContext(Dispatchers.IO) { Thumbs.decodeSampled(path, minEdge, config) }?.asImageBitmap() ?: state.value
            }
        }
    }
    return state
}
