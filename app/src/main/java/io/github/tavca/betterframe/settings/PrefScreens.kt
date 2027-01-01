package io.github.tavca.betterframe.settings

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.tavca.betterframe.BuildConfig
import io.github.tavca.betterframe.R
import io.github.tavca.betterframe.boot.BootReceiver
import io.github.tavca.betterframe.data.CropFocus
import io.github.tavca.betterframe.data.InfoMode
import io.github.tavca.betterframe.data.NightMode
import io.github.tavca.betterframe.data.TimerAction
import io.github.tavca.betterframe.data.OrientationLock
import io.github.tavca.betterframe.data.OverlayPosition
import io.github.tavca.betterframe.data.OverlaySize
import io.github.tavca.betterframe.data.ScaleMode
import io.github.tavca.betterframe.data.ShuffleMode
import io.github.tavca.betterframe.data.SortOrder
import io.github.tavca.betterframe.data.Transition
import io.github.tavca.betterframe.nav.NavButtonService
import kotlinx.coroutines.launch

@Composable
fun PlaybackScreen(onBack: () -> Unit) {
    val (s, update) = rememberSettings()
    PrefScaffold(stringResource(R.string.playback), onBack) {
        if (s == null) return@PrefScaffold
        item {
            ChoiceRow(stringResource(R.string.show_each_photo_for), listOf(5, 10, 15, 20, 30, 45, 60, 120, 300, 600, 1800, 3600),
                s.slideSeconds, { formatSeconds(it) }) { v -> update { it.copy(slideSeconds = v) } }
        }
        item {
            ChoiceRow(stringResource(R.string.order), ShuffleMode.entries, s.shuffle, { stringResource(it.label) }, { stringResource(it.description) }) { v -> update { it.copy(shuffle = v) } }
        }
        item {
            ChoiceRow(stringResource(R.string.resume_pause), listOf(0, 30, 60, 300, 900, 3600), s.resumePauseSeconds,
                { if (it == 0) stringResource(R.string.off) else formatSeconds(it) },
                summary = if (s.resumePauseSeconds == 0) stringResource(R.string.off)
                else stringResource(R.string.resume_pause_summary, formatSeconds(s.resumePauseSeconds))) { v -> update { it.copy(resumePauseSeconds = v) } }
        }
        if (s.shuffle == ShuffleMode.SEQUENTIAL) item {
            ChoiceRow(stringResource(R.string.sort_by), SortOrder.entries, s.sortOrder, { stringResource(it.label) }) { v -> update { it.copy(sortOrder = v) } }
        }
        if (s.shuffle == ShuffleMode.PREFER_NEW) {
            item {
                ChoiceRow(stringResource(R.string.what_counts_as_new), listOf(7, 30, 90, 180, 365, 730), s.preferNewHalfLifeDays,
                    { d ->
                        stringResource(
                            when (d) {
                                7 -> R.string.new_week; 30 -> R.string.new_month; 90 -> R.string.new_three_months
                                180 -> R.string.new_half_year; 365 -> R.string.new_year; else -> R.string.new_two_years
                            }
                        )
                    },
                    { stringResource(R.string.new_half_life) }) { v -> update { it.copy(preferNewHalfLifeDays = v) } }
            }
        }
        if (s.shuffle == ShuffleMode.PREFER_NEW || s.shuffle == ShuffleMode.ON_THIS_DAY) {
            item {
                ChoiceRow(stringResource(R.string.how_strong), listOf(2, 4, 10, 25), s.preferNewStrength,
                    { stringResource(when (it) { 2 -> R.string.strength_gentle; 4 -> R.string.strength_normal; 10 -> R.string.strength_strong; else -> R.string.strength_very_strong }) }) { v ->
                    update { it.copy(preferNewStrength = v) }
                }
            }
        }
        if (s.shuffle != ShuffleMode.SEQUENTIAL && s.shuffle != ShuffleMode.RANDOM) item {
            ChoiceRow(stringResource(R.string.avoid_repeats), listOf(0, 10, 20, 50, 100), s.avoidRepeats,
                { if (it == 0) stringResource(R.string.off) else pluralStringResource(R.plurals.avoid_repeats_last, it, it) }) { v -> update { it.copy(avoidRepeats = v) } }
        }
        item {
            InfoText(
                stringResource(
                    when (s.shuffle) {
                        ShuffleMode.RANDOM -> R.string.info_shuffle
                        ShuffleMode.PREFER_NEW -> R.string.info_prefer_new
                        ShuffleMode.PREFER_UNSEEN -> R.string.info_prefer_unseen
                        ShuffleMode.ON_THIS_DAY -> R.string.info_on_this_day
                        ShuffleMode.SEQUENTIAL -> R.string.info_sequential
                    }
                )
            )
        }
    }
}

