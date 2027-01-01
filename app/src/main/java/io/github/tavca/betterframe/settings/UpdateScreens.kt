package io.github.tavca.betterframe.settings

import android.Manifest
import android.content.Context
import android.net.Uri
import android.os.Build
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tavca.betterframe.BuildConfig
import io.github.tavca.betterframe.R
import io.github.tavca.betterframe.data.UpdateMode
import io.github.tavca.betterframe.update.AvailableUpdate
import io.github.tavca.betterframe.update.UpdateNotifier
import io.github.tavca.betterframe.update.UpdatePhase
import io.github.tavca.betterframe.update.UpdateRecord
import io.github.tavca.betterframe.update.UpdateScheduler
import kotlinx.coroutines.launch

private const val AUTO_CHECK_AFTER_MS = 60 * 60 * 1000L

/** The updater's stored record and current phase, for screens. */
@Composable
fun rememberUpdateState(): Pair<UpdateRecord?, UpdatePhase> {
    val app = LocalApp.current
    val record by remember { app.updater.record }.collectAsStateWithLifecycle(initialValue = null)
    val phase by app.updater.phase.collectAsStateWithLifecycle()
    return record to phase
}

fun UpdatePhase.busy() =
    this is UpdatePhase.Checking || this is UpdatePhase.Downloading || this is UpdatePhase.Verifying || this is UpdatePhase.Installing

/** Summary for the "Updates" row in settings. */
@Composable
fun updatesSummary(mode: UpdateMode?): String {
    val (record, phase) = rememberUpdateState()
    return when {
        phase is UpdatePhase.Downloading -> stringResource(R.string.updates_summary_downloading, phase.percent)
        record?.available != null -> stringResource(R.string.updates_summary_available, record.available.version)
        mode == UpdateMode.OFF -> stringResource(R.string.updates_summary_off)
        else -> stringResource(R.string.updates_summary_up_to_date, BuildConfig.VERSION_NAME)
    }
}

/** Asks for the notification permission (Android 13+) once per screen visit, if updates may notify. */
@Composable
private fun AskForNotifications(mode: UpdateMode?) {
    if (Build.VERSION.SDK_INT < 33 || mode == null || mode == UpdateMode.OFF) return
    val context = LocalContext.current
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(mode) {
        if (!asked && !UpdateNotifier.canNotify(context)) {
            asked = true
            runCatching { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdatesScreen(onBack: () -> Unit) {
    val app = LocalApp.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val (s, _) = rememberSettings()
    val (record, phase) = rememberUpdateState()
    val first = rememberInitialFocus()

    AskForNotifications(s?.updateMode)
    // Opening the screen checks, unless that happened a moment ago.
    LaunchedEffect(record != null) {
        val r = record ?: return@LaunchedEffect
        if (!phase.busy() && System.currentTimeMillis() - r.lastCheck > AUTO_CHECK_AFTER_MS) {
            runCatching { app.updater.check() }
        }
    }
    val check: () -> Unit = { scope.launch { runCatching { app.updater.check() } } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.updates)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
                    }
                },
                actions = { ReturnRing() },
            )
        },
    ) { padding ->
        val r = record ?: return@Scaffold
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            val twoColumns = maxWidth >= 720.dp && r.available != null && r.available.notes.isNotBlank()
            val hero: @Composable () -> Unit = {
                UpdateHero(r, phase, showNotes = !twoColumns, focusRequester = first, onCheck = check)
            }
            val rows: @Composable () -> Unit = {
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(24.dp)) {
                    Column(Modifier.padding(4.dp)) {
                        PrefRow(
                            stringResource(R.string.update_check_now),
                            if (r.lastCheck > 0) stringResource(R.string.update_last_checked, formatWhen(context, r.lastCheck))
                            else stringResource(R.string.update_not_checked),
                            icon = R.drawable.ic_refresh,
                            enabled = !phase.busy(),
                            onClick = check,
                        )
                        if (s != null) {
                            ChoiceRow(
                                stringResource(R.string.update_mode), UpdateMode.entries, s.updateMode,
                                { stringResource(it.label) }, { stringResource(it.description) },
                                icon = R.drawable.ic_autorenew,
                            ) { v ->
                                scope.launch {
                                    app.settings.update { it.copy(updateMode = v) }
                                    UpdateScheduler.schedule(app, app.settings.current())
                                }
                            }
                        }
                    }
                }
            }
            val info: @Composable () -> Unit = {
                InfoText(stringResource(R.string.update_source_info, sourceName()))
            }
            if (twoColumns) {
                Row(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        hero(); rows(); info()
                    }
                    Column(Modifier.weight(1f)) { ReleaseNotes(r.available!!, large = true) }
                }
            } else {
                Column(
                    Modifier.widthIn(max = 760.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 48.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    hero(); rows(); info()
                }
            }
        }
    }
}

