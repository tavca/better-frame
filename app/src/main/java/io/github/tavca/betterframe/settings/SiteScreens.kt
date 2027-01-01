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
import io.github.tavca.betterframe.web.LocalFiles
import io.github.tavca.betterframe.web.WebsiteActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** "calendar.example.com" becomes "https://calendar.example.com"; null if it is no web address. */
fun webAddress(input: String): String? {
    val text = input.trim()
    if (text.isEmpty() || text.any(Char::isWhitespace)) return null
    val url = if ("://" in text) text else "https://$text"
    return url.takeIf { WebsiteActivity.originOf(it) != null }
}

private fun siteSummary(context: Context, site: SiteEntity): String = when (site.kind) {
    SiteKind.WEB -> site.address
    SiteKind.LOCAL -> context.getString(if (site.settings.folder) R.string.site_local_folder else R.string.site_local_file)
}

/** One website: open it, change it or delete it. */
@Composable
fun SiteScreen(id: Long, nav: NavHostController, onBack: () -> Unit) {
    val app = LocalApp.current
    val play = LocalPlay.current
    val session = LocalSession.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val (s, _) = rememberSettings()
    val site by remember(id) { app.db.sites().observe(id) }.collectAsStateWithLifecycle(initialValue = null)
    var confirmDelete by remember { mutableStateOf(false) }
    val first = rememberInitialFocus()
    val current = site

    PrefScaffold(current?.name.orEmpty(), onBack) {
        if (current == null) return@PrefScaffold
        item { InfoText(siteSummary(context, current)) }
        item {
            NavRow(stringResource(R.string.open_website), null, R.drawable.ic_play_arrow, focusRequester = first) {
                scope.launch {
                    app.settings.update { it.copy(currentSiteId = id) }
                    play.play(0)
                }
            }
        }
        item { NavRow(stringResource(R.string.edit_website), null, R.drawable.ic_edit) { nav.navigate("siteEdit/$id") } }
        item {
            NavRow(stringResource(R.string.delete_website), null, R.drawable.ic_delete) { session.whenUnlocked(s) { confirmDelete = true } }
        }
    }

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
                        WebsiteActivity.iconFile(app, id).delete()
                    }
                    onBack()
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private enum class Source(val label: Int) { WEB(R.string.source_address), FILE(R.string.source_file), FOLDER(R.string.source_folder) }

private val ConfigSaver = Saver<SiteConfig, String>(save = { it.encode() }, restore = { SiteConfig.decode(it) })

/** Adds a website (id 0) or changes one. */
@Composable
fun SiteEditor(id: Long, onBack: () -> Unit) {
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
    var config by rememberSaveable(stateSaver = ConfigSaver) { mutableStateOf(SiteConfig()) }
    var error by remember { mutableStateOf<Int?>(null) }
    val first = rememberInitialFocus()

    LaunchedEffect(id) {
        if (loaded) return@LaunchedEffect
        val site = app.db.sites().get(id) ?: return@LaunchedEffect
        name = site.name
        config = site.settings
        source = when {
            site.kind == SiteKind.WEB -> Source.WEB
            config.folder -> Source.FOLDER
            else -> Source.FILE
        }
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
            val cfg = config.copy(folder = source == Source.FOLDER, startPage = config.startPage.trim()).encode()
            val kind = if (source == Source.WEB) SiteKind.WEB else SiteKind.LOCAL
            val old = if (id != 0L) app.db.sites().get(id) else null
            if (old == null) app.db.sites().insert(SiteEntity(name = finalName, kind = kind, address = url, config = cfg))
            else app.db.sites().update(old.copy(name = finalName, kind = kind, address = url, config = cfg))
            withContext(Dispatchers.Main) { onBack() }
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
            TextInput(config.startPage, stringResource(R.string.start_page)) { config = config.copy(startPage = it) }
        }
        item { TextInput(name, stringResource(R.string.name), Modifier.focusRing(RoundedCornerShape(4.dp))) { name = it } }

        item { SectionHeader(stringResource(R.string.section_exits)) }
        item { SwitchRow(stringResource(R.string.exit_by_button), null, config.exitButton) { config = config.copy(exitButton = it) } }
        if (config.exitButton) item {
            ChoiceRow(stringResource(R.string.position), OverlayPosition.entries, config.buttonPosition, { stringResource(it.label) }) {
                config = config.copy(buttonPosition = it)
            }
        }
        item { SwitchRow(stringResource(R.string.exit_by_long_press), null, config.exitLongPress) { config = config.copy(exitLongPress = it) } }
        item { SwitchRow(stringResource(R.string.exit_by_ok), null, config.exitHoldOk) { config = config.copy(exitHoldOk = it) } }
        item { SwitchRow(stringResource(R.string.exit_by_back), stringResource(R.string.exit_by_back_summary), config.exitBack) { config = config.copy(exitBack = it) } }
        item { SwitchRow(stringResource(R.string.exit_by_script), "betterFrame.exit()", config.exitScript) { config = config.copy(exitScript = it) } }
        if (!config.hasExit) item {
            Text(stringResource(R.string.no_exit_warning), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
        }
        item { InfoText(stringResource(R.string.safety_exit_info)) }

        item { SectionHeader(stringResource(R.string.section_functions)) }
        item { InfoText(stringResource(R.string.functions_info)) }
        item { SwitchRow(stringResource(R.string.allow_control), stringResource(R.string.allow_control_summary), config.allowControl) { config = config.copy(allowControl = it) } }
        item { SwitchRow(stringResource(R.string.allow_brightness), null, config.allowBrightness) { config = config.copy(allowBrightness = it) } }
        item { SwitchRow(stringResource(R.string.allow_screen), stringResource(R.string.allow_screen_summary), config.allowScreen) { config = config.copy(allowScreen = it) } }
        item { SwitchRow(stringResource(R.string.allow_sound), null, config.allowSound) { config = config.copy(allowSound = it) } }
        item { SwitchRow(stringResource(R.string.allow_device), stringResource(R.string.allow_device_summary), config.allowDeviceInfo) { config = config.copy(allowDeviceInfo = it) } }
        item { SwitchRow(stringResource(R.string.allow_orientation), null, config.allowOrientation) { config = config.copy(allowOrientation = it) } }

        item { SectionHeader(stringResource(R.string.section_script)) }
        item {
            SwitchRow(stringResource(R.string.own_script), stringResource(R.string.own_script_summary), config.scriptEnabled) { config = config.copy(scriptEnabled = it) }
        }
        if (config.scriptEnabled) item {
            OutlinedTextField(
                value = config.script,
                onValueChange = { session.input(); config = config.copy(script = it) },
                label = { Text("JavaScript") },
                textStyle = TextStyle(fontFamily = FontFamily.Monospace),
                minLines = 5,
                maxLines = 16,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            )
        }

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