private val backgroundColors = listOf(
    0xFF000000.toInt() to R.string.color_black,
    0xFF1C1C1E.toInt() to R.string.color_dark_grey,
    0xFF0D1B2A.toInt() to R.string.color_midnight_blue,
    0xFF3A2E25.toInt() to R.string.color_warm_brown,
    0xFFF2EFE9.toInt() to R.string.color_off_white,
    0xFFFFFFFF.toInt() to R.string.color_white,
)

@Composable
fun DisplayScreen(onBack: () -> Unit) {
    val (s, update) = rememberSettings()
    PrefScaffold(stringResource(R.string.display), onBack) {
        if (s == null) return@PrefScaffold
        item { SectionHeader(stringResource(R.string.transition)) }
        item { ChoiceRow(stringResource(R.string.transition), Transition.entries, s.transition, { stringResource(it.label) }) { v -> update { it.copy(transition = v) } } }
        item {
            ChoiceRow(stringResource(R.string.transition_speed), listOf(300, 600, 1000, 1500, 2500), s.transitionMillis,
                { stringResource(when (it) { 300 -> R.string.speed_very_fast; 600 -> R.string.speed_fast; 1000 -> R.string.speed_normal; 1500 -> R.string.speed_slow; else -> R.string.speed_very_slow }) },
                enabled = s.transition != Transition.NONE) { v -> update { it.copy(transitionMillis = v) } }
        }
        item { SectionHeader(stringResource(R.string.section_fitting)) }
        item {
            ChoiceRow(stringResource(R.string.scaling), ScaleMode.entries, s.scaleMode, { stringResource(it.label) }, { stringResource(it.description) }) { v -> update { it.copy(scaleMode = v) } }
        }
        if (s.scaleMode == ScaleMode.SMART) item {
            ChoiceRow(stringResource(R.string.crop_at_most), listOf(5, 10, 15, 20, 25, 30, 40, 50), s.maxCropPercent,
                { stringResource(R.string.crop_percent, it) },
                { when (it) { 15 -> stringResource(R.string.crop_15_hint); 25 -> stringResource(R.string.crop_25_hint); else -> null } },
                summary = stringResource(R.string.crop_summary, s.maxCropPercent)) { v ->
                update { it.copy(maxCropPercent = v) }
            }
        }
        if (s.scaleMode != ScaleMode.FIT) item {
            ChoiceRow(stringResource(R.string.crop_focus), CropFocus.entries, s.cropFocus, { stringResource(it.label) }) { v -> update { it.copy(cropFocus = v) } }
        }
        item { SectionHeader(stringResource(R.string.section_background)) }
        item {
            SwitchRow(stringResource(R.string.blurred_background), stringResource(R.string.blurred_background_summary), s.blurBackground) { v ->
                update { it.copy(blurBackground = v) }
            }
        }
        item {
            val colorName: @Composable (Int) -> String = { c ->
                stringResource(backgroundColors.firstOrNull { it.first == c }?.second ?: R.string.color_custom)
            }
            val current = colorName(s.backgroundColor)
            ChoiceRow(stringResource(R.string.background_color), backgroundColors.map { it.first }, s.backgroundColor, colorName,
                summary = if (s.blurBackground) stringResource(R.string.background_color_fallback, current) else current) { v ->
                update { it.copy(backgroundColor = v) }
            }
        }
        item { SectionHeader(stringResource(R.string.section_screen)) }
        item { ChoiceRow(stringResource(R.string.orientation), OrientationLock.entries, s.orientation, { stringResource(it.label) }) { v -> update { it.copy(orientation = v) } } }
    }
}

