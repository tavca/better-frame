package io.github.tavca.betterframe.sources

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Xml
import androidx.annotation.StringRes
import io.github.tavca.betterframe.R
import io.github.tavca.betterframe.data.AlbumConfig
import io.github.tavca.betterframe.data.AlbumEntity
import io.github.tavca.betterframe.data.AlbumType
import io.github.tavca.betterframe.util.Http
import io.github.tavca.betterframe.util.MediaTypes
import io.github.tavca.betterframe.util.SecretBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.Credentials
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

class SourceException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** What a source needs from the app. */
class SourceContext(
    val context: Context,
    val http: OkHttpClient,
    /** Images are fetched at most this large on their long edge, when the source can scale on its side. */
    val maxEdge: Int,
) {
    /** A message in the user's language, for errors shown under an album. */
    fun str(@StringRes id: Int, vararg args: Any): String = context.getString(id, *args)
}

interface MediaSource {
    /** Lists every item currently in the album. */
    suspend fun list(): List<RemoteItem>

    /** Fills in download URLs for sources that only issue them on demand. */
    suspend fun resolve(items: List<RemoteItem>): List<RemoteItem> = items

    /** Opens the bytes of an item. The caller closes the stream. */
    suspend fun open(item: RemoteItem): InputStream

    /** A friendly album name, if the source knows one (shown after "Test"). */
    val suggestedName: String? get() = null

    /**
     * Set by [list] when the source could not list the whole album: a message for the user. Items
     * missing from such a list may still exist, so they must not be deleted from the device.
     */
    val warning: String? get() = null

    companion object {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun config(album: AlbumEntity): AlbumConfig =
            runCatching { json.decodeFromString(AlbumConfig.serializer(), album.config) }.getOrDefault(AlbumConfig())

        fun create(type: AlbumType, config: AlbumConfig, ctx: SourceContext): MediaSource = when (type) {
            AlbumType.LOCAL -> LocalSource(config, ctx)
            AlbumType.GOOGLE_PHOTOS -> GooglePhotosSource(config, ctx)
            AlbumType.ICLOUD ->
                if (ICloudAlbumParser.key(config.url) != null) ICloudAlbumSource(config, ctx) else ICloudSource(config, ctx)
            AlbumType.WEBDAV -> WebDavSource(config, ctx)
            AlbumType.JSON -> JsonSource(config, ctx)
            AlbumType.RSS -> RssSource(config, ctx)
            AlbumType.META -> throw SourceException("A meta album has no source of its own")
        }
    }
}

/** Shared HTTP plumbing. */
abstract class HttpSource(protected val config: AlbumConfig, protected val ctx: SourceContext) : MediaSource {
    protected open fun authorize(builder: Request.Builder): Request.Builder = builder

    protected fun requireUrl(): String {
        val url = config.url.trim()
        if (url.toHttpUrlOrNull() == null) throw SourceException(ctx.str(R.string.error_invalid_link))
        return url
    }

    protected suspend fun getText(url: String, userAgent: String? = null): Pair<String, String> = withContext(Dispatchers.IO) {
        val builder = Request.Builder().url(url)
        userAgent?.let { builder.header("User-Agent", it) }
        ctx.http.newCall(authorize(builder).build()).execute().use { resp ->
            checkOk(resp)
            resp.body!!.string() to resp.request.url.toString()
        }
    }

    override suspend fun open(item: RemoteItem): InputStream = withContext(Dispatchers.IO) {
        val url = item.url ?: throw SourceException("No download link for ${item.remoteId}")
        val resp = ctx.http.newCall(authorize(Request.Builder().url(url)).build()).execute()
        if (!resp.isSuccessful) {
            resp.close()
            throw SourceException(ctx.str(R.string.error_download_http, resp.code))
        }
        resp.body!!.byteStream()
    }

