package com.clipforge.feature.recorder

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Warning as WarningIcon
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.clipforge.core.data.RecorderSettings
import com.clipforge.core.data.formatBytes
import com.clipforge.core.data.formatDuration
import com.clipforge.core.ui.BigButton
import com.clipforge.core.ui.CfCard
import com.clipforge.core.ui.ChoiceChips
import com.clipforge.core.ui.R
import com.clipforge.core.ui.SectionHeader
import com.clipforge.core.ui.SettingSlider
import com.clipforge.core.ui.SettingSwitch

private enum class AskStep { MIC, NOTIFICATIONS, OVERLAY }

@Composable
fun RecorderScreen(snackbar: SnackbarHostState, vm: RecorderViewModel = viewModel()) {
    val context = LocalContext.current
    val s by vm.settings.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val summary by vm.summary.collectAsStateWithLifecycle()
    val recovery by vm.recovery.collectAsStateWithLifecycle()

    var ask by remember { mutableStateOf<AskStep?>(null) }
    var skipped by remember { mutableStateOf(setOf<AskStep>()) }
    var pendingReplayOnly by remember { mutableStateOf(false) }

    fun has(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    fun nextStep(): AskStep? = when {
        (s.micEnabled || s.internalAudioEnabled) && !has(Manifest.permission.RECORD_AUDIO) && AskStep.MIC !in skipped -> AskStep.MIC
        Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS) && AskStep.NOTIFICATIONS !in skipped -> AskStep.NOTIFICATIONS
        (s.floatingButton || s.watermarkEnabled || s.countdownSec > 0) && !Settings.canDrawOverlays(context) && AskStep.OVERLAY !in skipped -> AskStep.OVERLAY
        else -> null
    }

    fun proceed(replayOnly: Boolean) {
        pendingReplayOnly = replayOnly
        val step = nextStep()
        if (step != null) { ask = step; return }
        skipped = emptySet()
        context.startActivity(RecordRequestActivity.intent(context, replayOnly).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) skipped = skipped + AskStep.MIC
        ask = null; proceed(pendingReplayOnly)
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        skipped = skipped + AskStep.NOTIFICATIONS
        ask = null; proceed(pendingReplayOnly)
    }

    // Surface results from the service (saved / errors) as snackbars.
    val tSaved = stringResource(R.string.rec_saved)
    val tReplaySaved = stringResource(R.string.rec_replay_saved)
    val tReplayNot = stringResource(R.string.rec_replay_not_ready)
    val failTexts = mapOf(
        Failure.LOW_STORAGE to stringResource(R.string.rec_error_low_storage),
        Failure.PROJECTION_FAILED to stringResource(R.string.rec_error_projection),
        Failure.ENCODER_FAILED to stringResource(R.string.rec_error_encoder),
        Failure.WRITE_FAILED to stringResource(R.string.rec_error_write),
        Failure.THERMAL_STOP to stringResource(R.string.rec_error_thermal),
        Failure.STORAGE_FULL_STOP to stringResource(R.string.rec_error_storage_full),
        Failure.UNKNOWN to stringResource(R.string.rec_error_unknown),
    )
    LaunchedEffect(Unit) {
        RecorderBus.events.collect { e ->
            val msg = when (e) {
                is RecorderEvent.Saved -> "$tSaved ${e.files.joinToString { it.name }}"
                is RecorderEvent.ReplaySaved -> "$tReplaySaved ${e.file.name}"
                RecorderEvent.ReplayNotReady -> tReplayNot
                is RecorderEvent.Failed -> failTexts[e.failure].orEmpty()
            }
            snackbar.showSnackbar(msg)
        }
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        StatusCard(state, s, onStart = { proceed(false) }, onStartReplay = { proceed(true) })

        recovery?.let { r ->
            CfCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.rec_recovery_title), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.rec_recovery_body, r.kept, r.removedDamaged), style = MaterialTheme.typography.bodyMedium)
                    }
                    TextButton(onClick = vm::dismissRecovery, modifier = Modifier.height(48.dp)) { Text(stringResource(R.string.action_ok)) }
                }
            }
        }

        state.warnings.forEach { w -> WarningCard(stringResource(warningText(w))) }

        summary?.let { d ->
            CfCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Bolt, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.size(8.dp))
                        Text(stringResource(R.string.rec_plan_title), style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        "${d.plan.shortSide}p · ${d.plan.fps} fps · ${"%.1f".format(d.plan.videoBitrateKbps / 1000.0)} Mbps",
                        style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 6.dp),
                    )
                    Text(
                        stringResource(R.string.rec_plan_recommended, d.recommendedRes, d.recommendedFps),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        stringResource(R.string.rec_plan_storage, formatBytes(d.freeBytes), d.minutesLeft),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        val idle = state.phase == Phase.IDLE
        SectionHeader(stringResource(R.string.rec_section_video))
        val screenShort = summary?.screenShort ?: Int.MAX_VALUE
        ChoiceChips(
            title = stringResource(R.string.rec_resolution),
            options = listOf(0 to stringResource(R.string.rec_auto)) + listOf(480, 720, 1080, 1440).filter { it <= screenShort || it == 480 }.map { it to "${it}p" },
            selected = s.resolution, onSelect = { r -> vm.update { it.copy(resolution = r) } }, enabled = idle,
        )
        ChoiceChips(
            title = stringResource(R.string.rec_fps),
            options = listOf(0 to stringResource(R.string.rec_auto), 30 to "30", 60 to "60"),
            selected = s.fps, onSelect = { f -> vm.update { it.copy(fps = f) } }, enabled = idle,
        )
        if ((summary?.maxFps ?: 60) < 60 && s.fps == 60) Text(stringResource(R.string.rec_fps_limited), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
        SettingSwitch(stringResource(R.string.rec_bitrate_auto), stringResource(R.string.rec_bitrate_auto_desc), s.autoBitrate, { v -> vm.update { it.copy(autoBitrate = v) } }, enabled = idle)
        if (!s.autoBitrate) {
            SettingSlider(
                stringResource(R.string.rec_bitrate), "${"%.1f".format(s.bitrateKbps / 1000.0)} Mbps", s.bitrateKbps / 1000f, 1f..40f,
                { v -> vm.update { it.copy(bitrateKbps = (v * 2).toInt() * 500) } }, steps = 77, enabled = idle,
            )
        }

        SectionHeader(stringResource(R.string.rec_section_audio))
        SettingSwitch(stringResource(R.string.rec_mic), stringResource(R.string.rec_mic_desc), s.micEnabled, { v -> vm.update { it.copy(micEnabled = v) } }, enabled = idle)
        if (s.micEnabled) VolumeSlider(stringResource(R.string.rec_mic_volume), s.micVolumePct) { v -> vm.update { it.copy(micVolumePct = v) } }
        val internalOk = Build.VERSION.SDK_INT >= 29
        SettingSwitch(
            stringResource(R.string.rec_internal), stringResource(if (internalOk) R.string.rec_internal_desc else R.string.rec_internal_unsupported),
            s.internalAudioEnabled && internalOk, { v -> vm.update { it.copy(internalAudioEnabled = v) } }, enabled = idle && internalOk,
        )
        if (s.internalAudioEnabled && internalOk) VolumeSlider(stringResource(R.string.rec_internal_volume), s.internalVolumePct) { v -> vm.update { it.copy(internalVolumePct = v) } }

        SectionHeader(stringResource(R.string.rec_section_behavior))
        ChoiceChips(
            title = stringResource(R.string.rec_countdown),
            options = listOf(0, 3, 5, 10).map { it to if (it == 0) stringResource(R.string.rec_off) else "${it}s" },
            selected = s.countdownSec, onSelect = { c -> vm.update { it.copy(countdownSec = c) } }, enabled = idle,
        )
        ChoiceChips(
            title = stringResource(R.string.rec_replay),
            options = listOf(0 to stringResource(R.string.rec_off), 30 to "30s", 60 to "60s"),
            selected = s.replaySec, onSelect = { c -> vm.update { it.copy(replaySec = c) } }, enabled = idle,
        )
        Text(stringResource(R.string.rec_replay_desc), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ChoiceChips(
            title = stringResource(R.string.rec_split),
            options = listOf(0 to stringResource(R.string.rec_off), 5 to "5 min", 10 to "10 min", 30 to "30 min"),
            selected = s.autoSplitMinutes, onSelect = { c -> vm.update { it.copy(autoSplitMinutes = c) } }, enabled = idle,
        )
        Text(stringResource(R.string.rec_split_desc), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SettingSwitch(stringResource(R.string.rec_floating), stringResource(R.string.rec_floating_desc), s.floatingButton, { v -> vm.update { it.copy(floatingButton = v) } }, enabled = idle)
        SettingSwitch(stringResource(R.string.rec_thermal), stringResource(R.string.rec_thermal_desc), s.thermalProtection, { v -> vm.update { it.copy(thermalProtection = v) } }, enabled = idle)
        SettingSwitch(stringResource(R.string.rec_watermark), stringResource(R.string.rec_watermark_desc), s.watermarkEnabled, { v -> vm.update { it.copy(watermarkEnabled = v) } }, enabled = idle)
        if (s.watermarkEnabled) {
            OutlinedTextField(
                value = s.watermarkText, onValueChange = { t -> vm.update { it.copy(watermarkText = t.take(40)) } },
                label = { Text(stringResource(R.string.rec_watermark_text)) }, singleLine = true, enabled = idle,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        ChoiceChips(
            title = stringResource(R.string.rec_low_storage),
            options = listOf(250, 500, 1000, 2000).map { it to if (it >= 1000) "${it / 1000} GB" else "$it MB" },
            selected = s.lowStorageWarnMb, onSelect = { c -> vm.update { it.copy(lowStorageWarnMb = c) } }, enabled = idle,
        )

        SectionHeader(stringResource(R.string.rec_section_guides))
        TouchesGuide(context)
    }

    ask?.let { step ->
        val (title, body, confirm) = when (step) {
            AskStep.MIC -> Triple(R.string.rec_ask_mic_title, R.string.rec_ask_mic_body, R.string.perm_grant)
            AskStep.NOTIFICATIONS -> Triple(R.string.rec_ask_notif_title, R.string.rec_ask_notif_body, R.string.perm_grant)
            AskStep.OVERLAY -> Triple(R.string.rec_ask_overlay_title, R.string.rec_ask_overlay_body, R.string.rec_open_settings)
        }
        AlertDialog(
            onDismissRequest = { ask = null },
            title = { Text(stringResource(title)) },
            text = { Text(stringResource(body)) },
            confirmButton = {
                TextButton(modifier = Modifier.height(48.dp), onClick = {
                    when (step) {
                        AskStep.MIC -> micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        AskStep.NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        AskStep.OVERLAY -> {
                            ask = null
                            context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                        }
                    }
                }) { Text(stringResource(confirm)) }
            },
            dismissButton = {
                TextButton(modifier = Modifier.height(48.dp), onClick = { skipped = skipped + step; ask = null; proceed(pendingReplayOnly) }) {
                    Text(stringResource(R.string.rec_continue_without))
                }
            },
        )
    }
}

private fun warningText(w: Warning): Int = when (w) {
    Warning.LOW_STORAGE -> R.string.rec_warn_low_storage
    Warning.THERMAL_WARM -> R.string.rec_warn_thermal
    Warning.BITRATE_REDUCED -> R.string.rec_warn_bitrate_reduced
    Warning.MIC_UNAVAILABLE -> R.string.rec_warn_mic_unavailable
    Warning.INTERNAL_AUDIO_UNAVAILABLE -> R.string.rec_warn_internal_unavailable
    Warning.NO_AUDIO_PERMISSION -> R.string.rec_warn_no_audio_permission
    Warning.NO_OVERLAY_PERMISSION -> R.string.rec_warn_no_overlay
    Warning.INTERNAL_AUDIO_NOT_SUPPORTED -> R.string.rec_internal_unsupported
    Warning.FRAMES_DROPPED -> R.string.rec_warn_frames_dropped
}

@Composable
private fun WarningCard(text: String) {
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.WarningIcon, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Spacer(Modifier.size(12.dp))
            Text(text, color = MaterialTheme.colorScheme.onSecondaryContainer, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun VolumeSlider(title: String, pct: Int, onChange: (Int) -> Unit) =
    SettingSlider(title, "$pct%", pct.toFloat(), 0f..200f, { onChange((it / 5).toInt() * 5) }, steps = 39)

@Composable
private fun StatusCard(state: RecorderUiState, s: RecorderSettings, onStart: () -> Unit, onStartReplay: () -> Unit) {
    val context = LocalContext.current
    CfCard(Modifier.fillMaxWidth().padding(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            when (state.phase) {
                Phase.IDLE -> {
                    Text(stringResource(R.string.rec_ready), style = MaterialTheme.typography.titleLarge)
                    RecordDot(active = false)
                    BigButton(stringResource(R.string.rec_start), onStart, Modifier.fillMaxWidth(), Icons.Rounded.FiberManualRecord)
                    if (s.replaySec > 0) BigButton(stringResource(R.string.rec_start_replay, s.replaySec), onStartReplay, Modifier.fillMaxWidth(), Icons.Rounded.History, tonal = true)
                    Text(stringResource(R.string.rec_start_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                }
                Phase.COUNTDOWN -> {
                    Text(stringResource(R.string.rec_starting_in), style = MaterialTheme.typography.titleMedium)
                    Text(state.countdown.toString(), style = MaterialTheme.typography.displayLarge, color = MaterialTheme.colorScheme.primary)
                    BigButton(stringResource(R.string.action_cancel), { sendAction(context, RecordingService.ACTION_STOP) }, Modifier.fillMaxWidth(), tonal = true)
                }
                Phase.RECORDING, Phase.PAUSED -> {
                    val paused = state.phase == Phase.PAUSED
                    Text(
                        stringResource(if (state.replayMode) R.string.rec_replay_active else if (paused) R.string.rec_paused else R.string.rec_recording),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    RecordDot(active = !paused)
                    Text(formatDuration(state.elapsedMs), style = MaterialTheme.typography.displayMedium)
                    if (state.planLabel.isNotEmpty()) Text(state.planLabel, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (state.replayWindowSec > 0) Text(stringResource(R.string.rec_replay_buffered, state.replayBufferedSec, state.replayWindowSec), style = MaterialTheme.typography.bodyMedium)
                    if (!state.replayMode) Text(stringResource(R.string.rec_markers_count, state.markers), style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        if (!state.replayMode) {
                            BigButton(
                                stringResource(if (paused) R.string.action_resume else R.string.action_pause),
                                { sendAction(context, if (paused) RecordingService.ACTION_RESUME else RecordingService.ACTION_PAUSE) },
                                Modifier.weight(1f), if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, tonal = true,
                            )
                            BigButton(stringResource(R.string.action_marker), { sendAction(context, RecordingService.ACTION_MARKER) }, Modifier.weight(1f), Icons.Rounded.Flag, tonal = true, enabled = !paused)
                        }
                    }
                    if (state.replayWindowSec > 0) BigButton(stringResource(R.string.action_save_replay, state.replayWindowSec), { sendAction(context, RecordingService.ACTION_SAVE_REPLAY) }, Modifier.fillMaxWidth(), Icons.Rounded.History, tonal = true)
                    BigButton(stringResource(R.string.action_stop), { sendAction(context, RecordingService.ACTION_STOP) }, Modifier.fillMaxWidth(), Icons.Rounded.Stop)
                }
                Phase.STOPPING -> Text(stringResource(R.string.rec_saving), style = MaterialTheme.typography.titleLarge)
            }
        }
    }
}

@Composable
private fun RecordDot(active: Boolean) {
    val t = rememberInfiniteTransition(label = "pulse")
    val pulse by t.animateFloat(0.55f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "alpha")
    val color by animateColorAsState(if (active) Color(0xFFE53935) else MaterialTheme.colorScheme.outline, label = "dot")
    Box(Modifier.size(28.dp).clip(CircleShape).alpha(if (active) pulse else 1f), contentAlignment = Alignment.Center) {
        Surface(color = color, shape = CircleShape, modifier = Modifier.size(28.dp)) {}
    }
}

private fun sendAction(context: Context, action: String) {
    // The service is already running when these buttons are visible, so a plain startService is enough.
    context.startService(Intent(context, RecordingService::class.java).setAction(action))
}

@Composable
private fun TouchesGuide(context: Context) {
    CfCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.TouchApp, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.rec_touches_title), style = MaterialTheme.typography.titleMedium)
            }
            Text(stringResource(R.string.rec_touches_body), style = MaterialTheme.typography.bodyMedium)
            BigButton(stringResource(R.string.rec_touches_open), {
                try {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: ActivityNotFoundException) {
                    try { context.startActivity(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: ActivityNotFoundException) {}
                }
            }, Modifier.fillMaxWidth(), tonal = true)
        }
    }
}