@Composable
private fun UpdateHero(r: UpdateRecord, phase: UpdatePhase, showNotes: Boolean, focusRequester: FocusRequester, onCheck: () -> Unit) {
    val app = LocalApp.current
    val context = LocalContext.current
    val update = r.available
    val okColors = MaterialTheme.colorScheme.let {
        if (it.surface.luminance() > 0.5f) Color(0xFFC3EFC0) to Color(0xFF0A3912) else Color(0xFF1F5124) to Color(0xFFC3EFC0)
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(28.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 20.dp)) {
            val (icon, colors) = when {
                phase is UpdatePhase.Failed -> R.drawable.ic_error to (MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer)
                phase is UpdatePhase.Downloading -> R.drawable.ic_download to (MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer)
                update != null || phase.busy() -> R.drawable.ic_system_update to (MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer)
                else -> R.drawable.ic_check_circle to okColors
            }
            Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)).background(colors.first),
                contentAlignment = Alignment.Center,
            ) { Icon(painterResource(icon), contentDescription = null, tint = colors.second, modifier = Modifier.size(32.dp)) }
            Spacer(Modifier.height(14.dp))

            val title: String
            val sub: String?
            when (phase) {
                is UpdatePhase.Checking -> { title = stringResource(R.string.update_checking); sub = null }
                is UpdatePhase.Downloading -> {
                    title = stringResource(R.string.update_downloading_title, update?.version ?: "")
                    sub = stringResource(R.string.update_downloading_hint)
                }
                is UpdatePhase.Verifying -> { title = stringResource(R.string.update_verifying); sub = null }
                is UpdatePhase.Installing -> { title = stringResource(R.string.update_installing); sub = stringResource(R.string.update_installing_hint) }
                is UpdatePhase.Failed -> {
                    title = stringResource(R.string.update_failed_title)
                    sub = if (phase.detail != null) stringResource(phase.message, phase.detail) else stringResource(phase.message)
                }
                is UpdatePhase.Idle -> if (update != null) {
                    title = stringResource(if (r.downloadedPath != null) R.string.update_ready_title else R.string.update_card_title, update.version)
                    sub = if (update.apkSize > 0 && r.downloadedPath == null) {
                        stringResource(R.string.update_you_have_size, BuildConfig.VERSION_NAME, Formatter.formatShortFileSize(context, update.apkSize))
                    } else stringResource(R.string.update_you_have, BuildConfig.VERSION_NAME)
                } else {
                    title = stringResource(R.string.update_up_to_date)
                    sub = if (r.lastCheck > 0) stringResource(R.string.update_version_checked, BuildConfig.VERSION_NAME, formatWhen(context, r.lastCheck))
                    else stringResource(R.string.version, BuildConfig.VERSION_NAME)
                }
            }
            Text(title, style = MaterialTheme.typography.headlineSmall)
            if (sub != null) {
                Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
            }

            when (phase) {
                is UpdatePhase.Downloading -> {
                    Spacer(Modifier.height(14.dp))
                    LinearProgressIndicator(progress = { phase.percent / 100f }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)))
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp)) {
                        Text(
                            stringResource(R.string.update_progress, Formatter.formatShortFileSize(context, phase.read), Formatter.formatShortFileSize(context, phase.total)),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                        )
                        Text("${phase.percent} %", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    BigButton(stringResource(R.string.cancel), R.drawable.ic_close, tonal = true, focusRequester) { app.updater.cancel() }
                }
                is UpdatePhase.Checking, is UpdatePhase.Verifying, is UpdatePhase.Installing -> {
                    Spacer(Modifier.height(14.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)))
                }
                is UpdatePhase.Failed -> {
                    Spacer(Modifier.height(16.dp))
                    BigButton(stringResource(R.string.update_try_again), R.drawable.ic_refresh, tonal = false, focusRequester) {
                        app.updater.clearError()
                        if (update != null) app.updater.startInstall() else onCheck()
                    }
                }
                is UpdatePhase.Idle -> if (update != null) {
                    if (showNotes && update.notes.isNotBlank()) {
                        Spacer(Modifier.height(14.dp))
                        ReleaseNotes(update, large = false)
                    }
                    Spacer(Modifier.height(16.dp))
                    BigButton(
                        stringResource(if (r.downloadedPath != null) R.string.update_install else R.string.update_download_install),
                        R.drawable.ic_download, tonal = false, focusRequester,
                    ) { app.updater.startInstall() }
                }
            }
        }
    }
}