    protected fun checkOk(resp: Response) {
        if (!resp.isSuccessful) {
            throw SourceException(
                when (resp.code) {
                    401, 403 -> ctx.str(R.string.error_access_denied, resp.code)
                    404 -> ctx.str(R.string.error_not_found)
                    else -> ctx.str(R.string.error_http, resp.code)
                }
            )
        }
    }

    protected fun newXmlParser(text: String): XmlPullParser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        setInput(text.reader())
    }
}

class JsonSource(config: AlbumConfig, ctx: SourceContext) : HttpSource(config, ctx) {
    override suspend fun list(): List<RemoteItem> {
        val (text, finalUrl) = getText(requireUrl())
        return try {
            JsonFeedParser.parse(text, finalUrl)
        } catch (e: Exception) {
            val detail = if (e is JsonFeedParser.NoImageListException) ctx.str(R.string.error_json_no_list) else e.message.orEmpty()
            throw SourceException(ctx.str(R.string.error_json, detail), e)
        }
    }
}

class RssSource(config: AlbumConfig, ctx: SourceContext) : HttpSource(config, ctx) {
    override suspend fun list(): List<RemoteItem> {
        val (text, finalUrl) = getText(requireUrl())
        return try {
            RssParser.parse(newXmlParser(text), finalUrl)
        } catch (e: Exception) {
            throw SourceException(ctx.str(R.string.error_feed, e.message.orEmpty()), e)
        }
    }
}

/**
 * A shared album, read the way its page does it: in batches of 300, each naming the next one.
 * If that stops working, the page itself still holds the first batch.
 */
class GooglePhotosSource(config: AlbumConfig, ctx: SourceContext) : HttpSource(config, ctx) {
    private var name: String? = null
    override val suggestedName get() = name
    private var complete = true
    override val warning get() = if (complete) null else ctx.str(R.string.sync_list_incomplete)

    override suspend fun list(): List<RemoteItem> {
        val url = requireUrl()
        complete = true
        val items = findShareRef(url)?.let { listBatches(it) }?.takeIf { it.isNotEmpty() } ?: listFromPage(url)
        if (items.isEmpty()) throw SourceException(ctx.str(R.string.error_google_photos))
        return items.map {
            RemoteItem(it.id, GooglePhotosParser.downloadUrl(it, ctx.maxEdge), it.isVideo, it.timestamp, null)
        }
    }

    /** Short links redirect to the full link with the album's id and key, so the large page is not needed. */
    private suspend fun findShareRef(link: String): GooglePhotosParser.ShareRef? = withContext(Dispatchers.IO) {
        val client = ctx.http.newBuilder().followRedirects(false).followSslRedirects(false).build()
        var url = link.toHttpUrlOrNull()
        repeat(MAX_REDIRECTS) {
            val current = url ?: return@withContext null
            GooglePhotosParser.shareRef(current.toString())?.let { return@withContext it }
            val req = Request.Builder().url(current).header("User-Agent", Http.BROWSER_USER_AGENT).build()
            url = client.newCall(req).execute().use { resp ->
                if (!resp.isRedirect) {
                    checkOk(resp)
                    return@withContext null
                }
                resp.header("Location")?.let(current::resolve)
            }
        }
        null
    }

    /** Every item, or null if not even the first batch could be read. */
    private suspend fun listBatches(ref: GooglePhotosParser.ShareRef): List<GooglePhotosParser.Item>? {
        val items = LinkedHashMap<String, GooglePhotosParser.Item>()
        val tokens = HashSet<String>()
        var token: String? = null
        var total = 0
        repeat(MAX_BATCHES) { n ->
            val batch = fetchBatch(ref, token)
            if (batch == null) {
                if (n == 0) return null
                complete = false
                return items.values.toList()
            }
            if (n == 0) {
                name = batch.title
                total = batch.total ?: 0
            }
            val before = items.size
            batch.items.forEach { items[it.id] = it }
            token = batch.nextToken
            if (token == null) {
                // Google's total can be off by one or so; only a clear gap means that something is missing.
                complete = total - items.size <= maxOf(5, total / 20)
                return items.values.toList()
            }
            // The same token again, or nothing new: asking on would never end.
            if (!tokens.add(token!!) || items.size == before) {
                complete = false
                return items.values.toList()
            }
        }
        complete = false
        return items.values.toList()
    }

