package io.github.tavca.betterframe.settings

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import io.github.tavca.betterframe.R
import io.github.tavca.betterframe.ui.secondsLeft
import io.github.tavca.betterframe.util.PinLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val LOCK_TIMEOUT_MS = 30_000L
private const val MIN_LENGTH = 4
private const val FREE_TRIES = 3

@Composable
private fun SecretField(value: String, numeric: Boolean, label: String, modifier: Modifier = Modifier, onDone: () -> Unit = {}, onChange: (String) -> Unit) {
    val session = LocalSession.current
    OutlinedTextField(
        value = value,
        onValueChange = { v -> session.input(); onChange(if (numeric) v.filter(Char::isDigit) else v) },
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.NumberPassword else KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = modifier.fillMaxWidth(),
    )
}

/**
 * Asks for the PIN or password. Without input for 30 seconds it gives up through [onTimeout], so a
 * screen opened by accident closes by itself.
 */
@Composable
fun LockScreen(onTimeout: () -> Unit) {
    val app = LocalApp.current
    val session = LocalSession.current
    val (s, _) = rememberSettings()
    val scope = rememberCoroutineScope()
    var value by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var left by remember { mutableLongStateOf(LOCK_TIMEOUT_MS) }
    var wait by remember { mutableLongStateOf(0L) }
    var round by remember { mutableStateOf(0) }
    val focus = remember { FocusRequester() }
    val input = session.lastInput
    val owner = LocalLifecycleOwner.current
    val timedOut by rememberUpdatedState(onTimeout)

    DisposableEffect(session) {
        session.lockShowing++
        onDispose { session.lockShowing-- }
    }
    LaunchedEffect(owner, input, round) {
        left = LOCK_TIMEOUT_MS
        // Only while in front: a timeout must not bring the app up over something else.
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val end = SystemClock.elapsedRealtime() + LOCK_TIMEOUT_MS
            while (true) {
                left = end - SystemClock.elapsedRealtime()
                if (left <= 0) break
                delay(minOf(left, 250L))
            }
            value = ""
            wrong = false
            timedOut()
            round++ // still here (nothing to go back to): start over
        }
    }
    LaunchedEffect(round, wrong) {
        while (true) {
            wait = (app.lockBlockedUntil - SystemClock.elapsedRealtime()).coerceAtLeast(0)
            if (wait == 0L) break
            delay(minOf(wait, 250L))
        }
    }

    fun submit() {
        val settings = s ?: return
        if (wait > 0 || checking || value.isEmpty()) return
        checking = true
        scope.launch {
            val ok = withContext(Dispatchers.Default) { PinLock.matches(value, settings.lockHash) }
            checking = false
            value = ""
            if (ok) {
                app.lockFailures = 0
                session.unlocked = true
                session.pending?.invoke()
                session.pending = null
            } else {
                app.lockFailures++
                if (app.lockFailures >= FREE_TRIES) {
                    val seconds = ((app.lockFailures - FREE_TRIES + 1) * 5).coerceAtMost(30)
                    app.lockBlockedUntil = SystemClock.elapsedRealtime() + seconds * 1000L
                }
                wrong = true
                round++
            }
        }
    }

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
        ) {
            Column(Modifier.widthIn(max = 360.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(painterResource(R.drawable.ic_lock), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(40.dp))
                val numeric = s?.lockNumeric != false
                Text(stringResource(if (numeric) R.string.enter_pin else R.string.enter_password), style = MaterialTheme.typography.titleLarge)
                SecretField(value, numeric, stringResource(if (numeric) R.string.pin else R.string.password), Modifier.focusRequester(focus), ::submit) {
                    value = it
                    wrong = false
                }
                if (wait > 0) Text(stringResource(R.string.lock_wait, secondsLeft(wait)), color = MaterialTheme.colorScheme.error)
                else if (wrong) Text(stringResource(if (numeric) R.string.wrong_pin else R.string.wrong_password), color = MaterialTheme.colorScheme.error)
                Button(onClick = ::submit, enabled = wait == 0L && value.isNotEmpty()) { Text(stringResource(R.string.unlock)) }
                CountdownBar(stringResource(R.string.countdown_close, secondsLeft(left)), left.toFloat() / LOCK_TIMEOUT_MS)
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

private enum class LockDialog { NEW_PIN, NEW_PASSWORD, CHANGE_PIN, CHANGE_PASSWORD, REMOVE }

/** Settings → Lock: the PIN or password, and what it protects. */
@Composable
fun LockSettingsScreen(onBack: () -> Unit) {
    val (s, update) = rememberSettings()
    val session = LocalSession.current
    var dialog by remember { mutableStateOf<LockDialog?>(null) }
    val first = rememberInitialFocus()
    PrefScaffold(stringResource(R.string.lock), onBack) {
        if (s == null) return@PrefScaffold
        if (s.lockHash.isEmpty()) {
            item { NavRow(stringResource(R.string.set_pin), null, R.drawable.ic_lock, focusRequester = first) { dialog = LockDialog.NEW_PIN } }
            item { NavRow(stringResource(R.string.set_password), null, R.drawable.ic_lock) { dialog = LockDialog.NEW_PASSWORD } }
        } else {
            item {
                SwitchRow(stringResource(R.string.lock_overview), stringResource(R.string.lock_overview_summary), s.lockOverview, focusRequester = first) { v ->
                    session.unlocked = true // whoever sets the lock is not locked out of this screen
                    update { it.copy(lockOverview = v) }
                }
            }
            item {
                SwitchRow(stringResource(R.string.lock_settings), stringResource(R.string.lock_settings_summary), s.lockSettings) { v ->
                    session.unlocked = true
                    update { it.copy(lockSettings = v) }
                }
            }
            item {
                SwitchRow(stringResource(R.string.lock_apps), stringResource(R.string.lock_apps_summary), s.lockApps) { v ->
                    session.unlocked = true
                    update { it.copy(lockApps = v) }
                }
            }
            item { NavRow(stringResource(R.string.change_to_pin), null, R.drawable.ic_edit) { dialog = LockDialog.CHANGE_PIN } }
            item { NavRow(stringResource(R.string.change_to_password), null, R.drawable.ic_edit) { dialog = LockDialog.CHANGE_PASSWORD } }
            item { NavRow(stringResource(R.string.remove_lock), null, R.drawable.ic_delete) { dialog = LockDialog.REMOVE } }
        }
        item { InfoText(stringResource(R.string.lock_info)) }
    }
    val open = dialog
    if (open != null && s != null) {
        SecretDialog(
            askCurrent = s.lockHash.takeIf { it.isNotEmpty() },
            currentNumeric = s.lockNumeric,
            newNumeric = when (open) {
                LockDialog.NEW_PIN, LockDialog.CHANGE_PIN -> true
                LockDialog.NEW_PASSWORD, LockDialog.CHANGE_PASSWORD -> false
                LockDialog.REMOVE -> null
            },
            onDismiss = { dialog = null },
        ) { secret ->
            session.unlocked = true
            if (secret == null) update { it.copy(lockHash = "", lockOverview = false, lockSettings = false, lockApps = false) }
            else update { it.copy(lockHash = PinLock.hash(secret), lockNumeric = secret.all(Char::isDigit) && open in listOf(LockDialog.NEW_PIN, LockDialog.CHANGE_PIN)) }
            dialog = null
        }
    }
}

/** Asks for the current secret (if there is one) and the new one twice (unless [newNumeric] is null). */
@Composable
private fun SecretDialog(
    askCurrent: String?,
    currentNumeric: Boolean,
    newNumeric: Boolean?,
    onDismiss: () -> Unit,
    onDone: (String?) -> Unit,
) {
    var current by remember { mutableStateOf("") }
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }

    fun submit() {
        error = when {
            askCurrent != null && !PinLock.matches(current, askCurrent) -> if (currentNumeric) R.string.wrong_pin else R.string.wrong_password
            newNumeric != null && first.length < MIN_LENGTH -> R.string.secret_too_short
            newNumeric != null && first != second -> R.string.secrets_differ
            else -> null
        }
        if (error == null) onDone(if (newNumeric == null) null else first)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.reportsInput(),
        title = {
            Text(stringResource(when (newNumeric) { true -> R.string.set_pin; false -> R.string.set_password; null -> R.string.remove_lock }))
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).reportsInput(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (askCurrent != null) {
                    SecretField(current, currentNumeric, stringResource(if (currentNumeric) R.string.current_pin else R.string.current_password)) { current = it }
                }
                if (newNumeric != null) {
                    SecretField(first, newNumeric, stringResource(if (newNumeric) R.string.new_pin else R.string.new_password)) { first = it }
                    SecretField(second, newNumeric, stringResource(R.string.repeat_secret), onDone = ::submit) { second = it }
                }
                error?.let { Text(stringResource(it, MIN_LENGTH), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = ::submit) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
