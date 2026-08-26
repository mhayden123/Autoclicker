package dev.mhayden.autoclicker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import dev.mhayden.autoclicker.core.Action
import dev.mhayden.autoclicker.core.ClickPoint
import dev.mhayden.autoclicker.core.ClickProfile
import dev.mhayden.autoclicker.core.DEFAULT_AUTO_STOP_MS
import dev.mhayden.autoclicker.core.DEFAULT_TAP_DURATION_MS
import dev.mhayden.autoclicker.core.Jitter
import dev.mhayden.autoclicker.core.Repeat
import dev.mhayden.autoclicker.core.StopReason
import dev.mhayden.autoclicker.service.RunState

@Composable
fun AutoclickerScreen(
    profile: ClickProfile,
    passOverlayTouches: Boolean,
    serviceConnected: Boolean,
    runState: RunState,
    lastStopReason: StopReason?,
    onProfileChange: (ClickProfile) -> Unit,
    onPassOverlayTouchesChange: (Boolean) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onDismissStopReason: () -> Unit,
    onPickPoint: () -> Unit,
    onPreviewPoints: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
) {
    Text("Autoclicker", style = MaterialTheme.typography.headlineMedium)
    Spacer(Modifier.height(12.dp))

    if (!serviceConnected) {
        SetupCard(
            onOpenAccessibilitySettings = onOpenAccessibilitySettings,
            onOpenAppInfo = onOpenAppInfo,
        )
        Spacer(Modifier.height(16.dp))
    }

    lastStopReason?.let {
        StopReasonCard(reason = it, onDismiss = onDismissStopReason)
        Spacer(Modifier.height(16.dp))
    }

    PointsCard(
        profile = profile,
        enabled = serviceConnected && runState is RunState.Idle,
        onProfileChange = onProfileChange,
        onPickPoint = onPickPoint,
        onPreviewPoints = onPreviewPoints,
    )
    Spacer(Modifier.height(16.dp))

    RunSettingsCard(profile = profile, onProfileChange = onProfileChange)
    Spacer(Modifier.height(16.dp))

    AdvancedCard(
        passOverlayTouches = passOverlayTouches,
        onPassOverlayTouchesChange = onPassOverlayTouchesChange,
    )
    Spacer(Modifier.height(16.dp))

    RunControls(
        profile = profile,
        serviceConnected = serviceConnected,
        runState = runState,
        onStart = onStart,
        onStop = onStop,
    )
}

@Composable
private fun SetupCard(
    onOpenAccessibilitySettings: () -> Unit,
    onOpenAppInfo: () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(16.dp)) {
            Text("Accessibility service is off", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Text(
                "Dispatching taps into other apps is only possible through an " +
                    "accessibility service, so Autoclicker cannot do anything until " +
                    "this is enabled.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(12.dp))
            Text("1. Open Accessibility settings", fontWeight = FontWeight.Medium)
            Text("2. Find Autoclicker under Installed apps or Downloaded apps")
            Text("3. Turn it on")
            Spacer(Modifier.height(12.dp))
            Text("If the toggle is greyed out", fontWeight = FontWeight.Medium)
            Text(
                "Android blocks sideloaded apps from being enabled here until you " +
                    "allow it explicitly. Open App info, tap the three-dot menu in the " +
                    "top corner, and choose \"Allow restricted settings\". Then come back " +
                    "to Accessibility settings.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onOpenAccessibilitySettings) { Text("Accessibility settings") }
                OutlinedButton(onClick = onOpenAppInfo) { Text("App info") }
            }
        }
    }
}

@Composable
private fun StopReasonCard(reason: StopReason, onDismiss: () -> Unit) {
    val (title, detail) = when (reason) {
        StopReason.COMPLETED -> "Run finished" to "The configured number of repeats completed."
        StopReason.AUTO_STOP -> "Stopped by the safety cap" to
            "The run hit its auto-stop limit. Raise it in Run settings if that was too short."
        StopReason.STOPPED_BY_USER -> "Stopped" to
            "The run ended because you stopped it, the screen turned off, or the screen rotated."
        StopReason.GESTURE_FAILED -> "Stopped: a tap did not go through" to
            "Android cancelled a gesture. Some apps - banking apps and games with " +
                "anti-cheat - refuse injected touches, and a dropped gesture mid-hold " +
                "releases the press. This is a platform limit, not something retrying fixes."
    }
    Card {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(detail, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onDismiss) { Text("Dismiss") }
        }
    }
}