@Composable
fun VideoScreen(onBack: () -> Unit) {
    val (s, update) = rememberSettings()
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    PrefScaffold(stringResource(R.string.videos), onBack) {
        if (s == null) return@PrefScaffold
        item {
            SwitchRow(stringResource(R.string.include_videos), stringResource(R.string.include_videos_summary), s.includeVideos) { v ->
                update { it.copy(includeVideos = v) }
                // Videos are downloaded (or removed) by the next sync.
                scope.launch { app.db.albums().all().forEach { a -> app.syncNow(a) } }
            }
        }
        item {
            SwitchRow(stringResource(R.string.play_to_end), stringResource(if (s.videoPlayToEnd) R.string.play_to_end_on else R.string.play_to_end_off),
                s.videoPlayToEnd, enabled = s.includeVideos) { v -> update { it.copy(videoPlayToEnd = v) } }
        }
        item { SwitchRow(stringResource(R.string.mute_videos), null, s.videoMuted, enabled = s.includeVideos) { v -> update { it.copy(videoMuted = v) } } }
        item { InfoText(stringResource(R.string.videos_info)) }
    }
}

@Composable
fun OverlayScreen(onBack: () -> Unit) {
    val (s, update) = rememberSettings()
    PrefScaffold(stringResource(R.string.overlays), onBack) {
        if (s == null) return@PrefScaffold
        item { SectionHeader(stringResource(R.string.overlay_clock)) }
        item { SwitchRow(stringResource(R.string.show_clock), null, s.showClock) { v -> update { it.copy(showClock = v) } } }
        item { SwitchRow(stringResource(R.string.show_date), null, s.showDate, enabled = s.showClock) { v -> update { it.copy(showDate = v) } } }
        item {
            ChoiceRow(stringResource(R.string.position), OverlayPosition.entries, s.clockPosition, { stringResource(it.label) }, enabled = s.showClock) { v ->
                update { it.copy(clockPosition = v) }
            }
        }
        item { ChoiceRow(stringResource(R.string.size), OverlaySize.entries, s.clockSize, { stringResource(it.label) }, enabled = s.showClock) { v -> update { it.copy(clockSize = v) } } }
        item { SectionHeader(stringResource(R.string.overlay_info)) }
        item {
            ChoiceRow(stringResource(R.string.show_photo_info), InfoMode.entries, s.infoMode, { stringResource(it.label) }) { v -> update { it.copy(infoMode = v) } }
        }
        item {
            ChoiceRow(stringResource(R.string.position), OverlayPosition.entries, s.infoPosition, { stringResource(it.label) }, enabled = s.infoMode != InfoMode.OFF) { v ->
                update { it.copy(infoPosition = v) }
            }
        }
        item {
            ChoiceRow(stringResource(R.string.size), OverlaySize.entries, s.infoSize, { stringResource(it.label) }, enabled = s.infoMode != InfoMode.OFF) { v ->
                update { it.copy(infoSize = v) }
            }
        }
        item { InfoText(stringResource(R.string.overlays_info)) }
    }
}