    private suspend fun fetchBatch(ref: GooglePhotosParser.ShareRef, token: String?): GooglePhotosParser.Batch? {
        val req = Request.Builder().url(ref.rpcUrl)
            .header("User-Agent", Http.BROWSER_USER_AGENT)
            .post(FormBody.Builder().add("f.req", GooglePhotosParser.batchRequest(ref, token)).build())
            .build()
        for (attempt in 0..RETRY_DELAYS_MS.size) {
            if (attempt > 0) delay(RETRY_DELAYS_MS[attempt - 1])
            try {
                val (code, text) = withContext(Dispatchers.IO) {
                    ctx.http.newCall(req).execute().use { it.code to if (it.isSuccessful) it.body!!.string() else "" }
                }
                if (code in 200..299) return GooglePhotosParser.parseBatchResponse(text)
                if (code != 429 && code < 500) return null
            } catch (_: IOException) {
                // A dropped connection: try again.
            }
        }
        return null
    }

    private suspend fun listFromPage(url: String): List<GooglePhotosParser.Item> {
        val (html, _) = getText(url, Http.BROWSER_USER_AGENT)
        val batch = GooglePhotosParser.parsePageData(html)
        name = batch?.title ?: GooglePhotosParser.title(html)
        complete = batch != null && batch.nextToken == null
        return batch?.items ?: GooglePhotosParser.parse(html)
    }

    private companion object {
        const val MAX_REDIRECTS = 5
        /** 60,000 items; only there so that a misbehaving server cannot keep the sync going forever. */
        const val MAX_BATCHES = 200
        val RETRY_DELAYS_MS = longArrayOf(1_000, 3_000)
    }
}

/** Apple's older shared albums (icloud.com/sharedalbum/#<token>); see [ICloudAlbumSource] for the newer ones. */
class ICloudSource(config: AlbumConfig, ctx: SourceContext) : HttpSource(config, ctx) {
    private var host: String? = null
    private val checksums = HashMap<String, String>()
    private var name: String? = null
    override val suggestedName get() = name
    private var complete = true
    override val warning get() = if (complete) null else ctx.str(R.string.sync_list_incomplete)

    /** Apple sends the list of a large album in one piece, and can take a minute or more before it starts. */
    private val patientHttp by lazy { ctx.http.newBuilder().readTimeout(3, TimeUnit.MINUTES).build() }

    private suspend fun post(path: String, body: String): String = withContext(Dispatchers.IO) {
        val token = ICloudParser.token(config.url) ?: throw SourceException(ctx.str(R.string.error_icloud_link))
        host?.let { return@withContext post(it, token, path, body) }
        try {
            post(ICloudParser.ANY_HOST, token, path, body)
        } catch (e: SourceException) {
            throw e
        } catch (e: IOException) {
            // The host that knows all albums did not answer; the token itself also tells where the album was created.
            post(ICloudParser.hostFor(token) ?: throw e, token, path, body)
        }
    }

    private fun post(firstHost: String, token: String, path: String, body: String): String {
        var current = firstHost
        repeat(4) {
            val req = Request.Builder().url("https://$current/$token/sharedstreams/$path")
                .header("Origin", "https://www.icloud.com")
                .header("Referer", "https://www.icloud.com/sharedalbum/")
                .header("User-Agent", Http.BROWSER_USER_AGENT)
                .post(body.toRequestBody("text/plain".toMediaType()))
                .build()
            patientHttp.newCall(req).execute().use { resp ->
                // iCloud answers 330 with the right host for this album.
                if (resp.code == 330) {
                    current = (resp.header("X-Apple-MMe-Host")
                        ?: Regex("\"X-Apple-MMe-Host\"\\s*:\\s*\"([^\"]+)\"").find(resp.body?.string().orEmpty())?.groupValues?.get(1))
                        ?.takeIf { it.matches(Regex("[\\w-]+\\.icloud\\.com")) }
                        ?: throw SourceException("iCloud redirected without a host")
                    return@use
                }
                if (resp.code == 404) throw SourceException(ctx.str(R.string.error_icloud_moved))
                checkOk(resp)
                host = current
                return resp.body!!.string()
            }
        }
        throw SourceException("iCloud kept redirecting")
    }

