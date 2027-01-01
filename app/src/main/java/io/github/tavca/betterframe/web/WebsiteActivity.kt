package io.github.tavca.betterframe.web

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Uri
import android.net.http.SslError
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.github.tavca.betterframe.BetterFrameApp
import io.github.tavca.betterframe.util.KioskActivity
import io.github.tavca.betterframe.R
import io.github.tavca.betterframe.boot.StartGuard
import io.github.tavca.betterframe.data.AppSettings
import io.github.tavca.betterframe.data.OrientationLock
import io.github.tavca.betterframe.data.OverlayPosition
import io.github.tavca.betterframe.data.SiteConfig
import io.github.tavca.betterframe.data.SiteEntity
import io.github.tavca.betterframe.data.SiteKind
import io.github.tavca.betterframe.data.settings
import io.github.tavca.betterframe.settings.MenuActivity
import io.github.tavca.betterframe.slideshow.Darkness
import io.github.tavca.betterframe.slideshow.SlideshowActivity
import io.github.tavca.betterframe.slideshow.WakeReceiver
import io.github.tavca.betterframe.ui.CountdownView
import io.github.tavca.betterframe.ui.HoldRing
import io.github.tavca.betterframe.ui.secondsLeft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.IDN
import java.util.UUID
import kotlin.math.abs

/**
 * A website in fullscreen. The ways out are the ones turned on for the site, and always the restart
 * safety exit ([StartGuard]).
 */
class WebsiteActivity : KioskActivity(), PageHost {
    private val app get() = application as BetterFrameApp

    private lateinit var root: FrameLayout
    private lateinit var container: FrameLayout
    private lateinit var errorBox: LinearLayout
    private lateinit var errorText: TextView
    private lateinit var errorCountdown: CountdownView
    private lateinit var exitButton: ImageButton
    private lateinit var holdRing: HoldRing
    private lateinit var countdown: CountdownView
    private lateinit var darkness: Darkness

    var webView: WebView? = null
        private set
    var site: SiteEntity? = null
        private set
    private var config = SiteConfig()
    private var settings = AppSettings()
    private var functions: PageFunctions? = null
    private var legacyToken: String? = null
    private var pageOrientation: Int? = null

    private var retryJob: Job? = null
    private var retryDelay = FIRST_RETRY_MS
    private var failed = false
    private var leaving = false