@Composable
fun NightScreen(onBack: () -> Unit) {
    val (s, update) = rememberSettings()
    val times = (0 until 48).map { it * 30 }
    val canWake = rememberCanStartFromBackground()
    PrefScaffold(stringResource(R.string.night_and_timer), onBack) {
        if (s == null) return@PrefScaffold
        item { SectionHeader(stringResource(R.string.night_schedule)) }
        item { SwitchRow(stringResource(R.string.night_summary), checked = s.nightEnabled) { v -> update { it.copy(nightEnabled = v) } } }
        item {
            ChoiceRow(stringResource(R.string.night_starts), times, s.nightStartMinutes, { formatMinutesOfDay(it) }, enabled = s.nightEnabled) { v ->
                update { it.copy(nightStartMinutes = v) }
            }
        }
        item {
            ChoiceRow(stringResource(R.string.night_ends), times, s.nightEndMinutes, { formatMinutesOfDay(it) }, enabled = s.nightEnabled) { v ->
                update { it.copy(nightEndMinutes = v) }
            }
        }
        item {
            ChoiceRow(stringResource(R.string.at_night), NightMode.entries, s.nightMode, { stringResource(it.label) }, { stringResource(it.description) }, enabled = s.nightEnabled) { v ->
                update { it.copy(nightMode = v) }
            }
        }
        if (s.nightEnabled && s.nightMode == NightMode.SLEEP && !canWake) item { OverlayPermissionRow() }
        item {
            InfoText(stringResource(R.string.night_info))
        }
        item { SectionHeader(stringResource(R.string.sleep_timer)) }
        item {
            ChoiceRow(stringResource(R.string.timer_after), listOf(0, 15, 30, 60, 120, 240), s.timerMinutes, {
                if (it == 0) stringResource(R.string.timer_never) else formatSeconds(it * 60)
            }) { v -> update { it.copy(timerMinutes = v) } }
        }
        item {
            ChoiceRow(stringResource(R.string.timer_then), TimerAction.entries, s.timerAction, { stringResource(it.label) }, { stringResource(it.description) }, enabled = s.timerMinutes > 0) { v ->
                update { it.copy(timerAction = v) }
            }
        }
        // Only the end of the night wakes the frame by itself, and only then the permission is needed.
        if (s.nightEnabled && s.nightMode != NightMode.SLEEP && s.timerMinutes > 0 && s.timerAction == TimerAction.SLEEP && !canWake) {
            item { OverlayPermissionRow() }
        }
        item { InfoText(stringResource(R.string.timer_info)) }
    }
}

@Composable
fun StartupScreen(onBack: () -> Unit) {
    val (s, update) = rememberSettings()
    val context = LocalContext.current
    val canStart = rememberCanStartFromBackground()
    val navAllowed = BuildConfig.NAV_BUTTON && rememberOnResume { NavButtonService.isAllowed(it) }
    val pm = context.packageManager
    var isHome by remember { mutableStateOf(isHomeEnabled(context)) }
    PrefScaffold(stringResource(R.string.startup), onBack) {
        if (s == null) return@PrefScaffold
        item {
            SwitchRow(stringResource(R.string.start_on_boot), stringResource(R.string.start_on_boot_summary), s.startOnBoot) { v ->
                update { it.copy(startOnBoot = v) }
            }
        }
        if (s.startOnBoot && !canStart) item { OverlayPermissionRow() }
        item {
            SwitchRow(stringResource(R.string.kiosk), stringResource(R.string.kiosk_summary), s.kiosk) { v ->
                update { it.copy(kiosk = v) }
            }
        }
        if (s.kiosk) item { InfoText(stringResource(R.string.kiosk_info)) }
        item {
            SwitchRow(stringResource(R.string.use_as_home), stringResource(R.string.use_as_home_summary), isHome) { v ->
                pm.setComponentEnabledSetting(
                    homeAlias(context),
                    if (v) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
                isHome = v
                if (v) runCatching { context.startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
            }
        }
        if (BuildConfig.NAV_BUTTON) {
            item {
                SwitchRow(stringResource(R.string.nav_button), stringResource(R.string.nav_button_summary), s.navButton) { v ->
                    update { it.copy(navButton = v) }
                }
            }
            if (s.navButton && !navAllowed) item { NavButtonPermissionRow() }
        }
        item {
            InfoText(stringResource(R.string.startup_info))
        }
    }
}

@Composable
private fun OverlayPermissionRow() {
    val context = LocalContext.current
    PrefRow(
        stringResource(R.string.overlay_permission),
        stringResource(R.string.overlay_permission_summary),
        onClick = {
            val pkg = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
            runCatching { context.startActivity(pkg) }
                .recoverCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) }
                .recoverCatching {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                }
        },
    )
}

@Composable
private fun NavButtonPermissionRow() {
    val context = LocalContext.current
    PrefRow(
        stringResource(R.string.nav_button_permission),
        stringResource(R.string.nav_button_permission_summary),
        onClick = {
            runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }.onFailure {
                Toast.makeText(context, R.string.nav_button_no_settings, Toast.LENGTH_LONG).show()
            }
        },
    )
}

