package com.clipforge.feature.editor

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VerticalSplit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.clipforge.core.data.AppGraph
import com.clipforge.core.data.GalleryExporter
import com.clipforge.core.data.GalleryResult
import com.clipforge.core.data.formatBytes
import com.clipforge.core.data.formatDuration
import com.clipforge.core.ui.BigButton
import com.clipforge.core.ui.CfCard
import com.clipforge.core.ui.ChoiceChips
import com.clipforge.core.ui.R
import com.clipforge.core.ui.RationaleDialog
import com.clipforge.core.ui.SectionHeader
import com.clipforge.core.ui.SettingSwitch
import com.clipforge.core.ui.SettingSlider
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.max

@Composable
private fun ToolButton(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val alpha = if (enabled) 1f else 0.38f
    Column(
        Modifier.width(76.dp).heightIn(min = 64.dp).clickable(enabled = enabled, onClick = onClick).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary.copy(alpha = alpha), modifier = Modifier.size(26.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 2, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}


@Composable
fun TextInputDialog(title: String, initial: String, confirm: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit, singleLine: Boolean = false) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it.take(300) }, singleLine = singleLine, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { if (text.isNotBlank()) onConfirm(text.trim()) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/* ============================== CLIP ============================== */

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun ClipPanel(p: Project, selected: Clip?, playhead: Long, vm: EditorViewModel, onSelect: (String) -> Unit) {
    var cutStart by remember { mutableStateOf<Long?>(null) }
    val addVideo = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.addVideos(it) }

    FlowRow(Modifier.padding(horizontal = 8.dp)) {
        ToolButton(Icons.Rounded.AddCircle, stringResource(R.string.editor_add_video)) { addVideo.launch(arrayOf("video/*")) }
        if (selected != null) {
            ToolButton(Icons.Rounded.VerticalSplit, stringResource(R.string.editor_split)) {
                if (TimelineOps.splitAt(p, playhead) == null) vm.say(EditorMessage.NothingToSplit) else vm.edit { TimelineOps.splitAt(it, playhead) }
            }
            ToolButton(Icons.Rounded.ContentCut, stringResource(if (cutStart == null) R.string.editor_cut_mark else R.string.editor_cut_apply)) {
                val s = cutStart
                if (s == null) cutStart = playhead
                else {
                    if (TimelineOps.cutRange(p, s, playhead) == null) vm.say(EditorMessage.NothingToCut) else vm.edit { TimelineOps.cutRange(it, s, playhead) }
                    cutStart = null
                }
            }
            ToolButton(Icons.Rounded.AcUnit, stringResource(R.string.editor_freeze), enabled = !selected.isImage) { vm.freezeAt(playhead) }
            ToolButton(Icons.Rounded.ContentCopy, stringResource(R.string.editor_duplicate)) { vm.edit { TimelineOps.duplicate(it, selected.id) } }
            ToolButton(Icons.Rounded.ArrowBack, stringResource(R.string.editor_move_left)) { vm.edit { TimelineOps.move(it, selected.id, -1) } }
            ToolButton(Icons.Rounded.ArrowForward, stringResource(R.string.editor_move_right)) { vm.edit { TimelineOps.move(it, selected.id, 1) } }
            ToolButton(Icons.Rounded.Delete, stringResource(R.string.action_delete)) { vm.edit { TimelineOps.delete(it, selected.id) } }
        }
    }
    if (cutStart != null) Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.editor_cut_hint, formatDuration(cutStart!!)), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { cutStart = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_cancel)) }
    }
    if (selected == null) return

    SectionHeader(stringResource(R.string.editor_trim))
    if (!selected.isImage || selected.sourceDurationMs > 500) {
        RangeSlider(
            value = selected.inMs.toFloat()..selected.outMs.toFloat(),
            onValueChange = { r -> vm.edit("trim:${selected.id}") { TimelineOps.trim(it, selected.id, r.start.toLong(), r.endInclusive.toLong()) } },
            valueRange = 0f..max(1f, selected.sourceDurationMs.toFloat()),
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Text(
            "${formatDuration(selected.inMs)} – ${formatDuration(selected.outMs)}  (${formatDuration(selected.durationMs)})",
            Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium,
        )
    }
    if (!selected.isImage) {
        ChoiceChips(
            title = stringResource(R.string.editor_speed),
            options = listOf(0.25f, 0.5f, 1f, 1.5f, 2f, 4f).map { it to (if (it == 0.5f || it == 0.25f) "${it}x ${stringResource(R.string.editor_slowmo)}" else "${it}x") },
            selected = selected.speed.takeIf { s -> listOf(0.25f, 0.5f, 1f, 1.5f, 2f, 4f).contains(s) } ?: -1f,
            onSelect = { s -> vm.edit { TimelineOps.setSpeed(it, selected.id, s) } },
        )
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.editor_mute), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Switch(selected.muted, { m -> vm.edit { TimelineOps.setVolume(it, selected.id, selected.volume, m) } })
        }
        SettingSlider(stringResource(R.string.editor_volume), "${(selected.volume * 100).toInt()}%", selected.volume, 0f..2f, { v -> vm.edit("vol:${selected.id}") { TimelineOps.setVolume(it, selected.id, v, selected.muted) } }, enabled = !selected.muted)
    }
    SettingSlider(stringResource(R.string.editor_zoom), "%.1fx".format(selected.zoom), selected.zoom, 1f..3f, { z -> vm.edit("zoom:${selected.id}") { TimelineOps.setZoom(it, selected.id, z) } })
}

