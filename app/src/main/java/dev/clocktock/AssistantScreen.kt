package dev.clocktock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.time.ZonedDateTime

@Composable
fun AssistantScreen(
    vm: MainViewModel,
    canRing: Boolean,
    onMic: () -> Unit,
    onFixNotifications: () -> Unit,
    onOpenClock: () -> Unit,
    onAllowReading: () -> Unit,
) {
    val timers by TimerStore.timers.collectAsState()
    val alarms by AlarmBook.alarms.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameMillis { now = System.currentTimeMillis() } // pauses while the app is hidden
            delay(100)
        }
    }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 16.dp)) {
            if (!canRing) {
                TextButton(onFixNotifications, Modifier.fillMaxWidth()) {
                    Text(
                        "Notifications are off, so timers can't ring. Tap to fix.",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            LazyColumn(
                Modifier.weight(1f).padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (timers.isEmpty()) {
                    item {
                        Text(
                            "No timers\n\n“10 minutes for pasta”\n“Give it two more minutes”\n“Wake me at 7 tomorrow”",
                            Modifier.fillMaxWidth().padding(vertical = 48.dp),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                items(timers, key = { it.id }) { TimerCard(it, now, vm::tap) }
                item { Alarms(vm, alarms, now / 1000, onOpenClock, onAllowReading) }
            }
            Reply(vm)
            InputRow(vm, onMic)
        }
    }
}

@Composable
private fun TimerCard(timer: Timer, now: Long, onTap: (Action, Timer) -> Unit) {
    val ringing = timer.ringing(now)
    val colors = MaterialTheme.colorScheme
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (ringing) colors.primaryContainer else colors.surfaceContainerHigh,
            contentColor = if (ringing) colors.onPrimaryContainer else colors.onSurface,
        ),
    ) {
        Row(
            Modifier.padding(start = 20.dp, top = 12.dp, end = 8.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    timer.label.ifBlank { spoken(timer.totalMs) }.replaceFirstChar(Char::uppercase) +
                        if (timer.paused) " (paused)" else "",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (ringing) "Done" else clock(timer.left(now)),
                    style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"),
                )
            }
            TextButton({ onTap(Action.ADD, timer) }) { Text("+1 min") }
            if (!ringing) {
                if (timer.paused) IconAction(R.drawable.ic_play, "Resume ${timer.name}") { onTap(Action.RESUME, timer) }
                else IconAction(R.drawable.ic_pause, "Pause ${timer.name}") { onTap(Action.PAUSE, timer) }
            }
            IconAction(R.drawable.ic_close, if (ringing) "Stop ${timer.name}" else "Cancel ${timer.name}") {
                onTap(Action.CANCEL, timer)
            }
        }
    }
}

@Composable
private fun Alarms(
    vm: MainViewModel, alarms: List<Alarm>, second: Long, onOpenClock: () -> Unit, onAllowReading: () -> Unit,
) {
    val canRead = remember(second) { ClockReader.isAllowed }
    val inClock by ClockCache.list.collectAsState()
    Column(Modifier.padding(start = 20.dp, top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Alarms", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (canRead) TextButton(vm::checkClock, enabled = !vm.thinking) { Text("Check Clock") }
            TextButton(onOpenClock) { Text("Open Clock") }
        }
        if (canRead && inClock != null) AlarmsInClock(inClock!!) else AlarmsSetHere(alarms, second)
        if (!canRead) AllowReading(onAllowReading)
    }
}

@Composable
private fun AlarmsInClock(list: ClockList) {
    val now = ZonedDateTime.now()
    val at = clockTime(list.checkedAt.hour, list.checkedAt.minute) +
        if (list.checkedAt.toLocalDate() == now.toLocalDate()) "" else " " + dayName(list.checkedAt, now).removePrefix("on ")
    Text(
        if (list.alarms.isEmpty()) "None in Clock at $at" else "Everything in Clock at $at",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    list.alarms.forEach {
        AlarmRow(
            clockTime(it.hour, it.minute),
            listOf(it.label, it.schedule, if (it.on) "" else "Off").filter(String::isNotBlank).joinToString(" · "),
            dimmed = !it.on,
        )
    }
}

@Composable
private fun AllowReading(onAllow: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    TextButton({ asking = true }, contentPadding = PaddingValues(0.dp)) { Text("See every alarm in Clock") }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Let ClockTock read Clock?") },
        text = {
            Text(
                "Android doesn't share Clock's alarms with other apps, so ClockTock has to read them off the screen. " +
                    "That needs the Accessibility permission, which Android will warn you about because it can see " +
                    "any app.\n\nClockTock only reads Clock, and only when you ask about alarms. The first time, and " +
                    "whenever Clock has been opened since, it opens Clock, scrolls the list and comes back. Otherwise " +
                    "it answers from the list it read last. It never taps anything, and the list stays on your phone.\n\n" +
                    "On the next screen, choose ClockTock and turn it on.\n\nIf it says “App was denied access”, " +
                    "open ClockTock's App info, tap the three dots, choose “Allow restricted settings”, and try again."
            )
        },
        confirmButton = { TextButton({ asking = false; onAllow() }) { Text("Continue") } },
        dismissButton = { TextButton({ asking = false }) { Text("Not now") } },
    )
}

@Composable
private fun AlarmsSetHere(alarms: List<Alarm>, second: Long) {
    val now = remember(second) { ZonedDateTime.now() }
    LaunchedEffect(second) { AlarmBook.dropFinished(now) }
    val elsewhere = remember(second, alarms) { AlarmBook.nextFromElsewhere(now) }
    if (elsewhere != null) {
        AlarmRow("${clockTime(elsewhere.hour, elsewhere.minute)} ${dayName(elsewhere, now)}", "Next alarm on this phone")
    }
    alarms.sortedBy { it.next(now) }.forEach { alarm ->
        val off = remember(second, alarm) { AlarmBook.isOff(alarm, now) }
        AlarmRow(
            alarm.describe(now),
            listOf(alarm.label.replaceFirstChar(Char::uppercase), if (off) "Off or skipped in Clock" else "")
                .filter { it.isNotBlank() }.joinToString(" · "),
            onRemove = if (off) ({ AlarmBook.forget(alarm) }) else null,
        )
    }
    if (elsewhere == null && alarms.isEmpty()) {
        Text("None set here", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AlarmRow(title: String, detail: String, dimmed: Boolean = false, onRemove: (() -> Unit)? = null) {
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                color = if (dimmed) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
            )
            if (detail.isNotEmpty()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (onRemove != null) TextButton(onRemove) { Text("Remove") }
    }
}

@Composable
private fun IconAction(icon: Int, description: String, onClick: () -> Unit) {
    IconButton(onClick) { Icon(painterResource(icon), description) }
}

@Composable
private fun Reply(vm: MainViewModel) {
    val text = when (val model = vm.model) {
        ModelState.Checking -> "Waking up Gemini Nano…"
        is ModelState.Downloading -> "Downloading Gemini Nano (${model.megabytes} MB so far)…"
        is ModelState.Unavailable -> vm.reply.ifBlank { model.reason } // buttons still work and reply
        ModelState.Ready -> if (vm.listening) "Listening…" else vm.reply
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Text(
            text,
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyLarge,
        )
        if (vm.thinking) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
    }
}

@Composable
private fun InputRow(vm: MainViewModel, onMic: () -> Unit) {
    val ready = vm.model == ModelState.Ready
    Row(
        Modifier.padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = vm.input,
            onValueChange = { vm.input = it },
            modifier = Modifier.weight(1f),
            enabled = ready, // stays on while thinking, so the keyboard stays open for a follow-up
            placeholder = { Text("Set a timer or alarm") },
            singleLine = true,
            shape = CircleShape,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { vm.send() }),
        )
        val typing = vm.input.isNotBlank() && !vm.listening
        FilledIconButton(if (typing) vm::send else onMic, Modifier.size(56.dp), enabled = ready && !vm.thinking) {
            when {
                typing -> Icon(painterResource(R.drawable.ic_send), "Send")
                vm.listening -> Icon(painterResource(R.drawable.ic_stop), "Stop listening")
                else -> Icon(painterResource(R.drawable.ic_mic), "Speak")
            }
        }
    }
}
