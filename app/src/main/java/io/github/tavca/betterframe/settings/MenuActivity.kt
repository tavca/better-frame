package io.github.tavca.betterframe.settings

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import io.github.tavca.betterframe.slideshow.WakeReceiver
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import io.github.tavca.betterframe.BetterFrameApp
import io.github.tavca.betterframe.BuildConfig
import io.github.tavca.betterframe.update.UpdateNotifier
import androidx.compose.runtime.LaunchedEffect
import io.github.tavca.betterframe.R
import androidx.compose.ui.res.stringResource
import io.github.tavca.betterframe.data.AlbumType
import io.github.tavca.betterframe.data.AppSettings
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import io.github.tavca.betterframe.data.InfoMode
import io.github.tavca.betterframe.slideshow.SlideshowActivity
import kotlinx.coroutines.launch

val LocalApp = staticCompositionLocalOf<BetterFrameApp> { error("no app") }

/** Starts the slideshow (optionally at one photo) and closes the menu. */
fun interface PlayAction {
    fun play(startMediaId: Long)
}

val LocalPlay = staticCompositionLocalOf { PlayAction { } }

/**
 * Everything around the slideshow, in Material 3: the album overview (the start screen), the
 * photos of an album, and the settings. Every control works with touch and with a TV remote.
 */
class MenuActivity : ComponentActivity() {
    companion object {
        const val EXTRA_ROUTE = "route"
        const val EXTRA_START_UPDATE = "start_update"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as BetterFrameApp
        val play = PlayAction { startMediaId ->
            startActivity(
                Intent(this, SlideshowActivity::class.java)
                    .putExtra(SlideshowActivity.EXTRA_START_MEDIA, startMediaId)
            )
            finish()
        }
        // From the update notification: open the Updates screen, maybe starting the install.
        val route = intent.getStringExtra(EXTRA_ROUTE)
        if (savedInstanceState == null && BuildConfig.SELF_UPDATE && intent.getBooleanExtra(EXTRA_START_UPDATE, false)) {
            UpdateNotifier.cancel(this)
            app.updater.startInstall()
        }
        // The theme is needed for the first frame: read it now (a small file) so dark mode does not flash light.
        val initialTheme = runBlocking { withTimeoutOrNull(500) { app.settings.current() } } ?: AppSettings()
        setContent {
            val theme by app.settings.settings.collectAsStateWithLifecycle(initialTheme)
            BetterFrameTheme(theme.themeMode, theme.accent) {
                CompositionLocalProvider(LocalApp provides app, LocalPlay provides play) {
                    MenuNav(onClose = { finish() }, openRoute = route.takeIf { savedInstanceState == null })
                }
            }
        }
    }
}

/** Reads the settings and gives a function to change them. */
@Composable
fun rememberSettings(): Pair<AppSettings?, ((AppSettings) -> AppSettings) -> Unit> {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    val s by app.settings.settings.collectAsStateWithLifecycle(initialValue = null)
    return s to { f -> scope.launch { app.settings.update(f) } }
}

@Composable
fun MenuNav(onClose: () -> Unit, openRoute: String? = null) {
    val nav = rememberNavController()
    val back: () -> Unit = { if (!nav.popBackStack()) onClose() }
    LaunchedEffect(openRoute) {
        if (openRoute == "updates" && BuildConfig.SELF_UPDATE) nav.navigate("updates")
    }
    NavHost(navController = nav, startDestination = "overview") {
        composable("overview") { OverviewScreen(nav) }
        composable("album/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
            AlbumPhotosScreen(entry.arguments!!.getLong("id"), nav, back)
        }
        composable(
            "photo/{albumId}/{mediaId}",
            arguments = listOf(navArgument("albumId") { type = NavType.LongType }, navArgument("mediaId") { type = NavType.LongType }),
        ) { entry ->
            PhotoViewerScreen(entry.arguments!!.getLong("albumId"), entry.arguments!!.getLong("mediaId"), back)
        }
        composable("add") { AddAlbumScreen(nav, back) }
        composable(
            "edit/{type}/{id}",
            arguments = listOf(navArgument("type") { type = NavType.StringType }, navArgument("id") { type = NavType.LongType }),
        ) { entry ->
            val type = AlbumType.valueOf(entry.arguments!!.getString("type")!!)
            val id = entry.arguments!!.getLong("id")
            if (type == AlbumType.META) MetaAlbumEditor(id, back) else AlbumEditor(type, id, back)
        }
        composable("apps") { AppsScreen(back) }
        composable("settings") { SettingsHomeScreen(nav, back) }
        composable("playback") { PlaybackScreen(back) }
        composable("display") { DisplayScreen(back) }
        composable("videos") { VideoScreen(back) }
        composable("overlays") { OverlayScreen(back) }
        composable("night") { NightScreen(back) }
        composable("startup") { StartupScreen(back) }
        composable("storage") { StorageScreen(back) }
        composable("about") { AboutScreen(back) }
        composable("updates") { UpdatesScreen(back) }
        composable("appearance") { AppearanceScreen(back) }
    }
}

/** "22:00–07:00 · Sleep timer: 30 minutes", only the parts that are on, or "Off". */
@Composable
private fun nightAndTimerSummary(s: AppSettings): String = listOfNotNull(
    if (s.nightEnabled) "${formatMinutesOfDay(s.nightStartMinutes)}–${formatMinutesOfDay(s.nightEndMinutes)}" else null,
    if (s.timerMinutes > 0) stringResource(R.string.timer_summary, formatSeconds(s.timerMinutes * 60)) else null,
).joinToString(" · ").ifEmpty { stringResource(R.string.off) }

