package com.clipforge.feature.editor

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.Colorize
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FilterVintage
import androidx.compose.material.icons.rounded.Gradient
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VerticalSplit
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.clipforge.core.data.AppGraph
import com.clipforge.core.data.GalleryExporter
import com.clipforge.core.data.GalleryResult
import com.clipforge.core.data.formatBytes
import com.clipforge.core.data.formatDuration
import com.clipforge.core.ui.BigButton
import com.clipforge.core.ui.CfCard
import com.clipforge.core.ui.CfScreen
import com.clipforge.core.ui.ChoiceChips
import com.clipforge.core.ui.EmptyState
import com.clipforge.core.ui.R
import com.clipforge.core.ui.RationaleDialog
import com.clipforge.core.ui.SectionHeader
import com.clipforge.core.ui.SettingSlider
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.max

private enum class Tool(val title: Int, val icon: ImageVector) {
    CLIP(R.string.editor_tool_clip, Icons.Rounded.ContentCut),
    CROP(R.string.editor_tool_crop, Icons.Rounded.Crop),
    FILTER(R.string.editor_tool_filter, Icons.Rounded.FilterVintage),
    ADJUST(R.string.editor_tool_adjust, Icons.Rounded.Tune),
    TEXT(R.string.editor_tool_text, Icons.Rounded.TextFields),
    CAPTIONS(R.string.editor_tool_captions, Icons.Rounded.Subtitles),
    AUDIO(R.string.editor_tool_audio, Icons.Rounded.MusicNote),
    FADES(R.string.editor_tool_fades, Icons.Rounded.Gradient),
    CENSOR(R.string.editor_censor_tool, Icons.Rounded.BlurOn),
    GREEN(R.string.editor_green_tool, Icons.Rounded.Colorize),
    EXPORT(R.string.editor_tool_export, Icons.Rounded.IosShare),
}

