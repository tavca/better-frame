package io.github.tavca.betterframe.web

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import android.util.Base64
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.graphics.drawable.toBitmap
import io.github.tavca.betterframe.settings.AppEntry
import io.github.tavca.betterframe.settings.loadApps
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.ByteArrayOutputStream

/** The installed apps as pages see them: the same ones the app list shows. Reads from disk. */
object PageApps {
    private fun entries(context: Context): List<AppEntry> {
        val type = context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
        return loadApps(context, type == Configuration.UI_MODE_TYPE_TELEVISION)
    }

    /** By the id from [list], or else by package name. */
    fun find(context: Context, id: String): AppEntry? {
        val apps = entries(context)
        return apps.firstOrNull { it.component.flattenToString() == id } ?: apps.firstOrNull { it.component.packageName == id }
    }

    fun list(context: Context): JsonArray {
        val pm = context.packageManager
        return JsonArray(entries(context).map { app ->
            val values = mutableMapOf(
                "id" to JsonPrimitive(app.component.flattenToString()),
                "name" to JsonPrimitive(app.label),
                "packageName" to JsonPrimitive(app.component.packageName),
                // The entry that opens the device's settings.
                "isSettings" to JsonPrimitive(app.intent.action == android.provider.Settings.ACTION_SETTINGS),
            )
            // Missing if the app was removed in this moment.
            runCatching { pm.getPackageInfo(app.component.packageName, 0) }.getOrNull()?.let { info ->
                values["version"] = JsonPrimitive(info.versionName.orEmpty())
                values["versionCode"] = JsonPrimitive(PackageInfoCompat.getLongVersionCode(info))
                values["installedAt"] = JsonPrimitive(info.firstInstallTime)
                values["updatedAt"] = JsonPrimitive(info.lastUpdateTime)
                info.applicationInfo?.let { a ->
                    values["system"] = JsonPrimitive(a.flags and ApplicationInfo.FLAG_SYSTEM != 0)
                    if (Build.VERSION.SDK_INT >= 26) category(a.category)?.let { values["category"] = JsonPrimitive(it) }
                }
            }
            JsonObject(values)
        })
    }

    private fun category(value: Int): String? = when (value) {
        ApplicationInfo.CATEGORY_GAME -> "game"
        ApplicationInfo.CATEGORY_AUDIO -> "audio"
        ApplicationInfo.CATEGORY_VIDEO -> "video"
        ApplicationInfo.CATEGORY_IMAGE -> "image"
        ApplicationInfo.CATEGORY_SOCIAL -> "social"
        ApplicationInfo.CATEGORY_NEWS -> "news"
        ApplicationInfo.CATEGORY_MAPS -> "maps"
        ApplicationInfo.CATEGORY_PRODUCTIVITY -> "productivity"
        else -> null
    }

    /** A square PNG of [size] pixels as a data URL. */
    fun icon(context: Context, id: String, size: Int): String? {
        val app = find(context, id) ?: return null
        val png = ByteArrayOutputStream()
        runCatching { context.packageManager.getActivityIcon(app.component).toBitmap(size, size) }.getOrNull()
            ?.compress(Bitmap.CompressFormat.PNG, 100, png) ?: return null
        return "data:image/png;base64," + Base64.encodeToString(png.toByteArray(), Base64.NO_WRAP)
    }
}
