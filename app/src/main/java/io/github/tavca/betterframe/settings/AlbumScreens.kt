package io.github.tavca.betterframe.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import io.github.tavca.betterframe.R
import io.github.tavca.betterframe.data.AlbumConfig
import io.github.tavca.betterframe.data.AlbumEntity
import io.github.tavca.betterframe.data.AlbumType
import io.github.tavca.betterframe.data.MetaMemberEntity
import io.github.tavca.betterframe.data.SyncState
import io.github.tavca.betterframe.data.VideoMode
import io.github.tavca.betterframe.sources.LocalSource
import io.github.tavca.betterframe.sources.MediaSource
import io.github.tavca.betterframe.sync.SyncScheduler
import io.github.tavca.betterframe.util.SecretBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat

@Composable
fun AddAlbumScreen(nav: NavHostController, onBack: () -> Unit) {
    val first = rememberInitialFocus()
    PrefScaffold(stringResource(R.string.add), onBack) {
        item { SectionHeader(stringResource(R.string.where_are_photos)) }
        AlbumType.entries.filter { it != AlbumType.META }.forEachIndexed { i, type ->
            item {
                NavRow(stringResource(type.label), stringResource(type.description), albumTypeIcon(type), focusRequester = if (i == 0) first else null) {
                    nav.navigate("edit/$type/0") { popUpTo("add") { inclusive = true } }
                }
            }
        }
        item { SectionHeader(stringResource(R.string.section_combine)) }
        item {
            NavRow(stringResource(R.string.type_meta), stringResource(R.string.meta_album_summary), albumTypeIcon(AlbumType.META)) {
                nav.navigate("edit/${AlbumType.META}/0") { popUpTo("add") { inclusive = true } }
            }
        }
        item { SectionHeader(stringResource(R.string.section_websites)) }
        item {
            NavRow(stringResource(R.string.website), stringResource(R.string.website_description), R.drawable.ic_globe) {
                nav.navigate("siteEdit/0") { popUpTo("add") { inclusive = true } }
            }
        }
    }
}

private val syncIntervals = listOf(1, 3, 6, 12, 24, 0)
@Composable
private fun intervalLabel(h: Int) = when (h) {
    0 -> stringResource(R.string.interval_manual)
    1 -> stringResource(R.string.interval_hourly)
    24 -> stringResource(R.string.interval_daily)
    else -> pluralStringResource(R.plurals.interval_hours, h, h)
}

private fun urlHint(type: AlbumType) = when (type) {
    AlbumType.GOOGLE_PHOTOS -> "https://photos.app.goo.gl/…"
    AlbumType.ICLOUD -> "https://photos.icloud.com/shared/album/…"
    AlbumType.WEBDAV -> "https://cloud.example.com/remote.php/dav/files/me/Photos/"
    AlbumType.JSON -> "https://example.com/photos.json"
    AlbumType.RSS -> "https://example.com/feed.xml"
    else -> ""
}

@Composable
private fun urlHelp(type: AlbumType) = when (type) {
    AlbumType.GOOGLE_PHOTOS -> stringResource(R.string.url_help_google_photos)
    AlbumType.ICLOUD -> stringResource(R.string.url_help_icloud)
    AlbumType.WEBDAV -> stringResource(R.string.url_help_webdav)
    AlbumType.JSON -> stringResource(R.string.url_help_json)
    AlbumType.RSS -> stringResource(R.string.url_help_rss)
    else -> ""
}