@Composable
private fun PointsCard(
    profile: ClickProfile,
    enabled: Boolean,
    onProfileChange: (ClickProfile) -> Unit,
    onPickPoint: () -> Unit,
    onPreviewPoints: () -> Unit,
) {
    Card {
        Column(Modifier.padding(16.dp)) {
            Text("Points", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                if (profile.points.isEmpty()) {
                    "No points yet. Add one to choose where to tap."
                } else {
                    "Tapped in order, top to bottom, then repeated."
                },
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(8.dp))

            profile.points.forEachIndexed { index, point ->
                HorizontalDivider()
                PointRow(
                    index = index,
                    point = point,
                    onChange = { updated ->
                        onProfileChange(
                            profile.copy(
                                points = profile.points.toMutableList()
                                    .also { it[index] = updated },
                            ),
                        )
                    },
                    onRemove = {
                        onProfileChange(
                            profile.copy(
                                points = profile.points.filterIndexed { i, _ -> i != index },
                            ),
                        )
                    },
                )
            }

            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onPickPoint, enabled = enabled) { Text("Add point") }
                OutlinedButton(
                    onClick = onPreviewPoints,
                    enabled = enabled && profile.points.isNotEmpty(),
                ) { Text("Show on screen") }
            }
        }
    }
}

@Composable
private fun PointRow(
    index: Int,
    point: ClickPoint,
    onChange: (ClickPoint) -> Unit,
    onRemove: () -> Unit,
) {
    Column(Modifier.padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${index + 1}.  x ${point.x.toInt()}, y ${point.y.toInt()}",
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRemove) { Text("Remove") }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Hold instead of tap", modifier = Modifier.weight(1f))
            Switch(
                checked = point.action is Action.Hold,
                onCheckedChange = { hold ->
                    onChange(
                        point.copy(
                            action = if (hold) {
                                Action.Hold(maxOf(point.action.durationMs, 1_000L))
                            } else {
                                Action.Tap(DEFAULT_TAP_DURATION_MS)
                            },
                        ),
                    )
                },
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LongField(
                label = if (point.action is Action.Hold) "Hold (ms)" else "Press (ms)",
                value = point.action.durationMs,
                minimum = 1L,
                modifier = Modifier.weight(1f),
                onValueChange = { duration ->
                    onChange(
                        point.copy(
                            action = when (point.action) {
                                is Action.Hold -> Action.Hold(duration)
                                is Action.Tap -> Action.Tap(duration)
                            },
                        ),
                    )
                },
            )
            LongField(
                label = "Then wait (ms)",
                value = point.delayAfterMs,
                minimum = 0L,
                modifier = Modifier.weight(1f),
                onValueChange = { onChange(point.copy(delayAfterMs = it)) },
            )
        }
    }
}

