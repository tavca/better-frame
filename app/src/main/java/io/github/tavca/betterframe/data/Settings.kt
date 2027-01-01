package io.github.tavca.betterframe.data

import android.content.Context
import androidx.annotation.StringRes
import io.github.tavca.betterframe.R
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class Transition(@StringRes val label: Int) {
    NONE(R.string.transition_none),
    FADE(R.string.transition_fade),
    SLIDE(R.string.transition_slide),
    ZOOM(R.string.transition_zoom),
    KEN_BURNS(R.string.transition_ken_burns),
    RANDOM(R.string.transition_random),
}

enum class ScaleMode(@StringRes val label: Int, @StringRes val description: Int) {
    SMART(R.string.scale_smart, R.string.scale_smart_desc),
    FIT(R.string.scale_fit, R.string.scale_fit_desc),
    FILL(R.string.scale_fill, R.string.scale_fill_desc),
}

enum class CropFocus(@StringRes val label: Int) {
    CENTER(R.string.crop_center),
    TOP(R.string.crop_top),
}

enum class ShuffleMode(@StringRes val label: Int, @StringRes val description: Int) {
    SEQUENTIAL(R.string.shuffle_sequential, R.string.shuffle_sequential_desc),
    RANDOM(R.string.shuffle_random, R.string.shuffle_random_desc),
    PREFER_NEW(R.string.shuffle_prefer_new, R.string.shuffle_prefer_new_desc),
    PREFER_UNSEEN(R.string.shuffle_prefer_unseen, R.string.shuffle_prefer_unseen_desc),
    ON_THIS_DAY(R.string.shuffle_on_this_day, R.string.shuffle_on_this_day_desc),
}

enum class SortOrder(@StringRes val label: Int) {
    DATE_ASC(R.string.sort_date_asc),
    DATE_DESC(R.string.sort_date_desc),
    NAME_ASC(R.string.sort_name_asc),
    NAME_DESC(R.string.sort_name_desc),
}

/** How the album overview orders its albums. */
enum class AlbumSort(@StringRes val label: Int, @StringRes val description: Int) {
    UPDATED(R.string.album_sort_updated, R.string.album_sort_updated_desc),
    ADDED(R.string.album_sort_added, R.string.album_sort_added_desc),
    NAME(R.string.album_sort_name, R.string.album_sort_name_desc),
    COUNT(R.string.album_sort_count, R.string.album_sort_count_desc),
}

enum class OverlayPosition(@StringRes val label: Int) {
    BOTTOM_RIGHT(R.string.pos_bottom_right),
    BOTTOM_LEFT(R.string.pos_bottom_left),
    TOP_RIGHT(R.string.pos_top_right),
    TOP_LEFT(R.string.pos_top_left),
}

enum class OverlaySize(@StringRes val label: Int, val clockSp: Float, val infoSp: Float) {
    SMALL(R.string.size_small, 28f, 13f),
    MEDIUM(R.string.size_medium, 44f, 16f),
    LARGE(R.string.size_large, 72f, 22f),
}

enum class InfoMode(@StringRes val label: Int) {
    OFF(R.string.off),
    BRIEF(R.string.info_brief),
    ALWAYS(R.string.info_always),
}

/** From least to most off: when the night schedule and the sleep timer both apply, the later one wins. */
enum class NightMode(@StringRes val label: Int, @StringRes val description: Int) {
    DIM(R.string.night_dim, R.string.night_dim_desc),
    BLACK(R.string.night_black, R.string.night_black_desc),
    SLEEP(R.string.night_sleep, R.string.night_sleep_desc),
}

/** What the sleep timer does when the time is up. */
enum class TimerAction(@StringRes val label: Int, @StringRes val description: Int, val look: NightMode) {
    BLACK(R.string.night_black, R.string.timer_black_desc, NightMode.BLACK),
    SLEEP(R.string.night_sleep, R.string.timer_sleep_desc, NightMode.SLEEP),
}

enum class OrientationLock(@StringRes val label: Int) {
    AUTO(R.string.orientation_auto),
    LANDSCAPE(R.string.orientation_landscape),
    PORTRAIT(R.string.orientation_portrait),
}

/** How the app looks for new versions (only in builds with the built-in updater). */
enum class UpdateMode(@StringRes val label: Int, @StringRes val description: Int) {
    OFF(R.string.update_mode_off, R.string.update_mode_off_desc),
    NOTIFY(R.string.update_mode_notify, R.string.update_mode_notify_desc),
    AUTO(R.string.update_mode_auto, R.string.update_mode_auto_desc),
}

/** Light or dark menus. */
enum class ThemeMode(@StringRes val label: Int) {
    SYSTEM(R.string.theme_system),
    LIGHT(R.string.theme_light),
    DARK(R.string.theme_dark),
}

