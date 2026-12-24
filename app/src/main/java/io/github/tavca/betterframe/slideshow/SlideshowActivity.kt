package io.github.tavca.betterframe.slideshow

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.annotation.OptIn
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import io.github.tavca.betterframe.BetterFrameApp
import io.github.tavca.betterframe.R
import io.github.tavca.betterframe.data.AlbumEntity
import io.github.tavca.betterframe.data.AlbumType
import io.github.tavca.betterframe.data.AppSettings
import io.github.tavca.betterframe.data.InfoMode
import io.github.tavca.betterframe.data.NightMode
import io.github.tavca.betterframe.data.OrientationLock
import io.github.tavca.betterframe.data.OverlayPosition
import io.github.tavca.betterframe.data.PlayRow
import io.github.tavca.betterframe.data.SyncState
import io.github.tavca.betterframe.data.Transition
import io.github.tavca.betterframe.settings.MenuActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Calendar
import java.util.Date
import kotlin.math.abs
import kotlin.random.Random

/**
 * The full-screen slideshow. Built from plain Views (no Compose) to keep it light on weak
 * picture-frame hardware: two image layers that cross over, and a video view created on demand.
 */
class SlideshowActivity : ComponentActivity() {
    private val app get() = application as BetterFrameApp

    private lateinit var root: FrameLayout
    private lateinit var layers: Array<SlideLayer>
    private var front = 0
    private lateinit var videoFrame: FrameLayout
    private var playerView: PlayerView? = null
    private var player: ExoPlayer? = null
    private lateinit var clockBox: LinearLayout
    private lateinit var clockTime: TextView
    private lateinit var clockDate: TextView
    private lateinit var info: TextView
    private lateinit var badge: TextView
    private lateinit var controls: LinearLayout
    private lateinit var playPause: ImageButton
    private lateinit var prevButton: ImageButton
    private lateinit var nextButton: ImageButton
    private lateinit var divider: View
    private lateinit var unpinButton: Button
    private lateinit var pinChip: TextView
    private lateinit var emptyBox: LinearLayout
    private lateinit var emptyTitle: TextView
    private lateinit var emptyBody: TextView
    private lateinit var emptyButton: Button
    private var leaving = false
    private var wasPinned = false
    /** A photo chosen in the album view to start from, and until when that choice is fresh. */
    private var pendingStart = 0L
    private var pendingStartUntil = 0L
    private lateinit var nightCover: View

    private lateinit var loader: BitmapLoader
    private var weakDevice = false
    private val shuffler = Shuffler()
    private var rows: Map<Long, PlayRow> = emptyMap()
    private var album: AlbumEntity? = null
    private var settings = AppSettings()
    private var settingsLoaded = false

