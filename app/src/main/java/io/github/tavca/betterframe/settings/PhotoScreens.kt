package io.github.tavca.betterframe.settings

import android.app.Activity
import android.text.format.DateUtils
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import io.github.tavca.betterframe.R
import io.github.tavca.betterframe.data.AlbumEntity
import io.github.tavca.betterframe.data.AlbumType
import io.github.tavca.betterframe.data.PlayRow
import io.github.tavca.betterframe.data.SyncState
import io.github.tavca.betterframe.slideshow.Playable
import io.github.tavca.betterframe.sync.SyncScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** The date a photo sorts and groups by: when it was taken, else when it arrived. */
private val PlayRow.date: Long get() = media.dateTaken ?: media.dateAdded

/** An album and the items the slideshow would show from it, newest first. */
private class AlbumPhotos(val album: AlbumEntity?, val photos: List<PlayRow>)

@kotlin.OptIn(ExperimentalCoroutinesApi::class)
@Composable
private fun rememberAlbumPhotos(albumId: Long): AlbumPhotos? {
    val app = LocalApp.current
    val flow = remember(albumId) {
        val db = app.db
        val album = db.albums().observe(albumId)
        val rows = album.flatMapLatest { a ->
            when {
                a == null -> flowOf(emptyList())
                a.type == AlbumType.META -> db.media().observePlayableMeta(a.id)
                else -> db.media().observePlayable(a.id)
            }
        }
        combine(album, rows, app.settings.settings) { a, r, s ->
            AlbumPhotos(a, Playable.filter(r, s.includeVideos) { true }.sortedByDescending { it.date })
        }
    }
    val state by flow.collectAsStateWithLifecycle(initialValue = null)
    return state
}

/** Groups photos (already newest first) by calendar month: "December 2025" → photos. */
internal fun groupByMonth(
    photos: List<PlayRow>,
    locale: Locale = Locale.getDefault(),
    pattern: String = "LLLL yyyy",
): List<Pair<String, List<PlayRow>>> {
    val fmt = SimpleDateFormat(pattern, locale)
    val cal = Calendar.getInstance()
    val groups = LinkedHashMap<Int, MutableList<PlayRow>>()
    val labels = HashMap<Int, String>()
    for (p in photos) {
        cal.timeInMillis = p.date
        val key = cal.get(Calendar.YEAR) * 12 + cal.get(Calendar.MONTH)
        groups.getOrPut(key) { mutableListOf() } += p
        labels.getOrPut(key) { fmt.format(Date(p.date)).replaceFirstChar { it.titlecase(locale) } }
    }
    return groups.map { (k, v) -> labels.getValue(k) to v }
}

@Composable
private fun syncText(a: AlbumEntity): String? = when (a.syncState) {
    SyncState.RUNNING -> a.syncMessage ?: stringResource(R.string.syncing)
    SyncState.ERROR -> a.syncMessage?.let { stringResource(R.string.last_sync_failed_reason, it) } ?: stringResource(R.string.last_sync_failed)
    else -> a.syncMessage ?: if (a.lastSyncAt > 0) stringResource(R.string.up_to_date) else null
}

