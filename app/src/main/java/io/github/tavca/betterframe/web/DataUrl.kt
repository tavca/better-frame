package io.github.tavca.betterframe.web

import android.util.Base64
import android.webkit.WebResourceResponse
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * A page given as a "data:" URL. It is served from the site's private https address: the WebView gives
 * a data: URL no origin, so such a page could have no functions and keep nothing.
 */
class DataUrl(val mimeType: String, val charset: String, val content: ByteArray) : WebViewAssetLoader.PathHandler {
    override fun handle(path: String): WebResourceResponse =
        if (path.isEmpty()) WebResourceResponse(mimeType, charset, ByteArrayInputStream(content))
        else WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    companion object {
        /** Longer addresses would not fit through the database. */
        const val MAX_LENGTH = 500_000

        fun isData(address: String) = address.startsWith("data:", ignoreCase = true)

        /** "data:[type][;charset=..][;base64],content", or null if it is not a complete one. */
        fun parse(address: String): DataUrl? {
            if (!isData(address)) return null
            val comma = address.indexOf(',')
            if (comma < 0) return null
            val params = address.substring(5, comma).split(';').map { it.trim() }
            var content = decodePercent(address.substring(comma + 1))
            if (params.drop(1).any { it.equals("base64", ignoreCase = true) }) {
                content = runCatching { Base64.decode(content, Base64.DEFAULT) }.getOrNull() ?: return null
            }
            val charset = params.firstOrNull { it.startsWith("charset=", ignoreCase = true) }?.substring(8)
            // Typed-in pages are UTF-8 whether they say so or not.
            return DataUrl(params[0].ifEmpty { "text/plain" }.lowercase(), charset?.ifEmpty { null } ?: "utf-8", content)
        }

        /** Replaces %XX by its byte. A "#" is part of the content, as in the colours of a typed-in style. */
        private fun decodePercent(text: String): ByteArray {
            val bytes = text.toByteArray()
            val out = ByteArrayOutputStream(bytes.size)
            var i = 0
            while (i < bytes.size) {
                val hex = if (bytes[i] == '%'.code.toByte() && i + 2 < bytes.size) {
                    val high = Character.digit(bytes[i + 1].toInt().toChar(), 16)
                    val low = Character.digit(bytes[i + 2].toInt().toChar(), 16)
                    if (high >= 0 && low >= 0) high * 16 + low else null
                } else null
                if (hex != null) {
                    out.write(hex)
                    i += 3
                } else out.write(bytes[i++].toInt())
            }
            return out.toByteArray()
        }
    }
}