    private var holdJob: Job? = null
    private var holdX = 0f
    private var holdY = 0f
    /** The hold already left, so the rest of the gesture is swallowed. */
    private var holdFired = false
    private var okDown: KeyEvent? = null
    /** A touch or key that only woke the screen; its release must not reach the page either. */
    private var swallowTouch = false
    private var swallowKey = 0
    /** When the screen or a key was last used (elapsedRealtime). */
    private var lastInput = -USER_ACTION_MS

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        registerReceiver(screenOnReceiver, IntentFilter(Intent.ACTION_SCREEN_ON)) // only the system can send it
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = back()
        })

        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { observe() } }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                darkness.run { c ->
                    if (c == null) countdown.hide()
                    else countdown.show(
                        getString(if (c.night) R.string.countdown_night else R.string.countdown_sleep, secondsLeft(c.remainingMs)),
                        c.remainingMs, c.totalMs,
                    )
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                delay(StartGuard.WINDOW_MS)
                app.startGuard.clear()
            }
        }
    }

    private val siteId get() = intent.getLongExtra(EXTRA_SITE, 0L)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private suspend fun observe() {
        val sites = app.settings.settings.map { it.currentSiteId.takeIf { id -> id != 0L } ?: siteId }
            .flatMapLatest { app.db.sites().observe(it) }
        combine(app.settings.settings, sites) { s, site -> s to site }.collectLatest { (s, found) ->
            if (found == null) {
                // Deleted: the overview is the place to pick something else.
                app.settings.update { it.copy(currentSiteId = 0) }
                leave()
                return@collectLatest
            }
            settings = s
            darkness.settings = s
            applyOrientation()
            if (found != site) load(found)
            darkness.evaluate()
        }
    }

    private fun applyOrientation() {
        requestedOrientation = pageOrientation ?: when (settings.orientation) {
            OrientationLock.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            OrientationLock.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            OrientationLock.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
    }

    // ---------------------------------------------------------------- the page

    /** The page the site starts with. */
    private fun homeUrl(site: SiteEntity, config: SiteConfig): String = when (site.kind) {
        SiteKind.WEB -> if (DataUrl.isData(site.address)) LocalFiles.pageUrl(site.id, "") else site.address
        SiteKind.LOCAL -> LocalFiles.pageUrl(
            site.id,
            if (config.folder) config.startPage.ifBlank { "index.html" }
            else LocalFiles.displayName(this, Uri.parse(site.address)) ?: config.startPage,
        )
    }

    private fun load(found: SiteEntity) {
        site = found
        config = found.settings
        // A different site starts from scratch: nothing the last one changed carries over.
        darkness.brightness = null
        darkness.keepScreenOn = true
        darkness.forcedBlack = false
        pageOrientation = null
        applyOrientation()
        placeExitButton()
        createWebView(found)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(site: SiteEntity) {
        destroyWebView()
        failed = false
        retryDelay = FIRST_RETRY_MS
        errorBox.visibility = View.GONE
        // Fails on devices whose WebView is disabled or being updated.
        val view = runCatching { WebView(this) }.getOrElse {
            showError(getString(R.string.web_no_webview))
            return
        }
        webView = view
        view.setBackgroundColor(Color.BLACK)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            @Suppress("DEPRECATION")
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
        val home = homeUrl(site, config)
        val origin = originOf(home)
        val files = if (site.kind == SiteKind.LOCAL) LocalFiles(this, Uri.parse(site.address), config.folder) else DataUrl.parse(site.address)
        val assets = files?.let { WebViewAssetLoader.Builder().setDomain(LocalFiles.host(site.id)).addPathHandler("/", it).build() }
        view.webViewClient = Client(assets, origin)
        view.webChromeClient = object : WebChromeClient() {
            override fun onReceivedIcon(view: WebView?, icon: Bitmap?) {
                if (icon != null) saveIcon(site.id, icon)
            }
        }
        functions = if (config.hasFunctions && origin != null) PageFunctions(config, this).takeIf {
            // An address the WebView refuses as an origin gets no functions.
            runCatching { installFunctions(view, origin, it) }.isSuccess
        } else null
        container.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        view.requestFocus()
        view.loadUrl(home)
    }

    /** Only the website's own origin gets the functions, not other sites and not frames inside it. */
    @SuppressLint("RequiresFeature", "AddJavascriptInterface")
    private fun installFunctions(view: WebView, origin: String, functions: PageFunctions) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        ) {
            legacyToken = null
            WebViewCompat.addWebMessageListener(view, Shim.CHANNEL, setOf(origin)) { _, message, _, isMainFrame, reply ->
                val text = message.data ?: return@addWebMessageListener
                if (isMainFrame) lifecycleScope.launch { functions.handle(text)?.let(reply::postMessage) }
            }
            WebViewCompat.addDocumentStartJavaScript(view, Shim.script(), setOf(origin))
        } else {
            val token = UUID.randomUUID().toString()
            legacyToken = token
            view.addJavascriptInterface(object {
                @JavascriptInterface
                fun post(given: String, message: String) {
                    if (given != token) return
                    view.post {
                        if (originOf(view.url) != origin) return@post
                        lifecycleScope.launch {
                            val answer = functions.handle(message) ?: return@launch
                            view.evaluateJavascript("window.${Shim.REPLY}(${JsonPrimitive(answer)})", null)
                        }
                    }
                }
            }, Shim.LEGACY)
        }
    }

    private inner class Client(private val assets: WebViewAssetLoader?, private val origin: String?) : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
            assets?.shouldInterceptRequest(request.url)

        // Links stay inside. Other schemes (intent:, market:, tel:) would leave the app, so they do nothing.
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            request.url.scheme?.lowercase() !in listOf("http", "https", "about", "data", "blob")

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            failed = false
            retryJob?.cancel()
            errorCountdown.hide()
            inject(view, url)
        }

        override fun onPageFinished(view: WebView, url: String?) {
            if (!failed) {
                errorBox.visibility = View.GONE
                retryDelay = FIRST_RETRY_MS
                inject(view, url)
                if (config.scriptEnabled && config.script.isNotBlank() && originOf(url) == origin) {
                    view.evaluateJavascript(Shim.userScript(config.script), null)
                }
            }
        }

        private fun inject(view: WebView, url: String?) {
            val token = legacyToken ?: return
            if (originOf(url) == origin) view.evaluateJavascript(Shim.legacyScript(token), null)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (Build.VERSION.SDK_INT >= 23 && request.isForMainFrame) loadFailed(error.description.toString())
        }

        @Deprecated("Called before Android 6")
        override fun onReceivedError(view: WebView, errorCode: Int, description: String?, failingUrl: String?) {
            if (Build.VERSION.SDK_INT < 23) loadFailed(description.orEmpty())
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (request.isForMainFrame && response.statusCode >= 500) loadFailed("HTTP ${response.statusCode}")
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
            handler.cancel()
            if (error.url == view.url || originOf(error.url) == origin) loadFailed(getString(R.string.web_certificate))
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            destroyWebView()
            // A page that keeps crashing must not loop.
            if (app.startGuard.crashed()) site?.let(::createWebView) else leave()
            return true
        }
    }

    /** Shows what went wrong and tries again: right after a boot the network is often not up yet. */
    fun loadFailed(reason: String) {
        failed = true
        val wait = retryDelay
        retryDelay = (retryDelay * 2).coerceAtMost(MAX_RETRY_MS)
        showError(reason)
        retryJob?.cancel()
        retryJob = lifecycleScope.launch {
            val end = SystemClock.elapsedRealtime() + wait
            while (true) {
                val left = end - SystemClock.elapsedRealtime()
                if (left <= 0) break
                errorCountdown.show(getString(R.string.countdown_retry, secondsLeft(left)), left, wait)
                delay(minOf(left, 250L))
            }
            errorCountdown.hide()
            reload()
        }
    }

    private fun showError(reason: String) {
        errorText.text = getString(R.string.web_failed, site?.name.orEmpty(), reason)
        errorBox.visibility = View.VISIBLE
    }

    private fun saveIcon(id: Long, icon: Bitmap) {
        val copy = icon.copy(Bitmap.Config.ARGB_8888, false) ?: return
        app.appScope.launch(Dispatchers.IO) { runCatching { SiteIcon.save(app, id, copy) } }
    }

    private fun destroyWebView() {
        retryJob?.cancel()
        errorCountdown.hide()
        val view = webView ?: return
        webView = null
        functions = null
        container.removeView(view)
        view.destroy()
    }

    // ---------------------------------------------------------------- what the page may ask for

    override fun exit() = leave()

    override suspend fun playSlideshow(album: String?): Boolean {
        val albums = app.db.albums().all()
        val chosen = if (album.isNullOrBlank()) {
            val current = app.settings.current().currentAlbumId
            albums.firstOrNull { it.id == current } ?: albums.firstOrNull()
        } else albums.firstOrNull { it.name.equals(album, ignoreCase = true) }
        chosen ?: return false
        app.settings.update { it.copy(currentAlbumId = chosen.id, currentSiteId = 0, pinnedMediaId = 0) }
        leaving = true
        startActivity(Intent(this, SlideshowActivity::class.java))
        finish()
        return true
    }

    override suspend fun openWebsite(name: String): Boolean {
        val found = app.db.sites().all().firstOrNull { it.name.equals(name, ignoreCase = true) } ?: return false
        app.settings.update { it.copy(currentSiteId = found.id) }
        return true
    }

    override fun reload() {
        val view = webView
        if (view == null) {
            site?.let(::createWebView)
        } else if (failed && view.url == null) {
            site?.let { view.loadUrl(homeUrl(it, config)) }
        } else view.reload()
    }

    override fun brightness(): Float? = darkness.brightness ?: runCatching {
        Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
    }.getOrNull()

    override fun setBrightness(value: Float?) {
        darkness.brightness = value
    }

    override fun setKeepScreenOn(on: Boolean) {
        darkness.keepScreenOn = on
    }

    override fun setBlackScreen(on: Boolean) {
        darkness.forcedBlack = on
    }

    private val audio get() = getSystemService(AUDIO_SERVICE) as AudioManager

    override fun volume(): Float =
        audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)

    override fun setVolume(value: Float) {
        runCatching {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(value * audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)), 0)
        }
    }

    override fun deviceInfo(): JsonObject {
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        @Suppress("DEPRECATION")
        val network = (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).activeNetworkInfo
        val values = mutableMapOf(
            "online" to JsonPrimitive(network?.isConnected == true),
            "charging" to JsonPrimitive(status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL),
            "model" to JsonPrimitive("${Build.MANUFACTURER} ${Build.MODEL}"),
            "androidVersion" to JsonPrimitive(Build.VERSION.RELEASE),
        )
        // Frames without a battery report none.
        if (level >= 0 && scale > 0) values["battery"] = JsonPrimitive(level.toFloat() / scale)
        return JsonObject(values)
    }

    override fun setOrientation(orientation: String): Boolean {
        pageOrientation = when (orientation) {
            "auto" -> null
            "landscape" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            "portrait" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> return false
        }
        applyOrientation()
        return true
    }

    override suspend fun apps() = withContext(Dispatchers.IO) { PageApps.list(this@WebsiteActivity) }

    override suspend fun appIcon(id: String, size: Int) = withContext(Dispatchers.IO) { PageApps.icon(this@WebsiteActivity, id, size) }

    override suspend fun launchApp(id: String): Boolean {
        val found = withContext(Dispatchers.IO) { PageApps.find(this@WebsiteActivity, id) } ?: return false
        // A page that is not on screen must not make apps pop up.
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) throw PageError("The website is not on screen")
        runCatching { startActivity(found.intent) }.onFailure { throw PageError("${found.label} could not be opened") }
        // Someone chose this, so coming back is no sign of trouble, even if Android had closed us meanwhile.
        // Without a touch or key a page could use this to keep resetting the safety exit.
        if (SystemClock.elapsedRealtime() - lastInput < USER_ACTION_MS) app.startGuard.userStarted()
        return true
    }

    // ---------------------------------------------------------------- leaving

    /** To the overview. The site stays the current one, so "Resume" and the next start bring it back. */
    private fun leave() {
        if (leaving) return
        leaving = true
        // A "Screen off" night would otherwise bring the page back in the morning.
        WakeReceiver.cancel(this)
        startActivity(Intent(this, MenuActivity::class.java))
        finish()
    }

    /** Back goes through the page's history first. */
    private fun back() {
        val view = webView
        when {
            view != null && view.canGoBack() -> view.goBack()
            config.exitBack || view == null -> leave()
        }
    }

    private fun startHold() {
        holdFired = false
        holdRing.start(HOLD_MS)
        holdJob?.cancel()
        holdJob = lifecycleScope.launch {
            delay(HOLD_MS)
            holdFired = true
            holdRing.stop()
            leave()
        }
    }

    private fun cancelHold() {
        holdJob?.cancel()
        holdRing.stop()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            swallowTouch = darkness.look != null
            holdFired = false
        }
        if (swallowTouch) {
            if (ev.actionMasked == MotionEvent.ACTION_UP) darkness.wake()
            return true
        }
        darkness.input()
        lastInput = SystemClock.elapsedRealtime()
        if (config.exitLongPress) {
            val slop = ViewConfiguration.get(this).scaledTouchSlop * 2
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { holdX = ev.x; holdY = ev.y; startHold() }
                MotionEvent.ACTION_MOVE -> if (abs(ev.x - holdX) > slop || abs(ev.y - holdY) > slop) cancelHold()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> cancelHold()
            }
        }
        return holdFired || super.dispatchTouchEvent(ev)
    }

    @SuppressLint("RestrictedApi") // Lint false positive for ComponentActivity.dispatchKeyEvent.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        val down = event.action == KeyEvent.ACTION_DOWN
        if (code == swallowKey) {
            if (!down) swallowKey = 0
            return true
        }
        if (code == KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
        if (darkness.look != null) {
            if (down && event.repeatCount == 0) {
                swallowKey = code
                darkness.wake()
            }
            return true
        }
        darkness.input()
        lastInput = SystemClock.elapsedRealtime()
        if (config.exitHoldOk && code in OK_KEYS) {
            // Held back until released: a short press then still clicks in the page.
            if (down) {
                if (event.repeatCount == 0) {
                    okDown = event
                    startHold()
                }
            } else {
                val pressed = okDown
                okDown = null
                cancelHold()
                if (pressed != null && !holdFired) {
                    super.dispatchKeyEvent(pressed)
                    super.dispatchKeyEvent(event)
                }
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    // ---------------------------------------------------------------- lifecycle

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(SlideshowActivity.EXTRA_WAKE, false)) darkness.input()
    }

    override fun onStart() {
        super.onStart()
        darkness.input()
        darkness.evaluate()
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
        webView?.resumeTimers()
    }

    override fun onPause() {
        super.onPause()
        cancelHold()
        webView?.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars() else cancelHold()
    }

    override fun onDestroy() {
        unregisterReceiver(screenOnReceiver)
        destroyWebView()
        CookieManager.getInstance().flush()
        super.onDestroy()
    }

    private val screenOnReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            darkness.input()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) darkness.evaluate()
        }
    }

    private fun hideSystemBars() {
        val c = WindowCompat.getInsetsController(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
    }

    // ---------------------------------------------------------------- views

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun buildViews() {
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        container = FrameLayout(this)
        root.addView(container, FrameLayout.LayoutParams(match, match))

        errorText = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            gravity = Gravity.CENTER
            maxWidth = dp(560)
            setPadding(0, 0, 0, dp(20))
        }
        errorCountdown = CountdownView(this)
        errorBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.rgb(17, 19, 24))
            setPadding(dp(32), dp(32), dp(32), dp(32))
            visibility = View.GONE
            addView(errorText, LinearLayout.LayoutParams(wrap, wrap))
            addView(errorCountdown, LinearLayout.LayoutParams(wrap, wrap))
        }
        root.addView(errorBox, FrameLayout.LayoutParams(match, match))

        exitButton = ImageButton(this).apply {
            setImageResource(R.drawable.ic_close)
            contentDescription = getString(R.string.exit_website)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.argb(110, 0, 0, 0)) }
            setColorFilter(Color.WHITE)
            alpha = 0.7f
            // A remote uses the held OK button, and focus belongs to the page.
            isFocusable = false
            setOnClickListener { leave() }
        }
        root.addView(exitButton)

        val darkCover = View(this).apply { setBackgroundColor(Color.BLACK); visibility = View.GONE }
        root.addView(darkCover, FrameLayout.LayoutParams(match, match))
        countdown = CountdownView(this)
        root.addView(countdown, FrameLayout.LayoutParams(wrap, wrap, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(24) })
        holdRing = HoldRing(this)
        root.addView(holdRing, FrameLayout.LayoutParams(dp(96), dp(96), Gravity.CENTER))

        darkness = Darkness(this, darkCover, siteId = { site?.id ?: 0L }) { stopped ->
            // A page that blacked the screen itself keeps running, so that it can end it again.
            if (stopped && !darkness.forcedBlack) webView?.onPause() else webView?.onResume()
        }
    }

    private fun placeExitButton() {
        exitButton.visibility = if (config.exitButton) View.VISIBLE else View.GONE
        exitButton.layoutParams = FrameLayout.LayoutParams(dp(48), dp(48)).apply {
            gravity = when (config.buttonPosition) {
                OverlayPosition.BOTTOM_RIGHT -> Gravity.BOTTOM or Gravity.END
                OverlayPosition.BOTTOM_LEFT -> Gravity.BOTTOM or Gravity.START
                OverlayPosition.TOP_RIGHT -> Gravity.TOP or Gravity.END
                OverlayPosition.TOP_LEFT -> Gravity.TOP or Gravity.START
            }
            setMargins(dp(16), dp(16), dp(16), dp(16))
        }
    }

    companion object {
        const val EXTRA_SITE = "site"
        const val HOLD_MS = 2_000L
        /** How long after a touch or key something a page does still counts as the user's doing. */
        const val USER_ACTION_MS = 5_000L
        const val FIRST_RETRY_MS = 10_000L
        const val MAX_RETRY_MS = 60_000L

        private val OK_KEYS = setOf(
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A,
        )

        fun intent(context: Context, siteId: Long): Intent =
            Intent(context, WebsiteActivity::class.java).putExtra(EXTRA_SITE, siteId)

        /** "scheme://host[:port]" of a web address, or null for anything else. */
        fun originOf(url: String?): String? {
            val uri = runCatching { Uri.parse(url ?: return null) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase()?.takeIf { it == "http" || it == "https" } ?: return null
            // As the WebView names it: international names in their ASCII form.
            val host = uri.host?.takeIf { it.isNotEmpty() }
                ?.let { runCatching { IDN.toASCII(it, IDN.ALLOW_UNASSIGNED) }.getOrNull() }?.lowercase() ?: return null
            val port = uri.port.takeIf { it != -1 && it != if (scheme == "http") 80 else 443 }
            val shown = if (':' in host) "[$host]" else host
            return "$scheme://$shown" + port?.let { ":$it" }.orEmpty()
        }
    }
}