/* ============================== CROP / FILTER / ADJUST ============================== */

@Composable
internal fun CropPanel(p: Project, vm: EditorViewModel) {
    ChoiceChips(
        title = stringResource(R.string.editor_aspect),
        options = listOf(
            AspectMode.ORIGINAL to stringResource(R.string.editor_aspect_original),
            AspectMode.WIDE_16_9 to "16:9", AspectMode.TALL_9_16 to "9:16", AspectMode.SQUARE_1_1 to "1:1",
        ),
        selected = p.aspect, onSelect = { a -> vm.edit { it.copy(aspect = a) } },
    )
    Text(stringResource(R.string.editor_aspect_hint), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun FilterPanel(p: Project, vm: EditorViewModel) {
    val names = mapOf(
        FilterPreset.NONE to R.string.filter_none, FilterPreset.BW to R.string.filter_bw, FilterPreset.SEPIA to R.string.filter_sepia,
        FilterPreset.WARM to R.string.filter_warm, FilterPreset.COOL to R.string.filter_cool, FilterPreset.VIVID to R.string.filter_vivid, FilterPreset.FADED to R.string.filter_faded,
    )
    ChoiceChips(
        title = stringResource(R.string.editor_tool_filter),
        options = FilterPreset.entries.map { it to stringResource(names.getValue(it)) },
        selected = p.filter, onSelect = { f -> vm.edit { it.copy(filter = f) } },
    )
}

@Composable
internal fun AdjustPanel(p: Project, vm: EditorViewModel) {
    val a = p.adjust
    SettingSlider(stringResource(R.string.adjust_brightness), "${(a.brightness * 100).toInt()}", a.brightness, -0.5f..0.5f, { v -> vm.edit("adj") { it.copy(adjust = it.adjust.copy(brightness = v)) } })
    SettingSlider(stringResource(R.string.adjust_contrast), "${(a.contrast * 100).toInt()}", a.contrast, -0.5f..0.5f, { v -> vm.edit("adj") { it.copy(adjust = it.adjust.copy(contrast = v)) } })
    SettingSlider(stringResource(R.string.adjust_saturation), "${(a.saturation * 100).toInt()}", a.saturation, -1f..1f, { v -> vm.edit("adj") { it.copy(adjust = it.adjust.copy(saturation = v)) } })
    SettingSlider(stringResource(R.string.adjust_warmth), "${(a.warmth * 100).toInt()}", a.warmth, -1f..1f, { v -> vm.edit("adj") { it.copy(adjust = it.adjust.copy(warmth = v)) } })
    TextButton(onClick = { vm.edit { it.copy(adjust = ColorAdjust()) } }, enabled = !a.isNeutral, modifier = Modifier.padding(horizontal = 8.dp).heightIn(min = 48.dp)) { Text(stringResource(R.string.adjust_reset)) }
}

/* ============================== TEXT & STICKERS ============================== */

private val STICKERS = listOf("😀", "😂", "😍", "🔥", "👍", "👏", "🎉", "💯", "❤️", "⭐", "👀", "🚀", "😎", "🤯", "😱", "✅", "❌", "➡️", "⬆️", "🎮")
private val COLORS = listOf(0xFFFFFFFF.toInt(), 0xFFFFEB3B.toInt(), 0xFFFF5252.toInt(), 0xFF40C4FF.toInt(), 0xFF69F0AE.toInt(), 0xFF000000.toInt())

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun TextPanel(p: Project, playhead: Long, total: Long, vm: EditorViewModel) {
    var adding by remember { mutableStateOf(false) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    val items = p.overlays.filter { it.kind != OverlayKind.CAPTION }
    val sel = items.firstOrNull { it.id == selectedId }
    BigButton(stringResource(R.string.editor_add_text), { adding = true }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), Icons.Rounded.AddCircle, enabled = p.clips.isNotEmpty())
    SectionHeader(stringResource(R.string.editor_stickers))
    FlowRow(Modifier.padding(horizontal = 12.dp)) {
        STICKERS.forEach { e ->
            Text(e, Modifier.size(52.dp).clickable {
                val span = overlaySpan(total, playhead, 3000)
                val o = OverlayItem(kind = OverlayKind.STICKER, text = e, startMs = span.first, endMs = span.second)
                vm.edit { it.copy(overlays = it.overlays + o) }; selectedId = o.id
            }.padding(8.dp), style = MaterialTheme.typography.headlineSmall)
        }
    }
    SectionHeader(stringResource(R.string.editor_hindi_text))
    FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        HindiCreatorPresets.phrases.forEach { phrase ->
            AssistChip(onClick = {
                val span = overlaySpan(total, playhead, 3500)
                val o = OverlayItem(kind = OverlayKind.TEXT, text = phrase, startMs = span.first, endMs = span.second)
                vm.edit { it.copy(overlays = it.overlays + o) }
            }, label = { Text(phrase, Modifier.padding(vertical = 6.dp)) })
        }
    }
    if (items.isNotEmpty()) SectionHeader(stringResource(R.string.editor_layers))
    items.forEach { o ->
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { selectedId = o.id }.background(if (o.id == selectedId) MaterialTheme.colorScheme.primaryContainer else Color.Transparent).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("${o.text}  ·  ${formatDuration(o.startMs)}–${formatDuration(o.endMs)}", Modifier.weight(1f), maxLines = 1)
            IconButton(onClick = { vm.edit { it.copy(overlays = it.overlays.filterNot { x -> x.id == o.id }) } }, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.Delete, stringResource(R.string.action_delete)) }
        }
    }
    if (sel != null) OverlayEditor(sel, total, vm)
    if (adding) TextInputDialog(stringResource(R.string.editor_add_text), "", stringResource(R.string.action_ok), { t ->
        val span = overlaySpan(total, playhead, 3000)
        val o = OverlayItem(kind = OverlayKind.TEXT, text = t, startMs = span.first, endMs = span.second)
        vm.edit { it.copy(overlays = it.overlays + o) }; selectedId = o.id; adding = false
    }, { adding = false })
}