@OptIn(UnstableApi::class)
@Composable
fun EditorScreen(projectId: String, onBack: () -> Unit, onOpenProject: (String) -> Unit = {}) {
    val context = LocalContext.current
    val vm: EditorViewModel = viewModel(key = projectId, factory = viewModelFactory {
        initializer { EditorViewModel(context.applicationContext as Application, projectId) }
    })
    val project by vm.project.collectAsStateWithLifecycle()
    val failed by vm.loadFailed.collectAsStateWithLifecycle()
    val p = project
    when {
        failed -> CfScreen(stringResource(R.string.tab_edit), onBack) { pad -> EmptyState(Icons.Rounded.Delete, stringResource(R.string.editor_load_failed_title), stringResource(R.string.editor_load_failed_message), Modifier.padding(pad)) }
        p == null -> CfScreen(stringResource(R.string.tab_edit), onBack) { pad -> Box(Modifier.fillMaxSize().padding(pad), Alignment.Center) { CircularProgressIndicator() } }
        else -> EditorContent(p, vm, onBack, onOpenProject)
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun EditorContent(p: Project, vm: EditorViewModel, onBack: () -> Unit, onOpenProject: (String) -> Unit) {
    val context = LocalContext.current
    val canUndo by vm.canUndo.collectAsStateWithLifecycle()
    val canRedo by vm.canRedo.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val missing by vm.missingClips.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    var tool by rememberSaveable { mutableStateOf(Tool.CLIP) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var playhead by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    var beforeOriginal by rememberSaveable { mutableStateOf(false) }
    val total = p.totalDurationMs
    val selected = p.clips.firstOrNull { it.id == selectedId } ?: p.clips.firstOrNull()

    /* ---- player ---- */
    val player = remember { ExoPlayer.Builder(context).build() }
    val audioSpecs = p.audio.map { Triple(it.id, it.uri, it.durationMs) }
    val audioPlayers = remember { mutableMapOf<String, ExoPlayer>() }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
        }
        player.addListener(l)
        onDispose { player.removeListener(l); player.release() }
    }
    DisposableEffect(audioSpecs) {
        val ids = p.audio.map { it.id }
        val created = ids.mapNotNull { id ->
            val a = p.audio.firstOrNull { it.id == id } ?: return@mapNotNull null
            val ap = ExoPlayer.Builder(context).build()
            ap.setMediaItem(
                MediaItem.Builder().setUri(a.uri)
                    .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setEndPositionMs(a.durationMs).build())
                    .build()
            )
            ap.volume = a.volume.coerceIn(0f, 2f)
            ap.prepare()
            audioPlayers[id] = ap
            ap
        }
        onDispose {
            // Release only the players this effect created, and only remove our own entries,
            // so a re-composition with a newer map cannot have its players released underneath it.
            created.forEach { it.release() }
            ids.forEach { audioPlayers.remove(it) }
        }
    }
    fun seekTo(t: Long) {
        playhead = t.coerceIn(0, max(0, total))
        val loc = TimelineOps.locate(p, playhead)
        if (loc != null) {
            val c = p.clips[loc.first]
            if (player.mediaItemCount > loc.first) player.seekTo(loc.first, TimelineOps.sourceMs(c, loc.second) - c.inMs)
        }
        p.audio.forEach { a ->
            audioPlayers[a.id]?.let { ap ->
                ap.pause()
                ap.seekTo((playhead - a.startMs).coerceIn(0L, a.durationMs.coerceAtLeast(0L)))
            }
        }
    }
    fun syncAudioOverlays() {
        p.audio.forEach { a ->
            val ap = audioPlayers[a.id] ?: return@forEach
            ap.volume = a.volume.coerceIn(0f, 2f)
            val end = a.startMs + a.durationMs
            val active = playing && playhead >= a.startMs && playhead < end
            val targetReady = active && ap.playbackState != Player.STATE_ENDED
            if (targetReady != ap.playWhenReady) ap.playWhenReady = targetReady
            if (active && ap.playbackState != Player.STATE_ENDED) {
                val target = (playhead - a.startMs).coerceAtLeast(0L).coerceAtMost(a.durationMs.coerceAtLeast(0L))
                // Seek only on significant drift; avoids repeated seekTo calls while buffering.
                if (kotlin.math.abs(ap.currentPosition - target) > 400L) ap.seekTo(target)
            }
        }
    }
    val structure = p.clips.map { listOf(it.id, it.uri, it.inMs, it.outMs, it.isImage, it.durationMs) }
    LaunchedEffect(structure) {
        val keep = playhead
        val items = p.clips.map { c ->
            if (c.isImage) MediaItem.Builder().setUri(c.uri).setImageDurationMs(c.durationMs).build()
            else MediaItem.Builder().setUri(c.uri)
                .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(c.inMs).setEndPositionMs(c.outMs).build()).build()
        }
        player.setMediaItems(items)
        player.prepare()
        if (items.isNotEmpty()) seekTo(keep)
    }
    LaunchedEffect(p.filter, p.adjust, p.aspect, p.censor, p.greenScreen, beforeOriginal) {
        val fx = mutableListOf<androidx.media3.common.Effect>()
        if (!beforeOriginal) {
            p.aspect.ratio?.let { fx += Presentation.createForAspectRatio(it, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP) }
            fx += FilterEffects.forProject(p)
            fx += VisualEffectFactory.customEffects(context, p)
        }
        player.setVideoEffects(fx)
    }
    LaunchedEffect(playing, p.audio) { syncAudioOverlays() }
    LaunchedEffect(playing, p.clips, p.voiceEffect, p.audio) {
        while (playing) {
            val i = player.currentMediaItemIndex
            val c = p.clips.getOrNull(i)
            if (c != null) {
                val speed = if (c.isImage) 1f else c.speed
                if (player.playbackParameters.speed != speed || player.playbackParameters.pitch != p.voiceEffect.pitch) player.playbackParameters = PlaybackParameters(speed, p.voiceEffect.pitch)
                player.volume = if (c.muted) 0f else c.volume.coerceIn(0f, 2f)
                playhead = TimelineOps.starts(p).getOrElse(i) { 0L } + (player.currentPosition / speed).toLong()
            }
            syncAudioOverlays()
            if (player.playbackState == Player.STATE_ENDED) { player.pause(); break }
            delay(100)
        }
    }

    /* ---- messages ---- */
    val texts = mapOf(
        EditorMessage.NothingToSplit to stringResource(R.string.editor_msg_nothing_split),
        EditorMessage.NothingToCut to stringResource(R.string.editor_msg_nothing_cut),
        EditorMessage.FreezeFailed to stringResource(R.string.editor_msg_freeze_failed),
        EditorMessage.ImportFailed to stringResource(R.string.editor_import_failed),
        EditorMessage.AudioImportFailed to stringResource(R.string.editor_msg_audio_import_failed),
        EditorMessage.VoiceFailed to stringResource(R.string.editor_msg_voice_failed),
        EditorMessage.SourceMissing to stringResource(R.string.editor_msg_source_missing),
        EditorMessage.NothingToHighlight to stringResource(R.string.editor_msg_nothing_highlight),
        EditorMessage.SaveFailed to stringResource(R.string.editor_msg_save_failed),
    )
    val tSrtSaved = stringResource(R.string.editor_msg_srt_saved)
    val tSrtImported = stringResource(R.string.editor_msg_srt_imported)
    val tExported = stringResource(R.string.editor_msg_exported)
    val tExportFailed = stringResource(R.string.editor_msg_export_failed)
    LaunchedEffect(message) {
        val m = message ?: return@LaunchedEffect
        snackbar.showSnackbar(
            when (m) {
                is EditorMessage.SrtSaved -> "$tSrtSaved ${m.file.name}"
                is EditorMessage.SrtImported -> "$tSrtImported ${m.count}"
                is EditorMessage.Exported -> "$tExported ${m.file.name}"
                is EditorMessage.ExportFailed -> "$tExportFailed ${m.detail}"
                else -> texts[m].orEmpty()
            }
        )
        // Consume only after the snackbar finishes so clearing the key cannot cancel it.
        if (vm.message.value == m) vm.consumeMessage()
    }

    CfScreen(
        title = p.name, onBack = onBack, snackbarHostState = snackbar,
        actions = {
            val highlightSuffixText = stringResource(R.string.editor_highlights_suffix)
            IconButton(onClick = { vm.createHighlightProject(highlightSuffixText, onOpenProject) }, enabled = p.markersMs.isNotEmpty(), modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.Flag, stringResource(R.string.editor_highlights_button)) }
            IconButton(onClick = vm::undo, enabled = canUndo, modifier = Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Rounded.Undo, stringResource(R.string.editor_undo)) }
            IconButton(onClick = vm::redo, enabled = canRedo, modifier = Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Rounded.Redo, stringResource(R.string.editor_redo)) }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Preview(p, player, playhead, beforeOriginal, { beforeOriginal = it })
            Transport(p, playhead, playing, total,
                onToggle = {
                    if (p.clips.isEmpty()) return@Transport
                    if (player.isPlaying) player.pause() else {
                        if (player.playbackState == Player.STATE_ENDED || playhead >= total - 100) seekTo(0)
                        player.play()
                    }
                },
                onSeek = { player.pause(); seekTo(it) })
            Timeline(p, selected?.id, missing) { c ->
                val idx = p.clips.indexOf(c)
                if (idx >= 0) { selectedId = c.id; seekTo(TimelineOps.starts(p)[idx]) }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                Tool.entries.forEach { t ->
                    FilterChip(
                        selected = tool == t, onClick = { tool = t },
                        label = { Text(stringResource(t.title), Modifier.padding(vertical = 10.dp)) },
                        leadingIcon = { Icon(t.icon, null, Modifier.size(18.dp)) },
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                when (tool) {
                    Tool.CLIP -> ClipPanel(p, selected, playhead, vm, onSelect = { selectedId = it })
                    Tool.CROP -> CropPanel(p, vm)
                    Tool.FILTER -> FilterPanel(p, vm)
                    Tool.ADJUST -> AdjustPanel(p, vm)
                    Tool.TEXT -> TextPanel(p, playhead, total, vm)
                    Tool.CAPTIONS -> CaptionPanel(p, playhead, vm)
                    Tool.AUDIO -> AudioPanel(p, playhead, vm)
                    Tool.FADES -> FadePanel(p, selected, vm)
                    Tool.CENSOR -> CensorPanel(p, vm)
                    Tool.GREEN -> GreenScreenPanel(p, vm)
                    Tool.EXPORT -> ExportPanel(p, vm, missing.isNotEmpty())
                }
            }
        }
    }
}