/**
 * All photos of an album, newest first and grouped by month, like a photo gallery. A large header
 * shows the newest photo with the album's name and a Play button; when it scrolls away a normal
 * top bar takes its place, so Play is always one tap away.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumPhotosScreen(albumId: Long, nav: NavHostController, onBack: () -> Unit) {
    val app = LocalApp.current
    val play = LocalPlay.current
    val session = LocalSession.current
    val scope = rememberCoroutineScope()
    val data = rememberAlbumPhotos(albumId)
    val (s, _) = rememberSettings()
    val album = data?.album
    val playing = s?.currentAlbumId == albumId && s.currentSiteId == 0L
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val tv = isTelevision()
    val wide = isWide()
    val first = rememberInitialFocus()

    val startPlaying: () -> Unit = {
        scope.launch {
            app.settings.update { it.copy(currentAlbumId = albumId, currentSiteId = 0, pinnedMediaId = 0) }
            play.play(0)
        }
    }
    val playLabel = stringResource(if (playing && s?.pinnedMediaId == 0L) R.string.resume_slideshow else R.string.play_album)
    val photos = data?.photos.orEmpty()
    val hasPhotos = photos.isNotEmpty()
    // The header shows the newest photo; a video's first frame only if there are no photos.
    val cover = remember(photos) { photos.firstOrNull { !it.media.isVideo } ?: photos.firstOrNull() }

    val config = LocalConfiguration.current
    val heroHeight = if (tv) (config.screenHeightDp * 0.6f).dp else minOf(440f, config.screenHeightDp * 0.55f).dp
    val grid = rememberLazyGridState()
    val density = LocalDensity.current
    val topInset = WindowInsets.statusBars.getTop(density)
    val collapsed by remember(heroHeight, topInset) {
        derivedStateOf {
            val limit = with(density) { (heroHeight - 64.dp).roundToPx() } - topInset
            grid.firstVisibleItemIndex > 0 || grid.firstVisibleItemScrollOffset > limit
        }
    }
    val themeDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    StatusBarIcons(light = themeDark || (!collapsed && cover != null))

    val moreMenu: @Composable () -> Unit = {
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.reportsInput()) {
            if (album?.type != AlbumType.META) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.sync_now)) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_sync), contentDescription = null) },
                    onClick = { menu = false; album?.let { scope.launch { app.syncNow(it) } } },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.edit_album)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_edit), contentDescription = null) },
                onClick = { menu = false; album?.let { nav.navigate("edit/${it.type}/${it.id}") } },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.delete_album), color = MaterialTheme.colorScheme.error) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_delete), contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                onClick = { menu = false; session.whenUnlocked(s) { confirmDelete = true } },
            )
        }
    }

    // A Surface, not a plain background, so text inherits the theme's colour (dark mode).
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { Box(Modifier.fillMaxSize()) {
        if (data != null && album != null) {
            val groups = remember(photos) {
                val locale = Locale.getDefault()
                // "December 2025", "2025年12月", "декабрь 2025 г." – each language's own month-and-year form.
                groupByMonth(photos, locale, android.text.format.DateFormat.getBestDateTimePattern(locale, "LLLLyyyy"))
            }
            val cell = when {
                tv -> 120.dp
                wide -> 130.dp
                else -> 96.dp
            }
            val gap = if (tv) 6.dp else 3.dp
            val side = if (tv) 48.dp else if (wide) 32.dp else 16.dp
            LazyVerticalGrid(
                state = grid,
                columns = GridCells.Adaptive(cell),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = side, end = side, top = 0.dp, bottom = 32.dp),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalArrangement = Arrangement.spacedBy(gap),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "hero") {
                    AlbumHero(
                        album, photos, cover, heroHeight, tv, wide,
                        playLabel = playLabel.takeIf { hasPhotos },
                        playFocus = first,
                        onPlay = startPlaying,
                        modifier = Modifier.bleed(side),
                    )
                }
                if (album.type != AlbumType.META) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "sync") {
                        SyncPanel(album, Modifier.padding(bottom = 12.dp)) { scope.launch { app.syncNow(album) } }
                    }
                }
                if (!hasPhotos) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "empty") {
                        Text(
                            stringResource(if (album.syncState == SyncState.RUNNING) R.string.album_downloading else R.string.album_empty),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp, horizontal = 8.dp),
                        )
                    }
                }
                groups.forEachIndexed { gi, (month, monthPhotos) ->
                    item(span = { GridItemSpan(maxLineSpan) }, key = "m$gi") {
                        Text(month, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp, bottom = 8.dp, start = 2.dp))
                    }
                    items(monthPhotos, key = { it.media.id }) { row ->
                        PhotoCell(row, rounded = tv, focusRequester = null) { nav.navigate("photo/$albumId/${row.media.id}") }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }, key = "end") { Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars)) }
            }
        }

        // Over the header: round buttons on the photo. Once it has scrolled away: a solid top bar.
        val overPhoto = cover != null
        if (!collapsed) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                // TVs have a Back key; the header's first stop there is Play.
                if (!tv) RoundButton(R.drawable.ic_arrow_back, stringResource(R.string.back), overPhoto, onBack) else Spacer(Modifier.size(44.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ReturnRing()
                    Box {
                    RoundButton(R.drawable.ic_more_vert, stringResource(R.string.more_options), overPhoto) { menu = true }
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
                    Text(
                        album?.name ?: "",
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(start = 8.dp),
                    )
                    if (playing && session.returnLeft != null) {
                        ReturnRing()
                    } else if (hasPhotos) {
                        FilledTonalButton(
                            onClick = startPlaying,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            ),
                            contentPadding = PaddingValues(start = 12.dp, end = 18.dp),
                            modifier = Modifier.focusRing(RoundedCornerShape(50)),
                        ) {
                            Icon(painterResource(R.drawable.ic_play_arrow), contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.size(6.dp))
                            Text(stringResource(R.string.play))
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

    if (confirmDelete && album != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            modifier = Modifier.reportsInput(),
            title = { Text(stringResource(R.string.delete_album_title, album.name)) },
            text = { Text(stringResource(R.string.delete_album_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        SyncScheduler.cancel(app, albumId)
                        app.db.albums().delete(albumId)
                        withContext(Dispatchers.IO) { app.sync.deleteAlbumFiles(albumId) }
                        app.settings.update { if (it.currentAlbumId == albumId) it.copy(currentAlbumId = 0, pinnedMediaId = 0) else it }
                        withContext(Dispatchers.Main) { onBack() }
                    }
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** Lets a grid item reach past the grid's side padding, edge to edge. */
fun Modifier.bleed(side: Dp): Modifier = layout { measurable, constraints ->
    val extra = side.roundToPx() * 2
    val width = constraints.maxWidth + extra
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
}

