package io.github.tavca.betterframe.settings

import android.content.res.Configuration
import android.content.res.Resources
import android.net.Uri
import io.github.tavca.betterframe.data.SiteEntity
import io.github.tavca.betterframe.data.SiteKind
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import io.github.tavca.betterframe.R
import io.github.tavca.betterframe.data.AlbumSort
import io.github.tavca.betterframe.data.AlbumWithCount
import io.github.tavca.betterframe.data.SyncState
import java.text.NumberFormat

/** Sorts albums for the overview. */
fun sortAlbums(albums: List<AlbumWithCount>, sort: AlbumSort): List<AlbumWithCount> {
    val byName = compareBy<AlbumWithCount, String>(String.CASE_INSENSITIVE_ORDER) { it.album.name }
    return when (sort) {
        AlbumSort.UPDATED -> albums.sortedWith(compareByDescending<AlbumWithCount> { it.latest }.then(byName))
        AlbumSort.ADDED -> albums.sortedWith(compareByDescending<AlbumWithCount> { it.album.createdAt }.then(byName))
        AlbumSort.NAME -> albums.sortedWith(byName)
        AlbumSort.COUNT -> albums.sortedWith(compareByDescending<AlbumWithCount> { it.itemCount }.then(byName))
    }
}

/** One tile of the library: an album or a website. */
sealed interface LibraryItem {
    val key: String
    val name: String

    data class Album(val album: AlbumWithCount) : LibraryItem {
        override val key get() = "album${album.album.id}"
        override val name get() = album.album.name
    }

    data class Site(val site: SiteEntity) : LibraryItem {
        override val key get() = "site${site.id}"
        override val name get() = site.name
    }
}

/** Albums and websites in one order. A website has no photos: it counts as updated when it was added. */
fun sortLibrary(albums: List<AlbumWithCount>, sites: List<SiteEntity>, sort: AlbumSort): List<LibraryItem> {
    val items = albums.map { LibraryItem.Album(it) } + sites.map { LibraryItem.Site(it) }
    val byName = compareBy<LibraryItem, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
    fun newestFirst(key: (LibraryItem) -> Long) = items.sortedWith(compareByDescending<LibraryItem> { key(it) }.then(byName))
    return when (sort) {
        AlbumSort.UPDATED -> newestFirst { if (it is LibraryItem.Album) it.album.latest else (it as LibraryItem.Site).site.createdAt }
        AlbumSort.ADDED -> newestFirst { if (it is LibraryItem.Album) it.album.album.createdAt else (it as LibraryItem.Site).site.createdAt }
        AlbumSort.NAME -> items.sortedWith(byName)
        // Websites come after every album, also the empty ones.
        AlbumSort.COUNT -> newestFirst { if (it is LibraryItem.Album) it.album.itemCount.toLong() else -1L }
    }
}

/** "248 photos", "1,032 photos · 14 videos", "No photos yet" (null when there are no items, if [empty] is null). */
fun countText(res: Resources, items: Int, videos: Int, empty: String? = res.getString(R.string.no_photos_yet)): String? {
    val nf = NumberFormat.getIntegerInstance()
    val photos = items - videos
    val p = res.getQuantityString(R.plurals.count_photos, photos, nf.format(photos))
    val v = res.getQuantityString(R.plurals.count_videos, videos, nf.format(videos))
    return when {
        items == 0 -> empty
        videos == 0 -> p
        photos == 0 -> v
        else -> "$p · $v"
    }
}

fun countText(res: Resources, a: AlbumWithCount): String = countText(res, a.itemCount, a.videoCount)!!