/** Returns a non-empty overlay span clamped to the project duration. */
internal fun overlaySpan(totalMs: Long, playheadMs: Long, durationMs: Long): Pair<Long, Long> {
    val total = totalMs.coerceAtLeast(0L)
    if (total <= 0L) return 0L to 0L
    val start = playheadMs.coerceIn(0L, (total - 1L).coerceAtLeast(0L))
    val end = (start + durationMs).coerceAtMost(total).coerceAtLeast(start + 1L)
    return start to end
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OverlayEditor(o: OverlayItem, total: Long, vm: EditorViewModel) {
    fun change(f: (OverlayItem) -> OverlayItem) = vm.edit("ov:${o.id}") { pr -> pr.copy(overlays = pr.overlays.map { if (it.id == o.id) f(it) else it }) }
    SectionHeader(stringResource(R.string.editor_overlay_timing))
    RangeSlider(
        value = o.startMs.toFloat()..o.endMs.toFloat(),
        onValueChange = { r ->
            val start = r.start.toLong().coerceIn(0L, max(0L, total - 1L))
            val end = r.endInclusive.toLong().coerceIn(start + 1L, max(start + 1L, total))
            change { it.copy(startMs = start, endMs = end) }
        },
        valueRange = 0f..max(1f, total.toFloat()), modifier = Modifier.padding(horizontal = 16.dp),
    )
    SettingSlider(stringResource(R.string.editor_pos_x), "${(o.x * 100).toInt()}%", o.x, 0f..1f, { v -> change { it.copy(x = v) } })
    SettingSlider(stringResource(R.string.editor_pos_y), "${(o.y * 100).toInt()}%", o.y, 0f..1f, { v -> change { it.copy(y = v) } })
    SettingSlider(stringResource(R.string.editor_size), "${(o.size * 100).toInt()}", o.size, 0.03f..0.4f, { v -> change { it.copy(size = v) } })
    if (o.kind == OverlayKind.TEXT) Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        COLORS.forEach { c ->
            Spacer(Modifier.size(44.dp).clip(CircleShape).background(Color(c)).clickable { change { it.copy(colorArgb = c) } })
        }
    }
}

