package io.github.tavca.betterframe.web

import io.github.tavca.betterframe.data.SiteConfig
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** What the app does for a page; the website screen implements it. */
interface PageHost {
    fun exit()
    suspend fun playSlideshow(album: String?): Boolean
    suspend fun openWebsite(name: String): Boolean
    fun reload()
    fun brightness(): Float?
    fun setBrightness(value: Float?)
    fun setKeepScreenOn(on: Boolean)
    fun setBlackScreen(on: Boolean)
    fun volume(): Float
    fun setVolume(value: Float)
    fun deviceInfo(): JsonObject
    fun setOrientation(orientation: String): Boolean
    suspend fun apps(): JsonArray
    /** The app's icon as a data URL, or null if there is no such app. */
    suspend fun appIcon(id: String, size: Int): String?
    /** False if there is no such app; throws [PageError] if it cannot be opened now. */
    suspend fun launchApp(id: String): Boolean
}

class PageError(message: String) : Exception(message)

/**
 * The functions behind `window.betterFrame`: checks that the website may use the one it asks for, and
 * passes it on. Messages are `{"id":1,"method":"setBrightness","args":[0.5]}`.
 */
class PageFunctions(private val config: SiteConfig, private val host: PageHost) {
    /** Handles one message and returns the reply, or null if the message is not one of ours. */
    suspend fun handle(message: String): String? {
        val (id, method, args) = runCatching {
            val o = kotlinx.serialization.json.Json.parseToJsonElement(message).jsonObject
            Triple(o.getValue("id").jsonPrimitive.int, o.getValue("method").jsonPrimitive.content, o["args"] as? JsonArray ?: JsonArray(emptyList()))
        }.getOrNull() ?: return null
        val reply = try {
            mapOf("id" to JsonPrimitive(id), "ok" to JsonPrimitive(true), "result" to call(method, args))
        } catch (e: PageError) {
            mapOf("id" to JsonPrimitive(id), "ok" to JsonPrimitive(false), "error" to JsonPrimitive(e.message))
        }
        return JsonObject(reply).toString()
    }

    private suspend fun call(method: String, args: JsonArray): JsonElement {
        fun arg(): JsonPrimitive? = (args.firstOrNull() as? JsonPrimitive)?.takeIf { it !is JsonNull }
        fun number() = arg()?.takeIf { !it.isString }?.doubleOrNull?.toFloat()?.coerceIn(0f, 1f)
            ?: throw PageError("$method needs a number from 0 to 1")
        fun flag() = arg()?.booleanOrNull ?: throw PageError("$method needs true or false")
        fun text() = arg()?.contentOrNull ?: throw PageError("$method needs a name")
        fun app() = arg()?.contentOrNull ?: throw PageError("$method needs the id of an app")
        fun need(allowed: Boolean) {
            if (!allowed) throw PageError("$method is not turned on for this website")
        }

        when (method) {
            "exit" -> { need(config.exitScript); host.exit() }
            "playSlideshow" -> {
                need(config.allowControl)
                if (!host.playSlideshow(arg()?.contentOrNull)) throw PageError("No such album")
            }
            "openWebsite" -> {
                need(config.allowControl)
                if (!host.openWebsite(text())) throw PageError("No such website")
            }
            "reload" -> { need(config.allowControl); host.reload() }
            "getBrightness" -> { need(config.allowBrightness); return host.brightness()?.let { JsonPrimitive(it) } ?: JsonNull }
            // null gives the brightness back to the device.
            "setBrightness" -> { need(config.allowBrightness); host.setBrightness(if (arg() == null) null else number()) }
            "keepScreenOn" -> { need(config.allowScreen); host.setKeepScreenOn(flag()) }
            "blackScreen" -> { need(config.allowScreen); host.setBlackScreen(flag()) }
            "getVolume" -> { need(config.allowSound); return JsonPrimitive(host.volume()) }
            "setVolume" -> { need(config.allowSound); host.setVolume(number()) }
            "deviceInfo" -> { need(config.allowDeviceInfo); return host.deviceInfo() }
            "setOrientation" -> {
                need(config.allowOrientation)
                if (!host.setOrientation(text())) throw PageError("Use auto, landscape or portrait")
            }
            "getApps" -> { need(config.allowAppList); return host.apps() }
            "getAppIcon" -> {
                need(config.allowAppList)
                val size = (args.getOrNull(1) as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.toInt()
                return JsonPrimitive(host.appIcon(app(), (size ?: ICON_SIZE).coerceIn(16, 512)) ?: throw PageError("No such app"))
            }
            "launchApp" -> {
                need(config.allowAppLaunch)
                if (!host.launchApp(app())) throw PageError("No such app")
            }
            else -> throw PageError("Unknown function $method")
        }
        return JsonNull
    }

    private companion object {
        const val ICON_SIZE = 96
    }
}