/** Light status bar icons over a photo or a dark theme, dark ones otherwise; back to the theme's when left. */
@Composable
fun StatusBarIcons(light: Boolean) {
    val view = LocalView.current
    val themeDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    DisposableEffect(light, themeDark) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.isAppearanceLightStatusBars = !light
        onDispose { controller?.isAppearanceLightStatusBars = !themeDark }
    }
}

@Composable
fun RoundButton(@DrawableRes icon: Int, description: String, overPhoto: Boolean, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = if (overPhoto) Color.Black.copy(alpha = 0.3f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
            contentColor = if (overPhoto) Color.White else MaterialTheme.colorScheme.onSurface,
        ),
        modifier = Modifier.size(44.dp).focusRing(RoundedCornerShape(50)),
    ) { Icon(painterResource(icon), contentDescription = description) }
}

/** The newest photo across the top with the album's name, what it holds and a large Play button. */
@Composable
private fun AlbumHero(
    album: AlbumEntity,
    photos: List<PlayRow>,
    cover: PlayRow?,
    height: Dp,
    tv: Boolean,
    wide: Boolean,
    playLabel: String?,
    playFocus: FocusRequester,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val config = LocalConfiguration.current
    val edge = with(density) { maxOf(config.screenWidthDp.dp, height).roundToPx() }
    val image by rememberFullImage(cover?.media?.localPath, cover?.media?.isVideo == true, edge)
    val onImage = image != null
    val textColor = if (onImage) Color.White else c.onSurface
    val sub = if (onImage) Color.White.copy(alpha = 0.88f) else c.onSurfaceVariant

    Box(modifier.fillMaxWidth().height(height)) {
        val img = image
        if (img != null) {
            Image(img, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.32f), 0.22f to Color.Transparent,
                        0.4f to Color.Transparent, 1f to Color(0xB80A0E18),
                    ),
                ),
            )
        } else {
            Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(c.primaryContainer, c.surfaceContainerHigh))))
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = if (tv) 48.dp else 52.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (!onImage) {
                Box(Modifier.size(if (tv) 72.dp else 96.dp).background(c.primary, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(painterResource(albumTypeIcon(album.type)), contentDescription = null, tint = c.onPrimary, modifier = Modifier.size(if (tv) 36.dp else 48.dp))
                }
                Spacer(Modifier.height(if (tv) 16.dp else 24.dp))
            }
            val titleSize = when {
                tv -> 48.sp
                wide -> 60.sp
                else -> 44.sp
            }
            Text(
                album.name,
                color = textColor,
                fontSize = titleSize,
                lineHeight = titleSize * 1.12f,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.5).sp,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(albumTypeIcon(album.type)), contentDescription = null, tint = sub, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                val videos = photos.count { it.media.isVideo }
                val count = countText(LocalContext.current.resources, photos.size, videos, empty = null)
                Text(
                    listOfNotNull(stringResource(album.type.label), count).joinToString(" · "),
                    color = sub,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (playLabel != null) {
                Spacer(Modifier.height(22.dp))
                Button(
                    onClick = onPlay,
                    colors = ButtonDefaults.buttonColors(containerColor = c.primaryContainer, contentColor = c.onPrimaryContainer),
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = 6.dp, focusedElevation = 8.dp),
                    contentPadding = PaddingValues(start = 26.dp, end = 34.dp),
                    modifier = Modifier.height(60.dp).focusRequester(playFocus).focusRing(RoundedCornerShape(50)),
                ) {
                    Icon(painterResource(R.drawable.ic_play_arrow), contentDescription = null, modifier = Modifier.size(30.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(playLabel, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        // The start of the sheet the photos lie on, overlapping the header a little.
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(28.dp)
                .background(c.surface, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)),
        )
    }
}

/** When the album synced, when it syncs next, and a button to sync now; progress while it runs. */
@Composable
private fun SyncPanel(album: AlbumEntity, modifier: Modifier = Modifier, onSync: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    val running = album.syncState == SyncState.RUNNING
    val failed = album.syncState == SyncState.ERROR
    // Re-reads the clock every minute, so "2 minutes ago" moves on.
    val now by produceState(System.currentTimeMillis()) {
        while (true) { delay(60_000); value = System.currentTimeMillis() }
    }
    val title: String
    val detail: String?
    when {
        running -> { title = stringResource(R.string.syncing_now); detail = album.syncMessage }
        failed -> { title = stringResource(R.string.last_sync_failed); detail = album.syncMessage }
        else -> {
            title = if (album.lastSyncAt > 0 && now - album.lastSyncAt < 60_000) {
                stringResource(R.string.synced_just_now)
            } else if (album.lastSyncAt > 0) {
                stringResource(R.string.synced_ago, DateUtils.getRelativeTimeSpanString(album.lastSyncAt, now, DateUtils.MINUTE_IN_MILLIS).toString())
            } else {
                stringResource(R.string.not_synced_yet)
            }
            // A sync that worked can still have something to say, e.g. that the album was not listed completely.
            detail = album.syncMessage ?: nextSyncText(context, album, now)
        }
    }
    Box(modifier.fillMaxWidth()) {
        Row(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.surfaceContainer)
                .padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp)
                .heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(if (failed) R.drawable.ic_error else R.drawable.ic_sync), contentDescription = null,
                tint = if (failed) c.error else c.primary, modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = if (failed) c.error else c.onSurface)
                if (detail != null) {
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
                if (running) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(end = 6.dp))
                }
            }
            if (!running) {
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = onSync, modifier = Modifier.focusRing(RoundedCornerShape(50))) {
                    Text(stringResource(R.string.sync_now))
                }
            }
        }
    }
}

