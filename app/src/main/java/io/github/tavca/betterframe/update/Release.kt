package io.github.tavca.betterframe.update

import io.github.tavca.betterframe.BuildConfig
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One release as the GitHub REST API returns it (`/repos/{owner}/{repo}/releases/latest`).
 * Forgejo and Gitea (`/api/v1/repos/{owner}/{repo}/releases/latest`) use the same field names.
 */
@Serializable
data class GitRelease(
    @SerialName("tag_name") val tagName: String,
    val name: String? = null,
    val body: String? = null,
    @SerialName("html_url") val htmlUrl: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitAsset> = emptyList(),
)

@Serializable
data class GitAsset(
    val name: String,
    val size: Long = 0,
    @SerialName("browser_download_url") val downloadUrl: String,
    /** GitHub only: "sha256:<hex>". */
    val digest: String? = null,
)

/** A newer version that can be installed. Stored, so the overview can show it without a new check. */
@Serializable
data class AvailableUpdate(
    val version: String,
    val notes: String = "",
    val apkUrl: String,
    val apkSize: Long = 0,
    /** Lower-case hex SHA-256 of the APK, when the server provides one. */
    val sha256: String? = null,
    val pageUrl: String? = null,
)

object Releases {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    fun parse(text: String): GitRelease = json.decodeFromString(GitRelease.serializer(), text)

    /** The update this release offers to [currentVersion], or null if it is not newer or not usable. */
    fun toUpdate(release: GitRelease, currentVersion: String, edition: String = BuildConfig.FLAVOR): AvailableUpdate? {
        if (release.draft || release.prerelease) return null
        val version = release.tagName.trim().removePrefix("v").removePrefix("V")
        if (Version.compare(version, currentVersion) <= 0) return null
        val apk = pickApk(release.assets, edition) ?: throw NoApkException()
        return AvailableUpdate(
            version = version,
            notes = release.body.orEmpty().trim(),
            apkUrl = apk.downloadUrl,
            apkSize = apk.size,
            sha256 = apk.digest?.takeIf { it.startsWith("sha256:", ignoreCase = true) }?.substringAfter(':')?.lowercase(),
            pageUrl = release.htmlUrl,
        )
    }

    private val EDITIONS = listOf("standard", "frame")

    /**
     * The APK to install: release assets may also hold an .aab, checksums or a build for another store.
     * Never the other edition: a frame without buttons would lose its floating one, and a phone would
     * get an app that Play Protect blocks.
     */
    fun pickApk(assets: List<GitAsset>, edition: String = BuildConfig.FLAVOR): GitAsset? {
        // After a version number, because the app itself is called better-frame.
        fun GitAsset.isFor(edition: String) = Regex("\\d.*-$edition\\.apk$", RegexOption.IGNORE_CASE).containsMatchIn(name)
        val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        return apks.firstOrNull { it.isFor(edition) }
            ?: apks.filter { a -> EDITIONS.none { a.isFor(it) } }.let { unnamed ->
                unnamed.firstOrNull { a -> listOf("play", "debug", "unsigned").none { a.name.contains(it, ignoreCase = true) } }
                    ?: unnamed.firstOrNull()
            }
    }

    class NoApkException : Exception("The release has no APK")
}

/** Compares versions like "0.10.2", "1.0", "1.0.0-beta.2" (a pre-release sorts before its release). */
object Version {
    fun compare(a: String, b: String): Int {
        val (ma, pa) = split(a)
        val (mb, pb) = split(b)
        for (i in 0 until maxOf(ma.size, mb.size)) {
            val c = ma.getOrElse(i) { 0 }.compareTo(mb.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return when {
            pa == pb -> 0
            pa == null -> 1
            pb == null -> -1
            else -> pa.compareTo(pb)
        }
    }

    fun isNewer(candidate: String, current: String) = compare(candidate, current) > 0

    private fun split(v: String): Pair<List<Int>, String?> {
        val clean = v.trim().removePrefix("v").removePrefix("V").substringBefore('+')
        val main = clean.substringBefore('-')
        val pre = if ('-' in clean) clean.substringAfter('-') else null
        return main.split('.').map { part -> part.takeWhile(Char::isDigit).toIntOrNull() ?: 0 } to pre
    }
}
