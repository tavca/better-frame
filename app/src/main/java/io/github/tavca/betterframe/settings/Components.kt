package io.github.tavca.betterframe.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.annotation.DrawableRes
import io.github.tavca.betterframe.R
import io.github.tavca.betterframe.data.AlbumType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

// ------------------------------------------------------------------ focus (TV remotes)

/** A clear focus ring, so D-pad users always see where they are. */
fun Modifier.focusRing(shape: RoundedCornerShape = RoundedCornerShape(16.dp)): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val color = MaterialTheme.colorScheme.primary
    this
        .onFocusChanged { focused = it.isFocused }
        .then(if (focused) Modifier.border(3.dp, color, shape) else Modifier)
}

// ------------------------------------------------------------------ scaffolding

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrefScaffold(
    title: String,
    onBack: (() -> Unit)?,
    actions: @Composable () -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    if (onBack != null) IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    actions()
                    ReturnRing()
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            val state = rememberLazyListState()
            LazyColumn(
                state = state,
                modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 48.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                content = content,
            )
        }
    }
}

/** Requests focus on the first item once, so a remote can start navigating right away. */
@Composable
fun rememberInitialFocus(): FocusRequester {
    val fr = remember { FocusRequester() }
    var done by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        // The target may sit in a lazy list that is not laid out yet: retry for a moment.
        var tries = 0
        while (!done && tries++ < 20) {
            if (runCatching { fr.requestFocus() }.isSuccess) done = true else delay(50)
        }
    }
    return fr
}

@Composable
fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 6.dp),
    )
}

@Composable
fun PrefRow(
    title: String,
    summary: String? = null,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    focusRequester: FocusRequester? = null,
    onClick: (() -> Unit)? = null,
    leading: @Composable (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(16.dp)
    var mod = Modifier.fillMaxWidth()
    if (focusRequester != null) mod = mod.focusRequester(focusRequester)
    mod = mod.focusRing(shape)
    if (onClick != null) mod = mod.clickable(enabled = enabled, onClick = onClick)
    Row(
        mod.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
            Spacer(Modifier.size(20.dp))
        }
        if (leading != null) {
            leading()
            Spacer(Modifier.size(16.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
            )
            if (!summary.isNullOrEmpty()) {
                Text(
                    summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.5f),
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.size(12.dp))
            trailing()
        }
    }
}

@Composable
fun NavRow(title: String, summary: String? = null, @DrawableRes icon: Int? = null, focusRequester: FocusRequester? = null, onClick: () -> Unit) =
    PrefRow(title, summary, icon, focusRequester = focusRequester, onClick = onClick) {
        Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }

@Composable
fun SwitchRow(
    title: String,
    summary: String? = null,
    checked: Boolean,
    enabled: Boolean = true,
    focusRequester: FocusRequester? = null,
    onChange: (Boolean) -> Unit,
) = PrefRow(title, summary, enabled = enabled, focusRequester = focusRequester, onClick = { onChange(!checked) }) {
    // The row handles clicks and focus; the switch only shows the state.
    Switch(checked = checked, onCheckedChange = null, enabled = enabled)
}

/** A setting with a fixed list of values, chosen in a dialog (works well with a remote). */
@Composable
fun <T> ChoiceRow(
    title: String,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    description: (@Composable (T) -> String?)? = null,
    enabled: Boolean = true,
    summary: String? = null,
    @DrawableRes icon: Int? = null,
    onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    PrefRow(title, summary ?: label(selected), icon = icon, enabled = enabled, onClick = { open = true })
    if (open) {
        ChoiceDialog(title, options, selected, label, description, onDismiss = { open = false }) {
            open = false
            onSelect(it)
        }
    }
}

@Composable
fun <T> ChoiceDialog(
    title: String,
    options: List<T>,
    selected: T?,
    label: @Composable (T) -> String,
    description: (@Composable (T) -> String?)? = null,
    onDismiss: () -> Unit,
    onSelect: (T) -> Unit,
) {
    val initial = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.reportsInput(),
        title = { Text(title) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().reportsInput()) {
                itemsIndexed(options) { i, option ->
                    val isSelected = option == selected
                    var mod = Modifier.fillMaxWidth()
                    if (isSelected || (selected == null && i == 0) || (selected !in options && i == 0)) mod = mod.focusRequester(initial)
                    Row(
                        mod
                            .focusRing(RoundedCornerShape(12.dp))
                            .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(option) })
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = isSelected, onClick = null)
                        Spacer(Modifier.size(12.dp))
                        Column {
                            Text(label(option), style = MaterialTheme.typography.bodyLarge)
                            description?.invoke(option)?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            LaunchedEffect(Unit) { runCatching { initial.requestFocus() } }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun InfoText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

// ------------------------------------------------------------------ formatting

@Composable
fun formatSeconds(s: Int): String = when {
    s < 60 -> pluralStringResource(R.plurals.duration_seconds, s, s)
    s < 3600 -> if (s % 60 == 0) pluralStringResource(R.plurals.duration_minutes, s / 60, s / 60)
    else stringResource(R.string.duration_min_sec, s / 60, s % 60)
    else -> pluralStringResource(R.plurals.duration_hours, s / 3600, s / 3600)
}

fun formatMinutesOfDay(m: Int): String = "%02d:%02d".format(m / 60, m % 60)

fun formatBytes(b: Long): String = when {
    b >= 1L shl 30 -> "%.1f GB".format(b / (1L shl 30).toDouble())
    b >= 1L shl 20 -> "%.0f MB".format(b / (1L shl 20).toDouble())
    b >= 1L shl 10 -> "%.0f KB".format(b / (1L shl 10).toDouble())
    else -> "$b B"
}

/** The Material Symbols icon for each album source. */
fun albumTypeIcon(type: AlbumType): Int = when (type) {
    AlbumType.LOCAL -> R.drawable.ic_folder
    AlbumType.GOOGLE_PHOTOS -> R.drawable.ic_photo_library
    AlbumType.ICLOUD -> R.drawable.ic_cloud
    AlbumType.WEBDAV -> R.drawable.ic_dns
    AlbumType.JSON -> R.drawable.ic_data_object
    AlbumType.RSS -> R.drawable.ic_rss_feed
    AlbumType.META -> R.drawable.ic_stacks
}