/** The accent colour of the menus. WALLPAPER needs Android 12; older devices use BLUE in its place. */
enum class AccentColor(@StringRes val label: Int) {
    WALLPAPER(R.string.accent_wallpaper),
    BLUE(R.string.accent_blue),
    TEAL(R.string.accent_teal),
    GREEN(R.string.accent_green),
    ORANGE(R.string.accent_orange),
    ROSE(R.string.accent_rose),
    PURPLE(R.string.accent_purple),
}

/** All user settings. Stored as one JSON document, so new fields only need a default. */
@Serializable
data class AppSettings(
    /** The album (or meta album) the slideshow plays; 0 = none chosen yet. */
    val currentAlbumId: Long = 0,
    /** A single photo kept on screen instead of the slideshow; 0 = none. */
    val pinnedMediaId: Long = 0,
    /** The website that was opened last; 0 = the album is what plays. */
    val currentSiteId: Long = 0,
    /** Order of the album overview. */
    val albumSort: AlbumSort = AlbumSort.UPDATED,

    // Playback
    val slideSeconds: Int = 15,
    val shuffle: ShuffleMode = ShuffleMode.RANDOM,
    val sortOrder: SortOrder = SortOrder.DATE_ASC,
    val preferNewHalfLifeDays: Int = 90,
    val preferNewStrength: Int = 4,
    val avoidRepeats: Int = 20,

    // Display
    val transition: Transition = Transition.FADE,
    val transitionMillis: Int = 1000,
    val scaleMode: ScaleMode = ScaleMode.SMART,
    val maxCropPercent: Int = 15,
    val cropFocus: CropFocus = CropFocus.CENTER,
    val blurBackground: Boolean = true,
    val backgroundColor: Int = 0xFF000000.toInt(),
    val orientation: OrientationLock = OrientationLock.AUTO,

    // Videos
    val includeVideos: Boolean = true,
    val videoPlayToEnd: Boolean = true,
    val videoMuted: Boolean = true,

    // A paused slideshow carries on after this long without input, 0 = stays paused
    val resumePauseSeconds: Int = 0,

    // Overlays
    val showClock: Boolean = false,
    val showDate: Boolean = true,
    val clockPosition: OverlayPosition = OverlayPosition.BOTTOM_RIGHT,
    val clockSize: OverlaySize = OverlaySize.MEDIUM,
    val infoMode: InfoMode = InfoMode.OFF,
    val infoPosition: OverlayPosition = OverlayPosition.BOTTOM_LEFT,
    val infoSize: OverlaySize = OverlaySize.MEDIUM,

    // Night schedule (minutes after midnight)
    val nightEnabled: Boolean = false,
    val nightStartMinutes: Int = 22 * 60,
    val nightEndMinutes: Int = 7 * 60,
    val nightMode: NightMode = NightMode.BLACK,

    // Sleep timer: minutes without a touch or key press, 0 = never
    val timerMinutes: Int = 0,
    val timerAction: TimerAction = TimerAction.BLACK,

    // Startup
    val startOnBoot: Boolean = false,
    /** Pins Better Frame to the screen (Android's screen pinning). */
    val kiosk: Boolean = false,

    // Back from the menu to what was playing after this long without input, 0 = never
    val autoReturnSeconds: Int = 0,

    // PIN or password: a salted hash, and what it protects
    val lockHash: String = "",
    val lockNumeric: Boolean = true,
    val lockOverview: Boolean = false,
    val lockSettings: Boolean = false,
    val lockApps: Boolean = false,

    // Floating Back/Home button over other apps, and where it rests (0 = top, 1 = bottom)
    val navButton: Boolean = false,
    val navButtonRight: Boolean = true,
    val navButtonY: Float = 0.5f,

    // Storage and sync
    val wifiOnly: Boolean = false,
    val maxStorageMb: Int = 0,

    // Updates
    val updateMode: UpdateMode = UpdateMode.NOTIFY,

    // Appearance of the menus (the slideshow is not themed)
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val accent: AccentColor = AccentColor.WALLPAPER,
)

/** Create once per process (the app holds the only instance): DataStore allows one instance per file. */
class SettingsRepository(context: Context) {
    private val key = stringPreferencesKey("settings")
    private val dataStore = PreferenceDataStoreFactory.create(produceFile = { context.preferencesDataStoreFile("settings") })

    val settings: Flow<AppSettings> = dataStore.data
        .map { prefs -> prefs[key]?.let(::decode) ?: AppSettings() }
        .distinctUntilChanged()

    suspend fun current(): AppSettings = settings.first()

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        dataStore.edit { prefs ->
            val old = prefs[key]?.let(::decode) ?: AppSettings()
            prefs[key] = json.encodeToString(AppSettings.serializer(), transform(old))
        }
    }

    private fun decode(text: String): AppSettings =
        runCatching { json.decodeFromString(AppSettings.serializer(), text) }.getOrDefault(AppSettings())

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }
    }
}
