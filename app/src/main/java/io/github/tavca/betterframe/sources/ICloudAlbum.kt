package io.github.tavca.betterframe.sources

import io.github.tavca.betterframe.R
import io.github.tavca.betterframe.data.AlbumConfig
import io.github.tavca.betterframe.util.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.ByteString.Companion.decodeBase64
import java.io.IOException

/**
 * Apple's newer shared albums (photos.icloud.com/shared/album/<key>), which live in CloudKit. An
 * older album that is converted gets such a link too, and its old one stops working.
 * This is what Apple's web page for these albums uses; it is not a public API and may change.
 */
object ICloudAlbumParser {
    private val json = Json { ignoreUnknownKeys = true }

    sealed interface Opened
    /** [zone] is Apple's name for the album, sent back as it came; [server] holds the album. */
    data class Access(val zone: JsonElement, val server: String, val token: String, val title: String?) : Opened
    data object NotFound : Opened
    /** The album exists, but not for everyone with the link. */
    data object InvitedOnly : Opened

    data class Item(val id: String, val url: String?, val isVideo: Boolean, val date: Long?, val caption: String?)

    /** [assets] counts all entries, including the [unreadable] ones, and gives the next page's start. */
    data class Page(val assets: Int, val items: List<Item>, val unreadable: Int)

    fun key(link: String): String? {
        val url = link.trim().toHttpUrlOrNull() ?: return null
        if (url.host != "photos.icloud.com") return null
        val at = url.pathSegments.indexOf("album")
        if (at < 1 || url.pathSegments[at - 1] != "shared") return null
        return url.pathSegments.getOrNull(at + 1)?.takeIf { it.isNotEmpty() }
    }

    fun openRequest(key: String): String = buildJsonObject {
        putJsonArray("shortGUIDs") { addJsonObject { put("value", key) } }
    }.toString()

    fun parseOpened(text: String): Opened {
        val result = (json.parseToJsonElement(text).jsonObject["results"] as JsonArray).first().jsonObject
        val access = result["anonymousPublicAccess"] as? JsonObject
            ?: return if (result.text("serverErrorCode") == "NOT_FOUND") NotFound else InvitedOnly
        val server = access.text("databasePartition")?.toHttpUrlOrNull()?.takeIf { it.isHttps && it.host.endsWith(".icloud.com") }
        return Access(
            zone = requireNotNull(result["zoneID"]) { "zoneID" },
            server = "https://" + requireNotNull(server) { "databasePartition" }.host,
            token = requireNotNull(access.text("token")) { "token" },
            title = ((result["share"] as? JsonObject)?.get("fields") as? JsonObject)?.field("cloudkit.title")?.text()?.takeIf { it.isNotBlank() },
        )
    }

    /** Asks for the entries from number [start] on, oldest first, so that new photos do not move the others. */
    fun pageRequest(access: Access, start: Int): String = buildJsonObject {
        putJsonObject("query") {
            put("recordType", "CPLAssetAndMasterByAddedDate")
            putJsonArray("filterBy") {
                add(filter("startRank", "INT64", JsonPrimitive(start)))
                add(filter("direction", "STRING", JsonPrimitive("ASCENDING")))
            }
        }
        put("zoneID", access.zone)
        // Each entry comes as two records; Apple sends at most 100 entries.
        put("resultsLimit", 200)
    }.toString()

    private fun filter(name: String, type: String, value: JsonPrimitive) = buildJsonObject {
        put("fieldName", name)
        put("comparator", "EQUALS")
        putJsonObject("fieldValue") { put("type", type); put("value", value) }
    }

    /** An entry is an "asset" (dates, edits) that refers to a "master" (the photo as it was taken). */
    fun parsePage(text: String, maxEdge: Int): Page {
        val records = (json.parseToJsonElement(text).jsonObject["records"] as JsonArray).filterIsInstance<JsonObject>()
        val masters = records.filter { it.text("recordType") == "CPLMaster" }.associateBy { it.text("recordName") }
        val assets = records.filter { it.text("recordType") == "CPLAsset" }
        var unreadable = 0
        val items = assets.mapNotNull { record ->
            val asset = record["fields"] as? JsonObject
            if (asset != null && listOf("isHidden", "isDeleted", "isExpunged").any { (asset.number(it) ?: 0) != 0L }) return@mapNotNull null
            val master = masters[(asset?.field("masterRef") as? JsonObject)?.text("recordName")]
            val fields = master?.get("fields") as? JsonObject
            if (asset == null || fields == null) {
                unreadable++
                return@mapNotNull null
            }
            toItem(asset, fields, master.text("recordName")!!, maxEdge)
        }
        return Page(assets.size, items, unreadable)
    }

