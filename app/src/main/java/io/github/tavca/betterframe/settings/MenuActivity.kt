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
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import io.github.tavca.betterframe.util.KioskActivity
import io.github.tavca.betterframe.BuildConfig
import io.github.tavca.betterframe.update.UpdateNotifier
import androidx.compose.runtime.LaunchedEffect
import io.github.tavca.betterframe.R
import androidx.compose.ui.res.stringResource
import io.github.tavca.betterframe.data.AlbumType
import io.github.tavca.betterframe.data.AlbumWithCount
import io.github.tavca.betterframe.data.AppSettings
import io.github.tavca.betterframe.data.SiteEntity
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import io.github.tavca.betterframe.data.InfoMode
import androidx.compose.ui.platform.LocalView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import io.github.tavca.betterframe.slideshow.SlideshowActivity
import kotlinx.coroutines.launch

/** After this long without input, an unlocked menu asks for the PIN again. */
const val RELOCK_MS = 60_000L

val LocalApp = staticCompositionLocalOf<BetterFrameApp> { error("no app") }

/** Starts what is current (the slideshow, optionally at one photo, or a website) and closes the menu. */
interface PlayAction {
    fun play(startMediaId: Long)

    /** The same without anyone asking for it: after a timeout. */
    fun resume()
}

val LocalPlay = staticCompositionLocalOf<PlayAction> {
    object : PlayAction {
        override fun play(startMediaId: Long) = Unit
        override fun resume() = Unit
    }
}

/**
 * Everything around the slideshow, in Material 3: the album overview (the start screen), the
 * photos of an album, and the settings. Every control works with touch and with a TV remote.
 */
class MenuActivity : KioskActivity() {
    private val session: MenuSession by viewModels()

    companion object {
        const val EXTRA_ROUTE = "route"
        const val EXTRA_START_UPDATE = "start_update"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as BetterFrameApp
        fun open(startMediaId: Long) {
            startActivity(
                Intent(this, SlideshowActivity::class.java)
                    .putExtra(SlideshowActivity.EXTRA_START_MEDIA, startMediaId)
            )
            finish()
        }
        val play = object : PlayAction {
            override fun play(startMediaId: Long) {
                // Chosen by hand: the safety exit starts counting afresh.
                app.startGuard.userStarted()
                open(startMediaId)
            }

            override fun resume() {
                app.startGuard.expectedStart()
                open(0)
            }
        }
        // From the update notification: open the Updates screen, maybe starting the install.
        val route = intent.getStringExtra(EXTRA_ROUTE)
        if (savedInstanceState == null && BuildConfig.SELF_UPDATE && intent.getBooleanExtra(EXTRA_START_UPDATE, false)) {
            UpdateNotifier.cancel(this)
            app.updater.startInstall()
        }
        // The theme is needed for the first frame: read it now (a small file) so dark mode does not flash light.
        val initial = runBlocking { withTimeoutOrNull(500) { app.settings.current() } }
        val initialTheme = initial ?: AppSettings()
        setContent {
            val theme by app.settings.settings.collectAsStateWithLifecycle(initialTheme)
            BetterFrameTheme(theme.themeMode, theme.accent) {
                CompositionLocalProvider(LocalApp provides app, LocalPlay provides play, LocalSession provides session) {
                    MenuNav(onClose = { finish() }, openRoute = route.takeIf { savedInstanceState == null }, initial = initial)
                }
            }
        }
    }

    /** Any touch or key restarts the countdowns back to the content and out of the PIN screen. */
    override fun onUserInteraction() {
        super.onUserInteraction()
        session.input()
    }

    override fun onResume() {
        super.onResume()
        session.input()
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
fun MenuNav(onClose: () -> Unit, openRoute: String? = null, initial: AppSettings? = null) {
    val nav = rememberNavController()
    val back: () -> Unit = { if (!nav.popBackStack()) onClose() }
    LaunchedEffect(openRoute) {
        if (openRoute == "updates" && BuildConfig.SELF_UPDATE) nav.navigate("updates")
    }
    val app = LocalApp.current
    val play = LocalPlay.current
    val session = LocalSession.current
    // Known from the start, so the lock does not hold back the first frame. Never defaults: those are unlocked.
    val s by app.settings.settings.collectAsStateWithLifecycle(initialValue = initial)
    val albums by remember { app.db.albums().observeWithCounts() }.collectAsStateWithLifecycle(initialValue = null)
    val sites by remember { app.db.sites().observeAll() }.collectAsStateWithLifecycle(initialValue = null)
    val canResume = s?.let { !app.startGuard.blocked && canResume(it, albums, sites) } == true
    val updatePhase by app.updater.phase.collectAsStateWithLifecycle()

    val view = LocalView.current
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, session.unlocked, session.lastInput) {
        if (!session.unlocked) return@LaunchedEffect
        // Only while in front: coming back from a system picker is no reason to ask.
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(RELOCK_MS)
            // Typing on the on-screen keyboard is not reported as input.
            if (ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == true) session.input()
            else session.unlocked = false
        }
    }

    /** A screen that needs the PIN, if the lock asks for it. */
    @Composable
    fun Gate(settingsToo: Boolean = false, appsToo: Boolean = false, content: @Composable () -> Unit) {
        val settings = s ?: return
        when {
            session.overviewLocked(settings) -> LockScreen {
                if (canResume) play.resume()
            }
            settingsToo && session.settingsLocked(settings) -> LockScreen {
                if (!nav.popBackStack("overview", inclusive = false)) onClose()
            }
            appsToo && session.appsLocked(settings) -> LockScreen {
                if (!nav.popBackStack("overview", inclusive = false)) onClose()
            }
            else -> content()
        }
    }