    override suspend fun list(): List<RemoteItem> {
        val text = post("webstream", "{\"streamCtag\":null}")
        val (streamName, photos) = try {
            ICloudParser.parseStream(text)
        } catch (e: Exception) {
            throw SourceException(ctx.str(R.string.error_icloud, e.message.orEmpty()), e)
        }
        name = streamName
        // Apple sometimes sends an empty list for an album that has photos.
        complete = photos.isNotEmpty()
        checksums.clear()
        photos.forEach { checksums[it.guid] = it.checksum }
        return photos.map { RemoteItem(it.guid, null, it.isVideo, it.date, it.caption?.takeIf(String::isNotBlank)) }
    }

    override suspend fun resolve(items: List<RemoteItem>): List<RemoteItem> {
        val out = ArrayList<RemoteItem>(items.size)
        for (chunk in items.chunked(25)) {
            val urls = ICloudParser.parseAssetUrls(post("webasseturls", ICloudParser.assetRequestBody(chunk.map { it.remoteId })))
            chunk.forEach { item -> out += item.copy(url = checksums[item.remoteId]?.let(urls::get)) }
        }
        return out
    }
}

class WebDavSource(config: AlbumConfig, ctx: SourceContext) : HttpSource(config, ctx) {
    private val password by lazy { SecretBox.decrypt(config.secret) }

    override fun authorize(builder: Request.Builder): Request.Builder =
        if (config.username.isNotEmpty()) builder.header("Authorization", Credentials.basic(config.username, password, Charsets.UTF_8))
        else builder

