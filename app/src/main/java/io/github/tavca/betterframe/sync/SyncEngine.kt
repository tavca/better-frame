package io.github.tavca.betterframe.sync

import android.content.Context
import android.util.DisplayMetrics
import android.view.WindowManager
import io.github.tavca.betterframe.R
import io.github.tavca.betterframe.data.AlbumEntity
import io.github.tavca.betterframe.data.AlbumType
import io.github.tavca.betterframe.data.AppDatabase
import io.github.tavca.betterframe.data.MediaEntity
import io.github.tavca.betterframe.data.SettingsRepository
import io.github.tavca.betterframe.data.SyncState
import io.github.tavca.betterframe.sources.MediaSource
import io.github.tavca.betterframe.sources.RemoteItem
import io.github.tavca.betterframe.sources.SourceContext
import io.github.tavca.betterframe.util.Thumbs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max

/** Downloads albums to the device and keeps them in step with their sources. */
class SyncEngine(
    private val context: Context,
    private val db: AppDatabase,
    private val settings: SettingsRepository,
    private val http: OkHttpClient,
) {
    private val locks = ConcurrentHashMap<Long, Mutex>()

    /** Long edge of stored images: the screen size, capped so weak devices are not overloaded. */
    val maxEdge: Int by lazy {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        max(dm.widthPixels, dm.heightPixels).coerceIn(1280, 2560)
    }

    fun sourceContext() = SourceContext(context, http, maxEdge)

    fun albumDir(albumId: Long) = File(context.noBackupFilesDir, "media/$albumId")

    suspend fun syncAll() {
        db.albums().all().filter { it.type != AlbumType.META }.forEach { runCatching { sync(it.id) } }
    }

    /** [manual]: started by the user, so items that failed too often are tried again. */
    suspend fun sync(albumId: Long, manual: Boolean = false) {
        val album = db.albums().get(albumId) ?: return
        if (album.type == AlbumType.META) {
            db.albums().members(albumId).forEach { runCatching { sync(it.albumId, manual) } }
            return
        }
        if (manual) db.media().resetFailures(albumId)
        locks.getOrPut(albumId) { Mutex() }.withLock { syncLocked(album) }
    }

    private suspend fun syncLocked(album: AlbumEntity) = withContext(Dispatchers.IO) {
        val albums = db.albums()
        val media = db.media()
        albums.setSyncState(album.id, SyncState.RUNNING, context.getString(R.string.sync_checking))
        try {
            val prefs = settings.current()
            val includeVideos = album.videoMode.includeVideos(prefs.includeVideos)
            val source = MediaSource.create(album.type, MediaSource.config(album), sourceContext())
            val remote = source.list().filter { includeVideos || !it.isVideo }.distinctBy { it.remoteId }
            val remoteById = remote.associateBy { it.remoteId }

            // Remove what disappeared upstream, and videos if they are excluded now. If the source could
            // not list everything, a missing photo may still be in the album, so it stays.
            val warning = source.warning
            val existing = media.forAlbum(album.id)
            val gone = existing.filter { it.remoteId !in remoteById && (warning == null || (it.isVideo && !includeVideos)) }
            gone.forEach(::deleteFiles)
            // In parts: SQLite on old Android versions takes at most 999 values per statement.
            gone.map { it.id }.chunked(500).forEach { media.deleteIds(it) }

            // Track new items right away, so their date and title are known.
            val known = existing.map { it.remoteId }.toHashSet()
            val now = System.currentTimeMillis()
            media.insertAll(remote.filter { it.remoteId !in known }.map {
                MediaEntity(albumId = album.id, remoteId = it.remoteId, isVideo = it.isVideo,
                    dateTaken = it.dateTaken, title = it.title, dateAdded = now)
            })

            val pending = media.forAlbum(album.id)
                .filter { it.remoteId in remoteById && it.localPath == null && !it.evicted && it.failures < MAX_FAILURES }
                .sortedByDescending { it.dateTaken ?: it.dateAdded }
            val dir = albumDir(album.id).apply { mkdirs() }
            val done = AtomicInteger()
            val failed = AtomicInteger()
            val total = pending.size
            var lastError: String? = null

            if (total > 0) {
                albums.setSyncState(album.id, SyncState.RUNNING, context.getString(R.string.sync_downloading, 0, total))
                val gate = Semaphore(PARALLEL_DOWNLOADS)
                for (chunk in pending.chunked(50)) {
                    val resolved = source.resolve(chunk.mapNotNull { remoteById[it.remoteId] }).associateBy { it.remoteId }
                    coroutineScope {
                        chunk.map { row ->
                            async {
                                gate.withPermit {
                                    val item = resolved[row.remoteId]
                                    val ok = item != null && runCatching { download(source, item, row, dir) }
                                        .onFailure { e -> if (e is CancellationException) throw e; lastError = e.message }
                                        .isSuccess
                                    if (!ok) {
                                        failed.incrementAndGet()
                                        media.update(row.copy(failures = row.failures + 1))
                                    }
                                    val n = done.incrementAndGet()
                                    if (n % 5 == 0 || n == total) {
                                        albums.setSyncState(album.id, SyncState.RUNNING, context.getString(R.string.sync_downloading, n, total))
                                    }
                                }
                            }
                        }.awaitAll()
                    }
                }
            }
            enforceStorageLimit(prefs.maxStorageMb)

            val downloads = when {
                failed.get() == 0 -> null
                failed.get() == total -> context.getString(R.string.sync_all_failed, lastError.toString())
                else -> context.getString(R.string.sync_some_failed, failed.get(), total, lastError.toString())
            }
            val msg = listOfNotNull(warning, downloads).joinToString("\n").ifEmpty { null }
            withContext(NonCancellable) {
                albums.finishSync(album.id, if (failed.get() == total && total > 0) SyncState.ERROR else SyncState.OK, msg, System.currentTimeMillis())
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) { albums.setSyncState(album.id, SyncState.IDLE, null) }
            throw e
        } catch (e: Exception) {
            withContext(NonCancellable) {
                albums.finishSync(album.id, SyncState.ERROR, e.message ?: e.javaClass.simpleName, System.currentTimeMillis())
            }
            throw e
        }
    }

    private suspend fun download(source: MediaSource, item: RemoteItem, row: MediaEntity, dir: File) {
        val key = sha1(item.remoteId)
        val tmp = File(dir, "$key.download")
        val blur = File(dir, "$key.b.jpg")
        try {
            source.open(item).use { input -> FileOutputStream(tmp).use { input.copyTo(it, 64 * 1024) } }
            val (file, result) = if (item.isVideo) {
                val out = File(dir, "$key.mp4")
                if (!tmp.renameTo(out)) throw java.io.IOException("Could not save video")
                out to MediaProcessor.processVideo(out, blur)
            } else {
                val out = File(dir, "$key.jpg")
                out to MediaProcessor.processImage(tmp, out, blur, maxEdge)
            }
            db.media().update(
                row.copy(
                    localPath = file.absolutePath,
                    blurPath = blur.takeIf { it.exists() }?.absolutePath,
                    width = result.width,
                    height = result.height,
                    dateTaken = result.dateTaken ?: row.dateTaken,
                    sizeBytes = result.bytes + blur.length() + Thumbs.fileFor(file.absolutePath).length(),
                    failures = 0,
                )
            )
        } finally {
            tmp.delete()
        }
    }

    /** Deletes the oldest photos (by date taken) until the downloads fit in [maxMb]. */
    suspend fun enforceStorageLimit(maxMb: Int) {
        if (maxMb > 0) enforceStorageLimitBytes(maxMb.toLong() * 1024 * 1024)
    }

    internal suspend fun enforceStorageLimitBytes(limit: Long) {
        val media = db.media()
        var total = media.totalBytes()
        while (total > limit) {
            val batch = media.oldestDownloaded(100)
            if (batch.isEmpty()) break
            for (row in batch) {
                if (total <= limit) break
                deleteFiles(row)
                media.update(row.copy(localPath = null, blurPath = null, sizeBytes = 0, evicted = true))
                total -= row.sizeBytes
            }
        }
    }

    fun deleteFiles(row: MediaEntity) {
        row.localPath?.let { File(it).delete(); Thumbs.fileFor(it).delete() }
        row.blurPath?.let { File(it).delete() }
    }

    fun deleteAlbumFiles(albumId: Long) {
        albumDir(albumId).deleteRecursively()
    }

    companion object {
        private const val PARALLEL_DOWNLOADS = 3
        private const val MAX_FAILURES = 5

        fun sha1(s: String): String =
            MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
