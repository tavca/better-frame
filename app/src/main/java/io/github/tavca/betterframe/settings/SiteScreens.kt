package io.github.tavca.betterframe.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import io.github.tavca.betterframe.R
import io.github.tavca.betterframe.data.OverlayPosition
import io.github.tavca.betterframe.data.SiteConfig
import io.github.tavca.betterframe.data.SiteEntity
import io.github.tavca.betterframe.data.SiteKind
import io.github.tavca.betterframe.data.settings
import io.github.tavca.betterframe.web.DataUrl
import io.github.tavca.betterframe.web.LocalFiles
import io.github.tavca.betterframe.web.WebsiteActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import io.github.tavca.betterframe.web.SiteIcon
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "calendar.example.com" becomes "https://calendar.example.com", a data: URL stays as it is; null if it
 * is neither.
 */
fun webAddress(input: String): String? {
    val text = input.trim()
    // The page itself, so it may well contain spaces.
    if (DataUrl.isData(text)) return text.takeIf { it.length <= DataUrl.MAX_LENGTH && DataUrl.parse(it) != null }
    if (text.isEmpty() || text.any(Char::isWhitespace)) return null
    val url = if ("://" in text) text else "https://$text"
    return url.takeIf { WebsiteActivity.originOf(it) != null }
}

/** The site's icon, looked up on the website if it is not known yet; null until then. */
@Composable
fun rememberSiteIcon(site: SiteEntity): ImageBitmap? {
    val app = LocalApp.current
    var icon by remember(site.id, site.address) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(site.id, site.address) {
        icon = withContext(Dispatchers.IO) { SiteIcon.load(app, app.http, site)?.asImageBitmap() }
    }
    return icon
}

/** Where a web page comes from, in short. */
fun siteHost(address: String): String =
    if (DataUrl.isData(address)) address.substringBefore(',').take(40) else Uri.parse(address).host.orEmpty()

/** A picked file or folder by name, a web address as it is. */
@Composable
private fun shownAddress(site: SiteEntity): String {
    // A data: URL is a whole page: its beginning is enough.
    if (site.kind == SiteKind.WEB) return if (DataUrl.isData(site.address) && site.address.length > 80) site.address.take(80) + "…" else site.address
    val context = LocalContext.current
    val uri = Uri.parse(site.address)
    val fallback = uri.lastPathSegment.orEmpty()
    var name by remember(site.address) { mutableStateOf(fallback) }
    LaunchedEffect(site.address) {
        if (!site.settings.folder) name = withContext(Dispatchers.IO) { LocalFiles.displayName(context, uri) } ?: fallback
    }
    return name
}

private fun sourceOf(site: SiteEntity) = when {
    site.kind == SiteKind.WEB -> Source.WEB
    site.settings.folder -> Source.FOLDER
    else -> Source.FILE
}

/** An item of the page below the header, no wider than the other settings screens. */
private fun LazyListScope.row(key: String, content: @Composable () -> Unit) = item(key = key) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = 760.dp).fillMaxWidth().padding(horizontal = 16.dp)) { content() }
    }
}