@Composable
fun isTelevision(): Boolean =
    (LocalConfiguration.current.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION

@Composable
fun isWide(): Boolean = LocalConfiguration.current.screenWidthDp >= 600

/** The start screen of the menu: every album as a cover, with sorting, and a way to settings. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OverviewScreen(nav: NavHostController) {
    val app = LocalApp.current
    val play = LocalPlay.current
    val (s, update) = rememberSettings()
    val albums by remember { app.db.albums().observeWithCounts() }.collectAsStateWithLifecycle(initialValue = null)
    val sort = s?.albumSort ?: AlbumSort.UPDATED
    val sites by remember { app.db.sites().observeAll() }.collectAsStateWithLifecycle(initialValue = null)
    val sorted = remember(albums, sites, sort) {
        val a = albums
        val w = sites
        if (a == null || w == null) null else sortLibrary(a, w, sort)
    }
    val currentSite = s?.currentSiteId ?: 0L
    val currentId = if (currentSite == 0L) s?.currentAlbumId ?: 0L else 0L
    val resumable = s?.let { canResume(it, albums, sites) } == true
    val blocked = app.startGuard.blocked
    val resumeLabel = stringResource(if (currentSite != 0L) R.string.resume_website else R.string.resume_slideshow)
    val first = rememberInitialFocus()
    fun playing(item: LibraryItem) = when (item) {
        is LibraryItem.Album -> item.album.album.id == currentId
        is LibraryItem.Site -> item.site.id == currentSite
    }
    val focusKey = sorted?.let { list -> list.firstOrNull(::playing) ?: list.firstOrNull() }?.key
    val tv = isTelevision()
    val wide = isWide()
    val context = LocalContext.current
    val isHome = remember { isHomeEnabled(context) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    if (resumable) {
                        if (wide) {
                            FilledTonalButton(onClick = { play.play(0) }, modifier = Modifier.focusRing(RoundedCornerShape(50))) {
                                Icon(painterResource(R.drawable.ic_play_arrow), contentDescription = null)
                                Spacer(Modifier.size(8.dp))
                                Text(resumeLabel)
                            }
                        } else {
                            IconButton(onClick = { play.play(0) }, modifier = Modifier.focusRing(RoundedCornerShape(50))) {
                                Icon(painterResource(R.drawable.ic_play_arrow), contentDescription = resumeLabel)
                            }
                        }
                    }
                    // As the home screen, Better Frame is also the way to the other apps.
                    if (isHome) {
                        IconButton(onClick = { nav.navigate("apps") }, modifier = Modifier.focusRing(RoundedCornerShape(50))) {
                            Icon(painterResource(R.drawable.ic_apps), contentDescription = stringResource(R.string.apps))
                        }
                    }
                    IconButton(onClick = { nav.navigate("settings") }, modifier = Modifier.focusRing(RoundedCornerShape(50))) {
                        Icon(painterResource(R.drawable.ic_settings), contentDescription = stringResource(R.string.settings))
                    }
                },
            )
        },
    ) { padding ->
        val list = sorted ?: return@Scaffold
        val minCell: Dp = when {
            tv -> 180.dp
            wide -> 200.dp
            else -> 150.dp
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minCell),
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(if (tv) 20.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (tv) 20.dp else 12.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "update") {
                UpdateCard { nav.navigate("updates") }
            }
            if (blocked) item(span = { GridItemSpan(maxLineSpan) }, key = "safety") { SafetyCard() }
            if (list.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "welcome") { WelcomeCard() }
            item(span = { GridItemSpan(maxLineSpan) }, key = "library") { SectionHeader(stringResource(R.string.section_library)) }
            if (list.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "header") {
                SortChip(sort) { chosen -> update { it.copy(albumSort = chosen) } }
            }
            items(list, key = { it.key }) { item ->
                val focus = first.takeIf { item.key == focusKey }
                when (item) {
                    is LibraryItem.Album -> AlbumCard(item.album, playing(item), focus) { nav.navigate("album/${item.album.album.id}") }
                    is LibraryItem.Site -> SiteCard(item.site, playing(item), focus) { nav.navigate("site/${item.site.id}") }
                }
            }
            item(key = "add") {
                AddTile(stringResource(R.string.add), if (list.isEmpty()) first else null) { nav.navigate("add") }
            }
        }
    }
}

@Composable
private fun WelcomeCard() {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
    ) {
        Row(Modifier.padding(20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(
                Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_photo_frame), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary)
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.welcome_title), style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(R.string.welcome_body),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun SortChip(sort: AlbumSort, onSort: (AlbumSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.padding(bottom = 4.dp)) {
        OutlinedButton(
            onClick = { open = true },
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(start = 10.dp, end = 6.dp),
            modifier = Modifier.heightIn(min = 36.dp).focusRing(RoundedCornerShape(8.dp)),
        ) {
            Icon(painterResource(R.drawable.ic_sort), contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.size(8.dp))
            Text(stringResource(sort.label), color = MaterialTheme.colorScheme.onSurface)
            Icon(painterResource(R.drawable.ic_arrow_drop_down), contentDescription = stringResource(R.string.change_sorting), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.reportsInput()) {
            AlbumSort.entries.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(stringResource(option.label), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(option.description), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    leadingIcon = {
                        if (option == sort) Icon(painterResource(R.drawable.ic_check), contentDescription = stringResource(R.string.selected), tint = MaterialTheme.colorScheme.primary)
                        else Spacer(Modifier.size(24.dp))
                    },
                    onClick = { open = false; onSort(option) },
                )
            }
        }
    }
}

@Composable
private fun AlbumCard(a: AlbumWithCount, playing: Boolean, focusRequester: FocusRequester?, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    var mod = Modifier.fillMaxWidth()
    if (focusRequester != null) mod = mod.focusRequester(focusRequester)
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = mod.focusRing(shape).clip(shape).clickable(onClick = onClick),
    ) {
        Column {
            Box(Modifier.fillMaxWidth().aspectRatio(4f / 3f).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                Cover(a.coverPath, a.coverVideo)
                Box(
                    Modifier.padding(8.dp).size(28.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.6f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(albumTypeIcon(a.album.type)), contentDescription = stringResource(a.album.type.label), tint = Color.White,
                        modifier = Modifier.size(18.dp))
                }
                if (playing) NowPlaying(Modifier.align(Alignment.BottomStart))
            }
            Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 12.dp)) {
                Text(a.album.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                StatusLine(a)
            }
        }
    }
}

@Composable
private fun NowPlaying(modifier: Modifier) {
    Row(
        modifier.padding(8.dp).clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.primaryContainer).padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_play_arrow), contentDescription = null, modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onPrimaryContainer)
        Spacer(Modifier.size(4.dp))
        Text(stringResource(R.string.now_playing), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

/** Says why nothing started by itself. */
@Composable
private fun SafetyCard() {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.safety_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.safety_body), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** A website: its page icon once it has been opened, a globe until then. */
@Composable
private fun SiteCard(site: SiteEntity, playing: Boolean, focusRequester: FocusRequester?, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val icon = rememberSiteIcon(site)
    var mod = Modifier.fillMaxWidth()
    if (focusRequester != null) mod = mod.focusRequester(focusRequester)
    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = mod.focusRing(shape).clip(shape).clickable(onClick = onClick),
    ) {
        Column {
            Box(
                Modifier.fillMaxWidth().aspectRatio(4f / 3f).background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                if (icon != null) Image(icon, contentDescription = null, modifier = Modifier.size(64.dp))
                else Icon(painterResource(R.drawable.ic_globe), contentDescription = null, tint = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.size(40.dp))
                if (playing) NowPlaying(Modifier.align(Alignment.BottomStart))
            }
            Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 12.dp)) {
                Text(site.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (site.kind == SiteKind.WEB) Uri.parse(site.address).host.orEmpty() else stringResource(R.string.on_device),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun Cover(path: String?, isVideo: Boolean) {
    val thumb by rememberThumbnail(path, isVideo)
    val img = thumb
    if (img != null) {
        Image(img, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    } else {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_image), contentDescription = null, tint = MaterialTheme.colorScheme.outline,
                modifier = Modifier.size(40.dp))
        }
    }
}

@Composable
private fun StatusLine(a: AlbumWithCount) {
    val small = MaterialTheme.typography.bodyMedium
    Row(verticalAlignment = Alignment.CenterVertically) {
        when (a.album.syncState) {
            SyncState.RUNNING -> {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.size(6.dp))
                Text(stringResource(R.string.syncing), style = small, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            SyncState.ERROR -> {
                Icon(painterResource(R.drawable.ic_error), contentDescription = null, tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(4.dp))
                Text(stringResource(R.string.sync_failed), style = small, color = MaterialTheme.colorScheme.error, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            else -> Text(countText(LocalContext.current.resources, a), style = small, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun AddTile(label: String, focusRequester: FocusRequester?, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val dash = MaterialTheme.colorScheme.outlineVariant
    var mod = Modifier.fillMaxWidth().heightIn(min = 160.dp)
    if (focusRequester != null) mod = mod.focusRequester(focusRequester)
    Column(
        mod
            .focusRing(shape)
            .clip(shape)
            .drawBehind {
                val w = 2.dp.toPx()
                drawRoundRect(
                    dash,
                    topLeft = androidx.compose.ui.geometry.Offset(w / 2, w / 2),
                    size = androidx.compose.ui.geometry.Size(size.width - w, size.height - w),
                    cornerRadius = CornerRadius(16.dp.toPx()),
                    style = Stroke(width = w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))),
                )
            }
            .clickable(onClick = onClick)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    ) {
        Box(
            Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_add), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Text(label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    }
}