    private suspend fun propfind(url: String): List<WebDavParser.Entry> = withContext(Dispatchers.IO) {
        val body = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getcontenttype/><d:getetag/><d:getlastmodified/><d:getcontentlength/></d:prop></d:propfind>"""
        val req = authorize(Request.Builder().url(url))
            .header("Depth", "1")
            .method("PROPFIND", body.toRequestBody("application/xml; charset=utf-8".toMediaType()))
            .build()
        ctx.http.newCall(req).execute().use { resp ->
            checkOk(resp)
            WebDavParser.parse(newXmlParser(resp.body!!.string()))
        }
    }

    override suspend fun list(): List<RemoteItem> {
        val root = requireUrl().let { if (it.endsWith("/")) it else "$it/" }
        val out = mutableListOf<RemoteItem>()
        val visited = HashSet<String>()
        suspend fun walk(url: String, depth: Int) {
            val selfPath = url.toHttpUrlOrNull()?.encodedPath?.trimEnd('/')
            if (!visited.add(selfPath ?: url)) return
            for (e in propfind(url)) {
                val abs = MediaTypes.resolve(url, e.href)
                val path = abs.toHttpUrlOrNull()?.encodedPath?.trimEnd('/')
                if (path == selfPath) continue
                if (e.isCollection) {
                    if (config.recursive && depth < 8) walk(if (abs.endsWith("/")) abs else "$abs/", depth + 1)
                    continue
                }
                val video = MediaTypes.isVideoMime(e.contentType) || MediaTypes.isVideoName(e.name)
                val image = MediaTypes.isImageMime(e.contentType) || MediaTypes.isImageName(e.name)
                if (!video && !image) continue
                val version = e.etag ?: e.lastModified?.toString() ?: ""
                out += RemoteItem("$abs#$version", abs, video, null, e.name.substringBeforeLast('.'))
            }
        }
        walk(root, 0)
        return out
    }
}

/**
 * A folder on the device, chosen with the system folder picker (Storage Access Framework),
 * or a MediaStore bucket on devices without a picker (many TVs).
 */
class LocalSource(private val config: AlbumConfig, private val ctx: SourceContext) : MediaSource {
    private val resolver get() = ctx.context.contentResolver

    override suspend fun list(): List<RemoteItem> = withContext(Dispatchers.IO) {
        when {
            config.treeUri.isNotEmpty() -> listTree(Uri.parse(config.treeUri))
            config.bucketId.isNotEmpty() -> listBucket(config.bucketId)
            else -> throw SourceException(ctx.str(R.string.error_choose_folder))
        }
    }

    private fun listTree(tree: Uri): List<RemoteItem> {
        val out = mutableListOf<RemoteItem>()
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val pending = ArrayDeque(listOf(rootId to 0))
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        while (pending.isNotEmpty()) {
            val (docId, depth) = pending.removeFirst()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            val cursor = try {
                resolver.query(children, projection, null, null, null)
            } catch (e: SecurityException) {
                throw SourceException(ctx.str(R.string.error_folder_lost), e)
            } ?: continue
            cursor.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val name = c.getString(1).orEmpty()
                    val mime = c.getString(2)
                    val modified = c.getLong(3).takeIf { it > 0 }
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (config.recursive && depth < 8 && !name.startsWith(".")) pending += id to depth + 1
                        continue
                    }
                    val video = MediaTypes.isVideoMime(mime)
                    if (!video && !MediaTypes.isImageMime(mime)) continue
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                    out += RemoteItem("$id#${modified ?: 0}", uri.toString(), video, modified, name.substringBeforeLast('.'))
                }
            }
        }
        return out
    }

    private fun listBucket(bucketId: String): List<RemoteItem> {
        val out = mutableListOf<RemoteItem>()
        fun query(collection: Uri, video: Boolean) {
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.DATE_MODIFIED,
                "datetaken",
            )
            resolver.query(collection, projection, "bucket_id = ?", arrayOf(bucketId), null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val name = c.getString(1).orEmpty()
                    val modified = c.getLong(2)
                    val taken = c.getLong(3).takeIf { it > 0 } ?: (modified * 1000).takeIf { it > 0 }
                    val uri = ContentUris.withAppendedId(collection, id)
                    out += RemoteItem("ms:${if (video) "v" else "i"}:$id#$modified", uri.toString(), video, taken, name.substringBeforeLast('.'))
                }
            }
        }
        try {
            query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false)
            query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
        } catch (e: SecurityException) {
            throw SourceException(ctx.str(R.string.error_permission), e)
        }
        return out
    }

    override suspend fun open(item: RemoteItem): InputStream = withContext(Dispatchers.IO) {
        resolver.openInputStream(Uri.parse(item.url)) ?: throw SourceException("Cannot open ${item.title}")
    }

    companion object {
        data class Bucket(val id: String, val name: String, val count: Int)

        /** Folders that contain photos or videos, from the MediaStore. Needs the read permission. */
        fun buckets(context: Context): List<Bucket> {
            val counts = LinkedHashMap<String, Pair<String, Int>>()
            for (collection in listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)) {
                runCatching {
                    context.contentResolver.query(collection, arrayOf("bucket_id", "bucket_display_name"), null, null, null)?.use { c ->
                        while (c.moveToNext()) {
                            val id = c.getString(0) ?: continue
                            val name = c.getString(1) ?: "Unnamed"
                            val old = counts[id]
                            counts[id] = name to ((old?.second ?: 0) + 1)
                        }
                    }
                }
            }
            return counts.map { (id, v) -> Bucket(id, v.first, v.second) }.sortedBy { it.name.lowercase() }
        }
    }
}