@Composable
private fun BigButton(text: String, icon: Int, tonal: Boolean, focusRequester: FocusRequester, onClick: () -> Unit) {
    val mod = Modifier.fillMaxWidth().heightIn(min = 56.dp).focusRequester(focusRequester).focusRing(RoundedCornerShape(50))
    val content: @Composable () -> Unit = {
        Icon(painterResource(icon), contentDescription = null)
        Spacer(Modifier.size(8.dp))
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
    if (tonal) FilledTonalButton(onClick = onClick, modifier = mod) { content() }
    else Button(onClick = onClick, modifier = mod) { content() }
}

@Composable
private fun ReleaseNotes(update: AvailableUpdate, large: Boolean) {
    Surface(
        color = if (large) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(if (large) 24.dp else 16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = if (large) 24.dp else 16.dp, vertical = if (large) 20.dp else 12.dp)) {
            Text(
                if (large) stringResource(R.string.update_whats_new_in, update.version) else stringResource(R.string.update_whats_new),
                style = if (large) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                releaseNotesText(update.notes),
                style = if (large) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** A light rendering of the release text (Markdown): headings, bullet points, bold. */
fun releaseNotesText(markdown: String, maxChars: Int = 4000): AnnotatedString = buildAnnotatedString {
    val lines = markdown.take(maxChars).replace("\r", "").lines()
    var firstLine = true
    for (raw in lines) {
        val line = raw.trimEnd()
        if (line.isBlank()) continue
        if (!firstLine) append('\n')
        firstLine = false
        val trimmed = line.trimStart()
        when {
            trimmed.startsWith("#") -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { appendInline(trimmed.trimStart('#').trim(), bold = false) }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> { append("•  "); appendInline(trimmed.substring(2).trim()) }
            else -> appendInline(trimmed)
        }
    }
}

/** Appends text, showing **bold** and dropping `code` ticks and link targets. */
private fun AnnotatedString.Builder.appendInline(text: String, bold: Boolean = true) {
    val clean = text.replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1").replace("`", "")
    val parts = clean.split("**")
    parts.forEachIndexed { i, part ->
        if (bold && i % 2 == 1) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(part) } else append(part)
    }
}

/** "GitHub" for github.com, else the server's host name. */
fun sourceName(url: String = BuildConfig.UPDATE_URL): String {
    val host = runCatching { Uri.parse(url).host }.getOrNull().orEmpty()
    return if (host == "api.github.com" || host == "github.com") "GitHub" else host
}

/** "5 minutes ago", "2 days ago"; the time of day within the first minute. */
private fun formatWhen(context: Context, time: Long): String {
    val now = System.currentTimeMillis()
    return if (now - time < DateUtils.MINUTE_IN_MILLIS) DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_TIME)
    else DateUtils.getRelativeTimeSpanString(time, now, DateUtils.MINUTE_IN_MILLIS).toString()
}

/** The card above the albums when a new version is out. */
@Composable
fun UpdateCard(onOpen: () -> Unit) {
    if (!BuildConfig.SELF_UPDATE) return
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    val (record, phase) = rememberUpdateState()
    val update = record?.available ?: return
    val active = phase.busy() && phase !is UpdatePhase.Checking
    if (!active && record.dismissedVersion == update.version) return

    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_system_update), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary)
            }
            Column(Modifier.weight(1f)) {
                if (active) {
                    Text(
                        if (phase is UpdatePhase.Downloading) stringResource(R.string.update_downloading_title, update.version)
                        else stringResource(R.string.update_installing),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.height(10.dp))
                    if (phase is UpdatePhase.Downloading) {
                        LinearProgressIndicator(progress = { phase.percent / 100f }, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp))
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 8.dp))
                    }
                } else {
                    Text(
                        stringResource(if (record.downloadedPath != null) R.string.update_ready_title else R.string.update_card_title, update.version),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        stringResource(R.string.update_card_body, BuildConfig.VERSION_NAME),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(
                            onClick = { scope.launch { app.updater.dismiss(update.version) } },
                            modifier = Modifier.focusRing(RoundedCornerShape(50)),
                        ) { Text(stringResource(R.string.later), color = MaterialTheme.colorScheme.onPrimaryContainer) }
                        Spacer(Modifier.size(8.dp))
                        Button(
                            onClick = { app.updater.startInstall(); onOpen() },
                            modifier = Modifier.focusRing(RoundedCornerShape(50)),
                        ) { Text(stringResource(if (record.downloadedPath != null) R.string.update_install else R.string.update_action)) }
                    }
                }
            }
        }
    }
}