@OptIn(UnstableApi::class)
@Composable
private fun Preview(p: Project, player: ExoPlayer, playhead: Long, showBefore: Boolean, onBeforeChange: (Boolean) -> Unit) {
    val first = p.clips.firstOrNull()
    val ratio = if (showBefore) {
        if (first != null && first.width > 0 && first.height > 0) first.width.toFloat() / first.height else 16f / 9f
    } else p.aspect.ratio ?: if (first != null && first.width > 0 && first.height > 0) first.width.toFloat() / first.height else 16f / 9f
    val currentClip = TimelineOps.locate(p, playhead)?.let { p.clips.getOrNull(it.first) }
        ?.takeIf { !showBefore }
    val zoom = currentClip?.zoom ?: 1f
    Box(Modifier.fillMaxWidth().height(240.dp).background(Color.Black), Alignment.Center) {
        BoxWithConstraints(Modifier.fillMaxHeight().aspectRatio(ratio, matchHeightConstraintsFirst = true)) {
            AndroidView(
                factory = { ctx -> PlayerView(ctx).apply { useController = false; resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT; this.player = player; setShutterBackgroundColor(android.graphics.Color.BLACK) } },
                update = { it.player = player },
                modifier = Modifier.fillMaxSize().graphicsLayer(scaleX = zoom, scaleY = zoom),
            )
            val h = maxHeight
            if (!showBefore) {
                val cover = FadeCurve.coverAt(p, playhead)
                if (cover > 0f) {
                    val dipColor = if (p.transition == TransitionStyle.DIP_WHITE) Color.White else Color.Black
                    Box(Modifier.fillMaxSize().background(dipColor.copy(alpha = cover)))
                }
            }
            if (!showBefore) TimelineOps.overlaysAt(p, playhead).forEach { o ->
                Text(
                    o.text,
                    modifier = Modifier.align(BiasAlignment(o.x * 2 - 1, o.y * 2 - 1)).then(
                        if (o.kind == OverlayKind.CAPTION) Modifier.background(Color(0xB3000000), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp) else Modifier
                    ),
                    color = Color(o.colorArgb), fontSize = (o.size * h.value * 0.8f).sp, textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
        Row(Modifier.align(Alignment.TopStart).padding(8.dp).background(Color(0xB314141C), RoundedCornerShape(18.dp))) {
            Text(stringResource(R.string.editor_before), Modifier.clickable { onBeforeChange(true) }.padding(horizontal = 10.dp, vertical = 5.dp), color = if (showBefore) Color(0xFFFFC857) else Color.White, fontWeight = if (showBefore) androidx.compose.ui.text.font.FontWeight.Bold else null, style = MaterialTheme.typography.labelMedium)
            Text(stringResource(R.string.editor_after), Modifier.clickable { onBeforeChange(false) }.padding(horizontal = 10.dp, vertical = 5.dp), color = if (!showBefore) Color(0xFFFFC857) else Color.White, fontWeight = if (!showBefore) androidx.compose.ui.text.font.FontWeight.Bold else null, style = MaterialTheme.typography.labelMedium)
        }
        if (p.clips.isEmpty()) Text(stringResource(R.string.editor_no_clips), color = Color.White)
    }
}

@Composable
private fun Transport(p: Project, playhead: Long, playing: Boolean, total: Long, onToggle: () -> Unit, onSeek: (Long) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onToggle, modifier = Modifier.size(56.dp)) {
                Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, stringResource(if (playing) R.string.action_pause else R.string.editor_play), Modifier.size(32.dp))
            }
            Text("${formatDuration(playhead)} / ${formatDuration(total)}", style = MaterialTheme.typography.labelLarge)
        }
        Box {
            Slider(
                value = playhead.coerceIn(0, max(1, total)).toFloat(), onValueChange = { onSeek(it.toLong()) },
                valueRange = 0f..max(1f, total.toFloat()), enabled = total > 0, modifier = Modifier.heightIn(min = 48.dp),
            )
            if (p.markersMs.isNotEmpty() && total > 0) {
                val c = MaterialTheme.colorScheme.secondary
                Canvas(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(8.dp).align(Alignment.BottomCenter)) {
                    p.markersMs.forEach { m -> val x = m.toFloat() / total * size.width; drawLine(c, androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Offset(x, size.height), 4f) }
                }
            }
        }
    }
}

@Composable
private fun Timeline(p: Project, selectedId: String?, missing: Set<String>, onSelect: (Clip) -> Unit) {
    if (p.clips.isEmpty()) return
    LazyRow(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        itemsIndexed(p.clips, key = { _, c -> c.id }) { i, c ->
            val sel = c.id == selectedId
            val missingClip = c.id in missing
            Surface(
                modifier = Modifier.width((c.durationMs / 40).toInt().coerceIn(72, 320).dp).height(56.dp).clickable { onSelect(c) },
                shape = RoundedCornerShape(10.dp),
                color = if (missingClip) MaterialTheme.colorScheme.errorContainer else if (c.isImage) MaterialTheme.colorScheme.tertiary.copy(alpha = .3f) else MaterialTheme.colorScheme.primaryContainer,
                border = if (sel) BorderStroke(3.dp, MaterialTheme.colorScheme.primary) else null,
            ) {
                Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.Center) {
                    Text("${i + 1}" + if (c.speed != 1f) "  ${c.speed}x" else "", style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    Text(formatDuration(c.durationMs), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
            }
        }
    }
}