@Composable
private fun RunSettingsCard(profile: ClickProfile, onProfileChange: (ClickProfile) -> Unit) {
    Card {
        Column(Modifier.padding(16.dp)) {
            Text("Run settings", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))

            LongField(
                label = "Countdown before starting (ms)",
                value = profile.startDelayMs,
                minimum = 0L,
                modifier = Modifier.fillMaxWidth(),
                onValueChange = { onProfileChange(profile.copy(startDelayMs = it)) },
            )
            Spacer(Modifier.height(8.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Repeat forever", modifier = Modifier.weight(1f))
                Switch(
                    checked = profile.repeat is Repeat.Forever,
                    onCheckedChange = { forever ->
                        onProfileChange(
                            profile.copy(
                                repeat = if (forever) Repeat.Forever else Repeat.Count(10),
                            ),
                        )
                    },
                )
            }
            (profile.repeat as? Repeat.Count)?.let { count ->
                LongField(
                    label = "Repeats",
                    value = count.times.toLong(),
                    minimum = 1L,
                    modifier = Modifier.fillMaxWidth(),
                    onValueChange = {
                        onProfileChange(profile.copy(repeat = Repeat.Count(it.toInt())))
                    },
                )
            }

            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Auto-stop", modifier = Modifier.weight(1f))
                Switch(
                    checked = profile.autoStopAfterMs != null,
                    onCheckedChange = { enabled ->
                        onProfileChange(
                            profile.copy(
                                autoStopAfterMs = if (enabled) DEFAULT_AUTO_STOP_MS else null,
                            ),
                        )
                    },
                )
            }
            val autoStop = profile.autoStopAfterMs
            if (autoStop != null) {
                LongField(
                    label = "Stop after (minutes)",
                    value = autoStop / 60_000L,
                    minimum = 1L,
                    modifier = Modifier.fillMaxWidth(),
                    onValueChange = {
                        onProfileChange(profile.copy(autoStopAfterMs = it * 60_000L))
                    },
                )
            } else {
                Text(
                    "With auto-stop off, a \"repeat forever\" run only stops when you stop it, " +
                        "the screen turns off, or the service is disabled.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Randomise position and timing", modifier = Modifier.weight(1f))
                Switch(
                    checked = profile.jitter != null,
                    onCheckedChange = { enabled ->
                        onProfileChange(
                            profile.copy(jitter = if (enabled) Jitter(4f, 25L) else null),
                        )
                    },
                )
            }
            profile.jitter?.let { jitter ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LongField(
                        label = "+/- pixels",
                        value = jitter.positionPx.toLong(),
                        minimum = 0L,
                        modifier = Modifier.weight(1f),
                        onValueChange = {
                            onProfileChange(profile.copy(jitter = jitter.copy(positionPx = it.toFloat())))
                        },
                    )
                    LongField(
                        label = "+/- ms",
                        value = jitter.timeMs,
                        minimum = 0L,
                        modifier = Modifier.weight(1f),
                        onValueChange = {
                            onProfileChange(profile.copy(jitter = jitter.copy(timeMs = it)))
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun AdvancedCard(
    passOverlayTouches: Boolean,
    onPassOverlayTouchesChange: (Boolean) -> Unit,
) {
    Card {
        Column(Modifier.padding(16.dp)) {
            Text("If taps do not land", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "An injected tap goes to whichever window sits under the coordinate, " +
                    "so the floating button can swallow its own tap. Autoclicker already " +
                    "moves the button clear of your points when a run starts, and the " +
                    "target markers never take touches.",
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Let taps pass through the button")
                    Text(
                        "Last resort. While each tap goes out the floating button stops " +
                            "responding, so stop the run from the notification.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(checked = passOverlayTouches, onCheckedChange = onPassOverlayTouchesChange)
            }
        }
    }
}

@Composable
private fun RunControls(
    profile: ClickProfile,
    serviceConnected: Boolean,
    runState: RunState,
    onStart: () -> Unit,
    onStop: () -> Unit,
) {
    when (runState) {
        is RunState.Idle -> {
            Button(
                onClick = onStart,
                enabled = serviceConnected && profile.isRunnable,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Start") }
            if (!profile.isRunnable) {
                Text("Add at least one point first.", style = MaterialTheme.typography.bodySmall)
            }
        }

        is RunState.Starting -> {
            Button(onClick = onStop, modifier = Modifier.fillMaxWidth()) {
                Text("Starting in ${runState.secondsRemaining}s - tap to cancel")
            }
        }

        is RunState.Running -> {
            Button(onClick = onStop, modifier = Modifier.fillMaxWidth()) { Text("Stop") }
            Text(
                "Passes completed: ${runState.passesCompleted}",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/**
 * A number field that keeps the last valid value.
 *
 * Config-model constructors reject out-of-range values by design, so an empty
 * or mid-edit field must never be pushed into the profile.
 */
@Composable
private fun LongField(
    label: String,
    value: Long,
    minimum: Long,
    modifier: Modifier = Modifier,
    onValueChange: (Long) -> Unit,
) {
    OutlinedTextField(
        value = value.toString(),
        onValueChange = { text ->
            text.filter { it.isDigit() }.take(9).toLongOrNull()
                ?.takeIf { it >= minimum }
                ?.let(onValueChange)
        },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}
