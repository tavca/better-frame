package io.github.tavca.betterframe.settings

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tavca.betterframe.R
import io.github.tavca.betterframe.data.AccentColor
import io.github.tavca.betterframe.data.ThemeMode

/** Light or dark menus and their accent colour. Changes show at once, the preview included. */
@Composable
fun AppearanceScreen(onBack: () -> Unit) {
    val (s, update) = rememberSettings()
    val first = rememberInitialFocus()
    PrefScaffold(stringResource(R.string.appearance), onBack) {
        if (s == null) return@PrefScaffold
        item { SectionHeader(stringResource(R.string.theme)) }
        item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                ThemeMode.entries.forEachIndexed { i, mode ->
                    SegmentedButton(
                        selected = s.themeMode == mode,
                        onClick = { update { it.copy(themeMode = mode) } },
                        shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size),
                        modifier = Modifier.height(48.dp).focusRing(RoundedCornerShape(24.dp))
                            .let { if (s.themeMode == mode) it.focusRequester(first) else it },
                    ) { Text(stringResource(mode.label)) }
                }
            }
        }
        item { Hint(stringResource(R.string.theme_hint)) }

        item { SectionHeader(stringResource(R.string.accent_color)) }
        item {
            val options = AccentColor.entries.filter { it != AccentColor.WALLPAPER || wallpaperColorsAvailable }
            val chosen = effectiveAccent(s.accent)
            Column(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                options.chunked(4).forEach { row ->
                    Row(Modifier.fillMaxWidth()) {
                        row.forEach { a ->
                            Swatch(a, a == chosen, Modifier.weight(1f)) { update { it.copy(accent = a) } }
                        }
                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        if (wallpaperColorsAvailable) item { Hint(stringResource(R.string.accent_wallpaper_hint)) }

        item { SectionHeader(stringResource(R.string.preview)) }
        item { Preview() }
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
    )
}

@Composable
private fun Swatch(accent: AccentColor, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val context = LocalContext.current
    val fill: Brush = remember(accent) {
        if (accent == AccentColor.WALLPAPER && Build.VERSION.SDK_INT >= 31) {
            val l = colorScheme(context, accent, false)
            val d = colorScheme(context, accent, true)
            Brush.sweepGradient(listOf(l.primary, l.tertiary, d.primary, l.secondary, l.primary))
        } else {
            val l = accentSwatch(accent, false) ?: Color.Gray
            val d = accentSwatch(accent, true) ?: Color.Gray
            Brush.linearGradient(0f to l, 0.5f to l, 0.5f to d, 1f to d)
        }
    }
    val ring = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outlineVariant
    Column(
        modifier
            .focusRing(RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(60.dp).border(if (selected) 2.dp else 1.dp, ring, CircleShape).padding(4.dp).clip(CircleShape).background(fill),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(Modifier.size(28.dp).background(Color.Black.copy(alpha = 0.35f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(stringResource(accent.label), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 1)
    }
}

/** A small album header and sync row in the current theme. */
@Composable
private fun Preview() {
    val c = MaterialTheme.colorScheme
    Column(Modifier.padding(horizontal = 4.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.surfaceContainer)) {
        Box(
            Modifier.fillMaxWidth().height(150.dp)
                .background(Brush.verticalGradient(listOf(Color(0xFFF2A65A), Color(0xFFF6C68B), Color(0xFF3E5279)))),
        ) {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.3f to Color.Transparent, 1f to Color(0xB30A0E18))))
            Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.app_name), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.height(40.dp).clip(RoundedCornerShape(20.dp)).background(c.primaryContainer).padding(start = 14.dp, end = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_play_arrow), contentDescription = null, tint = c.onPrimaryContainer, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.play_album), color = c.onPrimaryContainer, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.next_sync_soon), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, modifier = Modifier.weight(1f))
            Box(
                Modifier.height(34.dp).border(1.dp, c.outline, RoundedCornerShape(17.dp)).padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.sync_now), color = c.primary, style = MaterialTheme.typography.labelLarge) }
        }
    }
}
