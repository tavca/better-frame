package io.github.tavca.betterframe.web

import io.github.tavca.betterframe.data.SiteConfig
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PageFunctionsTest {
    private class Host : PageHost {
        val calls = mutableListOf<String>()
        override fun exit() { calls += "exit" }
        override suspend fun playSlideshow(album: String?) = (album != "nope").also { calls += "slideshow $album" }
        override suspend fun openWebsite(name: String) = true.also { calls += "website $name" }
        override fun reload() { calls += "reload" }
        override fun brightness(): Float? = 0.4f
        override fun setBrightness(value: Float?) { calls += "brightness $value" }
        override fun setKeepScreenOn(on: Boolean) { calls += "keepOn $on" }
        override fun setBlackScreen(on: Boolean) { calls += "black $on" }
        override fun volume() = 0.5f
        override fun setVolume(value: Float) { calls += "volume $value" }
        override fun deviceInfo() = JsonObject(mapOf("online" to JsonPrimitive(true)))
        override fun setOrientation(orientation: String) = orientation == "auto"
        override suspend fun apps() = JsonArray(listOf(JsonPrimitive("one")))
        override suspend fun appIcon(id: String, size: Int) = if (id == "nope") null else "icon $id $size"
        override suspend fun launchApp(id: String) = (id != "nope").also { calls += "launch $id" }
    }

    private val host = Host()

    private fun call(config: SiteConfig, method: String, args: String = "[]"): String =
        runBlocking { PageFunctions(config, host).handle("""{"id":7,"method":"$method","args":$args}""")!! }

    private val everything = SiteConfig(
        exitScript = true, allowControl = true, allowBrightness = true, allowScreen = true,
        allowSound = true, allowDeviceInfo = true, allowOrientation = true,
        allowAppList = true, allowAppLaunch = true,
    )

    @Test
    fun nothingWorksUntilItIsTurnedOn() {
        listOf("exit", "playSlideshow", "openWebsite", "reload", "getBrightness", "setBrightness", "keepScreenOn", "blackScreen",
            "getVolume", "setVolume", "deviceInfo", "setOrientation",
            "getApps", "getAppIcon", "launchApp").forEach {
            val reply = call(SiteConfig(), it, """["x"]""")
            assertTrue("$it: $reply", reply.contains("\"ok\":false"))
        }
        assertTrue(host.calls.isEmpty())
    }

    @Test
    fun oneToggleAllowsOnlyItsFunctions() {
        val only = SiteConfig(allowBrightness = true)
        assertTrue(call(only, "setBrightness", "[0.25]").contains("\"ok\":true"))
        assertTrue(call(only, "exit").contains("not turned on"))
        assertEquals(listOf("brightness 0.25"), host.calls)
    }

    @Test
    fun argumentsAreCheckedAndKeptInRange() {
        call(everything, "setBrightness", "[7]")
        call(everything, "setBrightness", "[null]")
        call(everything, "blackScreen", "[true]")
        assertEquals(listOf("brightness 1.0", "brightness null", "black true"), host.calls)
        assertTrue(call(everything, "setVolume", """["loud"]""").contains("needs a number"))
        assertTrue(call(everything, "playSlideshow", """["nope"]""").contains("No such album"))
        assertTrue(call(everything, "format").contains("Unknown function"))
        assertEquals("""{"id":7,"ok":true,"result":0.5}""", call(everything, "getVolume"))
    }

    @Test
    fun appsAreListedShownAndOpened() {
        assertEquals("""{"id":7,"ok":true,"result":["one"]}""", call(everything, "getApps"))
        assertTrue(call(everything, "getAppIcon", """["a/b"]""").contains("icon a/b 96"))
        assertTrue(call(everything, "getAppIcon", """["a/b",9999]""").contains("icon a/b 512"))
        assertTrue(call(everything, "getAppIcon", """["nope"]""").contains("No such app"))
        assertTrue(call(everything, "launchApp").contains("needs the id"))
        assertTrue(call(everything, "launchApp", """["nope"]""").contains("No such app"))
        // Seeing the apps does not allow opening them.
        assertTrue(call(SiteConfig(allowAppList = true), "launchApp", """["a/b"]""").contains("not turned on"))
        assertTrue(call(everything, "launchApp", """["a/b"]""").contains("\"ok\":true"))
        assertEquals(listOf("launch nope", "launch a/b"), host.calls)
    }

    @Test
    fun otherMessagesAreIgnored() {
        runBlocking {
            val functions = PageFunctions(everything, host)
            assertNull(functions.handle("hello"))
            assertNull(functions.handle("""{"method":"exit"}"""))
        }
        assertTrue(host.calls.isEmpty())
    }

    @Test
    fun localPathsStayInsideTheFolder() {
        assertEquals(listOf("css", "a.css"), LocalFiles.segments("css//./a.css"))
        assertNull(LocalFiles.segments("../secret"))
        assertNull(LocalFiles.segments("a/../../b"))
        assertNull(LocalFiles.segments(""))
    }
}