/* ============================== CAPTIONS ============================== */

@Composable
internal fun CaptionPanel(p: Project, playhead: Long, vm: EditorViewModel) {
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<OverlayItem?>(null) }
    var scriptDialog by remember { mutableStateOf(false) }
    var micRationale by remember { mutableStateOf(false) }
    var captionLang by remember { mutableStateOf("en-US") }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.importSrt(u) }
    val captions = p.overlays.filter { it.kind == OverlayKind.CAPTION }.sortedBy { it.startMs }
    val context = LocalContext.current
    val capState by vm.captionState.collectAsStateWithLifecycle()
    val captionMicLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> micRationale = false; if (granted) vm.generateOfflineCaptions(captionLang) }

    // Offline on-device speech-to-text (Android 13+)
    CfCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.editor_offline_captions), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.editor_offline_captions_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ChoiceChips(
                title = stringResource(R.string.editor_caption_language),
                options = listOf("en-US" to "English", "hi-IN" to "हिन्दी"),
                selected = captionLang,
                onSelect = { captionLang = it },
                enabled = capState !is CaptionState.Running,
            )
            fun launchGenerate() = vm.generateOfflineCaptions(captionLang)
            if (capState is CaptionState.Running) {
                val r = capState as CaptionState.Running
                Text(stringResource(R.string.caption_progress, r.completed, r.total), style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(progress = { r.completed.toFloat() / r.total.coerceAtLeast(1) }, Modifier.fillMaxWidth())
                BigButton(stringResource(R.string.action_cancel), { vm.cancelOfflineCaptions() }, Modifier.fillMaxWidth(), tonal = true)
            } else {
                BigButton(stringResource(R.string.editor_generate_captions), {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) launchGenerate()
                    else micRationale = true
                }, Modifier.fillMaxWidth(), Icons.Rounded.Subtitles, enabled = p.clips.isNotEmpty())
                when (val cs = capState) {
                    is CaptionState.Done -> Text(stringResource(R.string.caption_done, cs.added), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                    is CaptionState.Failed -> {
                        val res = when (cs.reason) {
                            CaptionFailure.ANDROID_13 -> R.string.caption_fail_android13
                            CaptionFailure.NO_SERVICE -> R.string.caption_fail_service
                            CaptionFailure.MODEL_UNAVAILABLE -> R.string.caption_fail_model
                            CaptionFailure.MIC_PERMISSION -> R.string.caption_fail_mic
                            CaptionFailure.NO_AUDIO -> R.string.caption_fail_audio
                            CaptionFailure.BUSY -> R.string.caption_fail_busy
                            CaptionFailure.GENERIC -> R.string.caption_fail_generic
                        }
                        Text(stringResource(res), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        if (cs.reason == CaptionFailure.MODEL_UNAVAILABLE || cs.reason == CaptionFailure.NO_SERVICE) {
                            TextButton(onClick = {
                                try {
                                    val pkg = context.packageManager.queryIntentServices(Intent("android.speech.RecognitionService"), 0).firstOrNull()?.serviceInfo?.packageName
                                    val target = if (pkg != null) Uri.parse("package:$pkg") else Uri.parse("package:${context.packageName}")
                                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                } catch (_: Exception) {}
                            }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.open_speech_settings)) }
                        }
                    }
                    else -> {}
                }
            }
        }
    }

    Text(stringResource(R.string.editor_captions_hint), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BigButton(stringResource(R.string.editor_add_caption), { adding = true }, Modifier.weight(1f), Icons.Rounded.AddCircle, enabled = p.clips.isNotEmpty())
    }
    BigButton(stringResource(R.string.editor_script_timing), { scriptDialog = true }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), Icons.Rounded.TextFields, tonal = true, enabled = p.clips.isNotEmpty())
    Text(stringResource(R.string.editor_script_timing_hint), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BigButton(stringResource(R.string.editor_srt_import), { importer.launch(arrayOf("*/*")) }, Modifier.weight(1f), tonal = true)
        BigButton(stringResource(R.string.editor_srt_export), { vm.exportSrt() }, Modifier.weight(1f), tonal = true, enabled = captions.isNotEmpty())
    }
    captions.forEach { c ->
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { editing = c }.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(c.text, maxLines = 2, style = MaterialTheme.typography.bodyLarge)
                Text("${formatDuration(c.startMs)} – ${formatDuration(c.endMs)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { vm.edit { it.copy(overlays = it.overlays.filterNot { x -> x.id == c.id }) } }, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.Delete, stringResource(R.string.action_delete)) }
        }
    }
    if (adding) TextInputDialog(stringResource(R.string.editor_add_caption), "", stringResource(R.string.action_ok), { t ->
        val span = overlaySpan(p.totalDurationMs, playhead, 2500)
        vm.edit { it.copy(overlays = it.overlays + OverlayItem(kind = OverlayKind.CAPTION, text = t, startMs = span.first, endMs = span.second)) }; adding = false
    }, { adding = false })
    editing?.let { c ->
        TextInputDialog(stringResource(R.string.editor_edit_caption), c.text, stringResource(R.string.action_ok), { t ->
            vm.edit { pr -> pr.copy(overlays = pr.overlays.map { if (it.id == c.id) it.copy(text = t) else it }) }; editing = null
        }, { editing = null })
    }
    if (scriptDialog) TextInputDialog(stringResource(R.string.editor_script_timing_title), "", stringResource(R.string.action_ok), { script ->
        val generated = CaptionTiming.fromScript(script, playhead, p.totalDurationMs)
        if (generated.isNotEmpty()) vm.edit { it.copy(overlays = it.overlays + generated) }
        scriptDialog = false
    }, { scriptDialog = false })
    if (micRationale) AlertDialog(
        onDismissRequest = { micRationale = false },
        title = { Text(stringResource(R.string.rec_ask_mic_title)) },
        text = { Text(stringResource(R.string.caption_mic_rationale)) },
        confirmButton = {
            TextButton(onClick = { captionMicLauncher.launch(Manifest.permission.RECORD_AUDIO) }) { Text(stringResource(R.string.perm_grant)) }
        },
        dismissButton = { TextButton(onClick = { micRationale = false; vm.generateOfflineCaptions(captionLang) }) { Text(stringResource(R.string.caption_try_without_mic)) } },
    )
}

