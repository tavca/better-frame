package io.github.tavca.betterframe.web

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.webkit.WebResourceResponse
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * Serves a picked file or folder to the WebView under a private https address, so a local page can
 * use its own stylesheets, scripts and pictures while file access stays off.
 */
class LocalFiles(private val context: Context, private val uri: Uri, private val folder: Boolean) : WebViewAssetLoader.PathHandler {
    /** Children of the folders already looked at: name to document id and whether it is a folder. */
    private val cache = HashMap<String, Map<String, Pair<String, Boolean>>>()

    override fun handle(path: String): WebResourceResponse {
        val opened = runCatching { open(path) }.getOrNull()
            ?: return WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        val mime = mimeType(path)
        return WebResourceResponse(mime, "utf-8".takeIf { mime.startsWith("text/") }, opened)
    }

    private fun open(path: String): InputStream? {
        val parts = segments(path) ?: return null
        if (!folder) {
            // One file: only that file, whatever else the page asks for.
            return if (parts.size == 1 && parts[0] == displayName(context, uri)) context.contentResolver.openInputStream(uri) else null
        }
        var id = DocumentsContract.getTreeDocumentId(uri)
        var isDir = true
        for (part in parts) {
            if (!isDir) return null
            val child = synchronized(cache) { cache.getOrPut(id) { children(id) } }[part] ?: return null
            id = child.first
            isDir = child.second
        }
        if (isDir) return null
        return context.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(uri, id))
    }

    private fun children(parent: String): Map<String, Pair<String, Boolean>> {
        val url = DocumentsContract.buildChildDocumentsUriUsingTree(uri, parent)
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val out = HashMap<String, Pair<String, Boolean>>()
        context.contentResolver.query(url, columns, null, null, null)?.use { c ->
            while (c.moveToNext()) out[c.getString(1)] = c.getString(0) to (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR)
        }
        return out
    }

    companion object {
        /** The private host of one local website; each has its own, so they do not share storage. */
        fun host(siteId: Long) = "site$siteId.appassets.androidplatform.net"

        fun pageUrl(siteId: Long, page: String): String =
            "https://${host(siteId)}/" + page.split('/').filter { it.isNotEmpty() }.joinToString("/") { Uri.encode(it) }

        /** The parts of a path inside the picked folder, or null if it tries to leave it. */
        fun segments(path: String): List<String>? {
            val parts = path.split('/').filter { it.isNotEmpty() && it != "." }
            return parts.takeIf { it.isNotEmpty() && ".." !in it }
        }

        fun mimeType(path: String): String = when (val ext = path.substringAfterLast('.', "").lowercase()) {
            "html", "htm" -> "text/html"
            "css" -> "text/css"
            "js", "mjs" -> "text/javascript"
            "json" -> "application/json"
            "svg" -> "image/svg+xml"
            "wasm" -> "application/wasm"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }

        fun displayName(context: Context, uri: Uri): String? = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }
}