    private var showing: PlayRow? = null
    private var paused = false
    private var advanceJob: Job? = null
    private var loadJob: Job? = null
    private var infoJob: Job? = null
    private var controlsJob: Job? = null
    private val shownBuffer = ArrayList<Long>()
    private var lastFlush = System.currentTimeMillis()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        weakDevice = am.isLowRamDevice || am.memoryClass <= 96
        loader = BitmapLoader(lowRam = am.isLowRamDevice)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT < 27) {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        buildViews()
        setContentView(root)
        hideSystemBars()
        takeStartRequest(intent)
        registerReceiver(screenOnReceiver, IntentFilter(Intent.ACTION_SCREEN_ON)) // only the system can send it

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { observe() }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { tickEveryMinute() }
        }
    }

    // ---------------------------------------------------------------- data

    @kotlin.OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun observe() {
        val db = app.db
        val albumFlow = app.settings.settings.map { it.currentAlbumId }
            .flatMapLatest { id -> if (id == 0L) flowOf(null) else db.albums().observe(id) }
        val rowsFlow = albumFlow
            .map { it?.id to it?.type }
            .flatMapLatest { (id, type) ->
                when {
                    id == null -> flowOf(emptyList())
                    type == AlbumType.META -> db.media().observePlayableMeta(id)
                    else -> db.media().observePlayable(id)
                }
            }
        combine(app.settings.settings, albumFlow, rowsFlow) { s, a, r -> Triple(s, a, r) }
            .collect { (s, a, r) -> onData(s, a, r) }
    }

    private fun onData(s: AppSettings, a: AlbumEntity?, all: List<PlayRow>) {
        if (a == null) {
            // Nothing chosen yet (or the album was deleted): the album overview is the place to pick one.
            openOverview(replace = true)
            return
        }
        val old = settings
        settings = s
        album = a
        if (!settingsLoaded || old != s) applySettings(old, first = !settingsLoaded)
        settingsLoaded = true

        val playable = Playable.filter(all, s.includeVideos) { File(it).exists() }
        rows = playable.associateBy { it.media.id }
        shuffler.config = ShuffleConfig(s.shuffle, s.sortOrder, s.preferNewHalfLifeDays, s.preferNewStrength, s.avoidRepeats)
        shuffler.setItems(playable.map {
            PlayItem(it.media.id, it.media.title ?: it.media.remoteId, it.media.dateTaken ?: it.media.dateAdded,
                it.media.showCount, it.weight)
        })

        val pin = pinnedId()
        pinChip.visibility = if (pin != null) View.VISIBLE else View.GONE
        updateControls()
        if (rows.isEmpty()) {
            stopPlayback()
            showEmpty(a)
        } else {
            emptyBox.visibility = View.GONE
            val start = pendingStart.takeIf { it != 0L && System.currentTimeMillis() < pendingStartUntil && it in rows }
            when {
                pin != null -> if (showing?.media?.id != pin) {
                    shuffler.jumpTo(pin) // when unpinned, the slideshow carries on from here
                    show(rows.getValue(pin), forward = true)
                } else advanceJob?.cancel()
                start != null -> {
                    pendingStart = 0
                    shuffler.jumpTo(start)
                    show(rows.getValue(start), forward = true)
                }
                showing == null || showing!!.media.id !in rows -> advance(forward = true, user = false)
                wasPinned -> scheduleAdvance() // back from a single photo: carry on
            }
        }
        wasPinned = pin != null
    }

    /** The photo kept on screen instead of the slideshow, if one is chosen and still there. */
    private fun pinnedId(): Long? = settings.pinnedMediaId.takeIf { it != 0L && it in rows }

    private fun takeStartRequest(intent: Intent?) {
        val id = intent?.getLongExtra(EXTRA_START_MEDIA, 0L) ?: 0L
        if (id != 0L) {
            pendingStart = id
            pendingStartUntil = System.currentTimeMillis() + 10_000
            intent?.removeExtra(EXTRA_START_MEDIA)
            // Already showing this album: jump right away.
            rows[id]?.let { row ->
                if (pinnedId() == null) {
                    pendingStart = 0
                    shuffler.jumpTo(id)
                    show(row, forward = true)
                }
            }
        }
    }

    private fun unpin() {
        hideControls()
        lifecycleScope.launch { app.settings.update { it.copy(pinnedMediaId = 0) } }
    }

    private fun applySettings(old: AppSettings, first: Boolean) {
        val s = settings
        requestedOrientation = when (s.orientation) {
            OrientationLock.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            OrientationLock.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            OrientationLock.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
        root.setBackgroundColor(s.backgroundColor)
        // Clock
        clockBox.visibility = if (s.showClock) View.VISIBLE else View.GONE
        clockDate.visibility = if (s.showDate) View.VISIBLE else View.GONE
        clockTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, s.clockSize.clockSp)
        clockDate.setTextSize(TypedValue.COMPLEX_UNIT_SP, s.clockSize.clockSp * 0.36f)
        position(clockBox, s.clockPosition)
        clockBox.gravity = if (s.clockPosition.isLeft()) Gravity.START else Gravity.END
        updateClock()
        // Info
        info.setTextSize(TypedValue.COMPLEX_UNIT_SP, s.infoSize.infoSp)
        position(info, s.infoPosition)
        info.gravity = if (s.infoPosition.isLeft()) Gravity.START else Gravity.END
        if (s.infoMode == InfoMode.OFF) info.visibility = View.GONE else showing?.let(::showInfo)
        // Display changes that affect the current slide
        if (!first && showing != null && (old.scaleMode != s.scaleMode || old.maxCropPercent != s.maxCropPercent ||
                old.cropFocus != s.cropFocus || old.blurBackground != s.blurBackground || old.backgroundColor != s.backgroundColor)
        ) {
            redrawCurrent()
        }
        if (!first && (old.videoMuted != s.videoMuted)) player?.volume = if (s.videoMuted) 0f else 1f
        if (!first && old.slideSeconds != s.slideSeconds && !paused) scheduleAdvance()
        evaluateDark()
    }

    // ---------------------------------------------------------------- playback

    private fun advance(forward: Boolean, user: Boolean) {
        if (slideshowStopped && !user) return
        if (pinnedId() != null) {
            if (user) showBadge(getString(R.string.pinned), sticky = false)
            return
        }
        val next = (if (forward) shuffler.next() else shuffler.previous()) ?: return
        val row = rows[next.id] ?: return
        if (user) flashControlsTimer()
        show(row, forward)
    }

    private fun show(row: PlayRow, forward: Boolean) {
        advanceJob?.cancel()
        loadJob?.cancel()
        val s = settings
        val incoming = layers[1 - front]
        val outgoing = layers[front]
        val vw = root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val vh = root.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val m = row.media
        val crop = m.width > 0 && ScaleDecider.shouldCrop(s.scaleMode, s.maxCropPercent, m.width, m.height, vw, vh)

        loadJob = lifecycleScope.launch {
            val (bmp, blur) = withContext(Dispatchers.IO) {
                val b = if (m.isVideo) null else loader.decode(m.localPath!!, vw, vh)
                val bl = if (s.blurBackground && (!crop || m.isVideo)) loader.decodeSmall(m.blurPath) else null
                b to bl
            }
            // The screen may have turned while the photo was loading: place it for the size it has now.
            val nw = root.width.takeIf { it > 0 } ?: vw
            val nh = root.height.takeIf { it > 0 } ?: vh
            val nowCrop = if (nw == vw && nh == vh) crop
            else m.width > 0 && ScaleDecider.shouldCrop(s.scaleMode, s.maxCropPercent, m.width, m.height, nw, nh)
            if (!m.isVideo && bmp == null) {
                // Broken file: skip it.
                blur?.recycle()
                showing = row
                scheduleAdvance(1000)
                return@launch
            }
            incoming.resetTransforms()
            val previous = incoming.bind(bmp, blur.takeIf { !nowCrop || m.isVideo }, nw, nh, nowCrop && !m.isVideo, s.cropFocus, s.backgroundColor)
            if (blur != null && (nowCrop && !m.isVideo)) blur.recycle()
            recycle(previous)
            showing = row
            recordShown(row.media.id)
            if (m.isVideo) startVideo(row, nowCrop) else stopVideo()
            transition(incoming, outgoing, forward)
            front = 1 - front
            showInfo(row)
            if (!m.isVideo || !s.videoPlayToEnd) scheduleAdvance()
        }
    }

    /** Redraws the current photo after a display setting changed, without a transition. */
    private fun redrawCurrent() {
        val row = showing ?: return
        if (row.media.isVideo) return
        val layer = layers[front]
        val vw = root.width
        val vh = root.height
        if (vw == 0) return
        val s = settings
        val m = row.media
        val crop = ScaleDecider.shouldCrop(s.scaleMode, s.maxCropPercent, m.width, m.height, vw, vh)
        lifecycleScope.launch {
            val blur = if (s.blurBackground && !crop) withContext(Dispatchers.IO) { loader.decodeSmall(m.blurPath) } else null
            val bmp = layer.bitmap ?: return@launch
            val old = layer.bind(bmp, blur, vw, vh, crop, s.cropFocus, s.backgroundColor)
            old.second?.takeIf { it !== blur }?.recycle()
        }
    }

    @OptIn(UnstableApi::class)
    private fun onScreenResized() {
        val row = showing ?: return
        // Ken Burns pans relative to the old width: restart it for the new one.
        val layer = layers[front]
        if (!row.media.isVideo && layer.image.scaleX != 1f) {
            layer.image.animate().cancel()
            layer.image.scaleX = 1f; layer.image.scaleY = 1f; layer.image.translationX = 0f
        }
        if (row.media.isVideo) {
            val s = settings
            val crop = row.media.width > 0 &&
                ScaleDecider.shouldCrop(s.scaleMode, s.maxCropPercent, row.media.width, row.media.height, root.width, root.height)
            playerView?.resizeMode = if (crop) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        redrawCurrent()
    }

    private fun recycle(pair: Pair<Bitmap?, Bitmap?>) {
        loader.release(pair.first)
        pair.second?.recycle()
    }

    private fun scheduleAdvance(millis: Long = settings.slideSeconds * 1000L) {
        advanceJob?.cancel()
        if (paused || pinnedId() != null) return
        advanceJob = lifecycleScope.launch {
            delay(millis)
            advance(forward = true, user = false)
        }
    }

    private fun transition(incoming: SlideLayer, outgoing: SlideLayer, forward: Boolean) {
        val s = settings
        var t = s.transition
        if (t == Transition.RANDOM) t = listOf(Transition.FADE, Transition.SLIDE, Transition.ZOOM).random()
        if (t == Transition.KEN_BURNS && weakDevice) t = Transition.FADE
        val duration = s.transitionMillis.toLong()
        val w = root.width.toFloat()

        incoming.translationZ = 1f
        outgoing.translationZ = 0f
        incoming.visibility = View.VISIBLE
        outgoing.animate().cancel()

        val finish = Runnable {
            outgoing.visibility = View.INVISIBLE
            outgoing.resetTransforms()
            recycle(outgoing.clear())
        }
        if (t == Transition.NONE || duration == 0L || outgoing.visibility != View.VISIBLE) {
            incoming.alpha = 1f
            finish.run()
        } else when (t) {
            Transition.SLIDE -> {
                val dir = if (forward) 1 else -1
                incoming.translationX = w * dir
                incoming.animate().translationX(0f).setDuration(duration).setInterpolator(DecelerateInterpolator()).withLayer().start()
                outgoing.animate().translationX(-w * dir).setDuration(duration).setInterpolator(DecelerateInterpolator())
                    .withLayer().withEndAction(finish).start()
            }
            Transition.ZOOM -> {
                incoming.alpha = 0f
                incoming.scaleX = 1.15f; incoming.scaleY = 1.15f
                incoming.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(duration)
                    .setInterpolator(DecelerateInterpolator()).withLayer().withEndAction(finish).start()
            }
            else -> {
                incoming.alpha = 0f
                incoming.animate().alpha(1f).setDuration(duration).withLayer().withEndAction(finish).start()
            }
        }
        if (t == Transition.KEN_BURNS && incoming.bitmap != null) kenBurns(incoming, duration)
    }

    /** Slow zoom and pan over the whole time the photo is shown; animates only view properties. */
    private fun kenBurns(layer: SlideLayer, transitionMs: Long) {
        val img = layer.image
        val total = settings.slideSeconds * 1000L + transitionMs
        val zoomIn = Random.nextBoolean()
        val from = if (zoomIn) 1.0f else 1.15f
        val to = if (zoomIn) 1.15f else 1.0f
        val pan = root.width * 0.04f
        img.scaleX = from; img.scaleY = from
        img.translationX = if (zoomIn) 0f else Random.nextFloat() * pan * 2 - pan
        img.animate().scaleX(to).scaleY(to)
            .translationX(if (zoomIn) Random.nextFloat() * pan * 2 - pan else 0f)
            .setDuration(total).setInterpolator(LinearInterpolator()).start()
    }

    private fun stopPlayback() {
        advanceJob?.cancel()
        loadJob?.cancel()
        stopVideo()
        layers.forEach {
            it.resetTransforms()
            it.visibility = View.INVISIBLE
            recycle(it.clear())
        }
        showing = null
        info.visibility = View.GONE
    }

    private fun togglePause() {
        paused = !paused
        if (paused) {
            advanceJob?.cancel()
            player?.pause()
            layers[front].image.animate().cancel()
        } else {
            player?.play()
            if (showing?.media?.isVideo != true || !settings.videoPlayToEnd) scheduleAdvance()
        }
        playPause.setImageResource(if (paused) R.drawable.ic_play_arrow else R.drawable.ic_pause)
        playPause.contentDescription = getString(if (paused) R.string.ctrl_play else R.string.ctrl_pause)
        showBadge(getString(if (paused) R.string.paused else R.string.ctrl_play), sticky = paused)
        showing?.let { showInfo(it, force = true) }
    }

    // ---------------------------------------------------------------- video

    @OptIn(UnstableApi::class)
    private fun startVideo(row: PlayRow, crop: Boolean) {
        val pv = playerView ?: PlayerView(this).also {
            it.useController = false
            it.setShutterBackgroundColor(Color.TRANSPARENT)
            it.setKeepContentOnPlayerReset(false)
            videoFrame.addView(it, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            playerView = it
        }
        pv.resizeMode = if (crop) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
        videoFrame.visibility = View.INVISIBLE
        val p = player ?: ExoPlayer.Builder(this).build().also { exo ->
            exo.addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    videoFrame.visibility = View.VISIBLE
                }

                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED && settings.videoPlayToEnd) advance(forward = true, user = false)
                }

                override fun onPlayerError(error: PlaybackException) {
                    scheduleAdvance(1000)
                }
            })
            player = exo
        }
        pv.player = p
        p.volume = if (settings.videoMuted) 0f else 1f
        p.repeatMode = if (settings.videoPlayToEnd && pinnedId() == null) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
        p.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(File(row.media.localPath!!))))
        p.prepare()
        p.playWhenReady = !paused
    }

    /** Releases the player when photos are shown, so it costs nothing between videos. */
    private fun stopVideo() {
        videoFrame.visibility = View.INVISIBLE
        playerView?.player = null
        player?.release()
        player = null
    }

    // ---------------------------------------------------------------- overlays

    private fun showInfo(row: PlayRow, force: Boolean = false) {
        infoJob?.cancel()
        val mode = settings.infoMode
        if (mode == InfoMode.OFF && !force) { info.visibility = View.GONE; return }
        val m = row.media
        val lines = buildList {
            m.dateTaken?.let { add(DateFormat.getLongDateFormat(this@SlideshowActivity).format(Date(it))) }
            m.title?.takeIf { it.isNotBlank() && !it.startsWith("http") }?.let(::add)
            add(row.albumName)
        }
        info.text = lines.joinToString("\n")
        info.animate().cancel()
        info.alpha = 1f
        info.visibility = View.VISIBLE
        if (mode != InfoMode.ALWAYS) {
            infoJob = lifecycleScope.launch {
                delay(5000)
                info.animate().alpha(0f).setDuration(600).withEndAction { info.visibility = View.GONE }.start()
            }
        }
    }

    private fun updateClock() {
        val now = Date()
        clockTime.text = DateFormat.getTimeFormat(this).format(now)
        clockDate.text = DateFormat.format(DateFormat.getBestDateTimePattern(resources.configuration.locale(), "EEEEdMMMM"), now)
    }

    private suspend fun tickEveryMinute() {
        while (true) {
            updateClock()
            evaluateDark()
            flushShown(force = false)
            val cal = Calendar.getInstance()
            delay(60_000L - (cal.get(Calendar.SECOND) * 1000L + cal.get(Calendar.MILLISECOND)) + 50)
        }
    }

    private fun showBadge(text: String, sticky: Boolean) {
        badge.text = text
        badge.animate().cancel()
        badge.alpha = 1f
        badge.visibility = View.VISIBLE
        if (!sticky) badge.animate().alpha(0f).setStartDelay(1200).setDuration(400).withEndAction { badge.visibility = View.GONE }.start()
    }

    private fun showEmpty(a: AlbumEntity?) {
        emptyBox.visibility = View.VISIBLE
        emptyTitle.setText(R.string.album_empty_title)
        emptyBody.text = when {
            a == null -> ""
            a.syncState == SyncState.RUNNING -> getString(R.string.album_syncing, a.name) +
                (a.syncMessage?.let { "\n$it" } ?: "")
            a.syncState == SyncState.ERROR && a.syncMessage != null -> getString(R.string.album_error, a.name, a.syncMessage)
            else -> getString(R.string.album_no_items, a.name)
        }
        if (!controls.hasFocus()) emptyButton.requestFocus()
    }

    // ---------------------------------------------------------------- night schedule and sleep timer

    /** How dark the frame is now, or null while the slideshow runs normally. */
    private var dark: NightMode? = null
    private var inNight = false

    /** When someone last touched the frame, pressed a key or woke it (elapsedRealtime). */
    private var lastInput = SystemClock.elapsedRealtime()

    private val slideshowStopped get() = dark != null && dark != NightMode.DIM

    /** Runs every minute, and after anything that may change the answer. */
    private fun evaluateDark() {
        val s = settings
        val cal = Calendar.getInstance()
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val nowInNight = s.nightEnabled && NightSchedule.isNight(nowMin, s.nightStartMinutes, s.nightEndMinutes)
        if (inNight && !nowInNight) lastInput = SystemClock.elapsedRealtime() // the morning also ends the timer's sleep
        inNight = nowInNight
        val night = s.nightMode.takeIf { inNight && System.currentTimeMillis() >= nightSnoozeUntil }
        val timer = s.timerAction.look.takeIf {
            s.timerMinutes > 0 && SystemClock.elapsedRealtime() - lastInput >= s.timerMinutes * 60_000L
        }
        val wanted = listOfNotNull(night, timer).maxOrNull()

        if (wanted == NightMode.SLEEP && s.nightEnabled) {
            val wakeAt = System.currentTimeMillis() + NightSchedule.minutesUntil(nowMin, s.nightEndMinutes) * 60_000L -
                cal.get(Calendar.SECOND) * 1000L
            WakeReceiver.schedule(this, wakeAt)
        } else if (dark == NightMode.SLEEP) {
            WakeReceiver.cancel(this)
        }
        if (wanted == dark) return

        val wasStopped = slideshowStopped
        dark = wanted
        applyDarkLook()
        if (slideshowStopped && !wasStopped) {
            hideControls()
            advanceJob?.cancel()
            player?.pause()
        } else if (!slideshowStopped && wasStopped && !paused) {
            player?.play()
            if (rows.isNotEmpty()) advance(forward = true, user = false)
        }
    }

    private fun applyDarkLook() {
        val look = dark
        nightCover.visibility = if (look == null) View.GONE else View.VISIBLE
        nightCover.alpha = if (look == NightMode.DIM) 0.8f else 1f
        setBrightness(
            when (look) {
                null -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                NightMode.DIM -> 0.01f
                NightMode.BLACK, NightMode.SLEEP -> 0f
            },
        )
        if (look == NightMode.SLEEP) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /** Someone turned the screen on: the sleep timer starts again. */
    private val screenOnReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            lastInput = SystemClock.elapsedRealtime()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) evaluateDark()
        }
    }

    private fun setBrightness(value: Float) {
        window.attributes = window.attributes.apply { screenBrightness = value }
    }

    // ---------------------------------------------------------------- shown counts

    private fun recordShown(id: Long) {
        shownBuffer += id
        flushShown(force = false)
    }

    /** Writes show counts in batches: every write would make Room re-query the whole album. */
    private fun flushShown(force: Boolean) {
        val now = System.currentTimeMillis()
        if (shownBuffer.isEmpty() || (!force && now - lastFlush < 10 * 60_000L)) return
        val ids = shownBuffer.toList()
        shownBuffer.clear()
        lastFlush = now
        val dao = app.db.media()
        app.appScope.launch { ids.forEach { dao.markShown(it, now) } }
    }

    // ---------------------------------------------------------------- input

    /** Opens the album overview. With [replace], the slideshow closes (there is nothing to show). */
    private fun openOverview(replace: Boolean = false) {
        if (leaving) return
        startActivity(Intent(this, MenuActivity::class.java))
        if (replace) {
            leaving = true
            finish()
        }
    }

    /** During the night, any key or touch brings the slideshow back for half an hour. */
    private var nightSnoozeUntil = 0L

    private fun wake() {
        lastInput = SystemClock.elapsedRealtime()
        // Not when only the sleep timer was up: a night starting soon should still begin on time.
        if (inNight) nightSnoozeUntil = System.currentTimeMillis() + 30 * 60_000L
        evaluateDark()
    }

    /** Called by Android for every key press and touch. */
    override fun onUserInteraction() {
        super.onUserInteraction()
        lastInput = SystemClock.elapsedRealtime()
    }

    @SuppressLint("RestrictedApi") // Lint false positive for ComponentActivity.dispatchKeyEvent.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (dark != null && event.keyCode != KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) wake()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (controls.visibility == View.VISIBLE && isNavigationKey(keyCode)) {
            flashControlsTimer()
            return super.onKeyDown(keyCode, event)
        }
        if (emptyBox.visibility == View.VISIBLE) {
            return when (keyCode) {
                KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS -> { openOverview(); true }
                else -> super.onKeyDown(keyCode, event)
            }
        }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND,
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_CHANNEL_DOWN -> { advance(forward = false, user = true); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_CHANNEL_UP -> { advance(forward = true, user = true); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                event.startTracking()
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { togglePause(); return true }
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS, KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN -> { openOverview(); return true }
            KeyEvent.KEYCODE_INFO -> { showing?.let { showInfo(it, force = true) }; return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyLongPress(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            openOverview()
            return true
        }
        return super.onKeyLongPress(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (emptyBox.visibility != View.VISIBLE && controls.visibility != View.VISIBLE &&
            (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
        ) {
            if (event.isTracking && !event.isCanceled) togglePause()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun isNavigationKey(keyCode: Int) = keyCode in setOf(
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_TAB,
    )

    private val gestures by lazy {
        GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (emptyBox.visibility == View.VISIBLE) openOverview() else toggleControls()
                return true
            }

            override fun onLongPress(e: MotionEvent) = openOverview()

            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (abs(vx) > abs(vy) && abs(vx) > 600 && rows.isNotEmpty()) {
                    advance(forward = vx < 0, user = true)
                    return true
                }
                return false
            }
        })
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun installTouch() {
        root.setOnTouchListener { _, ev ->
            if (dark != null) {
                if (ev.action == MotionEvent.ACTION_UP) wake()
                true
            } else gestures.onTouchEvent(ev)
        }
    }

    private fun toggleControls() {
        if (controls.visibility == View.VISIBLE) {
            hideControls()
        } else {
            controls.visibility = View.VISIBLE
            liftOverlays(true)
            (if (pinnedId() != null) unpinButton else playPause).requestFocus()
            flashControlsTimer()
        }
    }

    private fun flashControlsTimer() {
        controlsJob?.cancel()
        if (controls.visibility != View.VISIBLE) return
        controlsJob = lifecycleScope.launch {
            delay(5000)
            hideControls()
        }
    }

    private fun hideControls() {
        controls.visibility = View.GONE
        liftOverlays(false)
        hideSystemBars()
    }

    /** Moves the clock and photo info up while the control bar is shown, so it does not cover them. */
    private fun liftOverlays(up: Boolean) {
        val lift = -(controls.height.takeIf { it > 0 } ?: dp(72)) - dp(16)
        for (v in listOf(clockBox, info)) {
            val bottom = ((v.layoutParams as? FrameLayout.LayoutParams)?.gravity ?: 0) and Gravity.VERTICAL_GRAVITY_MASK == Gravity.BOTTOM
            v.animate().translationY(if (up && bottom) lift.toFloat() else 0f).setDuration(200).start()
        }
    }

    // ---------------------------------------------------------------- lifecycle

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_WAKE, false)) {
            lastInput = SystemClock.elapsedRealtime()
            evaluateDark()
        }
        takeStartRequest(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onStart() {
        super.onStart()
        // Opened, or back from the menu. Some devices also restart the activity while the screen goes off.
        val power = getSystemService(POWER_SERVICE) as PowerManager
        if (power.isInteractive) lastInput = SystemClock.elapsedRealtime()
        evaluateDark()
        if (showing != null && !paused && !slideshowStopped) {
            player?.play()
            if (showing?.media?.isVideo != true || !settings.videoPlayToEnd) scheduleAdvance()
        }
    }

    override fun onStop() {
        super.onStop()
        advanceJob?.cancel()
        player?.pause()
        flushShown(force = true)
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterReceiver(screenOnReceiver)
        player?.release()
        player = null
        loader.clear()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        loader.clear()
    }

    private fun hideSystemBars() {
        val c = WindowCompat.getInsetsController(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
    }

    // ---------------------------------------------------------------- view construction

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private val isTv by lazy {
        (resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION
    }

    private fun position(view: View, pos: OverlayPosition) {
        val margin = dp(if (isTv) 48 else 24)
        view.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = when (pos) {
                OverlayPosition.BOTTOM_RIGHT -> Gravity.BOTTOM or Gravity.END
                OverlayPosition.BOTTOM_LEFT -> Gravity.BOTTOM or Gravity.START
                OverlayPosition.TOP_RIGHT -> Gravity.TOP or Gravity.END
                OverlayPosition.TOP_LEFT -> Gravity.TOP or Gravity.START
            }
            setMargins(margin, margin, margin, margin)
        }
    }

    private fun OverlayPosition.isLeft() = this == OverlayPosition.BOTTOM_LEFT || this == OverlayPosition.TOP_LEFT

    private fun overlayText(sizeSp: Float, bold: Boolean = false) = TextView(this).apply {
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setShadowLayer(dp(4).toFloat(), 0f, dp(1).toFloat(), Color.argb(200, 0, 0, 0))
        if (bold) typeface = android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL)
        includeFontPadding = false
    }

    private fun buildViews() {
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            isFocusable = true
            isFocusableInTouchMode = false
            keepScreenOn = true
            // The activity handles rotation itself (configChanges), so nothing is rebuilt: re-place
            // the photo whenever the screen size changes. Waiting for the layout matters, because
            // onConfigurationChanged runs before the new size is known.
            addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
                if (r - l != or - ol || b - t != ob - ot) post { onScreenResized() }
            }
        }
        layers = Array(2) { SlideLayer(this).also { root.addView(it, FrameLayout.LayoutParams(match, match)) } }
        videoFrame = FrameLayout(this).apply { translationZ = 2f; visibility = View.INVISIBLE }
        root.addView(videoFrame, FrameLayout.LayoutParams(match, match))

        clockTime = overlayText(44f, bold = true)
        clockDate = overlayText(16f)
        clockBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            translationZ = 5f
            addView(clockTime)
            addView(clockDate)
            visibility = View.GONE
        }
        root.addView(clockBox)
        position(clockBox, OverlayPosition.BOTTOM_RIGHT)

        info = overlayText(16f).apply { translationZ = 5f; visibility = View.GONE; maxWidth = resources.displayMetrics.widthPixels / 2 }
        root.addView(info)
        position(info, OverlayPosition.BOTTOM_LEFT)

        badge = overlayText(20f).apply {
            translationZ = 6f
            visibility = View.GONE
            setPadding(dp(16), dp(8), dp(16), dp(8))
            background = GradientDrawable().apply { setColor(Color.argb(150, 0, 0, 0)); cornerRadius = dp(20).toFloat() }
        }
        root.addView(badge, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(32) })

        pinChip = overlayText(14f).apply {
            setText(R.string.pinned)
            translationZ = 6f
            visibility = View.GONE
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_push_pin, 0, 0, 0)
            compoundDrawablePadding = dp(6)
            gravity = Gravity.CENTER_VERTICAL
            setShadowLayer(0f, 0f, 0f, 0)
            setPadding(dp(8), dp(6), dp(14), dp(6))
            background = GradientDrawable().apply { setColor(Color.argb(150, 0, 0, 0)); cornerRadius = dp(18).toFloat() }
        }
        root.addView(pinChip, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.START).apply { setMargins(dp(16), dp(16), dp(16), dp(16)) })

        controls = buildControls()
        root.addView(controls, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(32) })

        emptyBox = buildEmpty()
        root.addView(emptyBox, FrameLayout.LayoutParams(match, match))

        nightCover = View(this).apply { setBackgroundColor(Color.BLACK); translationZ = 20f; visibility = View.GONE }
        root.addView(nightCover, FrameLayout.LayoutParams(match, match))
        installTouch()
    }

    /** A rounded background that shows a bright ring when a remote control focuses it. */
    private fun focusBackground(radiusDp: Int, normal: Int = Color.TRANSPARENT) = android.graphics.drawable.StateListDrawable().apply {
        fun shape(fill: Int, stroke: Int) = GradientDrawable().apply {
            setColor(fill); cornerRadius = dp(radiusDp).toFloat(); setStroke(dp(3), stroke)
        }
        addState(intArrayOf(android.R.attr.state_focused), shape(Color.argb(60, 255, 255, 255), Color.WHITE))
        addState(intArrayOf(android.R.attr.state_pressed), shape(Color.argb(80, 255, 255, 255), Color.TRANSPARENT))
        addState(intArrayOf(), shape(normal, Color.TRANSPARENT))
    }

    private fun buildControls(): LinearLayout {
        fun button(icon: Int, label: Int, action: () -> Unit) = ImageButton(this).apply {
            setImageResource(icon)
            contentDescription = getString(label)
            background = focusBackground(28)
            isFocusable = true
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            setPadding(dp(13), dp(13), dp(13), dp(13))
            setOnClickListener { action(); flashControlsTimer() }
        }
        fun textButton(icon: Int, label: Int, action: () -> Unit) = Button(this).apply {
            setText(label)
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            background = focusBackground(28)
            isFocusable = true
            minHeight = dp(56); minimumHeight = dp(56)
            minWidth = 0; minimumWidth = 0
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
            compoundDrawablePadding = dp(8)
            setPadding(dp(14), 0, dp(18), 0)
            stateListAnimator = null
            setOnClickListener { action() }
        }
        val size = dp(56)
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            translationZ = 8f
            visibility = View.GONE
            background = GradientDrawable().apply { setColor(Color.argb(190, 0, 0, 0)); cornerRadius = dp(40).toFloat() }
            setPadding(dp(8), dp(8), dp(8), dp(8))
            prevButton = button(R.drawable.ic_skip_previous, R.string.ctrl_previous) { advance(false, true) }
            addView(prevButton, LinearLayout.LayoutParams(size, size))
            playPause = button(R.drawable.ic_pause, R.string.ctrl_pause) { togglePause() }
            addView(playPause, LinearLayout.LayoutParams(size, size))
            nextButton = button(R.drawable.ic_skip_next, R.string.ctrl_next) { advance(true, true) }
            addView(nextButton, LinearLayout.LayoutParams(size, size))
            unpinButton = textButton(R.drawable.ic_play_arrow, R.string.unpin) { unpin() }
            addView(unpinButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, size))
            divider = View(this@SlideshowActivity).apply { setBackgroundColor(Color.argb(90, 255, 255, 255)) }
            addView(divider, LinearLayout.LayoutParams(dp(1), dp(28)).apply { setMargins(dp(6), 0, dp(6), 0) })
            addView(textButton(R.drawable.ic_grid_view, R.string.open_albums) { openOverview() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, size))
        }
    }

    /** Previous, pause and next for the slideshow; "back to slideshow" while one photo is pinned. */
    private fun updateControls() {
        val pinned = pinnedId() != null
        val slideshow = if (pinned) View.GONE else View.VISIBLE
        prevButton.visibility = slideshow
        playPause.visibility = slideshow
        nextButton.visibility = slideshow
        unpinButton.visibility = if (pinned) View.VISIBLE else View.GONE
    }

    private fun buildEmpty(): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            translationZ = 10f
            setBackgroundColor(Color.rgb(17, 19, 24))
            val pad = dp(if (isTv) 64 else 32)
            setPadding(pad, pad, pad, pad)
            visibility = View.GONE
        }
        val icon = android.widget.ImageView(this).apply { setImageResource(R.drawable.ic_photo_frame) }
        box.addView(icon, LinearLayout.LayoutParams(dp(72), dp(72)).apply { bottomMargin = dp(16) })
        emptyTitle = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            gravity = Gravity.CENTER
        }
        box.addView(emptyTitle)
        emptyBody = TextView(this).apply {
            setTextColor(Color.rgb(200, 205, 210))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            gravity = Gravity.CENTER
            maxWidth = dp(560)
            setPadding(0, dp(16), 0, dp(16))
        }
        box.addView(emptyBody, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val hint = TextView(this).apply {
            setText(R.string.empty_hint)
            setTextColor(Color.rgb(150, 190, 215))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(20))
        }
        box.addView(hint)
        emptyButton = Button(this).apply {
            setText(R.string.open_albums)
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_grid_view, 0, 0, 0)
            compoundDrawablePadding = dp(8)
            isAllCaps = false
            isFocusable = true
            setTextColor(Color.WHITE)
            setPadding(dp(28), dp(12), dp(28), dp(12))
            // A clear focus state for remote controls: bright border when focused.
            background = android.graphics.drawable.StateListDrawable().apply {
                fun shape(fill: Int, stroke: Int) = GradientDrawable().apply {
                    setColor(fill); cornerRadius = dp(28).toFloat(); setStroke(dp(3), stroke)
                }
                addState(intArrayOf(android.R.attr.state_focused), shape(Color.rgb(65, 95, 145), Color.WHITE))
                addState(intArrayOf(android.R.attr.state_pressed), shape(Color.rgb(85, 118, 170), Color.WHITE))
                addState(intArrayOf(), shape(Color.rgb(40, 71, 119), Color.rgb(40, 71, 119)))
            }
            setOnClickListener { openOverview() }
        }
        box.addView(emptyButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return box
    }

    companion object {
        const val EXTRA_WAKE = "wake"
        /** Media id of a photo to start the slideshow at. */
        const val EXTRA_START_MEDIA = "start_media"
    }
}

private fun Configuration.locale(): java.util.Locale =
    if (Build.VERSION.SDK_INT >= 24) locales[0] else @Suppress("DEPRECATION") locale
