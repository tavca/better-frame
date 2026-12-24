package io.github.tavca.betterframe.update

import io.github.tavca.betterframe.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ReleaseTest {
    @Test
    fun comparesVersions() {
        assertTrue(Version.isNewer("0.4.0", "0.3.0"))
        assertTrue(Version.isNewer("0.10.0", "0.9.9"))
        assertTrue(Version.isNewer("v1.0", "0.99.1"))
        assertTrue(Version.isNewer("1.0.1", "1.0"))
        assertTrue(Version.isNewer("1.0.0", "1.0.0-beta.2"))
        assertTrue(Version.isNewer("1.0.0-rc.1", "1.0.0-beta.2"))
        assertEquals(0, Version.compare("v0.3.0", "0.3.0"))
        assertEquals(0, Version.compare("1.0", "1.0.0"))
        assertTrue(Version.compare("0.3.0", "0.4.0") < 0)
    }

    private val github = """
        {"url":"https://api.github.com/repos/o/r/releases/1","html_url":"https://github.com/o/r/releases/tag/v0.4.0",
         "tag_name":"v0.4.0","name":"Better Frame 0.4.0","draft":false,"prerelease":false,
         "body":"## New\n- Automatic updates",
         "assets":[
           {"name":"better-frame-0.4.0.apk.sha256","size":90,"browser_download_url":"https://github.com/o/r/releases/download/v0.4.0/better-frame-0.4.0.apk.sha256"},
           {"name":"better-frame-0.4.0.apk","size":3400000,"digest":"sha256:ABCDEF0123","content_type":"application/vnd.android.package-archive",
            "browser_download_url":"https://github.com/o/r/releases/download/v0.4.0/better-frame-0.4.0.apk"}]}
    """.trimIndent()

    @Test
    fun readsGithubReleases() {
        val u = Releases.toUpdate(Releases.parse(github), "0.3.0")!!
        assertEquals("0.4.0", u.version)
        assertEquals("https://github.com/o/r/releases/download/v0.4.0/better-frame-0.4.0.apk", u.apkUrl)
        assertEquals(3_400_000L, u.apkSize)
        assertEquals("abcdef0123", u.sha256)
        assertEquals("## New\n- Automatic updates", u.notes)
        assertNull(Releases.toUpdate(Releases.parse(github), "0.4.0"))
        assertNull(Releases.toUpdate(Releases.parse(github), "0.5.0"))
    }

    @Test
    fun readsForgejoReleases() {
        // As a Forgejo server returns it (shortened).
        val forgejo = """
            {"id":24,"tag_name":"v0.3.0","target_commitish":"main","name":"Better Frame 0.3.0","body":"Better Frame 0.3.0 speaks 10 more languages.",
             "url":"https://git.example.com/api/v1/repos/o/r/releases/24","html_url":"https://git.example.com/o/r/releases/tag/v0.3.0",
             "draft":false,"prerelease":false,"author":{"id":2,"login":"o"},
             "assets":[{"id":47,"name":"better-frame-0.3.0.apk","size":3363449,"download_count":1,"uuid":"39b7633e",
               "browser_download_url":"https://git.example.com/o/r/releases/download/v0.3.0/better-frame-0.3.0.apk","type":"attachment"}]}
        """.trimIndent()
        val u = Releases.toUpdate(Releases.parse(forgejo), "0.2.0")!!
        assertEquals("0.3.0", u.version)
        assertEquals(3_363_449L, u.apkSize)
        assertNull(u.sha256)
        assertEquals("https://git.example.com/o/r/releases/tag/v0.3.0", u.pageUrl)
    }

    @Test
    fun skipsDraftsAndPrereleases() {
        assertNull(Releases.toUpdate(GitRelease("v9.0.0", prerelease = true, assets = listOf(GitAsset("a.apk", 1, "u"))), "0.3.0"))
        assertNull(Releases.toUpdate(GitRelease("v9.0.0", draft = true, assets = listOf(GitAsset("a.apk", 1, "u"))), "0.3.0"))
    }

    @Test(expected = Releases.NoApkException::class)
    fun newerReleaseWithoutApk() {
        Releases.toUpdate(GitRelease("v9.0.0", assets = listOf(GitAsset("source.zip", 1, "u"))), "0.3.0")
    }

    @Test
    fun picksTheRightApk() {
        val assets = listOf(
            GitAsset("better-frame-play-0.4.0.apk", 1, "play"),
            GitAsset("better-frame-0.4.0.aab", 1, "aab"),
            GitAsset("better-frame-0.4.0.apk", 1, "main"),
        )
        assertEquals("main", Releases.pickApk(assets)!!.downloadUrl)
        assertEquals("play", Releases.pickApk(assets.take(2))!!.downloadUrl)
        assertNull(Releases.pickApk(assets.drop(1).take(1)))
    }

    @Test
    fun staysWithItsEdition() {
        // In GitHub's order, by name.
        val both = listOf("better-frame-0.9.0-frame.apk", "better-frame-0.9.0-frame.apk.sha256", "better-frame-0.9.0-standard.apk")
            .map { GitAsset(it, 1, it) }
        assertEquals("better-frame-0.9.0-frame.apk", Releases.pickApk(both, "frame")!!.name)
        assertEquals("better-frame-0.9.0-standard.apk", Releases.pickApk(both, "standard")!!.name)
        assertNull(Releases.pickApk(both.take(2), "standard"))
        assertNull(Releases.pickApk(both.drop(2), "frame"))
        // Releases with a single APK for everyone.
        val one = listOf(GitAsset("better-frame-0.9.0.apk", 1, "one"))
        assertEquals("one", Releases.pickApk(one, "frame")!!.downloadUrl)
        assertEquals("one", Releases.pickApk(one, "standard")!!.downloadUrl)
        assertEquals("one", Releases.pickApk(listOf(GitAsset("better-frame.apk", 1, "one")), "standard")!!.downloadUrl)
    }

    @Test
    fun apkRules() {
        val own = setOf("aa")
        assertNull(ApkCheck.check("io.github.tavca.betterframe", 4, own, "io.github.tavca.betterframe", 3, own))
        assertEquals(R.string.update_error_package, ApkCheck.check("com.other", 4, own, "io.github.tavca.betterframe", 3, own))
        assertEquals(R.string.update_error_version, ApkCheck.check("io.github.tavca.betterframe", 3, own, "io.github.tavca.betterframe", 3, own))
        assertEquals(R.string.update_error_signature, ApkCheck.check("io.github.tavca.betterframe", 4, setOf("bb"), "io.github.tavca.betterframe", 3, own))
        // Unknown signature (old Android): the installer decides.
        assertNull(ApkCheck.check("io.github.tavca.betterframe", 4, null, "io.github.tavca.betterframe", 3, own))
    }

    @Test
    fun automaticInstallWaitsForThreeAtNight() {
        val tz = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"))
            val cal = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 20, 14, 30, 0); set(Calendar.MILLISECOND, 0) }
            assertEquals((12 * 60 + 30) * 60_000L, UpdateScheduler.delayUntilHour(cal.timeInMillis, 3))
            cal.set(Calendar.HOUR_OF_DAY, 1)
            assertEquals((1 * 60 + 30) * 60_000L, UpdateScheduler.delayUntilHour(cal.timeInMillis, 3))
        } finally {
            TimeZone.setDefault(tz)
        }
    }
}