/** Editor for all album types that have a source (everything but meta albums). */
@Composable
fun AlbumEditor(type: AlbumType, id: Long, onBack: () -> Unit) {
    val session = LocalSession.current
    val app = LocalApp.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var loaded by rememberSaveable { mutableStateOf(id == 0L) }
    var name by rememberSaveable { mutableStateOf("") }
    var url by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var storedSecret by rememberSaveable { mutableStateOf("") }
    var treeUri by rememberSaveable { mutableStateOf("") }
    var bucketId by rememberSaveable { mutableStateOf("") }
    var bucketName by rememberSaveable { mutableStateOf("") }
    var recursive by rememberSaveable { mutableStateOf(true) }
    var videoMode by rememberSaveable { mutableStateOf(VideoMode.INHERIT) }
    var interval by rememberSaveable { mutableStateOf(if (type == AlbumType.LOCAL) 3 else 6) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var bucketChoices by remember { mutableStateOf<List<LocalSource.Companion.Bucket>?>(null) }
    var existing by remember { mutableStateOf<AlbumEntity?>(null) }

    LaunchedEffect(id) {
        if (id != 0L) {
            val a = app.db.albums().get(id) ?: return@LaunchedEffect
            existing = a
            if (!loaded) {
                val c = MediaSource.config(a)
                name = a.name; url = c.url; username = c.username; storedSecret = c.secret
                treeUri = c.treeUri; bucketId = c.bucketId; bucketName = c.bucketName; recursive = c.recursive
                videoMode = a.videoMode; interval = a.syncIntervalHours
                loaded = true
            }
        }
    }

    fun config() = AlbumConfig(
        url = url.trim(),
        username = username.trim(),
        secret = if (password.isNotEmpty()) SecretBox.encrypt(password) else storedSecret,
        treeUri = treeUri,
        bucketId = bucketId,
        bucketName = bucketName,
        recursive = recursive,
    )

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            treeUri = uri.toString()
            bucketId = ""; bucketName = ""
            if (name.isBlank()) name = DocumentsContract.getTreeDocumentId(uri).substringAfterLast(':').substringAfterLast('/').ifBlank { context.getString(R.string.type_local) }
        }
    }
    val permissions = if (Build.VERSION.SDK_INT >= 33) {
        arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    } else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it }) {
            scope.launch { bucketChoices = withContext(Dispatchers.IO) { LocalSource.buckets(context) } }
        } else error = context.getString(R.string.permission_denied_hint)
    }

    val first = rememberInitialFocus()
    PrefScaffold(if (id == 0L) stringResource(R.string.new_album_title, stringResource(type.label)) else stringResource(R.string.edit_album), onBack) {
        item { SectionHeader(stringResource(type.label)) }
        if (type == AlbumType.LOCAL) {
            item {
                val chosen = when {
                    treeUri.isNotEmpty() -> Uri.parse(treeUri).let { DocumentsContract.getTreeDocumentId(it) }
                    bucketId.isNotEmpty() -> stringResource(R.string.gallery_folder, bucketName)
                    else -> stringResource(R.string.no_folder)
                }
                PrefRow(stringResource(R.string.folder), chosen)
            }
            item {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = {
                            try {
                                folderPicker.launch(null)
                            } catch (e: ActivityNotFoundException) {
                                error = context.getString(R.string.no_folder_picker)
                            }
                        },
                        modifier = Modifier.focusRequester(first).focusRing(RoundedCornerShape(50)),
                    ) { Text(stringResource(R.string.choose_folder)) }
                    OutlinedButton(onClick = { permissionLauncher.launch(permissions) }, modifier = Modifier.focusRing(RoundedCornerShape(50))) {
                        Text(stringResource(R.string.choose_from_gallery))
                    }
                }
            }
            item { SwitchRow(stringResource(R.string.include_subfolders), null, recursive) { recursive = it } }
        } else {
            item {
                OutlinedTextField(
                    value = url,
                    onValueChange = { session.input(); url = it; testResult = null },
                    label = { Text(stringResource(if (type == AlbumType.WEBDAV) R.string.folder_address else R.string.link)) },
                    placeholder = { Text(urlHint(type)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).focusRequester(first),
                )
            }
            item { InfoText(urlHelp(type)) }
            if (type == AlbumType.WEBDAV) {
                item {
                    OutlinedTextField(
                        value = username, onValueChange = { session.input(); username = it }, label = { Text(stringResource(R.string.user_name)) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                item {
                    OutlinedTextField(
                        value = password, onValueChange = { session.input(); password = it },
                        label = { Text(stringResource(R.string.password)) },
                        placeholder = { if (storedSecret.isNotEmpty()) Text(stringResource(R.string.unchanged)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                item { SwitchRow(stringResource(R.string.include_subfolders), null, recursive) { recursive = it } }
            }
        }
        item {
            OutlinedTextField(
                value = name, onValueChange = { session.input(); name = it }, label = { Text(stringResource(R.string.album_name)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
        item { SectionHeader(stringResource(R.string.section_options)) }
        item { ChoiceRow(stringResource(R.string.videos), VideoMode.entries, videoMode, { stringResource(it.label) }) { videoMode = it } }
        item { ChoiceRow(stringResource(R.string.check_for_new), syncIntervals, interval, { intervalLabel(it) }) { interval = it } }

        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    enabled = !testing,
                    modifier = Modifier.focusRing(RoundedCornerShape(50)),
                    onClick = {
                        testing = true; testResult = null; error = null
                        scope.launch {
                            try {
                                val source = MediaSource.create(type, config(), app.sync.sourceContext())
                                val items = source.list()
                                val videos = items.count { it.isVideo }
                                val res = context.resources
                                val nf = NumberFormat.getIntegerInstance()
                                testResult = res.getString(
                                    R.string.test_found,
                                    res.getQuantityString(R.plurals.count_photos, items.size - videos, nf.format(items.size - videos)),
                                    res.getQuantityString(R.plurals.count_videos, videos, nf.format(videos)),
                                ) + source.warning?.takeIf { items.isNotEmpty() }?.let { "\n$it" }.orEmpty()
                                if (name.isBlank()) source.suggestedName?.let { name = it }
                            } catch (e: Exception) {
                                error = e.message ?: e.javaClass.simpleName
                            } finally {
                                testing = false
                            }
                        }
                    },
                ) { Text(stringResource(R.string.test)) }
                Button(
                    modifier = Modifier.focusRing(RoundedCornerShape(50)),
                    onClick = {
                        error = validate(type, url, treeUri, bucketId)?.let { context.getString(it) }
                        if (error != null) return@Button
                        scope.launch {
                            val cfg = MediaSource.json.encodeToString(AlbumConfig.serializer(), config())
                            val finalName = name.trim().ifBlank { defaultName(context.getString(type.label), url) }
                            val prefs = app.settings.current()
                            val album = existing?.copy(name = finalName, config = cfg, videoMode = videoMode, syncIntervalHours = interval)
                                ?: AlbumEntity(name = finalName, type = type, config = cfg, videoMode = videoMode, syncIntervalHours = interval)
                            val saved = if (album.id == 0L) album.copy(id = app.db.albums().insert(album)) else album.also { app.db.albums().update(it) }
                            SyncScheduler.schedule(app, saved, prefs)
                            SyncScheduler.syncNow(app, saved, prefs)
                            if (prefs.currentAlbumId == 0L) app.settings.update { it.copy(currentAlbumId = saved.id) }
                            withContext(Dispatchers.Main) { onBack() }
                        }
                    },
                ) { Text(stringResource(R.string.save)) }
                if (testing) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
            }
        }
        testResult?.let { item { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 16.dp)) } }
        error?.let { item { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp)) } }
    }

    bucketChoices?.let { buckets ->
        if (buckets.isEmpty()) {
            AlertDialog(
                onDismissRequest = { bucketChoices = null },
                title = { Text(stringResource(R.string.no_folders_title)) },
                text = { Text(stringResource(R.string.no_folders_body)) },
                confirmButton = { TextButton(onClick = { bucketChoices = null }) { Text(stringResource(R.string.ok)) } },
            )
        } else {
            ChoiceDialog(stringResource(R.string.choose_a_folder), buckets, buckets.firstOrNull { it.id == bucketId }, { "${it.name} (${it.count})" },
                onDismiss = { bucketChoices = null }) { b ->
                bucketId = b.id; bucketName = b.name; treeUri = ""
                if (name.isBlank()) name = b.name
                bucketChoices = null
            }
        }
    }
}

private fun validate(type: AlbumType, url: String, treeUri: String, bucketId: String): Int? = when {
    type == AlbumType.LOCAL && treeUri.isEmpty() && bucketId.isEmpty() -> R.string.error_choose_folder
    type != AlbumType.LOCAL && !(url.trim().startsWith("http://") || url.trim().startsWith("https://")) -> R.string.error_link
    else -> null
}

private fun defaultName(typeLabel: String, url: String): String =
    runCatching { Uri.parse(url.trim()).host }.getOrNull()?.let { "$typeLabel ($it)" } ?: typeLabel

@Composable
fun MetaAlbumEditor(id: Long, onBack: () -> Unit) {
    val session = LocalSession.current
    val app = LocalApp.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf("") }
    val selected = remember { mutableStateListOf<Long>() }
    val weights = remember { mutableStateOf(mapOf<Long, Float>()) }
    var all by remember { mutableStateOf<List<AlbumEntity>>(emptyList()) }
    var existing by remember { mutableStateOf<AlbumEntity?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val first = rememberInitialFocus()

    LaunchedEffect(id) {
        all = app.db.albums().all().filter { it.type != AlbumType.META }
        if (id != 0L) {
            existing = app.db.albums().get(id)
            if (name.isEmpty()) name = existing?.name.orEmpty()
            val members = app.db.albums().members(id)
            if (selected.isEmpty()) selected.addAll(members.map { it.albumId })
            weights.value = members.associate { it.albumId to it.weight }
        }
    }

    PrefScaffold(stringResource(if (id == 0L) R.string.new_meta_album else R.string.edit_meta_album), onBack) {
        item {
            OutlinedTextField(
                value = name, onValueChange = { session.input(); name = it }, label = { Text(stringResource(R.string.name)) }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp).focusRequester(first),
            )
        }
        item { SectionHeader(stringResource(R.string.albums_to_combine)) }
        if (all.isEmpty()) item { InfoText(stringResource(R.string.add_albums_first)) }
        all.forEach { album ->
            item(key = album.id) {
                val checked = album.id in selected
                Column {
                    PrefRow(album.name, stringResource(album.type.label), onClick = {
                        if (checked) selected.remove(album.id) else selected.add(album.id)
                    }) { Checkbox(checked = checked, onCheckedChange = null) }
                    if (checked) {
                        val w = weights.value[album.id] ?: 1f
                        ChoiceRow("  " + stringResource(R.string.share_of, album.name), listOf(0.25f, 0.5f, 1f, 2f, 3f, 5f), w,
                            { weightLabel(it) }) { v -> weights.value = weights.value + (album.id to v) }
                    }
                }
            }
        }
        item {
            InfoText(stringResource(R.string.weights_info))
        }
        item {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(modifier = Modifier.focusRing(RoundedCornerShape(50)), onClick = {
                    if (selected.isEmpty()) { error = context.getString(R.string.error_choose_album); return@Button }
                    scope.launch {
                        val finalName = name.trim().ifBlank { context.getString(R.string.type_meta) }
                        val album = existing?.copy(name = finalName) ?: AlbumEntity(name = finalName, type = AlbumType.META)
                        val metaId = if (album.id == 0L) app.db.albums().insert(album) else album.id.also { app.db.albums().update(album) }
                        app.db.albums().setMembers(metaId, selected.map { MetaMemberEntity(metaId, it, weights.value[it] ?: 1f) })
                        if (app.settings.current().currentAlbumId == 0L) app.settings.update { it.copy(currentAlbumId = metaId) }
                        withContext(Dispatchers.Main) { onBack() }
                    }
                }) { Text(stringResource(R.string.save)) }
            }
        }
        error?.let { item { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp)) } }
    }
}

/** Each photo of an album with weight 2 is twice as likely to be picked as a normal photo. */
@Composable
private fun weightLabel(w: Float) = when (w) {
    0.25f -> stringResource(R.string.weight_much_less)
    0.5f -> stringResource(R.string.weight_less)
    1f -> stringResource(R.string.weight_normal)
    else -> stringResource(R.string.weight_more, w.toInt())
}
