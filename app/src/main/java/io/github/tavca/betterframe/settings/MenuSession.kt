package io.github.tavca.betterframe.settings

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.tavca.betterframe.R
import io.github.tavca.betterframe.data.AppSettings
import io.github.tavca.betterframe.ui.secondsLeft
import kotlinx.coroutines.delay

/** What lives as long as the menu is open: whether it was unlocked, and when someone last did something. */
class MenuSession : ViewModel() {
    /** The PIN or password was entered; lasts until the menu closes. */
    var unlocked by mutableStateOf(false)

    /** An action waiting for the PIN, such as deleting. */
    var pending by mutableStateOf<(() -> Unit)?>(null)

    /** How many PIN screens are showing; they run their own timer. */
    var lockShowing by mutableStateOf(0)

    var lastInput by mutableLongStateOf(SystemClock.elapsedRealtime())
        private set

    fun input() {
        lastInput = SystemClock.elapsedRealtime()
    }

    fun overviewLocked(s: AppSettings) = !unlocked && s.lockHash.isNotEmpty() && s.lockOverview

    fun settingsLocked(s: AppSettings) = !unlocked && s.lockHash.isNotEmpty() && s.lockSettings

    /** Runs [action] now, or after the PIN when settings are locked. */
    fun whenUnlocked(s: AppSettings?, action: () -> Unit) {
        if (s != null && settingsLocked(s)) pending = action else action()
    }
}

val LocalSession = staticCompositionLocalOf { MenuSession() }

/** For dialogs and menus: they have their own window, so the activity does not hear their touches and keys. */
fun Modifier.reportsInput(): Modifier = composed {
    val session = LocalSession.current
    this
        .onPreviewKeyEvent { session.input(); false }
        .pointerInput(session) {
            awaitPointerEventScope {
                while (true) {
                    awaitPointerEvent(PointerEventPass.Initial)
                    session.input()
                }
            }
        }
}

/** A short text over a draining bar: the indicator for the menu's timers. */
@Composable
fun CountdownBar(text: String?, fraction: Float, modifier: Modifier = Modifier) {
    Surface(modifier, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.inverseSurface) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium)
            LinearProgressIndicator(
                progress = { fraction.coerceIn(0f, 1f) },
                modifier = Modifier.width(180.dp),
                color = MaterialTheme.colorScheme.inversePrimary,
                drawStopIndicator = {},
                gapSize = 0.dp,
            )
        }
    }
}

/**
 * Goes back to what was playing once nobody has done anything for [seconds], so someone who got into
 * the menu by accident does not have to find the way out.
 */
@Composable
fun AutoReturn(seconds: Int, modifier: Modifier = Modifier, onReturn: () -> Unit) {
    val session = LocalSession.current
    val owner = LocalLifecycleOwner.current
    val total = seconds * 1000L
    var left by remember { mutableLongStateOf(total) }
    val input = session.lastInput
    LaunchedEffect(owner, input, total) {
        left = total
        // Only while the menu is in front: not behind a system picker.
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val end = SystemClock.elapsedRealtime() + total
            while (true) {
                left = end - SystemClock.elapsedRealtime()
                if (left <= 0) break
                delay(minOf(left, 250L))
            }
            onReturn()
        }
    }
    val text = stringResource(R.string.countdown_return, secondsLeft(left)).takeIf { left <= LAST_SECONDS_MS }
    CountdownBar(text, left.toFloat() / total, modifier)
}

private const val LAST_SECONDS_MS = 10_000L