/** "Next sync around 22:40" (with the weekday if not today), "Next sync soon", or that it syncs only on request. */
internal fun nextSyncText(context: android.content.Context, album: AlbumEntity, now: Long): String {
    if (album.syncIntervalHours <= 0) return context.getString(R.string.sync_manual_only)
    val next = album.lastSyncAt + album.syncIntervalHours * 3_600_000L
    if (album.lastSyncAt <= 0 || next <= now + 60_000) return context.getString(R.string.next_sync_soon)
    val flags = DateUtils.FORMAT_SHOW_TIME or (if (DateUtils.isToday(next)) 0 else DateUtils.FORMAT_SHOW_WEEKDAY)
    return context.getString(R.string.next_sync_at, DateUtils.formatDateTime(context, next, flags))
}

@Composable
private fun PhotoCell(row: PlayRow, rounded: Boolean, focusRequester: FocusRequester?, onClick: () -> Unit) {
    val shape = RoundedCornerShape(if (rounded) 6.dp else 0.dp)
    val thumb by rememberThumbnail(row.media.localPath, row.media.isVideo)
    var mod = Modifier.fillMaxWidth().aspectRatio(1f)
    if (focusRequester != null) mod = mod.focusRequester(focusRequester)
    val name = displayName(row) ?: stringResource(if (row.media.isVideo) R.string.video else R.string.photo)
    val videoLabel = stringResource(R.string.video)
    Box(
        mod.focusRing(RoundedCornerShape(6.dp)).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .semantics { contentDescription = name }
            .clickable(onClick = onClick),
    ) {
        thumb?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        if (row.media.isVideo) {
            Icon(
                painterResource(R.drawable.ic_play_circle), contentDescription = videoLabel, tint = Color.White,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp),
            )
        }
    }
}

