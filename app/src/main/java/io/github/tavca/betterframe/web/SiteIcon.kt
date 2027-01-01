package io.github.tavca.betterframe.web

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.github.tavca.betterframe.data.SiteEntity
import io.github.tavca.betterframe.data.SiteKind
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * A website's page icon, kept as a PNG. It is looked up on the website when it is first shown, so it
 * is there before the site has been opened; the website screen replaces it with a larger one.
 */
object SiteIcon {
    private const val MAX_PAGE = 256L * 1024
    private const val MAX_ICON = 1024L * 1024
    private const val MAX_SIZE = 256

    /** Addresses already asked this run, so a site without an icon is not asked again and again. */
    private val tried = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    fun file(context: Context, siteId: Long): File = File(context.filesDir, "sites/$siteId.png")

    fun delete(context: Context, siteId: Long) {
        file(context, siteId).delete()
        tried.removeAll { it.startsWith("$siteId ") }
    }

    /** Keeps [icon], unless a larger one is already there. Call off the main thread. */
    fun save(context: Context, siteId: Long, icon: Bitmap) {
        val file = file(context, siteId)
        val old = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (file.exists()) BitmapFactory.decodeFile(file.path, old)
        if (old.outWidth > icon.width) return
        file.parentFile?.mkdirs()
        file.outputStream().use { icon.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** The stored icon, or the one the website offers. Blocks; null if there is none. */
    fun load(context: Context, client: OkHttpClient, site: SiteEntity): Bitmap? {
        val file = file(context, site.id)
        if (file.exists()) return BitmapFactory.decodeFile(file.path)
        if (site.kind != SiteKind.WEB || !tried.add("${site.id} ${site.address}")) return null
        val icon = runCatching { fetch(client, site.address) }.getOrNull() ?: return null
        runCatching { save(context, site.id, icon) }
        return icon
    }

    private fun fetch(client: OkHttpClient, address: String): Bitmap? {
        val page = address.toHttpUrlOrNull() ?: return null
        val quick = client.newBuilder().callTimeout(10, TimeUnit.SECONDS).build()
        fun <T> get(url: HttpUrl, read: (okhttp3.Response) -> T?): T? = runCatching {
            quick.newCall(Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) read(it) else null }
        }.getOrNull()

        // A page behind a login may refuse, and still have the usual icon next to it.
        val candidates = get(page) { candidates(it.peekBody(MAX_PAGE).string(), it.request.url) }
            ?: listOfNotNull(page.resolve("/favicon.ico"))
        return candidates.asSequence().take(4).mapNotNull { url ->
            get(url) { response ->
                val bytes = response.peekBody(MAX_ICON).bytes()
                decode(bytes)
            }
        }.firstOrNull()
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_SIZE) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private val linkTag = Regex("<link\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val attribute = Regex("""([a-zA-Z-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+))""")

    /** Where the icons of a page are, best first; the usual /favicon.ico comes last. */
    fun candidates(html: String, page: HttpUrl): List<HttpUrl> {
        val found = linkTag.findAll(html).mapNotNull { tag ->
            val attrs = attribute.findAll(tag.value).associate { m ->
                // Only one of the three ways of quoting matched.
                m.groupValues[1].lowercase() to m.groupValues.drop(2).joinToString("")
            }
            val rel = attrs["rel"]?.lowercase()?.split(' ') ?: return@mapNotNull null
            val touch = rel.any { it.startsWith("apple-touch-icon") }
            if (!touch && "icon" !in rel) return@mapNotNull null
            val href = attrs["href"]?.replace("&amp;", "&")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val url = page.resolve(href.trim()) ?: return@mapNotNull null
            // Vector icons cannot be decoded here.
            if (url.encodedPath.endsWith(".svg", ignoreCase = true)) return@mapNotNull null
            val size = attrs["sizes"]?.substringBefore('x')?.toIntOrNull() ?: if (touch) 180 else 16
            url to size
        }.sortedByDescending { it.second }.map { it.first }.toList()
        return (found + listOfNotNull(page.resolve("/favicon.ico"))).distinct()
    }
}