/** One website: a large button to open it, what it is, and all its settings. Changes are saved at once. */
@Composable
fun SiteScreen(id: Long, nav: NavHostController, onBack: () -> Unit) {
    val app = LocalApp.current
    val play = LocalPlay.current
    val session = LocalSession.current
    val scope = rememberCoroutineScope()
    val (s, _) = rememberSettings()
    val site by remember(id) { app.db.sites().observe(id) }.collectAsStateWithLifecycle(initialValue = null)
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val first = rememberInitialFocus()
    val current = site
    val tv = isTelevision()
    val wide = isWide()
    val list = rememberLazyListState()
    val screen = LocalConfiguration.current
    val heroHeight = if (tv) (screen.screenHeightDp * 0.6f).dp else minOf(440f, screen.screenHeightDp * 0.55f).dp
    val density = LocalDensity.current
    val topInset = WindowInsets.statusBars.getTop(density)
    val collapsed by remember(heroHeight, topInset) {
        derivedStateOf {
            val limit = with(density) { (heroHeight - 64.dp).roundToPx() } - topInset
            list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > limit
        }
    }
    StatusBarIcons(light = MaterialTheme.colorScheme.surface.luminance() < 0.5f)

    // What the switches show: read once, then every change is shown and stored at once.
    var config by remember(id) { mutableStateOf<SiteConfig?>(null) }
    if (config == null) config = current?.settings
    fun change(new: SiteConfig) {
        config = new
        // Room writes in the order asked, and the app scope outlives this screen.
        app.appScope.launch { app.db.sites().setConfig(id, new.encode()) }
    }

    val open: () -> Unit = {
        scope.launch {
            app.settings.update { it.copy(currentSiteId = id) }
            play.play(0)
        }
    }
    val playing = s?.currentSiteId == id
    val openLabel = stringResource(if (playing) R.string.resume_website else R.string.open_website)

    val moreMenu: @Composable () -> Unit = {
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.reportsInput()) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.edit_website)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_edit), contentDescription = null) },
                onClick = { menu = false; nav.navigate("siteEdit/$id") },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.delete_website), color = MaterialTheme.colorScheme.error) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_delete), contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                onClick = { menu = false; session.whenUnlocked(s) { confirmDelete = true } },
            )
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { Box(Modifier.fillMaxSize()) {
        if (current != null) {
            LazyColumn(state = list, modifier = Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(bottom = 48.dp)) {
                item(key = "hero") { SiteHero(current, heroHeight, tv, wide, openLabel, first, open) }

                row("address") {
                    PrefRow(stringResource(sourceOf(current).label), shownAddress(current), R.drawable.ic_globe,
                        onClick = { nav.navigate("siteEdit/$id") })
                }
                if (current.kind == SiteKind.LOCAL && current.settings.folder) row("startPage") {
                    PrefRow(stringResource(R.string.start_page), current.settings.startPage.ifEmpty { "index.html" }, R.drawable.ic_folder,
                        onClick = { nav.navigate("siteEdit/$id") })
                }
                row("added") {
                    PrefRow(stringResource(R.string.site_added), DateFormat.getDateInstance().format(Date(current.createdAt)), R.drawable.ic_schedule)
                }

                val settings = s
                val c = config
                if (settings == null || c == null) return@LazyColumn
                if (session.settingsLocked(settings)) {
                    row("locked") { NavRow(stringResource(R.string.settings), null, R.drawable.ic_lock) { session.whenUnlocked(settings) {} } }
                } else {
                    siteSettings(c, ::change)
                }
            }
        }

        if (!collapsed) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                // TVs have a Back key; the header's first stop there is the open button.
                if (!tv) RoundButton(R.drawable.ic_arrow_back, stringResource(R.string.back), false, onBack) else Spacer(Modifier.size(44.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ReturnRing()
                    Box {
                        RoundButton(R.drawable.ic_more_vert, stringResource(R.string.more_options), false) { menu = true }
                        moreMenu()
                    }
                }
            }
        } else {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 2.dp) {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().height(64.dp).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.focusRing(RoundedCornerShape(50))) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
                    }
                    Text(current?.name.orEmpty(), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(start = 8.dp))
                    if (playing && session.returnLeft != null) {
                        ReturnRing()
                    } else {
                        IconButton(onClick = open, modifier = Modifier.focusRing(RoundedCornerShape(50))) {
                            Icon(painterResource(R.drawable.ic_play_arrow), contentDescription = openLabel)
                        }
                    }
                    Box {
                        IconButton(onClick = { menu = true }, modifier = Modifier.focusRing(RoundedCornerShape(50))) {
                            Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.more_options))
                        }
                        moreMenu()
                    }
                }
            }
        }
    } }

    if (confirmDelete && current != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            modifier = Modifier.reportsInput(),
            title = { Text(stringResource(R.string.delete_album_title, current.name)) },
            text = { Text(stringResource(R.string.delete_website_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    app.appScope.launch {
                        app.db.sites().delete(id)
                        app.settings.update { if (it.currentSiteId == id) it.copy(currentSiteId = 0) else it }
                        SiteIcon.delete(app, id)
                    }
                    onBack()
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** The site's icon across the top with its name, where it is from and a large button to open it. */
@Composable
private fun SiteHero(site: SiteEntity, height: Dp, tv: Boolean, wide: Boolean, openLabel: String, focus: FocusRequester, onOpen: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val icon = rememberSiteIcon(site)
    val box = if (tv) 72.dp else 96.dp
    Box(Modifier.fillMaxWidth().height(height).background(Brush.radialGradient(listOf(c.primaryContainer, c.surfaceContainerHigh)))) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = if (tv) 24.dp else 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(box).background(if (icon != null) c.surface else c.primary, CircleShape), contentAlignment = Alignment.Center) {
                if (icon != null) Image(icon, contentDescription = null, modifier = Modifier.size(box * 0.6f))
                else Icon(painterResource(R.drawable.ic_globe), contentDescription = null, tint = c.onPrimary, modifier = Modifier.size(box / 2))
            }
            Spacer(Modifier.height(if (tv) 12.dp else 20.dp))
            val titleSize = when {
                tv -> 40.sp
                wide -> 60.sp
                else -> 40.sp
            }
            Text(site.name, color = c.onSurface, fontSize = titleSize, lineHeight = titleSize * 1.12f, fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(8.dp))
            val from = if (site.kind == SiteKind.WEB) siteHost(site.address) else stringResource(R.string.on_device)
            Text("${stringResource(R.string.website)} · $from", color = c.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(if (tv) 16.dp else 22.dp))
            Button(
                onClick = onOpen,
                colors = ButtonDefaults.buttonColors(containerColor = c.primary, contentColor = c.onPrimary),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 6.dp, focusedElevation = 8.dp),
                contentPadding = PaddingValues(start = 26.dp, end = 34.dp),
                modifier = Modifier.heightIn(min = 56.dp).focusRequester(focus).focusRing(RoundedCornerShape(50)),
            ) {
                Icon(painterResource(R.drawable.ic_play_arrow), contentDescription = null, modifier = Modifier.size(28.dp))
                Spacer(Modifier.width(8.dp))
                Text(openLabel, style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

/** The ways out, what the page may do and the user's own script. */
private fun LazyListScope.siteSettings(config: SiteConfig, change: (SiteConfig) -> Unit) {
    row("exits") { SectionHeader(stringResource(R.string.section_exits)) }
    row("s0") { SwitchRow(stringResource(R.string.exit_by_button), null, config.exitButton) { change(config.copy(exitButton = it)) } }
    if (config.exitButton) row("s16") {
        ChoiceRow(stringResource(R.string.position), OverlayPosition.entries, config.buttonPosition, { stringResource(it.label) }) {
            change(config.copy(buttonPosition = it))
        }
    }
    row("s1") { SwitchRow(stringResource(R.string.exit_by_long_press), null, config.exitLongPress) { change(config.copy(exitLongPress = it)) } }
    row("s2") { SwitchRow(stringResource(R.string.exit_by_ok), null, config.exitHoldOk) { change(config.copy(exitHoldOk = it)) } }
    row("s3") { SwitchRow(stringResource(R.string.exit_by_back), stringResource(R.string.exit_by_back_summary), config.exitBack) { change(config.copy(exitBack = it)) } }
    row("s4") { SwitchRow(stringResource(R.string.exit_by_script), "betterFrame.exit()", config.exitScript) { change(config.copy(exitScript = it)) } }
    if (!config.hasExit) row("s17") {
        Text(stringResource(R.string.no_exit_warning), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
    }
    row("s5") { InfoText(stringResource(R.string.safety_exit_info)) }

    row("s6") { SectionHeader(stringResource(R.string.section_functions)) }
    row("s7") { InfoText(stringResource(R.string.functions_info)) }
    row("s8") { SwitchRow(stringResource(R.string.allow_control), stringResource(R.string.allow_control_summary), config.allowControl) { change(config.copy(allowControl = it)) } }
    row("s9") { SwitchRow(stringResource(R.string.allow_brightness), null, config.allowBrightness) { change(config.copy(allowBrightness = it)) } }
    row("s10") { SwitchRow(stringResource(R.string.allow_screen), stringResource(R.string.allow_screen_summary), config.allowScreen) { change(config.copy(allowScreen = it)) } }
    row("s11") { SwitchRow(stringResource(R.string.allow_sound), null, config.allowSound) { change(config.copy(allowSound = it)) } }
    row("s12") { SwitchRow(stringResource(R.string.allow_device), stringResource(R.string.allow_device_summary), config.allowDeviceInfo) { change(config.copy(allowDeviceInfo = it)) } }
    row("s13") { SwitchRow(stringResource(R.string.allow_orientation), null, config.allowOrientation) { change(config.copy(allowOrientation = it)) } }

    row("s19") { SwitchRow(stringResource(R.string.allow_app_list), stringResource(R.string.allow_app_list_summary), config.allowAppList) { change(config.copy(allowAppList = it)) } }
    row("s20") { SwitchRow(stringResource(R.string.allow_app_launch), null, config.allowAppLaunch) { change(config.copy(allowAppLaunch = it)) } }

    row("s14") { SectionHeader(stringResource(R.string.section_script)) }
    row("s15") {
        SwitchRow(stringResource(R.string.own_script), stringResource(R.string.own_script_summary), config.scriptEnabled) { change(config.copy(scriptEnabled = it)) }
    }
    if (config.scriptEnabled) row("s18") {
        val session = LocalSession.current
        OutlinedTextField(
            value = config.script,
            onValueChange = { session.input(); change(config.copy(script = it)) },
            label = { Text("JavaScript") },
            textStyle = TextStyle(fontFamily = FontFamily.Monospace),
            minLines = 5,
            maxLines = 16,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        )
    }
}

private enum class Source(val label: Int) { WEB(R.string.source_address), FILE(R.string.source_file), FOLDER(R.string.source_folder) }

/** Adds a website (id 0) or changes one. */
@Composable
fun SiteEditor(id: Long, onBack: () -> Unit, onAdded: (Long) -> Unit) {
    val app = LocalApp.current
    val context = LocalContext.current
    val session = LocalSession.current
    val scope = rememberCoroutineScope()
    // Saved across rotation and the system's file picker.
    var loaded by rememberSaveable { mutableStateOf(id == 0L) }
    var name by rememberSaveable { mutableStateOf("") }
    var source by rememberSaveable { mutableStateOf(Source.WEB) }
    var address by rememberSaveable { mutableStateOf("") }
    var document by rememberSaveable { mutableStateOf("") }
    var startPage by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }
    val first = rememberInitialFocus()

    LaunchedEffect(id) {
        if (loaded) return@LaunchedEffect
        val site = app.db.sites().get(id) ?: return@LaunchedEffect
        name = site.name
        startPage = site.settings.startPage
        source = sourceOf(site)
        if (site.kind == SiteKind.WEB) address = site.address else document = site.address
        loaded = true
    }

    fun picked(uri: Uri?) {
        if (uri == null) return
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        document = uri.toString()
        error = null
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked(it) }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { picked(it) }

    fun save() {
        val url = if (source == Source.WEB) webAddress(address) else document.takeIf { it.isNotEmpty() }
        if (url == null) {
            error = if (source == Source.WEB) R.string.error_link else R.string.error_choose_file
            return
        }
        scope.launch {
            val finalName = name.trim().ifBlank {
                withContext(Dispatchers.IO) {
                    if (source == Source.WEB) Uri.parse(url).host else LocalFiles.displayName(context, Uri.parse(url))
                } ?: context.getString(R.string.website)
            }
            val kind = if (source == Source.WEB) SiteKind.WEB else SiteKind.LOCAL
            val old = if (id != 0L) app.db.sites().get(id) else null
            val config = (old?.settings ?: SiteConfig()).copy(folder = source == Source.FOLDER, startPage = startPage.trim()).encode()
            if (old == null) {
                val added = app.db.sites().insert(SiteEntity(name = finalName, kind = kind, address = url, config = config))
                withContext(Dispatchers.Main) { onAdded(added) }
            } else {
                app.db.sites().update(old.copy(name = finalName, kind = kind, address = url, config = config))
                // Another page has another icon.
                if (old.address != url) SiteIcon.delete(app, id)
                withContext(Dispatchers.Main) { onBack() }
            }
        }
    }

    PrefScaffold(stringResource(if (id == 0L) R.string.add_website else R.string.edit_website), onBack) {
        if (!loaded) return@PrefScaffold
        item {
            ChoiceRow(stringResource(R.string.website_source), Source.entries, source, { stringResource(it.label) }) {
                if (it != source) document = ""
                source = it
                error = null
            }
        }
        item {
            when (source) {
                Source.WEB -> TextInput(address, stringResource(R.string.address_label), Modifier, KeyboardType.Uri) { address = it; error = null }
                else -> PrefRow(
                    stringResource(if (source == Source.FILE) R.string.choose_html_file else R.string.choose_a_folder),
                    document.takeIf { it.isNotEmpty() }?.let { Uri.parse(it).lastPathSegment },
                    R.drawable.ic_folder,
                    onClick = {
                        session.input()
                        // Some TVs have no file picker.
                        runCatching { if (source == Source.FILE) filePicker.launch(arrayOf("text/html")) else folderPicker.launch(null) }
                            .onFailure { error = R.string.error_no_picker }
                    },
                )
            }
        }
        if (source == Source.FOLDER) item {
            TextInput(startPage, stringResource(R.string.start_page)) { startPage = it }
        }
        item { TextInput(name, stringResource(R.string.name), Modifier.focusRing(RoundedCornerShape(4.dp))) { name = it } }

        error?.let { item { Text(stringResource(it), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp)) } }
        item {
            Button(onClick = ::save, modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp).focusRing(RoundedCornerShape(50))) {
                Text(stringResource(R.string.save))
            }
        }
    }
}

@Composable
private fun TextInput(value: String, label: String, modifier: Modifier = Modifier, keyboard: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) {
    val session = LocalSession.current
    OutlinedTextField(
        value = value,
        onValueChange = { session.input(); onChange(it) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        modifier = modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
    )
}