    private fun toItem(asset: JsonObject, master: JsonObject, masterName: String, maxEdge: Int): Item {
        val type = master.field("itemType")?.text().orEmpty().lowercase()
        val isVideo = listOf("movie", "video", "mpeg", "m4v", "avi").any { it in type }
        // Edited photos and videos have their own files next to the asset; the master keeps the unedited ones.
        val edited = if (isVideo) video(asset) else image(IMAGES.mapNotNull { file(asset, it) }, maxEdge)
        val chosen = edited
            ?: (if (isVideo) video(master) else image(IMAGES.mapNotNull { file(master, it) } + listOfNotNull(original(master)), maxEdge))
            ?: file(master, "resOriginal")
        // Converted photos remember their id in the old album: "<old id>#<zone>".
        val oldId = master.field("originatingFingerprint")?.text()?.takeIf { '#' in it }?.substringBefore('#')?.takeIf { it.isNotEmpty() }
        return Item(
            // A new edit makes a new id, so that the photo is downloaded again.
            id = (oldId ?: masterName) + (edited?.fingerprint?.let { "#$it" } ?: ""),
            url = chosen?.url,
            isVideo = isVideo,
            date = asset.number("assetDate") ?: master.number("originalCreationDate"),
            caption = asset.field("captionEnc")?.text()?.decodeBase64()?.utf8()?.takeIf { it.isNotBlank() && !it.startsWith("bplist") },
        )
    }

    private class FileRef(val url: String, val edge: Long, val fingerprint: String?)

    private fun file(fields: JsonObject, name: String): FileRef? {
        val url = (fields.field("${name}Res") as? JsonObject)?.text("downloadURL")?.takeIf { it.startsWith("https://") } ?: return null
        val edge = maxOf(fields.number("${name}Width") ?: 0, fields.number("${name}Height") ?: 0)
        // Apple leaves the file name for us to fill in.
        return FileRef(url.replace("\${f}", "file"), edge, fields.field("${name}Fingerprint")?.text())
    }

    private val IMAGES = listOf("resJPEGMed", "resJPEGLarge", "resJPEGFull")

    /** The original, unless it is HEIC or RAW, which many devices cannot show. */
    private fun original(master: JsonObject): FileRef? {
        val type = master.field("resOriginalFileType")?.text() ?: master.field("itemType")?.text()
        return if (type in listOf("public.jpeg", "public.png", "org.webmproject.webp", "com.compuserve.gif")) file(master, "resOriginal") else null
    }

    /** The smallest file that (nearly) fills the screen, otherwise the largest there is. */
    private fun image(files: List<FileRef>, maxEdge: Int): FileRef? =
        files.filter { it.edge * 10 >= maxEdge * 8L }.minByOrNull { it.edge } ?: files.maxByOrNull { it.edge }

    /** 720p if there is one: every device can play it, and originals can be 4K. */
    private fun video(fields: JsonObject): FileRef? =
        listOf("resVidMed", "resVidSmall", "resVidLarge").firstNotNullOfOrNull { file(fields, it) }

    private fun JsonObject.field(name: String): JsonElement? = (this[name] as? JsonObject)?.get("value")
    private fun JsonObject.number(name: String): Long? = field(name)?.text()?.toDoubleOrNull()?.toLong()
    private fun JsonObject.text(name: String): String? = this[name]?.text()
    private fun JsonElement.text(): String? = (this as? JsonPrimitive)?.contentOrNull
}