/* ============================== AUDIO ============================== */

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun AudioPanel(p: Project, playhead: Long, vm: EditorViewModel) {
    val context = LocalContext.current
    val recording by vm.recordingVoice.collectAsStateWithLifecycle()
    var ask by remember { mutableStateOf(false) }
    val music = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) vm.addMusic(u) }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) vm.startVoiceover(playhead) else vm.say(EditorMessage.VoiceFailed) }

    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BigButton(stringResource(R.string.editor_add_music), { music.launch(arrayOf("audio/*")) }, Modifier.weight(1f), Icons.Rounded.MusicNote, tonal = true, enabled = p.clips.isNotEmpty())
        if (recording) BigButton(stringResource(R.string.editor_voice_stop), { vm.stopVoiceover() }, Modifier.weight(1f), Icons.Rounded.Stop)
        else BigButton(stringResource(R.string.editor_voice_record), {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.startVoiceover(playhead) else ask = true
        }, Modifier.weight(1f), Icons.Rounded.Mic, enabled = p.clips.isNotEmpty())
    }
    Text(stringResource(if (recording) R.string.editor_voice_recording else R.string.editor_voice_hint), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    p.audio.forEach { a ->
        CfCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (a.kind == AudioKind.MUSIC) Icons.Rounded.MusicNote else Icons.Rounded.Mic, null, tint = MaterialTheme.colorScheme.primary)
                    Text(a.label, Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 1)
                    IconButton(onClick = { vm.edit { it.copy(audio = it.audio.filterNot { x -> x.id == a.id }) } }, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.Delete, stringResource(R.string.action_delete)) }
                }
                Text("${stringResource(R.string.editor_starts_at)} ${formatDuration(a.startMs)} · ${formatDuration(a.durationMs)}", style = MaterialTheme.typography.bodySmall)
                SettingSlider(stringResource(R.string.editor_volume), "${(a.volume * 100).toInt()}%", a.volume, 0f..2f, { v -> vm.edit("av:${a.id}") { pr -> pr.copy(audio = pr.audio.map { if (it.id == a.id) it.copy(volume = v) else it }) } })
            }
        }
    }
    val names = mapOf(VoiceEffect.NONE to R.string.voice_none, VoiceEffect.DEEP to R.string.voice_deep, VoiceEffect.HIGH to R.string.voice_high, VoiceEffect.CHIPMUNK to R.string.voice_chipmunk)
    ChoiceChips(
        title = stringResource(R.string.editor_voice_effect),
        options = VoiceEffect.entries.map { it to stringResource(names.getValue(it)) },
        selected = p.voiceEffect, onSelect = { v -> vm.edit { it.copy(voiceEffect = v) } },
    )
    SettingSwitch(stringResource(R.string.editor_denoise_export), stringResource(R.string.editor_denoise_desc), p.denoiseAudio, { v -> vm.edit { it.copy(denoiseAudio = v) } })
    if (ask) RationaleDialog(
        stringResource(R.string.rec_ask_mic_title), stringResource(R.string.editor_voice_permission), stringResource(R.string.perm_grant),
        { ask = false; mic.launch(Manifest.permission.RECORD_AUDIO) }, { ask = false },
    )
}