@Composable
private fun rememberCanStartFromBackground(): Boolean = rememberOnResume { BootReceiver.canStartFromBackground(it) }

/** Re-checks a permission whenever the screen comes back (after the system settings page). */
@Composable
private fun rememberOnResume(check: (Context) -> Boolean): Boolean {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var ok by remember { mutableStateOf(check(context)) }
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { ok = check(context) }
    }
    return ok
}

@Composable
fun StorageScreen(onBack: () -> Unit) {
    val (s, update) = rememberSettings()
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    var used by remember { mutableLongStateOf(-1L) }
    var syncing by remember { mutableIntStateOf(0) }
    LaunchedEffect(s?.maxStorageMb) { used = app.db.media().totalBytes() }
    PrefScaffold(stringResource(R.string.storage), onBack) {
        if (s == null) return@PrefScaffold
        item { PrefRow(stringResource(R.string.downloaded_photos), if (used < 0) "…" else stringResource(R.string.on_this_device, formatBytes(used))) }
        item {
            ChoiceRow(stringResource(R.string.storage_limit), listOf(0, 500, 1000, 2000, 5000, 10000, 20000), s.maxStorageMb,
                { if (it == 0) stringResource(R.string.no_limit) else formatBytes(it * 1024L * 1024L) },
                { if (it == 0) null else stringResource(R.string.storage_limit_desc) }) { v ->
                update { it.copy(maxStorageMb = v) }
                scope.launch {
                    app.db.media().clearEvicted()
                    app.sync.enforceStorageLimit(v)
                    used = app.db.media().totalBytes()
                    if (v == 0 || v > s.maxStorageMb) app.db.albums().all().forEach { a -> app.syncNow(a) }
                }
            }
        }
        item {
            SwitchRow(stringResource(R.string.wifi_only_switch), stringResource(R.string.wifi_only_summary), s.wifiOnly) { v ->
                update { it.copy(wifiOnly = v) }
                scope.launch { app.rescheduleAll() }
            }
        }
        item {
            PrefRow(stringResource(R.string.sync_all), if (syncing > 0) pluralStringResource(R.plurals.sync_started, syncing, syncing) else stringResource(R.string.sync_all_summary), onClick = {
                scope.launch {
                    val all = app.db.albums().all()
                    all.forEach { app.syncNow(it) }
                    syncing = all.size
                }
            })
        }
        item { InfoText(stringResource(R.string.storage_info)) }
    }
}

@Composable
fun AboutScreen(onBack: () -> Unit) {
    PrefScaffold(stringResource(R.string.about), onBack) {
        item { PrefRow(stringResource(R.string.app_name), stringResource(R.string.version, BuildConfig.VERSION_NAME)) }
        item { SectionHeader(stringResource(R.string.section_remote)) }
        item { PrefRow(stringResource(R.string.key_left_right), stringResource(R.string.key_left_right_action)) }
        item { PrefRow(stringResource(R.string.ok), stringResource(R.string.key_ok_action)) }
        item { PrefRow(stringResource(R.string.key_up_down), stringResource(R.string.key_up_down_action)) }
        item { PrefRow(stringResource(R.string.back), stringResource(R.string.key_back_action)) }
        item { SectionHeader(stringResource(R.string.section_touch)) }
        item { PrefRow(stringResource(R.string.touch_swipe), stringResource(R.string.key_left_right_action)) }
        item { PrefRow(stringResource(R.string.touch_tap), stringResource(R.string.touch_tap_action)) }
        item { PrefRow(stringResource(R.string.open_albums), stringResource(R.string.touch_albums_action)) }
        item { PrefRow(stringResource(R.string.touch_long_press), stringResource(R.string.key_up_down_action)) }
        item { SectionHeader(stringResource(R.string.section_links)) }
        item { PrefRow(stringResource(R.string.type_google_photos), stringResource(R.string.help_google_photos)) }
        item { PrefRow(stringResource(R.string.type_icloud), stringResource(R.string.help_icloud)) }
        item { PrefRow(stringResource(R.string.section_device), "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}") }
    }
}