@Composable
private fun SettingsHomeScreen(nav: NavHostController, onBack: () -> Unit) {
    val (s, _) = rememberSettings()
    val first = rememberInitialFocus()

    PrefScaffold(stringResource(R.string.settings), onBack) {
        item { SectionHeader(stringResource(R.string.section_slideshow)) }
        item {
            NavRow(stringResource(R.string.playback), s?.let { stringResource(R.string.playback_summary, formatSeconds(it.slideSeconds), stringResource(it.shuffle.label)) }, R.drawable.ic_slideshow,
                focusRequester = first) { nav.navigate("playback") }
        }
        item { NavRow(stringResource(R.string.display), s?.let { stringResource(it.transition.label) + " · " + stringResource(it.scaleMode.label) }, R.drawable.ic_tune) { nav.navigate("display") } }
        item { NavRow(stringResource(R.string.videos), s?.let { stringResource(if (it.includeVideos) R.string.videos_included else R.string.photos_only) }, R.drawable.ic_movie) { nav.navigate("videos") } }
        item { NavRow(stringResource(R.string.overlays), s?.let { overlaySummary(it) }, R.drawable.ic_schedule) { nav.navigate("overlays") } }
        item {
            NavRow(stringResource(R.string.night_and_timer), s?.let { nightAndTimerSummary(it) }, R.drawable.ic_bedtime) { nav.navigate("night") }
        }
        item { SectionHeader(stringResource(R.string.section_device)) }
        item {
            NavRow(stringResource(R.string.startup), s?.let { stringResource(if (it.startOnBoot) R.string.startup_on else R.string.startup_off) }, R.drawable.ic_power_settings_new) {
                nav.navigate("startup")
            }
        }
        item { NavRow(stringResource(R.string.storage), s?.let { stringResource(if (it.wifiOnly) R.string.wifi_only else R.string.any_network) }, R.drawable.ic_storage) { nav.navigate("storage") } }
        item {
            NavRow(stringResource(R.string.appearance), s?.let {
                stringResource(it.themeMode.label) + " · " + stringResource(effectiveAccent(it.accent).label)
            }, R.drawable.ic_palette) { nav.navigate("appearance") }
        }
        if (BuildConfig.SELF_UPDATE) {
            item { NavRow(stringResource(R.string.updates), updatesSummary(s?.updateMode), R.drawable.ic_system_update) { nav.navigate("updates") } }
        }
        item { NavRow(stringResource(R.string.about), stringResource(R.string.about_summary), R.drawable.ic_info) { nav.navigate("about") } }
        // Some frames have no Back or Home button: this is their way out.
        item { ExitRow() }
    }
}

@Composable
private fun ExitRow() {
    val context = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    PrefRow(stringResource(R.string.exit_app), stringResource(R.string.exit_app_summary), R.drawable.ic_exit_to_app, onClick = { confirm = true })
    if (confirm) {
        val (isHome, other) = remember { homeState(context) }
        val focus = remember { FocusRequester() }
        AlertDialog(
            onDismissRequest = { confirm = false },
            icon = { Icon(painterResource(R.drawable.ic_exit_to_app), contentDescription = null) },
            title = { Text(stringResource(R.string.exit_confirm_title)) },
            text = {
                val body = stringResource(R.string.exit_confirm_body)
                val home = when {
                    !isHome -> null
                    other != null -> stringResource(R.string.exit_confirm_home)
                    else -> stringResource(R.string.exit_confirm_only_home, stringResource(R.string.use_as_home), stringResource(R.string.startup))
                }
                Text(listOfNotNull(body, home).joinToString("\n\n"))
            },
            confirmButton = {
                TextButton(onClick = { confirm = false; (context as? Activity)?.let(::exitApp) }, modifier = Modifier.focusRequester(focus)) {
                    Text(stringResource(R.string.exit))
                }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } },
        )
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    }
}

fun homeAlias(context: Context) = ComponentName(context, "io.github.tavca.betterframe.HomeAlias")

/** Whether "Use as home screen" is on. */
fun isHomeEnabled(context: Context): Boolean =
    context.packageManager.getComponentEnabledSetting(homeAlias(context)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED

/** Whether Better Frame is set up as the home screen, and another launcher to hand over to. */
private fun homeState(context: Context): Pair<Boolean, ComponentName?> {
    val pm = context.packageManager
    if (!isHomeEnabled(context)) return false to null
    val other = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
        .map { it.activityInfo }
        // Settings' FallbackHome only shows a spinner while the device boots.
        .firstOrNull { it.packageName != context.packageName && it.packageName != "com.android.settings" }
        ?.let { ComponentName(it.packageName, it.name) }
    return true to other
}

/** Closes the slideshow and the menu. When Better Frame is the home screen, the other launcher opens. */
fun exitApp(activity: Activity) {
    // The night's "Screen off" wake-up would otherwise bring the slideshow back in the morning.
    WakeReceiver.cancel(activity)
    val (isHome, other) = homeState(activity)
    if (isHome && other != null) {
        runCatching {
            activity.startActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setComponent(other).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
    activity.finishAffinity()
}

@Composable
private fun overlaySummary(s: AppSettings): String {
    val parts = buildList {
        if (s.showClock) add(stringResource(R.string.overlay_clock))
        if (s.infoMode != InfoMode.OFF) add(stringResource(R.string.overlay_info))
    }
    return if (parts.isEmpty()) stringResource(R.string.off) else parts.joinToString(" · ")
}
