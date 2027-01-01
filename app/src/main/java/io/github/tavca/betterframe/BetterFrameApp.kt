package io.github.tavca.betterframe

import android.app.Activity
import android.app.Application
import android.os.Bundle
import io.github.tavca.betterframe.boot.StartGuard
import io.github.tavca.betterframe.data.AlbumEntity
import io.github.tavca.betterframe.data.AlbumType
import io.github.tavca.betterframe.data.AppDatabase
import io.github.tavca.betterframe.data.SettingsRepository
import io.github.tavca.betterframe.sync.SyncEngine
import io.github.tavca.betterframe.settings.MenuActivity
import io.github.tavca.betterframe.slideshow.SlideshowActivity
import io.github.tavca.betterframe.sync.SyncScheduler
import io.github.tavca.betterframe.update.UpdateInstaller
import io.github.tavca.betterframe.update.UpdateScheduler
import io.github.tavca.betterframe.update.Updater
import io.github.tavca.betterframe.util.Http
import io.github.tavca.betterframe.web.WebsiteActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Holds the app-wide singletons. Kept deliberately small: no DI framework, fast startup. */
class BetterFrameApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db by lazy { AppDatabase.create(this) }
    val settings by lazy { SettingsRepository(this) }
    val http by lazy { Http.createClient(this) }
    /** The safety exit for starts that happen by themselves. */
    val startGuard by lazy { StartGuard(this) }
    /** Wrong PIN entries, and until when the next try has to wait (elapsedRealtime). */
    var lockFailures = 0
    var lockBlockedUntil = 0L
    val sync by lazy { SyncEngine(this, db, settings, http) }
    val updater: Updater by lazy {
        Updater(this, http, appScope, installer = { file, interactive, version ->
            // Reopen what was on screen once the new version is in place.
            updater.setRelaunch(relaunchTarget())
            UpdateInstaller.install(this, file, interactive, version)
        })
    }

    /** The activity on screen, if any (for the update flow). */
    @Volatile
    private var resumed: Activity? = null
        set(value) {
            field = value
            _foreground.value = value != null
        }

    private val _foreground = MutableStateFlow(false)

    /** Whether one of the app's own screens is showing. */
    val foreground: StateFlow<Boolean> = _foreground

    fun isInForeground() = resumed != null

    val resumedActivity: Activity? get() = resumed

    /** "slideshow" (also for a website) or "menu" for the activity on screen, else null. */
    fun relaunchTarget(): String? = when (resumed) {
        // A website reopens through the slideshow screen, which hands over to it.
        is SlideshowActivity, is WebsiteActivity -> "slideshow"
        is MenuActivity -> "menu"
        else -> null
    }

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) { resumed = activity }
            override fun onActivityPaused(activity: Activity) { if (resumed === activity) resumed = null }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        appScope.launch { runCatching { rescheduleAll() } }
    }

    /** Makes sure every album has its periodic sync, and the update check its schedule, with the current settings. */
    suspend fun rescheduleAll() {
        val prefs = settings.current()
        db.albums().all().forEach { SyncScheduler.schedule(this, it, prefs) }
        UpdateScheduler.schedule(this, prefs)
    }

    /** Starts a sync now: for a meta album, of all its members. */
    suspend fun syncNow(album: AlbumEntity) {
        val prefs = settings.current()
        val targets = if (album.type == AlbumType.META) {
            db.albums().members(album.id).mapNotNull { db.albums().get(it.albumId) }
        } else listOf(album)
        targets.forEach { SyncScheduler.syncNow(this, it, prefs) }
    }
}