class ICloudAlbumSource internal constructor(
    config: AlbumConfig,
    ctx: SourceContext,
    private val nanoTime: () -> Long,
) : HttpSource(config, ctx) {
    constructor(config: AlbumConfig, ctx: SourceContext) : this(config, ctx, System::nanoTime)

    private var name: String? = null
    override val suggestedName get() = name
    private var complete = true
    override val warning get() = if (complete) null else ctx.str(R.string.sync_list_incomplete)

    private var access: ICloudAlbumParser.Access? = null
    private var openedAt = 0L

    /** Where each item was listed, and its download link, which works for 15 minutes. */
    private class Listed(val pageStart: Int, val url: String?, val at: Long)
    private val listed = HashMap<String, Listed>()

    override suspend fun list(): List<RemoteItem> {
        complete = true
        listed.clear()
        val items = LinkedHashMap<String, ICloudAlbumParser.Item>()
        name = open().title
        var start = 0
        for (n in 0 until MAX_PAGES) {
            val page = try {
                fetchPage(start)
            } catch (e: IOException) {
                if (n == 0) throw e
                complete = false
                break
            }
            // Only an empty page is the end. No answer at all from a used album is suspicious, so nothing is deleted then.
            if (page.assets == 0) {
                if (n == 0) complete = false
                break
            }
            if (page.unreadable > 0) complete = false
            val before = items.size
            page.items.forEach { items[it.id] = it }
            start += page.assets
            if ((page.items.isNotEmpty() && items.size == before) || n == MAX_PAGES - 1) {
                complete = false
                break
            }
        }
        return items.values.map { RemoteItem(it.id, null, it.isVideo, it.date, it.caption) }
    }

    override suspend fun resolve(items: List<RemoteItem>): List<RemoteItem> {
        val now = nanoTime()
        items.mapNotNull { listed[it.remoteId] }.filter { now - it.at > RENEW_AFTER_NS }.map { it.pageStart }.distinct()
            .forEach { fetchPage(it) }
        return items.map { it.copy(url = listed[it.remoteId]?.url) }
    }

    private suspend fun fetchPage(start: Int): ICloudAlbumParser.Page {
        val text = post { val a = open(); "${a.server}$DATABASE/shared/records/query?remapEnums=true&publicAccessAuthToken=${encode(a.token)}" to ICloudAlbumParser.pageRequest(a, start) }
        val page = read { ICloudAlbumParser.parsePage(text, ctx.maxEdge) }
        val now = nanoTime()
        page.items.forEach { listed[it.id] = Listed(start, it.url, now) }
        return page
    }

    /** Looks up the album; the answer gives access for 20 minutes. */
    private suspend fun open(): ICloudAlbumParser.Access {
        access?.takeIf { nanoTime() - openedAt < RENEW_AFTER_NS }?.let { return it }
        val key = ICloudAlbumParser.key(config.url) ?: throw SourceException(ctx.str(R.string.error_icloud_link))
        val text = post { "$LOOKUP_SERVER$DATABASE/public/records/resolve?remapEnums=true" to ICloudAlbumParser.openRequest(key) }
        return when (val opened = read { ICloudAlbumParser.parseOpened(text) }) {
            is ICloudAlbumParser.Access -> opened.also { access = it; openedAt = nanoTime() }
            ICloudAlbumParser.NotFound -> throw SourceException(ctx.str(R.string.error_not_found))
            ICloudAlbumParser.InvitedOnly -> throw SourceException(ctx.str(R.string.error_icloud_private))
        }
    }

    private suspend fun post(request: suspend () -> Pair<String, String>): String {
        var attempt = 0
        while (true) {
            val (url, body) = request()
            val last = attempt == RETRY_DELAYS_MS.size
            try {
                val req = Request.Builder().url(url)
                    .header("Origin", "https://photos.icloud.com")
                    .header("User-Agent", Http.BROWSER_USER_AGENT)
                    .post(body.toRequestBody("text/plain".toMediaType()))
                    .build()
                withContext(Dispatchers.IO) {
                    ctx.http.newCall(req).execute().use { resp ->
                        val worthRetrying = resp.code == 429 || resp.code >= 500 || resp.code in listOf(401, 403, 421)
                        if (last || !worthRetrying) checkOk(resp)
                        if (resp.isSuccessful) resp.body!!.string() else null
                    }
                }?.let { return it }
                access = null // It may have been refused because the access ran out.
            } catch (e: SourceException) {
                throw e
            } catch (e: IOException) {
                if (last) throw e
            }
            delay(RETRY_DELAYS_MS[attempt++])
        }
    }

    private fun <T> read(parse: () -> T): T = try {
        parse()
    } catch (e: Exception) {
        throw SourceException(ctx.str(R.string.error_icloud, e.message.orEmpty()), e)
    }

    private fun encode(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    private companion object {
        const val LOOKUP_SERVER = "https://ckdatabasews.icloud.com"
        const val DATABASE = "/database/1/com.apple.photos.cloud/production"
        const val RENEW_AFTER_NS = 5 * 60 * 1_000_000_000L
        /** 100,000 items; only there so that a misbehaving server cannot keep the sync going forever. */
        const val MAX_PAGES = 1_000
        val RETRY_DELAYS_MS = longArrayOf(1_000, 3_000)
    }
}
