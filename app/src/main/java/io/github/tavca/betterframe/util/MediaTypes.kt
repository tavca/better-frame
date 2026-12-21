package io.github.tavca.betterframe.util

import java.net.URI
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

object MediaTypes {
    private val imageExt = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")
    private val videoExt = setOf("mp4", "m4v", "mov", "webm", "3gp", "mkv")

    private fun extension(urlOrName: String): String {
        val path = urlOrName.substringBefore('?').substringBefore('#')
        return path.substringAfterLast('/').substringAfterLast('.', "").lowercase(Locale.ROOT)
    }

    fun isImageName(name: String) = extension(name) in imageExt
    fun isVideoName(name: String) = extension(name) in videoExt

    fun isImageMime(mime: String?) = mime?.lowercase(Locale.ROOT)?.startsWith("image/") == true
    fun isVideoMime(mime: String?) = mime?.lowercase(Locale.ROOT)?.startsWith("video/") == true

    /** Decides whether a feed entry is a video: explicit type first, then the file name. */
    fun guessVideo(url: String, mimeOrType: String?): Boolean = when {
        isVideoMime(mimeOrType) || mimeOrType.equals("video", ignoreCase = true) -> true
        isImageMime(mimeOrType) || mimeOrType.equals("image", ignoreCase = true) -> false
        else -> isVideoName(url)
    }

    fun resolve(base: String, ref: String): String =
        runCatching { URI(base).resolve(ref.trim().replace(" ", "%20")).toString() }.getOrDefault(ref)
}

object Dates {
    private val rfc1123 = DateTimeFormatter.RFC_1123_DATE_TIME

    /**
     * Parses the date formats found in feeds: epoch seconds or millis, ISO-8601 with or without
     * zone, plain dates, and RFC 822/1123 (RSS pubDate). Returns epoch millis or null.
     */
    fun parse(text: String?): Long? {
        val s = text?.trim().orEmpty()
        if (s.isEmpty()) return null
        s.toLongOrNull()?.let { n -> return if (n < 100_000_000_000L) n * 1000 else n }
        s.toDoubleOrNull()?.let { d -> return (d * 1000).toLong() }
        return runCatching { OffsetDateTime.parse(s).toInstant().toEpochMilli() }
            .recoverCatching { Instant.parse(s).toEpochMilli() }
            .recoverCatching { ZonedDateTime.parse(s, rfc1123).toInstant().toEpochMilli() }
            .recoverCatching { ZonedDateTime.parse(fixRfc822(s), rfc1123).toInstant().toEpochMilli() }
            .recoverCatching { LocalDateTime.parse(s.replace(' ', 'T')).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }
            .recoverCatching { LocalDate.parse(s.take(10)).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() }
            .getOrNull()
    }

    /** Normalises common RFC 822 deviations: missing weekday, named zones such as "GMT"/"UTC"/"EST". */
    private fun fixRfc822(s: String): String {
        var t = s.replace(Regex("\\s+"), " ")
        t = t.replace(Regex(" (UTC|UT|Z)$"), " GMT")
        val zones = mapOf("EST" to "-0500", "EDT" to "-0400", "CST" to "-0600", "CDT" to "-0500",
            "MST" to "-0700", "MDT" to "-0600", "PST" to "-0800", "PDT" to "-0700", "CET" to "+0100", "CEST" to "+0200")
        zones.forEach { (k, v) -> t = t.replace(Regex(" $k$"), " $v") }
        // Single-digit day without leading zero is accepted by RFC_1123; seconds are optional too.
        return t
    }

    /** EXIF "yyyy:MM:dd HH:mm:ss" in local time. */
    fun parseExif(text: String?): Long? {
        val s = text?.trim().orEmpty()
        if (s.length < 19 || s.startsWith("0000")) return null
        return runCatching {
            LocalDateTime.parse(s.take(19), DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss"))
                .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }.getOrNull()
    }
}