    Box(Modifier.fillMaxSize()) {
        NavHost(navController = nav, startDestination = "overview") {
            composable("overview") { Gate { OverviewScreen(nav) } }
            composable("album/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                Gate { AlbumPhotosScreen(entry.arguments!!.getLong("id"), nav, back) }
            }
            composable(
                "photo/{albumId}/{mediaId}",
                arguments = listOf(navArgument("albumId") { type = NavType.LongType }, navArgument("mediaId") { type = NavType.LongType }),
            ) { entry ->
                Gate { PhotoViewerScreen(entry.arguments!!.getLong("albumId"), entry.arguments!!.getLong("mediaId"), back) }
            }
            composable("add") { Gate(true) { AddAlbumScreen(nav, back) } }
            composable(
                "edit/{type}/{id}",
                arguments = listOf(navArgument("type") { type = NavType.StringType }, navArgument("id") { type = NavType.LongType }),
            ) { entry ->
                val type = AlbumType.valueOf(entry.arguments!!.getString("type")!!)
                val id = entry.arguments!!.getLong("id")
                Gate(true) { if (type == AlbumType.META) MetaAlbumEditor(id, back) else AlbumEditor(type, id, back) }
            }
            composable("site/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                Gate { SiteScreen(entry.arguments!!.getLong("id"), nav, back) }
            }
            composable("siteEdit/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { entry ->
                Gate(true) {
                    SiteEditor(entry.arguments!!.getLong("id"), back) { added ->
                        // A new website: its page takes the form's place.
                        nav.navigate("site/$added") { popUpTo("siteEdit/{id}") { inclusive = true } }
                    }
                }
            }
            composable("apps") { Gate(appsToo = true) { AppsScreen(back) } }
            composable("settings") { Gate(true) { SettingsHomeScreen(nav, back) } }
            composable("playback") { Gate(true) { PlaybackScreen(back) } }
            composable("display") { Gate(true) { DisplayScreen(back) } }
            composable("videos") { Gate(true) { VideoScreen(back) } }
            composable("overlays") { Gate(true) { OverlayScreen(back) } }
            composable("night") { Gate(true) { NightScreen(back) } }
            composable("startup") { Gate(true, appsToo = true) { StartupScreen(back) } }
            composable("lock") { Gate(true, appsToo = true) { LockSettingsScreen(back) } }
            composable("storage") { Gate(true) { StorageScreen(back) } }
            composable("about") { Gate(true) { AboutScreen(back) } }
            composable("updates") { Gate(true) { UpdatesScreen(back) } }
            composable("appearance") { Gate(true) { AppearanceScreen(back) } }
        }
    // An action that needs the PIN first.
    if (session.pending != null) {
        BackHandler { session.pending = null }
        LockScreen { session.pending = null }
    }
    val seconds = s?.autoReturnSeconds ?: 0
    if (seconds > 0 && canResume && !updatePhase.busy() && session.lockShowing == 0) {
        AutoReturn(seconds) { play.resume() }
    }
    }
}

/** Whether there is something to go back to: a website, or an album with something to show. */
fun canResume(s: AppSettings, albums: List<AlbumWithCount>?, sites: List<SiteEntity>?): Boolean =
    if (s.currentSiteId != 0L) sites?.any { it.id == s.currentSiteId } == true
    else albums?.any { it.album.id == s.currentAlbumId && it.itemCount > 0 } == true

/** "22:00–07:00 · Sleep timer: 30 minutes", only the parts that are on, or "Off". */
@Composable
private fun nightAndTimerSummary(s: AppSettings): String = listOfNotNull(
    if (s.nightEnabled) "${formatMinutesOfDay(s.nightStartMinutes)}–${formatMinutesOfDay(s.nightEndMinutes)}" else null,
    if (s.timerMinutes > 0) stringResource(R.string.timer_summary, formatSeconds(s.timerMinutes * 60)) else null,
).joinToString(" · ").ifEmpty { stringResource(R.string.off) }

private val returnChoices = listOf(0, 30, 60, 120, 300)

@Composable
private fun SettingsHomeScreen(nav: NavHostController, onBack: () -> Unit) {
    val (s, update) = rememberSettings()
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
        item {
            ChoiceRow(stringResource(R.string.auto_return), returnChoices, s?.autoReturnSeconds ?: 0,
                { if (it == 0) stringResource(R.string.off) else formatSeconds(it) },
                summary = s?.let {
                    if (it.autoReturnSeconds == 0) stringResource(R.string.off)
                    else stringResource(R.string.auto_return_summary, formatSeconds(it.autoReturnSeconds))
                },
                icon = R.drawable.ic_autorenew) { v -> update { it.copy(autoReturnSeconds = v) } }
        }
        item {
            NavRow(stringResource(R.string.lock), s?.let { stringResource(if (it.lockHash.isEmpty() || !(it.lockOverview || it.lockSettings || it.lockApps)) R.string.off else R.string.lock_on) }, R.drawable.ic_lock) {
                nav.navigate("lock")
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
    val session = LocalSession.current
    val (s, _) = rememberSettings()
    var confirm by remember { mutableStateOf(false) }
    PrefRow(stringResource(R.string.exit_app), stringResource(R.string.exit_app_summary), R.drawable.ic_exit_to_app, onClick = {
        // Leaving leads to the other apps, so the app list's lock covers it.
        val settings = s ?: return@PrefRow
        if (session.appsLocked(settings)) session.pending = { confirm = true } else confirm = true
    })
    if (confirm) {
        val (isHome, other) = remember { homeState(context) }
        val focus = remember { FocusRequester() }
        AlertDialog(
            onDismissRequest = { confirm = false },
            modifier = Modifier.reportsInput(),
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
    (activity as? KioskActivity)?.releaseKiosk()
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