/* ============================== FADES ============================== */

@Composable
internal fun FadePanel(p: Project, selected: Clip?, vm: EditorViewModel) {
    val names = mapOf(TransitionStyle.NONE to R.string.transition_none, TransitionStyle.DIP_BLACK to R.string.transition_black, TransitionStyle.DIP_WHITE to R.string.transition_white)
    ChoiceChips(
        title = stringResource(R.string.editor_transition),
        options = TransitionStyle.entries.map { it to stringResource(names.getValue(it)) },
        selected = p.transition, onSelect = { t -> vm.edit { it.copy(transition = t) } },
    )
    if (p.transition != TransitionStyle.NONE) SettingSlider(stringResource(R.string.editor_transition_length), "${p.transitionMs} ms", p.transitionMs.toFloat(), 200f..2000f, { v -> vm.edit("tl") { it.copy(transitionMs = v.toLong()) } })
    if (p.transition != TransitionStyle.NONE && p.clips.size < 2) Text(stringResource(R.string.editor_transition_needs_two), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
    if (selected != null) {
        SectionHeader(stringResource(R.string.editor_clip_fades))
        val limit = max(300f, selected.durationMs / 2f)
        SettingSlider(stringResource(R.string.editor_fade_in), "${selected.fadeInMs} ms", selected.fadeInMs.toFloat(), 0f..limit, { v -> vm.edit("fi:${selected.id}") { TimelineOps.setFades(it, selected.id, v.toLong(), selected.fadeOutMs) } })
        SettingSlider(stringResource(R.string.editor_fade_out), "${selected.fadeOutMs} ms", selected.fadeOutMs.toFloat(), 0f..limit, { v -> vm.edit("fo:${selected.id}") { TimelineOps.setFades(it, selected.id, selected.fadeInMs, v.toLong()) } })
    }
}

/* ============================== EXPORT ============================== */

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun ExportPanel(p: Project, vm: EditorViewModel, hasMissing: Boolean) {
    val context = LocalContext.current
    val state by vm.export.collectAsStateWithLifecycle()
    var side by remember { mutableStateOf(1080) }
    var quality by remember { mutableStateOf(ExportQuality.BALANCED) }
    val scope = rememberCoroutineScope()
    var galleryNote by remember { mutableStateOf<Int?>(null) }
    var pendingGalleryFile by remember { mutableStateOf<File?>(null) }
    val galleryPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val f = pendingGalleryFile
        pendingGalleryFile = null
        if (granted && f != null) scope.launch {
            galleryNote = when (GalleryExporter.copy(context, f)) {
                is GalleryResult.Success -> R.string.editor_saved_gallery
                GalleryResult.NeedsLegacyPermission -> R.string.editor_gallery_legacy
                is GalleryResult.Failure -> R.string.editor_gallery_failed
            }
        } else if (!granted) galleryNote = R.string.editor_gallery_permission_denied
    }
    fun saveGallery(file: File) {
        scope.launch {
            when (GalleryExporter.copy(context, file)) {
                is GalleryResult.Success -> galleryNote = R.string.editor_saved_gallery
                GalleryResult.NeedsLegacyPermission -> {
                    pendingGalleryFile = file
                    galleryPermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                }
                is GalleryResult.Failure -> galleryNote = R.string.editor_gallery_failed
            }
        }
    }
    val (w, h) = ExportPlanning.frameSize(p, side)

    ChoiceChips(stringResource(R.string.editor_export_resolution), listOf(480, 720, 1080).map { it to "${it}p" }, side, { side = it })
    ChoiceChips(
        stringResource(R.string.editor_export_quality),
        listOf(ExportQuality.SMALL to stringResource(R.string.quality_small), ExportQuality.BALANCED to stringResource(R.string.quality_balanced), ExportQuality.HIGH to stringResource(R.string.quality_high)),
        quality, { quality = it },
    )
    Text(
        stringResource(R.string.editor_export_estimate, "${w}×${h}", formatBytes(ExportPlanning.estimatedBytes(p.totalDurationMs, w, h, quality))),
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyMedium,
    )
    if (hasMissing) Text(stringResource(R.string.editor_msg_source_missing), Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error)
    Text(stringResource(R.string.editor_export_keep_open), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    BigButton(stringResource(R.string.editor_shorts_export), { galleryNote = null; vm.startShortsExport() }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), Icons.Rounded.Movie, enabled = p.clips.isNotEmpty() && !hasMissing && state !is ExportState.Running)
    Text(stringResource(R.string.editor_shorts_desc), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    when (val s = state) {
        is ExportState.Running -> Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.editor_exporting, (s.progress * 100).toInt()), style = MaterialTheme.typography.titleMedium)
            LinearProgressIndicator(progress = { s.progress }, Modifier.fillMaxWidth().padding(vertical = 12.dp))
            BigButton(stringResource(R.string.action_cancel), { vm.cancelExport() }, Modifier.fillMaxWidth(), tonal = true)
        }
        is ExportState.Done -> CfCard(Modifier.fillMaxWidth().padding(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.editor_export_done), style = MaterialTheme.typography.titleMedium)
                Text("${s.file.name} · ${formatBytes(s.file.length())}", style = MaterialTheme.typography.bodyMedium)
                BigButton(stringResource(R.string.library_save_gallery), {
                    saveGallery(s.file)
                }, Modifier.fillMaxWidth(), Icons.Rounded.IosShare)
                BigButton(stringResource(R.string.library_share), {
                    if (!shareFile(context, s.file)) galleryNote = R.string.library_share_failed
                }, Modifier.fillMaxWidth(), tonal = true)
                galleryNote?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium) }
                TextButton(onClick = { vm.resetExport() }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_ok)) }
            }
        }
        else -> {
            if (s is ExportState.Failed) Text(s.message, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
            BigButton(stringResource(R.string.editor_export_start), { galleryNote = null; vm.startExport(ExportOptions(side, quality)) }, Modifier.fillMaxWidth().padding(16.dp), Icons.Rounded.IosShare, enabled = p.clips.isNotEmpty() && !hasMissing)
        }
    }
}

private fun shareFile(context: Context, file: File): Boolean = try {
    val uri = FileProvider.getUriForFile(context, AppGraph.fileProviderAuthority, file)
    val send = Intent(Intent.ACTION_SEND).setType(GalleryExporter.mimeFor(file)).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (_: Exception) { false }