/** One photo, full screen, with the choice to show only it on the frame or to start the slideshow there. */
@Composable
fun PhotoViewerScreen(albumId: Long, mediaId: Long, onBack: () -> Unit) {
    val app = LocalApp.current
    val play = LocalPlay.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val data = rememberAlbumPhotos(albumId)
    var currentId by rememberSaveable { mutableLongStateOf(mediaId) }
    val photos = data?.photos.orEmpty()
    val index = photos.indexOfFirst { it.media.id == currentId }
    val row = photos.getOrNull(index)
    val wide = isWide()
    val pinFocus = remember { FocusRequester() }

    // White status bar icons on the black background while the viewer is open.
    val view = LocalView.current
    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val wasLight = controller?.isAppearanceLightStatusBars
        controller?.isAppearanceLightStatusBars = false
        onDispose { if (wasLight != null) controller.isAppearanceLightStatusBars = wasLight }
    }
    LaunchedEffect(row != null) { if (row != null) runCatching { pinFocus.requestFocus() } }

    fun go(delta: Int) {
        photos.getOrNull(index + delta)?.let { currentId = it.media.id }
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color.Black).pointerInput(index, photos.size) {
            var dx = 0f
            detectHorizontalDragGestures(
                onDragStart = { dx = 0f },
                onDragEnd = { if (dx < -80.dp.toPx()) go(1) else if (dx > 80.dp.toPx()) go(-1) },
                onHorizontalDrag = { _, amount -> dx += amount },
            )
        },
    ) {
        val minEdge = with(LocalDensity.current) { minOf(maxWidth, maxHeight).roundToPx() }
        if (row != null) {
            val image by rememberFullImage(row.media.localPath, row.media.isVideo, minEdge)
            image?.let { Image(it, contentDescription = row.media.title, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
            if (row.media.isVideo) {
                Icon(painterResource(R.drawable.ic_play_circle), contentDescription = stringResource(R.string.video), tint = Color.White.copy(alpha = 0.9f),
                    modifier = Modifier.align(Alignment.Center).size(72.dp))
            }
        }

        // Top bar
        Row(
            Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent)))
                .statusBarsPadding().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.focusRing(RoundedCornerShape(50)),
                colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White)) {
                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
            }
            if (row != null) {
                val date = Date(row.date)
                Column(Modifier.padding(start = 4.dp)) {
                    Text(DateFormat.getDateInstance(DateFormat.FULL).format(date), color = Color.White, style = MaterialTheme.typography.titleMedium)
                    Text(
                        listOfNotNull(
                            android.text.format.DateFormat.getTimeFormat(context).format(date),
                            row.albumName,
                            displayName(row),
                        ).joinToString(" · "),
                        color = Color.White.copy(alpha = 0.75f),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (wide && row != null) {
            val navColors = IconButtonDefaults.iconButtonColors(containerColor = Color.Black.copy(alpha = 0.4f), contentColor = Color.White,
                disabledContainerColor = Color.Transparent, disabledContentColor = Color.Transparent)
            IconButton(onClick = { go(-1) }, enabled = index > 0, colors = navColors,
                modifier = Modifier.align(Alignment.CenterStart).padding(16.dp).focusRing(RoundedCornerShape(50))) {
                Icon(painterResource(R.drawable.ic_skip_previous), contentDescription = stringResource(R.string.previous_photo))
            }
            IconButton(onClick = { go(1) }, enabled = index < photos.size - 1, colors = navColors,
                modifier = Modifier.align(Alignment.CenterEnd).padding(16.dp).focusRing(RoundedCornerShape(50))) {
                Icon(painterResource(R.drawable.ic_skip_next), contentDescription = stringResource(R.string.next_photo))
            }
        }

        if (row != null) {
            val id = row.media.id
            val buttons: @Composable () -> Unit = {
                Button(
                    onClick = {
                        scope.launch {
                            app.settings.update { it.copy(currentAlbumId = albumId, currentSiteId = 0, pinnedMediaId = 0) }
                            play.play(id)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White.copy(alpha = 0.16f), contentColor = Color.White),
                    modifier = Modifier.focusRing(RoundedCornerShape(50)),
                ) {
                    Icon(painterResource(R.drawable.ic_play_arrow), contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.start_here))
                }
                Button(
                    onClick = {
                        scope.launch {
                            app.settings.update { it.copy(currentAlbumId = albumId, currentSiteId = 0, pinnedMediaId = id) }
                            play.play(0)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD6E3FF), contentColor = Color(0xFF001B3E)),
                    modifier = Modifier.focusRequester(pinFocus).focusRing(RoundedCornerShape(50)),
                ) {
                    Icon(painterResource(R.drawable.ic_push_pin), contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.show_only_this))
                }
            }
            val bar = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f))))
                .navigationBarsPadding().padding(horizontal = 16.dp, vertical = 20.dp)
            // Side by side where there is room, stacked on phones.
            if (wide) {
                Row(bar, horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically) { buttons() }
            } else {
                Column(bar, verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) { buttons() }
            }
        }
    }
}

/** A readable name for a photo: its title, else the last part of its source address. */
private fun displayName(row: PlayRow): String? {
    row.media.title?.takeIf { it.isNotBlank() && !it.startsWith("http") }?.let { return it }
    val tail = row.media.remoteId.substringBefore('?').trimEnd('/').substringAfterLast('/')
    return tail.takeIf { it.isNotBlank() && it.length <= 60 && '.' in it }
}
