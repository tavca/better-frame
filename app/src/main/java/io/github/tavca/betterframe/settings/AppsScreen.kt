package io.github.tavca.betterframe.settings

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.tavca.betterframe.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/** An app on the device, and how to open it. */
data class AppEntry(val label: String, val component: ComponentName, val intent: Intent)

private val ICON_SIZE = 40.dp

/** Every app that can be opened: the device's settings first, then the others by name. */
fun loadApps(context: Context, tv: Boolean): List<AppEntry> {
    val pm = context.packageManager
    fun entry(info: ResolveInfo, intent: Intent): AppEntry {
        val component = ComponentName(info.activityInfo.packageName, info.activityInfo.name)
        return AppEntry(
            info.loadLabel(pm).toString(),
            component,
            intent.setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
        )
    }
    fun launchable(category: String): List<AppEntry> =
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
            .map { entry(it, Intent(Intent.ACTION_MAIN).addCategory(category)) }

    val settingsApps = pm.queryIntentActivities(Intent(Settings.ACTION_SETTINGS), 0)
    val settings = (settingsApps.firstOrNull { it.activityInfo.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0 } ?: settingsApps.firstOrNull())
        ?.let { entry(it, Intent(Settings.ACTION_SETTINGS)) }

    // Apps can have a normal entry, a TV entry or both: take the one made for this device.
    val normal = launchable(Intent.CATEGORY_LAUNCHER)
    val leanback = launchable(Intent.CATEGORY_LEANBACK_LAUNCHER)
    val (main, other) = if (tv) leanback to normal else normal to leanback
    val covered = main.map { it.component.packageName }.toSet()
    val collator = Collator.getInstance()
    val apps = (main + other.filter { it.component.packageName !in covered })
        .filter { it.component.packageName != context.packageName && it.component.packageName != settings?.component?.packageName }
        .distinctBy { it.component }
        .sortedWith { a, b -> collator.compare(a.label, b.label) }
    return listOfNotNull(settings) + apps
}

private val accents = Regex("\\p{Mn}+")

private fun searchable(text: String): String =
    Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(accents, "")

/** The apps with [query] anywhere in their name, ignoring case and accents. */
fun filterApps(apps: List<AppEntry>, query: String): List<AppEntry> {
    val q = searchable(query.trim())
    return if (q.isEmpty()) apps else apps.filter { q in searchable(it.label) }
}

/** The apps on the device, so a frame with Better Frame as its home screen can still open them. */
@Composable
fun AppsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val session = LocalSession.current
    val tv = isTelevision()
    var apps by remember { mutableStateOf<List<AppEntry>?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, tv) {
        // Again on every return: apps may have been installed or removed.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            apps = withContext(Dispatchers.IO) { loadApps(context, tv) }
        }
    }
    val all = apps
    val shown = remember(all, query) { all?.let { filterApps(it, query) } }
    // The first app has focus, not the search: that would open the on-screen keyboard.
    val first = if (all != null) rememberInitialFocus() else null

    PrefScaffold(stringResource(R.string.apps), onBack) {
        if (shown == null) return@PrefScaffold
        item(key = "search") { SearchField(query) { query = it } }
        if (shown.isEmpty()) item(key = "empty") { InfoText(stringResource(R.string.no_apps_found)) }
        itemsIndexed(shown, key = { _, app -> app.component.flattenToString() }) { i, app ->
            PrefRow(
                app.label,
                focusRequester = if (i == 0) first else null,
                onClick = {
                    openApp(context, app)
                    // Back from that app, the PIN is asked again.
                    session.unlocked = false
                },
                leading = { AppIcon(app) },
            )
        }
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit) {
    val session = LocalSession.current
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = query,
        onValueChange = { session.input(); onChange(it) },
        label = { Text(stringResource(R.string.search_apps)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        trailingIcon = if (query.isEmpty()) null else {
            {
                IconButton(onClick = { onChange("") }) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.clear_search))
                }
            }
        },
        // Text fields keep the arrow keys of some remotes to themselves: always let Up and Down leave.
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).onPreviewKeyEvent { e ->
            val direction = when (e.key) {
                Key.DirectionUp -> FocusDirection.Up
                Key.DirectionDown -> FocusDirection.Down
                else -> null
            }
            direction != null && e.type == KeyEventType.KeyDown && focus.moveFocus(direction)
        },
    )
}

@Composable
private fun AppIcon(app: AppEntry) {
    val pm = LocalContext.current.packageManager
    val px = with(LocalDensity.current) { ICON_SIZE.roundToPx() }
    var icon by remember(app.component, px) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(app.component, px) {
        icon = withContext(Dispatchers.IO) {
            runCatching { pm.getActivityIcon(app.component).toBitmap(px, px).asImageBitmap() }.getOrNull()
        }
    }
    Box(Modifier.size(ICON_SIZE)) {
        icon?.let { Image(it, contentDescription = null, modifier = Modifier.size(ICON_SIZE)) }
    }
}

private fun openApp(context: Context, app: AppEntry) {
    // Fails when the app was just removed, or does not let others open it.
    runCatching { context.startActivity(app.intent) }.onFailure {
        Toast.makeText(context, context.getString(R.string.app_open_failed, app.label), Toast.LENGTH_LONG).show()
    }
}
